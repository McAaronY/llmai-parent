package com.yangyun.llmai.common.db.mapper.mes;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.common.db.entity.mes.MesStockEntity;
import java.math.BigDecimal;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 线边库存余额 Mapper。
 *
 * <p>增减数量的两个方法都是「带条件的原子更新」，不是「先查后算再写」。 理由：库存扣料是典型的并发热点，先 SELECT 再 {@code updateById}
 * 会在两个线程同时扣同一行时超扣（后写的覆盖先写的）； 而 {@code SET qty = qty - n WHERE qty >= n} 由 InnoDB 行锁保证串行，受影响行数为 0
 * 即代表库存不足。
 *
 * <p>调用方必须以受影响行数判断成败，为 0 时要回滚整个事务（流水也不能留）。
 */
@Mapper
public interface MesStockMapper extends BaseMapper<MesStockEntity> {

  /**
   * 增加现有量。
   *
   * @param id 库存行ID
   * @param qty 增加数量，必须为正数
   * @return 受影响行数，正常为 1；为 0 说明库存行已被删除或改动
   */
  @Update(
      """
            UPDATE mes_stock
               SET qty_on_hand = qty_on_hand + #{qty},
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND is_deleted = 0
            """)
  int increaseQty(@Param("id") Long id, @Param("qty") BigDecimal qty);

  /**
   * 扣减现有量，带「现有量足够」条件以防超扣。
   *
   * <p>只扣 {@code qty_on_hand}，不动 {@code qty_allocated}；分配量由领料单锁定流程维护。
   *
   * @param id 库存行ID
   * @param qty 扣减数量，必须为正数
   * @return 受影响行数，为 0 表示可用量不足，调用方须回滚
   */
  @Update(
      """
            UPDATE mes_stock
               SET qty_on_hand = qty_on_hand - #{qty},
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND is_deleted = 0
               AND qty_on_hand >= #{qty}
            """)
  int decreaseQty(@Param("id") Long id, @Param("qty") BigDecimal qty);

  /**
   * 增加已分配量，带「可用量足够」条件。
   *
   * <p>可用量 = {@code qty_on_hand - qty_allocated}，锁定领料时预占， 避免多个领料单同时占用同一批料。
   *
   * @param id 库存行ID
   * @param qty 预占数量，必须为正数
   * @return 受影响行数，为 0 表示可用量不足
   */
  @Update(
      """
            UPDATE mes_stock
               SET qty_allocated = qty_allocated + #{qty},
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND is_deleted = 0
               AND qty_on_hand - qty_allocated >= #{qty}
            """)
  int increaseAllocated(@Param("id") Long id, @Param("qty") BigDecimal qty);

  /**
   * 释放已分配量：领料实际出库或领料单取消时把预占退回。
   *
   * @param id 库存行ID
   * @param qty 释放数量，必须为正数
   * @return 受影响行数
   */
  @Update(
      """
            UPDATE mes_stock
               SET qty_allocated = qty_allocated - #{qty},
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND is_deleted = 0
               AND qty_allocated >= #{qty}
            """)
  int decreaseAllocated(@Param("id") Long id, @Param("qty") BigDecimal qty);
}
