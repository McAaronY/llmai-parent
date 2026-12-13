package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpPurchaseReceiptEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpPurchaseReceiptItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpSupplierEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpPurchaseReceiptItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpPurchaseReceiptMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpSupplierMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ConfirmReceiptRequest;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.CreateReceiptRequest;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptItem;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptItemResponse;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptQuery;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptResponse;
import com.yangyun.llmai.erp.port.StockInboundPort;
import com.yangyun.llmai.erp.port.StockInboundPort.InboundCommand;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP 采购入库服务。
 *
 * <p>补的是「原材料从哪来」这一环：供应商 → 采购入库单 → 确认时写入 MES 库存台账。
 *
 * <h3>状态流转</h3>
 *
 * <pre>
 * DRAFT（草稿，可改可删） → CONFIRMED（已入库，凭证与库存都定了）
 *                         → CANCELLED（作废，仅草稿可作废）
 * </pre>
 *
 * <h3>为什么确认要单独一步</h3>
 *
 * <p>创建只是登记凭证，确认才动库存。中间留出复核环节： 录错了可以先改，一旦确认库存就变了，回退要走冲销，成本高。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpPurchaseReceiptService {

  /** 草稿。 */
  public static final String STATUS_DRAFT = "DRAFT";

  /** 已入库。 */
  public static final String STATUS_CONFIRMED = "CONFIRMED";

  /** 已作废。 */
  public static final String STATUS_CANCELLED = "CANCELLED";

  /** 单号时间部分格式。 */
  private static final DateTimeFormatter NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  /** 单号随机部分上界，降低并发碰撞概率。 */
  private static final int NO_RANDOM_BOUND = 1000;

  /** 单号前缀。 */
  private static final String NO_PREFIX = "PR";

  /** 追溯粒度：按批次。 */
  private static final String TRACE_BATCH = "BATCH";

  /** 追溯粒度：按序列号。 */
  private static final String TRACE_SN = "SN";

  /** 默认库存状态。 */
  private static final String DEFAULT_STOCK_STATUS = "NORMAL";

  /** 未同步库存。 */
  private static final int INBOUND_NOT_DONE = 0;

  /** 已同步库存。 */
  private static final int INBOUND_DONE = 1;

  private final ErpPurchaseReceiptMapper receiptMapper;
  private final ErpPurchaseReceiptItemMapper itemMapper;
  private final ErpSupplierMapper supplierMapper;
  private final ErpItemMapper itemMapperRef;
  private final ErpSupplierService supplierService;
  private final StockInboundPort stockInboundPort;

  /**
   * 创建入库单（草稿）。
   *
   * @param req 创建请求
   * @return 新建入库单ID
   */
  @Transactional
  public Long create(CreateReceiptRequest req) {
    supplierService.requireReceivable(req.getSupplierId());
    // 入库日期不能是未来：先记库存后补货会让账面凭空多出料
    if (isFutureDate(req.getReceiptDate())) {
      throw BusinessException.badRequest("入库日期不能晚于今天");
    }
    validateItems(req.getItems());

    ErpPurchaseReceiptEntity receipt = new ErpPurchaseReceiptEntity();
    receipt.setTenantId(ErpTenantContext.currentTenantId());
    receipt.setReceiptNo(generateReceiptNo());
    receipt.setSupplierId(req.getSupplierId());
    receipt.setReceiptDate(req.getReceiptDate());
    receipt.setWarehouseId(req.getWarehouseId());
    receipt.setStatus(STATUS_DRAFT);
    receipt.setTotalQty(BigDecimal.ZERO);
    receipt.setItemKinds(0);
    receipt.setTotalAmount(null);
    receipt.setMesInboundDone(INBOUND_NOT_DONE);
    receipt.setRemark(req.getRemark());
    receipt.setIsDeleted(0);
    receipt.setVersionNo(0);
    receiptMapper.insert(receipt);

    saveItems(receipt, req.getItems());
    recalcSummary(receipt.getId());

    log.info(
        "[ERP 入库] 创建入库单 id={} 单号={} 供应商={} 明细={}行",
        receipt.getId(),
        receipt.getReceiptNo(),
        req.getSupplierId(),
        req.getItems().size());
    return receipt.getId();
  }

  /**
   * 确认入库：凭证转已入库，同时逐行写入 MES 库存。
   *
   * <p>整个过程在一个事务里——库存写不进去，凭证也不能变成已入库， 否则会出现「凭证说入了库、仓库里却没有」的账实不符。
   *
   * @param id 入库单ID
   * @param req 确认请求
   */
  @Transactional
  public void confirm(Long id, ConfirmReceiptRequest req) {
    ErpPurchaseReceiptEntity receipt = requireReceipt(id);
    if (!STATUS_DRAFT.equals(receipt.getStatus())) {
      throw BusinessException.badRequest("只有草稿状态的入库单才能确认，当前状态：%s".formatted(receipt.getStatus()));
    }
    // 已同步过就直接拒绝，防止重复入库把库存翻倍
    if (Objects.equals(receipt.getMesInboundDone(), INBOUND_DONE)) {
      throw BusinessException.badRequest("该入库单已写入库存，不能重复确认");
    }

    Long locationId = resolveLocationId(receipt, req);
    String stockStatus =
        req.getStockStatus() == null || req.getStockStatus().isBlank()
            ? DEFAULT_STOCK_STATUS
            : req.getStockStatus();

    List<ErpPurchaseReceiptItemEntity> items = listItems(id);
    if (items.isEmpty()) {
      throw BusinessException.badRequest("入库单没有明细，不能确认");
    }

    for (ErpPurchaseReceiptItemEntity item : items) {
      ErpItemEntity material = requireMaterial(item.getItemId());
      // 按批次追溯的物料必须有批次号，否则日后无法回答「这批料来自哪次采购」
      requireTraceableBatch(item, material);

      stockInboundPort.inbound(
          new InboundCommand(
              item.getItemId(),
              item.getBatchNo(),
              locationId,
              item.getQty(),
              stockStatus,
              item.getExpireDate(),
              "采购入库 %s".formatted(receipt.getReceiptNo())));
    }

    receipt.setWarehouseId(locationId);
    receipt.setStatus(STATUS_CONFIRMED);
    receipt.setMesInboundDone(INBOUND_DONE);
    receiptMapper.updateById(receipt);

    log.info(
        "[ERP 入库] 确认入库 id={} 单号={} 库位={} 明细={}行 已写库存",
        id,
        receipt.getReceiptNo(),
        locationId,
        items.size());
  }

  /**
   * 作废入库单（仅草稿可作废）。
   *
   * @param id 入库单ID
   */
  @Transactional
  public void cancel(Long id) {
    ErpPurchaseReceiptEntity receipt = requireReceipt(id);
    if (STATUS_CONFIRMED.equals(receipt.getStatus())) {
      throw BusinessException.badRequest("已入库的单据不能直接作废，库存已变动；如需冲红请走库存调整流程");
    }
    if (STATUS_CANCELLED.equals(receipt.getStatus())) {
      throw BusinessException.badRequest("该入库单已作废");
    }
    receipt.setStatus(STATUS_CANCELLED);
    receiptMapper.updateById(receipt);
    log.info("[ERP 入库] 作废入库单 id={} 单号={}", id, receipt.getReceiptNo());
  }

  /**
   * 分页查询。
   *
   * @param query 查询条件
   * @return 分页结果
   */
  public PageResult<ReceiptResponse> page(ReceiptQuery query) {
    LambdaQueryWrapper<ErpPurchaseReceiptEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpPurchaseReceiptEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpPurchaseReceiptEntity::getIsDeleted, 0);
    wrapper.eq(
        query.getSupplierId() != null,
        ErpPurchaseReceiptEntity::getSupplierId,
        query.getSupplierId());
    wrapper.eq(
        query.getStatus() != null && !query.getStatus().isBlank(),
        ErpPurchaseReceiptEntity::getStatus,
        query.getStatus());

    String keyword = query.getKeyword();
    if (keyword != null && !keyword.isBlank()) {
      // 关键字非空才拼，避免生成「WHERE (... AND )」非法 SQL
      wrapper.like(ErpPurchaseReceiptEntity::getReceiptNo, keyword.trim());
    }
    wrapper.orderByDesc(ErpPurchaseReceiptEntity::getId);

    Page<ErpPurchaseReceiptEntity> result =
        receiptMapper.selectPage(
            new Page<>(
                PageQuery.normalizePage(query.getPage()),
                PageQuery.normalizePageSize(query.getPageSize())),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponseWithItems);
  }

  /**
   * 查入库单详情。
   *
   * @param id 入库单ID
   * @return 详情
   */
  public ReceiptResponse get(Long id) {
    return toResponseWithItems(requireReceipt(id));
  }

  /** 生成入库单号：PR + 时间戳 + 3 位随机。 */
  private String generateReceiptNo() {
    String time = NO_TIME.format(LocalDate.now().atStartOfDay());
    return NO_PREFIX
        + time
        + String.format("%03d", ThreadLocalRandom.current().nextInt(NO_RANDOM_BOUND));
  }

  /** 保存明细。 */
  private void saveItems(ErpPurchaseReceiptEntity receipt, List<ReceiptItem> items) {
    for (ReceiptItem source : items) {
      ErpItemEntity material = requireMaterial(source.getItemId());

      ErpPurchaseReceiptItemEntity entity = new ErpPurchaseReceiptItemEntity();
      entity.setTenantId(ErpTenantContext.currentTenantId());
      entity.setReceiptId(receipt.getId());
      entity.setItemId(source.getItemId());
      entity.setQty(source.getQty());
      // 单位冗余自物料主数据，避免显示时逐行回查
      entity.setUnit(material.getUnit());
      entity.setUnitPrice(source.getUnitPrice());
      entity.setAmount(calcAmount(source.getQty(), source.getUnitPrice()));
      entity.setBatchNo(source.getBatchNo());
      entity.setProduceDate(source.getProduceDate());
      entity.setExpireDate(source.getExpireDate());
      entity.setRemark(source.getRemark());
      entity.setIsDeleted(0);
      entity.setVersionNo(0);
      itemMapper.insert(entity);
    }
  }

  /** 金额 = 数量 × 单价，单价为空则金额也为空。 */
  private BigDecimal calcAmount(BigDecimal qty, BigDecimal unitPrice) {
    if (qty == null || unitPrice == null) {
      return null;
    }
    return qty.multiply(unitPrice);
  }

  /** 重算汇总：总数量、物料种类数、总金额。 */
  private void recalcSummary(Long receiptId) {
    List<ErpPurchaseReceiptItemEntity> items = listItems(receiptId);
    BigDecimal totalQty = BigDecimal.ZERO;
    BigDecimal totalAmount = BigDecimal.ZERO;
    boolean hasAmount = false;
    Set<Long> itemIds = new HashSet<>();

    for (ErpPurchaseReceiptItemEntity item : items) {
      totalQty = totalQty.add(item.getQty());
      itemIds.add(item.getItemId());
      if (item.getAmount() != null) {
        totalAmount = totalAmount.add(item.getAmount());
        hasAmount = true;
      }
    }

    ErpPurchaseReceiptEntity patch = new ErpPurchaseReceiptEntity();
    patch.setId(receiptId);
    patch.setTotalQty(totalQty);
    patch.setItemKinds(itemIds.size());
    patch.setTotalAmount(hasAmount ? totalAmount : null);
    receiptMapper.updateById(patch);
  }

  /**
   * 校验明细。
   *
   * <p>除了格式校验，还查「同一物料重复出现」—— 同一次入库同一种料分多行填，容易在点数时对不上，这里直接拦下让业务合并。
   */
  private void validateItems(List<ReceiptItem> items) {
    Set<Long> seen = new HashSet<>();
    for (ReceiptItem item : items) {
      if (isFutureDate(item.getExpireDate())) {
        throw BusinessException.badRequest("过期日期不能晚于今天");
      }
      if (!seen.add(item.getItemId())) {
        ErpItemEntity material = requireMaterial(item.getItemId());
        throw BusinessException.badRequest(
            "物料 %s 在明细中重复出现，请合并数量后提交".formatted(material.getItemCode()));
      }
    }
  }

  /**
   * 按批次追溯的物料必须有批次号。
   *
   * <p>不校验的后果是：入库时没填批次，日后追溯追到这批料就断了， 只能回答「用了某原料」而答不出「用的哪一车」。
   */
  private void requireTraceableBatch(ErpPurchaseReceiptItemEntity item, ErpItemEntity material) {
    String traceType = material.getTraceType();
    boolean needsTrace = TRACE_BATCH.equals(traceType) || TRACE_SN.equals(traceType);
    if (needsTrace && (item.getBatchNo() == null || item.getBatchNo().isBlank())) {
      throw BusinessException.badRequest(
          "物料 %s 要求按%s追溯，必须填写批次号"
              .formatted(material.getItemCode(), TRACE_BATCH.equals(traceType) ? "批次" : "序列号"));
    }
  }

  /** 确定入库库位：单据上的优先，确认时指定的次之。 */
  private Long resolveLocationId(ErpPurchaseReceiptEntity receipt, ConfirmReceiptRequest req) {
    if (receipt.getWarehouseId() != null) {
      return receipt.getWarehouseId();
    }
    if (req != null && req.getWarehouseId() != null) {
      return req.getWarehouseId();
    }
    throw BusinessException.badRequest("请先指定入库库位");
  }

  /** 取物料，不存在抛业务异常。 */
  private ErpItemEntity requireMaterial(Long itemId) {
    ErpItemEntity item = itemMapperRef.selectById(itemId);
    if (item == null
        || !Objects.equals(item.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(item.getIsDeleted(), 1)) {
      throw BusinessException.badRequest("物料不存在：" + itemId);
    }
    return item;
  }

  /** 取入库单，不存在或非本租户抛 404。 */
  private ErpPurchaseReceiptEntity requireReceipt(Long id) {
    ErpPurchaseReceiptEntity receipt = receiptMapper.selectById(id);
    if (receipt == null
        || !Objects.equals(receipt.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(receipt.getIsDeleted(), 1)) {
      throw BusinessException.notFound("入库单不存在");
    }
    return receipt;
  }

  /** 取明细。 */
  private List<ErpPurchaseReceiptItemEntity> listItems(Long receiptId) {
    LambdaQueryWrapper<ErpPurchaseReceiptItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpPurchaseReceiptItemEntity::getReceiptId, receiptId);
    wrapper.eq(ErpPurchaseReceiptItemEntity::getIsDeleted, 0);
    wrapper.orderByAsc(ErpPurchaseReceiptItemEntity::getId);
    return itemMapper.selectList(wrapper);
  }

  /** 组装带明细的响应。 */
  private ReceiptResponse toResponseWithItems(ErpPurchaseReceiptEntity receipt) {
    ReceiptResponse resp = new ReceiptResponse();
    resp.setId(receipt.getId());
    resp.setReceiptNo(receipt.getReceiptNo());
    resp.setSupplierId(receipt.getSupplierId());
    resp.setReceiptDate(receipt.getReceiptDate());
    resp.setWarehouseId(receipt.getWarehouseId());
    resp.setStatus(receipt.getStatus());
    resp.setTotalQty(receipt.getTotalQty());
    resp.setItemKinds(receipt.getItemKinds());
    resp.setTotalAmount(receipt.getTotalAmount());
    resp.setMesInboundDone(receipt.getMesInboundDone());
    resp.setRemark(receipt.getRemark());
    resp.setCreatedAt(receipt.getCreatedAt());
    resp.setUpdatedAt(receipt.getUpdatedAt());
    resp.setVersionNo(receipt.getVersionNo());

    ErpSupplierEntity supplier = supplierMapper.selectById(receipt.getSupplierId());
    if (supplier != null) {
      resp.setSupplierName(supplier.getSupplierName());
    }
    resp.setItems(buildItemResponses(listItems(receipt.getId())));
    return resp;
  }

  /** 批量组装明细响应，物料信息一次查出避免 N+1。 */
  private List<ReceiptItemResponse> buildItemResponses(List<ErpPurchaseReceiptItemEntity> items) {
    if (items.isEmpty()) {
      return List.of();
    }
    Set<Long> itemIds = new HashSet<>();
    for (ErpPurchaseReceiptItemEntity item : items) {
      itemIds.add(item.getItemId());
    }
    Map<Long, ErpItemEntity> materials = loadMaterials(itemIds);

    List<ReceiptItemResponse> responses = new ArrayList<>(items.size());
    for (ErpPurchaseReceiptItemEntity item : items) {
      ReceiptItemResponse resp = new ReceiptItemResponse();
      resp.setId(item.getId());
      resp.setItemId(item.getItemId());
      resp.setQty(item.getQty());
      resp.setUnit(item.getUnit());
      resp.setUnitPrice(item.getUnitPrice());
      resp.setAmount(item.getAmount());
      resp.setBatchNo(item.getBatchNo());
      resp.setProduceDate(item.getProduceDate());
      resp.setExpireDate(item.getExpireDate());
      resp.setRemark(item.getRemark());

      ErpItemEntity material = materials.get(item.getItemId());
      if (material != null) {
        resp.setItemCode(material.getItemCode());
        resp.setItemName(material.getItemName());
      }
      responses.add(resp);
    }
    return responses;
  }

  /** 批量取物料。 */
  private Map<Long, ErpItemEntity> loadMaterials(Set<Long> itemIds) {
    LambdaQueryWrapper<ErpItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.in(ErpItemEntity::getId, itemIds);
    Map<Long, ErpItemEntity> map = new HashMap<>();
    for (ErpItemEntity item : itemMapperRef.selectList(wrapper)) {
      map.put(item.getId(), item);
    }
    return map;
  }

  /** 判断日期是否早于今天，用于阻止录入未来日期的入库。 */
  private boolean isFutureDate(Date date) {
    if (date == null) {
      return false;
    }
    return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().isAfter(LocalDate.now());
  }
}
