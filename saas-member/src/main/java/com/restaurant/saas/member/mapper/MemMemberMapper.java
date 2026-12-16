package com.restaurant.saas.member.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.member.entity.MemMember;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MemMemberMapper extends BaseMapper<MemMember> {

    /** 条件更新积分：扣减时 points+delta>=0 才生效，返回 0 表示余额不足/会员不存在。 */
    @Update("UPDATE mem_member SET points = points + #{delta}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND points + #{delta} >= 0")
    int addPoints(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE mem_member SET growth = growth + #{delta}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId}")
    int addGrowth(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("delta") int delta);

    @Update("UPDATE mem_member SET tier_no = #{tierNo}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId}")
    int updateTier(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("tierNo") int tierNo);

    @Update("UPDATE mem_member SET balance = balance + #{delta}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND balance + #{delta} >= 0")
    int addBalance(@Param("tenantId") Long tenantId, @Param("id") Long id,
                   @Param("delta") java.math.BigDecimal delta);
}
