package com.restaurant.saas.marketing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.marketing.entity.MktActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MktActivityMapper extends BaseMapper<MktActivity> {

    /** 占用配额：quota_total=0 不限；否则 quota_used+delta<=quota_total 才生效。 */
    @Update("UPDATE mkt_activity SET quota_used = quota_used + #{delta}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND (quota_total = 0 OR quota_used + #{delta} <= quota_total)")
    int increaseQuota(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE mkt_activity SET quota_used = quota_used - #{delta}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND quota_used >= #{delta}")
    int decreaseQuota(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("delta") int delta);
}
