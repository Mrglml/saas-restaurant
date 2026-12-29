package com.restaurant.saas.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeRefundRequest;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface TradeRefundMapper extends BaseMapper<TradeRefundRequest> {
    @Select("SELECT * FROM trade_order WHERE tenant_id=#{tenant} AND order_no=#{orderNo} FOR UPDATE")
    TradeOrder lockOrder(@Param("tenant") Long tenant, @Param("orderNo") String orderNo);

    @Select("SELECT * FROM trade_refund_request WHERE tenant_id=#{tenant} AND order_no=#{orderNo} AND request_id=#{key}")
    TradeRefundRequest find(@Param("tenant") Long tenant, @Param("orderNo") String orderNo, @Param("key") String key);

    @Update("UPDATE trade_refund_request SET state=#{state}, refund_no=#{refundNo}, updated_at=CURRENT_TIMESTAMP "
            + "WHERE id=#{id} AND state='PENDING'")
    int resolve(@Param("id") Long id, @Param("state") String state, @Param("refundNo") String refundNo);

    @Update("UPDATE trade_refund_request SET state=#{state}, updated_at=CURRENT_TIMESTAMP WHERE id=#{id} AND state='REWARDS'")
    void recordRewards(@Param("id") Long id, @Param("state") String state);

    @Select("SELECT * FROM trade_refund_request WHERE state IN ('PENDING','REWARDS') "
            + "AND updated_at < CURRENT_TIMESTAMP - INTERVAL 60 SECOND ORDER BY updated_at LIMIT 50")
    List<TradeRefundRequest> retryable();

    @Update("UPDATE trade_refund_request SET updated_at=CURRENT_TIMESTAMP WHERE id=#{id} "
            + "AND state=#{state} AND updated_at < CURRENT_TIMESTAMP - INTERVAL 60 SECOND")
    int claim(@Param("id") Long id, @Param("state") String state);
}
