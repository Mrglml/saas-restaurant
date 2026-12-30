package com.restaurant.saas.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.pay.entity.PayPayment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Mapper
public interface PayPaymentMapper extends BaseMapper<PayPayment> {

    @Select("SELECT * FROM pay_payment WHERE tenant_id=#{tenantId} AND pay_no=#{payNo} FOR UPDATE")
    PayPayment lockPayment(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);

    @Update("UPDATE pay_payment SET status='CLOSED', updated_at=CURRENT_TIMESTAMP "
            + "WHERE id=#{id} AND status='SUCCESS' AND biz_type='ORDER'")
    int closeReversed(@Param("id") Long id);

    @Update("UPDATE pay_payment SET channel='BALANCE', updated_at=NOW() WHERE id=#{id} AND status='INIT' AND channel='MOCK' AND biz_type='ORDER'")
    int claimBalance(@Param("id") Long id);

    /** 支付成功：仅 INIT 且金额一致时置 SUCCESS（并发回调只有一个生效）。 */
    @Update("UPDATE pay_payment SET status = 'SUCCESS', notify_time = #{time}, updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT' AND channel='MOCK' AND amount = #{amount}")
    int markSuccess(@Param("tenantId") Long tenantId, @Param("payNo") String payNo,
                    @Param("amount") BigDecimal amount, @Param("time") LocalDateTime time);

    @Update("UPDATE pay_payment SET status = 'FAILED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT' AND channel='MOCK'")
    int markFailed(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);

    /** 充值结算失败回滚：本次刚置 SUCCESS 的支付单回置 INIT 并清空 notify_time，允许回调重试。 */
    @Update("UPDATE pay_payment SET status = 'INIT', notify_time = NULL, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'SUCCESS' AND biz_type = 'TOPUP'")
    int revertSuccess(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);

    @Update("UPDATE pay_payment SET status = 'CLOSED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT' AND channel='MOCK'")
    int markClosed(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);
}
