package com.restaurant.saas.marketing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface MktCouponInstanceMapper extends BaseMapper<MktCouponInstance> {

    /** 充值退款冲正：仅将指定会员名下仍为 UNUSED 的赠券置为 EXPIRED，不动 LOCKED/USED。 */
    @Update("<script>UPDATE mkt_coupon_instance SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND member_id = #{memberId} AND status = 'UNUSED' AND id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + "</script>")
    int invalidateUnused(@Param("tenantId") Long tenantId, @Param("memberId") Long memberId,
                         @Param("ids") List<Long> ids);

    @Update("UPDATE mkt_coupon_instance SET status = 'LOCKED', locked_order_no = #{orderNo}, locked_until = #{until}, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND tenant_id = #{tenantId} "
            + "AND status = 'UNUSED' AND valid_to > CURRENT_TIMESTAMP")
    int lock(@Param("tenantId") Long tenantId, @Param("id") Long id,
             @Param("orderNo") String orderNo, @Param("until") LocalDateTime until);

    @Update("UPDATE mkt_coupon_instance SET status = CASE WHEN valid_to > CURRENT_TIMESTAMP THEN 'UNUSED' ELSE 'EXPIRED' END, "
            + "locked_order_no = NULL, locked_until = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'LOCKED' AND locked_order_no = #{orderNo}")
    int release(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("orderNo") String orderNo);

    @Update("UPDATE mkt_coupon_instance SET status = 'USED', used_order_no = #{orderNo}, used_time = CURRENT_TIMESTAMP, "
            + "locked_order_no = NULL, locked_until = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'LOCKED' AND locked_order_no = #{orderNo}")
    int use(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("orderNo") String orderNo);

    @Update("UPDATE mkt_coupon_instance SET member_id = #{toMemberId}, transfer_count = transfer_count + 1, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'UNUSED' "
            + "AND locked_order_no IS NULL AND valid_to > CURRENT_TIMESTAMP AND transfer_count < 1")
    int transfer(@Param("tenantId") Long tenantId, @Param("id") Long id, @Param("toMemberId") Long toMemberId);

    @Update("UPDATE mkt_coupon_instance SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND status = 'UNUSED' AND valid_to < CURRENT_TIMESTAMP")
    int expireUnused(@Param("tenantId") Long tenantId);

    @Update("UPDATE mkt_coupon_instance SET status = CASE WHEN valid_to > CURRENT_TIMESTAMP THEN 'UNUSED' ELSE 'EXPIRED' END, "
            + "locked_order_no = NULL, locked_until = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND status = 'LOCKED' AND locked_until < CURRENT_TIMESTAMP")
    int unlockExpired(@Param("tenantId") Long tenantId);

    /** 定时任务：全局过期未使用券（不区分租户）。 */
    @Update("UPDATE mkt_coupon_instance SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE status = 'UNUSED' AND valid_to < CURRENT_TIMESTAMP")
    int expireAllUnused();

    /** 定时任务：锁定超时未支付回退。 */
    @Update("UPDATE mkt_coupon_instance SET status = CASE WHEN valid_to > CURRENT_TIMESTAMP THEN 'UNUSED' ELSE 'EXPIRED' END, "
            + "locked_order_no = NULL, locked_until = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE status = 'LOCKED' AND locked_until < CURRENT_TIMESTAMP")
    int unlockAllExpired();
}
