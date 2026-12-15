package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesStockEntity;
import com.yangyun.llmai.common.db.entity.mes.MesStockTransactionEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesStockMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesStockTransactionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.StockDtos;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 线边库存服务：余额与流水的唯一写入口。
 *
 * <p>依据设计文档原则 3「线边库与追溯」：<b>余额任何变动必须同事务写一条流水</b>，日报、OEE、倒冲、追溯都依赖流水， 因此本类不提供「只改余额」的方法，所有增减都走 {@link
 * #inbound}、{@link #outbound}、{@link #transfer}、{@link #countAdjust}。
 *
 * <p><b>并发安全</b>：库存行的增减用 {@code UPDATE ... SET qty = qty ± n WHERE ... AND qty >= n}
 * 这类「带条件的原子更新」，而不是「先查后算再写」——后者在两个线程同时扣料时会超扣。 受影响行数为 0 时说明库存不足或行已被改动，直接抛 400。
 *
 * <p><b>批次号与序列号约定</b>：{@code mes_stock} 的唯一索引包含 {@code batch_no} 与 {@code sn}， MySQL 唯一索引不约束
 * NULL，故这两列统一存空串而非 NULL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesStockService {

  /** 库存状态：正常，唯一可投料的状态。 */
  private static final String STOCK_STATUS_NORMAL = "NORMAL";

  /** 未启用批次或序列号时写入的唯一索引占位值，不能为 NULL。 */
  private static final String EMPTY_KEY = "";

  /** 流水类型：入库。 */
  public static final String TRANS_TYPE_IN = "IN";

  /** 流水类型：领料出库。 */
  public static final String TRANS_TYPE_PICK = "PICK";

  /** 流水类型：倒冲（按完工数量自动扣料）。 */
  public static final String TRANS_TYPE_BACKFLUSH = "BACKFLUSH";

  /** 流水类型：退料。 */
  public static final String TRANS_TYPE_RETURN = "RETURN";

  /** 流水类型：调拨。 */
  public static final String TRANS_TYPE_TRANSFER = "TRANSFER";

  /** 流水类型：盘点调整。 */
  public static final String TRANS_TYPE_COUNT_ADJUST = "COUNT_ADJUST";

  /** 流水类型：报废。 */
  public static final String TRANS_TYPE_SCRAP = "SCRAP";

  /**
   * 定位提示用的一次最多取几行库存。
   *
   * <p>仅用于把真实批次回显给调用方，取前几行足够；不加上限会把整个库位的库存拉到应用侧。
   */
  private static final String STOCK_LOOKUP_LIMIT_SQL = "LIMIT 3";

  /** 流水号时间部分格式。 */
  private static final DateTimeFormatter TRANS_NO_TIME =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  /** 流水号随机后缀长度：同秒内并发插入时靠随机数拉开，避免撞唯一索引。 */
  private static final int TRANS_NO_RANDOM_BOUND = 10000;

  private final MesStockMapper stockMapper;
  private final MesStockTransactionMapper transactionMapper;

  /**
   * 入库：写流水 + 增加余额，同一事务。
   *
   * @param req 入库请求
   * @return 流水ID
   */
  @Transactional
  public Long inbound(StockDtos.InboundRequest req) {
    String batchNo = normalizeKey(req.getBatchNo());
    String sn = normalizeKey(req.getSn());
    MesStockEntity stock =
        loadOrCreateStock(
            req.getItemId(),
            batchNo,
            sn,
            req.getLocationId(),
            req.getStockStatus(),
            req.getExpireAt());

    int affected = stockMapper.increaseQty(stock.getId(), req.getQty());
    if (affected == 0) {
      throw BusinessException.badRequest("入库失败，库存行已变更，请重试");
    }
    MesStockTransactionEntity trans =
        newTransaction(TRANS_TYPE_IN, req.getItemId(), batchNo, sn, req.getQty());
    trans.setToLocationId(req.getLocationId());
    trans.setRemark(req.getRemark());
    transactionMapper.insert(trans);

    log.info(
        "[MES 库存] 入库 itemId={} 库位={} 数量={} 流水={}",
        req.getItemId(),
        req.getLocationId(),
        req.getQty(),
        trans.getTransNo());
    return trans.getId();
  }

  /**
   * 出库（领料）：写流水 + 扣减余额，同一事务。
   *
   * <p>只允许扣 {@code NORMAL} 状态的库存；待检、冻结、报废的料不能被领走。 扣减用带 {@code qty_on_hand >= n} 条件的原子更新， 避免并发超扣。
   *
   * @param req 出库请求
   * @return 流水ID
   */
  @Transactional
  public Long outbound(StockDtos.OutboundRequest req) {
    String batchNo = normalizeKey(req.getBatchNo());
    String sn = normalizeKey(req.getSn());
    MesStockEntity stock = requireNormalStock(req.getItemId(), batchNo, sn, req.getLocationId());

    int affected = stockMapper.decreaseQty(stock.getId(), req.getQty());
    if (affected == 0) {
      throw BusinessException.badRequest("可用库存不足：物料ID=%s 现有量不足或已被占用".formatted(req.getItemId()));
    }
    MesStockTransactionEntity trans =
        newTransaction(TRANS_TYPE_PICK, req.getItemId(), batchNo, sn, req.getQty());
    trans.setFromLocationId(req.getLocationId());
    trans.setRefOrderId(req.getRefOrderId());
    trans.setRefOperationPlanId(req.getRefOperationPlanId());
    trans.setRefReportId(req.getRefReportId());
    trans.setRemark(req.getRemark());
    transactionMapper.insert(trans);

    log.info(
        "[MES 库存] 领料出库 itemId={} 库位={} 数量={} 工单={} 流水={}",
        req.getItemId(),
        req.getLocationId(),
        req.getQty(),
        req.getRefOrderId(),
        trans.getTransNo());
    return trans.getId();
  }

  /**
   * 调拨：源库位扣减 + 目标库位增加，同一事务、同一流水号。
   *
   * <p>一条调拨只写一条流水，{@code from_location_id} 与 {@code to_location_id} 都填上， 这样按库位汇总时不会把一次调拨算成两次发生。
   *
   * @param req 调拨请求
   * @return 流水ID
   */
  @Transactional
  public Long transfer(StockDtos.TransferRequest req) {
    String batchNo = normalizeKey(req.getBatchNo());
    String sn = normalizeKey(req.getSn());
    if (Objects.equals(req.getFromLocationId(), req.getToLocationId())) {
      throw BusinessException.badRequest("源库位与目标库位不能相同");
    }

    MesStockEntity from = requireNormalStock(req.getItemId(), batchNo, sn, req.getFromLocationId());
    if (stockMapper.decreaseQty(from.getId(), req.getQty()) == 0) {
      throw BusinessException.badRequest("源库位可用库存不足，无法调拨");
    }
    MesStockEntity to =
        loadOrCreateStock(
            req.getItemId(), batchNo, sn, req.getToLocationId(), STOCK_STATUS_NORMAL, null);
    if (stockMapper.increaseQty(to.getId(), req.getQty()) == 0) {
      throw BusinessException.badRequest("目标库位入账失败，请重试");
    }

    MesStockTransactionEntity trans =
        newTransaction(TRANS_TYPE_TRANSFER, req.getItemId(), batchNo, sn, req.getQty());
    trans.setFromLocationId(req.getFromLocationId());
    trans.setToLocationId(req.getToLocationId());
    trans.setRemark(req.getRemark());
    transactionMapper.insert(trans);
    log.info(
        "[MES 库存] 调拨 itemId={} {} → {} 数量={} 流水={}",
        req.getItemId(),
        req.getFromLocationId(),
        req.getToLocationId(),
        req.getQty(),
        trans.getTransNo());
    return trans.getId();
  }

  /**
   * 盘点调整：差额可正可负，同一事务。
   *
   * <p>负差走 {@link #decreaseByDelta}，不允许把余额调成负数； 正差在库存行不存在时自动建行，避免盘点发现的账外料无处入账。
   *
   * @param req 盘点调整请求
   * @return 流水ID
   */
  @Transactional
  public Long countAdjust(StockDtos.CountAdjustRequest req) {
    String batchNo = normalizeKey(req.getBatchNo());
    String sn = normalizeKey(req.getSn());
    BigDecimal delta = req.getQtyDelta();

    if (delta.signum() == 0) {
      throw BusinessException.badRequest("盘点差额为 0，无需调整");
    }

    MesStockEntity stock =
        loadOrCreateStock(
            req.getItemId(), batchNo, sn, req.getLocationId(), STOCK_STATUS_NORMAL, null);
    int affected;
    if (delta.signum() > 0) {
      affected = stockMapper.increaseQty(stock.getId(), delta);
    } else {
      affected = stockMapper.decreaseQty(stock.getId(), delta.abs());
    }
    if (affected == 0) {
      throw BusinessException.badRequest("盘点调整失败：现有量不足或库存行已变更");
    }

    MesStockTransactionEntity trans =
        newTransaction(TRANS_TYPE_COUNT_ADJUST, req.getItemId(), batchNo, sn, delta);
    if (delta.signum() > 0) {
      trans.setToLocationId(req.getLocationId());
    } else {
      trans.setFromLocationId(req.getLocationId());
    }
    trans.setRemark(req.getReason());
    transactionMapper.insert(trans);
    log.info("[MES 库存] 盘点调整 itemId={} 差额={} 原因={}", req.getItemId(), delta, req.getReason());
    return trans.getId();
  }

  /**
   * 报废出库：仅 {@code NORMAL} 状态可报废，报废后余额清零但保留行以便追溯。
   *
   * @param req 出库请求
   * @return 流水ID
   */
  @Transactional
  public Long scrap(StockDtos.OutboundRequest req) {
    String batchNo = normalizeKey(req.getBatchNo());
    String sn = normalizeKey(req.getSn());
    MesStockEntity stock = requireNormalStock(req.getItemId(), batchNo, sn, req.getLocationId());

    if (stockMapper.decreaseQty(stock.getId(), req.getQty()) == 0) {
      throw BusinessException.badRequest("现有量不足，无法报废");
    }
    MesStockTransactionEntity trans =
        newTransaction(TRANS_TYPE_SCRAP, req.getItemId(), batchNo, sn, req.getQty());
    trans.setFromLocationId(req.getLocationId());
    trans.setRefOrderId(req.getRefOrderId());
    trans.setRemark(req.getRemark());
    transactionMapper.insert(trans);
    log.info("[MES 库存] 报废 itemId={} 数量={}", req.getItemId(), req.getQty());
    return trans.getId();
  }

  /**
   * 按物料 + 批次 + 序列号 + 库位定位库存行，找不到抛 404。
   *
   * @param itemId 物料ID
   * @param batchNo 批次号，空串表示不启用批次
   * @param sn 序列号，空串表示不启用序列号
   * @param locationId 库位ID
   * @return 库存实体
   */
  public MesStockEntity requireStock(Long itemId, String batchNo, String sn, Long locationId) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockEntity::getItemId, itemId);
    wrapper.eq(MesStockEntity::getBatchNo, normalizeKey(batchNo));
    wrapper.eq(MesStockEntity::getSn, normalizeKey(sn));
    wrapper.eq(MesStockEntity::getLocationId, locationId);
    MesStockEntity stock = stockMapper.selectOne(wrapper);
    if (stock == null) {
      throw BusinessException.notFound(buildStockMissingMessage(itemId, batchNo, sn, locationId));
    }
    return stock;
  }

  /**
   * 拼「库存不存在」的可读提示：告诉调用方到底是哪个条件对不上。
   *
   * <p>批次号漏传是最常见的错：库存记在 {@code RB-C} 批次上，调用方不传批次号就查空， 只回一句「库存不存在」会让人无从下手。这里按物料 + 库位先查一次，
   * 能查到就把实际批次/序列号回显出来；连库位也不对则直接提示库位没有该物料。
   *
   * @param itemId 物料ID
   * @param batchNo 请求批次号
   * @param sn 请求序列号
   * @param locationId 请求库位ID
   * @return 面向用户的中文提示
   */
  private String buildStockMissingMessage(Long itemId, String batchNo, String sn, Long locationId) {
    LambdaQueryWrapper<MesStockEntity> byLocation = new LambdaQueryWrapper<>();
    byLocation.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    byLocation.eq(MesStockEntity::getItemId, itemId);
    byLocation.eq(MesStockEntity::getLocationId, locationId);
    byLocation.last(STOCK_LOOKUP_LIMIT_SQL);
    List<MesStockEntity> candidates = stockMapper.selectList(byLocation);

    if (candidates.isEmpty()) {
      return "库位 %s 上没有物料 %s 的库存".formatted(locationId, itemId);
    }
    MesStockEntity first = candidates.get(0);
    String hint =
        "该库位上物料 %s 的库存批次=%s 序列号=%s，请核对入参"
            .formatted(itemId, displayKey(first.getBatchNo()), displayKey(first.getSn()));
    if (batchNo == null || batchNo.isBlank()) {
      return "未按批次指定，已匹配到同库位同物料的其他批次。" + hint;
    }
    return hint;
  }

  /**
   * 查某库位上某物料的可用库存合计，供领料、投料时校验库位旁的料是否够。
   *
   * <p>只统计 {@code NORMAL} 状态；待检、冻结的料即使账面有量也不能投料。 过滤条件全部下推到 SQL，不在内存里筛，否则库位物料多时会把整库拉到应用侧。
   *
   * @param locationId 库位ID
   * @param itemId 物料ID
   * @return 可用量合计，无库存返回 0
   */
  public BigDecimal sumAvailable(Long locationId, Long itemId) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockEntity::getLocationId, locationId);
    wrapper.eq(MesStockEntity::getItemId, itemId);
    wrapper.eq(MesStockEntity::getStockStatus, STOCK_STATUS_NORMAL);
    List<MesStockEntity> stocks = stockMapper.selectList(wrapper);
    return stocks.stream()
        .map(s -> s.getQtyOnHand().subtract(nvl(s.getQtyAllocated())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /**
   * 查全厂某物料的可用库存合计（不限库位）。
   *
   * <p>用于缺料看板：车间关心「这个料厂里总共还有多少」， 而不是它具体在哪几个库位上。只统计 {@code NORMAL} 状态。
   *
   * @param itemId 物料ID
   * @return 可用量合计，无库存返回 0
   */
  public BigDecimal sumAvailableByItem(Long itemId) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockEntity::getItemId, itemId);
    wrapper.eq(MesStockEntity::getStockStatus, STOCK_STATUS_NORMAL);
    List<MesStockEntity> stocks = stockMapper.selectList(wrapper);
    return stocks.stream()
        .map(s -> s.getQtyOnHand().subtract(nvl(s.getQtyAllocated())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /**
   * 分页查询库存余额。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param itemId 物料过滤，可为空
   * @param locationId 库位过滤，可为空
   * @param stockStatus 库存状态过滤，可为空
   * @param batchNo 批次号精确匹配，可为空
   * @return 分页结果
   */
  public PageResult<StockDtos.StockResponse> list(
      int page, int pageSize, Long itemId, Long locationId, String stockStatus, String batchNo) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(itemId != null, MesStockEntity::getItemId, itemId);
    wrapper.eq(locationId != null, MesStockEntity::getLocationId, locationId);
    wrapper.eq(
        stockStatus != null && !stockStatus.isBlank(), MesStockEntity::getStockStatus, stockStatus);
    wrapper.eq(batchNo != null && !batchNo.isBlank(), MesStockEntity::getBatchNo, batchNo);
    wrapper.orderByDesc(MesStockEntity::getUpdatedAt);
    Page<MesStockEntity> result =
        stockMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toStockResponse);
  }

  /**
   * 分页查询库存流水。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param transType 流水类型过滤，可为空
   * @param itemId 物料过滤，可为空
   * @param orderId 工单过滤，可为空
   * @return 分页结果
   */
  public PageResult<StockDtos.StockTransactionResponse> listTransactions(
      int page, int pageSize, String transType, Long itemId, Long orderId) {
    LambdaQueryWrapper<MesStockTransactionEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockTransactionEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(
        transType != null && !transType.isBlank(),
        MesStockTransactionEntity::getTransType,
        transType);
    wrapper.eq(itemId != null, MesStockTransactionEntity::getItemId, itemId);
    wrapper.eq(orderId != null, MesStockTransactionEntity::getRefOrderId, orderId);
    wrapper.orderByDesc(MesStockTransactionEntity::getId);
    Page<MesStockTransactionEntity> result =
        transactionMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toTransResponse);
  }

  /**
   * 按报工ID查库存流水，供报工冲销时回库用。
   *
   * @param reportId 报工ID
   * @return 流水列表
   */
  public List<MesStockTransactionEntity> listTransactionsByReportId(Long reportId) {
    LambdaQueryWrapper<MesStockTransactionEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockTransactionEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockTransactionEntity::getRefReportId, reportId);
    wrapper.orderByAsc(MesStockTransactionEntity::getId);
    return transactionMapper.selectList(wrapper);
  }

  /**
   * 取正常状态的库存行，用于出库前校验。
   *
   * @param itemId 物料ID
   * @param batchNo 批次号
   * @param sn 序列号
   * @param locationId 库位ID
   * @return 库存实体
   */
  private MesStockEntity requireNormalStock(
      Long itemId, String batchNo, String sn, Long locationId) {
    MesStockEntity stock = requireStock(itemId, batchNo, sn, locationId);
    if (!STOCK_STATUS_NORMAL.equals(stock.getStockStatus())) {
      throw BusinessException.badRequest("库存状态为 %s，非正常状态不允许出库".formatted(stock.getStockStatus()));
    }
    return stock;
  }

  /**
   * 定位库存行，不存在则新建。
   *
   * <p>入库、调拨入、盘点正差都走这里；新建时把租户与工厂上下文一并写入， 保证唯一索引与后续查询条件一致。
   */
  private MesStockEntity loadOrCreateStock(
      Long itemId, String batchNo, String sn, Long locationId, String stockStatus, Date expireAt) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockEntity::getItemId, itemId);
    wrapper.eq(MesStockEntity::getBatchNo, batchNo);
    wrapper.eq(MesStockEntity::getSn, sn);
    wrapper.eq(MesStockEntity::getLocationId, locationId);
    MesStockEntity existing = stockMapper.selectOne(wrapper);
    if (existing != null) {
      return existing;
    }

    MesStockEntity stock = new MesStockEntity();
    stock.setTenantId(MesFactoryContext.currentTenantId());
    stock.setFactoryId(MesFactoryContext.currentFactoryId());
    stock.setItemId(itemId);
    stock.setBatchNo(batchNo);
    stock.setSn(sn);
    stock.setLocationId(locationId);
    stock.setQtyOnHand(BigDecimal.ZERO);
    stock.setQtyAllocated(BigDecimal.ZERO);
    stock.setStockStatus(stockStatus == null ? STOCK_STATUS_NORMAL : stockStatus);
    stock.setExpireAt(expireAt);
    stock.setIsDeleted(0);
    stock.setVersionNo(0);
    stockMapper.insert(stock);
    return stock;
  }

  /**
   * 构造一条流水，数量、租户、工厂、流水号在此统一填好。
   *
   * @param transType 流水类型
   * @param itemId 物料ID
   * @param batchNo 批次号
   * @param sn 序列号
   * @param qty 发生数量，符号由调用方决定
   * @return 未落库的流水实体
   */
  private MesStockTransactionEntity newTransaction(
      String transType, Long itemId, String batchNo, String sn, BigDecimal qty) {
    MesStockTransactionEntity trans = new MesStockTransactionEntity();
    trans.setTenantId(MesFactoryContext.currentTenantId());
    trans.setFactoryId(MesFactoryContext.currentFactoryId());
    trans.setTransNo(generateTransNo());
    trans.setTransType(transType);
    trans.setItemId(itemId);
    trans.setBatchNo(batchNo);
    trans.setSn(sn);
    trans.setQty(qty);
    trans.setTransTime(new Date());
    trans.setIsDeleted(0);
    trans.setVersionNo(0);
    return trans;
  }

  /**
   * 生成流水号：{@code ST + 时间戳 + 4 位随机}。
   *
   * <p>同秒并发靠随机后缀错开；即使极端情况下撞号，唯一索引 {@code uk_mes_stock_transaction_no} 会让插入失败回滚，不会写脏数据。
   */
  private String generateTransNo() {
    String time = LocalDateTime.now().format(TRANS_NO_TIME);
    int random = ThreadLocalRandom.current().nextInt(TRANS_NO_RANDOM_BOUND);
    return "ST%s%04d".formatted(time, random);
  }

  /** 批次号或序列号归一化为空串，保证唯一索引生效。 */
  private String normalizeKey(String value) {
    return value == null || value.isBlank() ? EMPTY_KEY : value.trim();
  }

  /** 提示用：空值显示为「(无)」，避免回显给用户时出现 null。 */
  private String displayKey(String value) {
    return value == null || value.isBlank() ? "(无)" : value;
  }

  /** 空值兜底为 0，避免已分配量为 NULL 时计算抛 NPE。 */
  private BigDecimal nvl(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }

  /** 库存实体转响应，附带可用量。 */
  private StockDtos.StockResponse toStockResponse(MesStockEntity e) {
    StockDtos.StockResponse resp = new StockDtos.StockResponse();
    resp.setId(e.getId());
    resp.setItemId(e.getItemId());
    resp.setBatchNo(e.getBatchNo());
    resp.setSn(e.getSn());
    resp.setLocationId(e.getLocationId());
    resp.setQtyOnHand(e.getQtyOnHand());
    resp.setQtyAllocated(e.getQtyAllocated());
    resp.setQtyAvailable(e.getQtyOnHand().subtract(nvl(e.getQtyAllocated())));
    resp.setStockStatus(e.getStockStatus());
    resp.setExpireAt(e.getExpireAt());
    resp.setRemark(e.getRemark());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }

  /** 流水实体转响应。 */
  private StockDtos.StockTransactionResponse toTransResponse(MesStockTransactionEntity e) {
    StockDtos.StockTransactionResponse resp = new StockDtos.StockTransactionResponse();
    resp.setId(e.getId());
    resp.setTransNo(e.getTransNo());
    resp.setTransType(e.getTransType());
    resp.setItemId(e.getItemId());
    resp.setBatchNo(e.getBatchNo());
    resp.setSn(e.getSn());
    resp.setQty(e.getQty());
    resp.setFromLocationId(e.getFromLocationId());
    resp.setToLocationId(e.getToLocationId());
    resp.setRefOrderId(e.getRefOrderId());
    resp.setRefOperationPlanId(e.getRefOperationPlanId());
    resp.setRefReportId(e.getRefReportId());
    resp.setTransTime(e.getTransTime());
    resp.setRemark(e.getRemark());
    return resp;
  }
}
