package com.restaurant.saas.marketing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MktActivitySkuMapper extends BaseMapper<MktActivitySku> {

    @Update("UPDATE mkt_activity_sku SET stock_left = stock_left - #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND stock_left >= #{qty}")
    int deductStock(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("qty") int qty);

    @Update("UPDATE mkt_activity_sku SET stock_left = stock_left + #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND (stock_total = 0 OR stock_left + #{qty} <= stock_total)")
    int addStock(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("qty") int qty);
}
