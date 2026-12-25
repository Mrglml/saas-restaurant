package com.restaurant.saas.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.trade.entity.TradeGroupBuyGroup;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TradeGroupBuyGroupMapper extends BaseMapper<TradeGroupBuyGroup> {

    /** 参团占位：仅 OPEN、未满、未过期时 joined+1；满员时同语句置 SUCCESS。 */
    @Update("UPDATE trade_group_buy_group SET "
            + "status = CASE WHEN joined + 1 >= team_size THEN 'SUCCESS' ELSE 'OPEN' END, "
            + "joined = joined + 1, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'OPEN' "
            + "AND joined < team_size AND expire_time > CURRENT_TIMESTAMP")
    int joinGroup(@Param("tenantId") Long tenantId, @Param("id") Long id);

    @Update("UPDATE trade_group_buy_group SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE status = 'OPEN' AND expire_time < CURRENT_TIMESTAMP")
    int expireAll();
}
