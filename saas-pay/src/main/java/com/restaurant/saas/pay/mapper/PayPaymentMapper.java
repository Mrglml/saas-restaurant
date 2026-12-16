package com.restaurant.saas.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.pay.entity.PayPayment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Mapper
public interface PayPaymentMapper extends BaseMapper<PayPayment> {

    /** 支付成功：仅 INIT 且金额一致时置 SUCCESS（并发回调只有一个生效）。 */
    @Update("UPDATE pay_payment SET status = 'SUCCESS', notify_time = #{time}, updated_at = #{time} "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT' AND amount = #{amount}")
    int markSuccess(@Param("tenantId") Long tenantId, @Param("payNo") String payNo,
                    @Param("amount") BigDecimal amount, @Param("time") LocalDateTime time);

    @Update("UPDATE pay_payment SET status = 'FAILED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT'")
    int markFailed(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);

    @Update("UPDATE pay_payment SET status = 'CLOSED', updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND pay_no = #{payNo} AND status = 'INIT'")
    int markClosed(@Param("tenantId") Long tenantId, @Param("payNo") String payNo);
}
