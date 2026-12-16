package com.restaurant.saas.marketing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MktActivityItemMapper extends BaseMapper<MktActivityItem> {

    /** 兑换品库存扣减：stock_total=0 表示不限无需扣；否则 stock_left>=qty 条件更新。 */
    @Update("UPDATE mkt_activity_item SET stock_left = CASE WHEN stock_total = 0 THEN stock_left ELSE stock_left - #{qty} END "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND (stock_total = 0 OR stock_left >= #{qty})")
    int deductStock(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("qty") int qty);

    @Update("UPDATE mkt_activity_item SET stock_left = stock_left + #{qty} "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND stock_total > 0 AND stock_left + #{qty} <= stock_total")
    int addStock(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("qty") int qty);
}
