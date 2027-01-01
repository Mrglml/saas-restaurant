package com.restaurant.saas.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.trade.entity.TradeOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrder> {

    /** 支付成功：仅 CREATED → PAID（条件更新，幂等由调用方判读）。 */
    @Update("UPDATE trade_order SET status = 'PAID', recovery_steps=13,recovery_at=TIMESTAMPADD(SECOND,30,NOW()), paid_amount = #{amount}, paid_time = #{time}, updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status = 'CREATED' AND aborting=0 AND calc_hash<>''")
    int markPaid(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                 @Param("amount") BigDecimal amount, @Param("time") LocalDateTime time);

    /** 取消/超时关单：仅 CREATED → CLOSED。 */
    @Update("UPDATE trade_order SET status = 'CLOSED', closed_time = #{time}, close_reason = #{reason}, updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status = 'CREATED' AND aborting=0 AND calc_hash<>''")
    int closeIfCreated(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                       @Param("reason") String reason, @Param("time") LocalDateTime time);

    /** 商户完成订单（出餐/结单）：仅 PAID → COMPLETED。 */
    @Update("UPDATE trade_order SET status = 'COMPLETED', updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status = 'PAID'")
    int markCompleted(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                      @Param("time") LocalDateTime time);

    @Update("UPDATE trade_order SET release_steps = release_steps | #{steps}, "
            + "release_done = IF((release_steps | #{steps}) = #{all}, 1, 0), updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status IN ('CLOSED','REFUNDED')")
    int recordRelease(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                      @Param("steps") int steps, @Param("all") int all);

    @Update("UPDATE trade_order SET stock_settled = 1, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo}")
    int markStockSettled(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo);

    @Update("UPDATE trade_order SET status = 'REFUNDING', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status IN ('PAID','COMPLETED')")
    int markRefunding(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo);

    @Update("UPDATE trade_order SET status = #{toStatus}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status = 'REFUNDING'")
    int revertRefunding(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                        @Param("toStatus") String toStatus);

    /** 退款成功：累计已退金额 + 目标状态（全额退完为 REFUNDED，部分退款保持原 PAID/COMPLETED）。 */
    @Update("UPDATE trade_order SET status = #{toStatus}, refunded_amount = #{refundedAmount}, updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND order_no = #{orderNo} AND status = 'REFUNDING'")
    int applyRefund(@Param("tenantId") Long tenantId, @Param("orderNo") String orderNo,
                    @Param("refundedAmount") BigDecimal refundedAmount, @Param("toStatus") String toStatus,
                    @Param("time") LocalDateTime time);
}
