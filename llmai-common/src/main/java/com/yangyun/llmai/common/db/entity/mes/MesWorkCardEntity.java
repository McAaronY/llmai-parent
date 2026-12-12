package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 流转卡表 mes_work_card。
 *
 * <p>一张卡对应一个批次或一个序列号，工序之间的流转靠它；流转卡禁止物理删除。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_work_card")
public class MesWorkCardEntity extends MesStatefulEntity {

  /** 流转卡号，二维码打印内容。 */
  private String cardNo;

  /** 所属工单ID。 */
  private Long orderId;

  /** 物料ID。 */
  private Long itemId;

  /** 卡内数量。 */
  private BigDecimal qty;

  /** 批次号，按物料 traceType 择一填写。 */
  private String batchNo;

  /** 序列号，按物料 traceType 择一填写。 */
  private String sn;

  /** 当前所在工序序号，进站出站时更新。 */
  private Integer currentOpSeq;

  /** 当前所在工位ID，进站出站时更新。 */
  private Long workCenterId;

  /** 最后一次扫码时间。 */
  private Date lastScanAt;
}
