package com.restaurant.saas.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.trade.entity.TradeRedeemCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TradeRedeemCodeMapper extends BaseMapper<TradeRedeemCode> {

    /** 一码一次：仅 UNUSED 且未过期可核销。 */
    @Update("UPDATE trade_redeem_code SET status = 'USED', verify_store_id = #{storeId}, verify_by = #{verifyBy}, "
            + "verify_time = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND code = #{code} AND status = 'UNUSED' "
            + "AND (expire_time IS NULL OR expire_time > CURRENT_TIMESTAMP)")
    int verify(@Param("tenantId") Long tenantId, @Param("code") String code,
               @Param("storeId") Long storeId, @Param("verifyBy") Long verifyBy);

    @Update("UPDATE trade_redeem_code SET status = 'EXPIRED' "
            + "WHERE tenant_id = #{tenantId} AND code = #{code} AND status = 'UNUSED' "
            + "AND expire_time IS NOT NULL AND expire_time <= CURRENT_TIMESTAMP")
    int expireOne(@Param("tenantId") Long tenantId, @Param("code") String code);
}
