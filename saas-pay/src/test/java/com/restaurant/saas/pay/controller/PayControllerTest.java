package com.restaurant.saas.pay.controller;

import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.pay.dto.PayDtos;
import com.restaurant.saas.pay.service.PayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** mock-notify 控制器：需登录、可被环境开关关闭、登录后按租户/数据范围校验。 */
class PayControllerTest {

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    private PayDtos.NotifyReq req() {
        PayDtos.NotifyReq r = new PayDtos.NotifyReq();
        r.setPayNo("PT-1");
        r.setAmount(new java.math.BigDecimal("10.00"));
        r.setSuccess(true);
        return r;
    }

    private void admin() {
        UserContext ctx = new UserContext();
        ctx.setTenantId(1L);
        ctx.setUserId(1L);
        ctx.setDataScope("ALL");
        UserContextHolder.set(ctx);
    }

    @Test
    @DisplayName("未登录调用 mock-notify → 40101，不进入业务")
    void requiresLogin() {
        PayService service = mock(PayService.class);
        PayController controller = new PayController(service, true);
        assertThat(catchThrowableOfType(() -> controller.mockNotify(req()), BizException.class).getCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("PAY_MOCK_ENABLED=false → 40301 模拟回调已关闭")
    void switchOffRejects() {
        admin();
        PayService service = mock(PayService.class);
        PayController controller = new PayController(service, false);
        BizException ex = catchThrowableOfType(() -> controller.mockNotify(req()), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(ex.getMessage()).contains("PAY_MOCK_ENABLED");
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("已登录且开关开启：校验支付单归属后执行回调并返回结果")
    void enabledDelegatesWithAccessCheck() {
        admin();
        PayService service = mock(PayService.class);
        PayDtos.NotifyVO vo = new PayDtos.NotifyVO();
        vo.setPayNo("PT-1");
        vo.setStatus("SUCCESS");
        when(service.mockNotify(org.mockito.ArgumentMatchers.any())).thenReturn(vo);
        R<PayDtos.NotifyVO> r = new PayController(service, true).mockNotify(req());
        assertThat(r.getCode()).isZero();
        assertThat(r.getData().getStatus()).isEqualTo("SUCCESS");
        verify(service).assertNotifyAccess(UserContextHolder.get(), "PT-1");
        verify(service).mockNotify(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("/api/pay/refunds 需登录并透传 UserContext 做范围校验")
    void refundRequiresLoginAndPassesContext() {
        PayService service = mock(PayService.class);
        PayController controller = new PayController(service, true);
        PayApiDtos.RefundReq req = new PayApiDtos.RefundReq();
        req.setPayNo("PT-1");
        req.setRequestId("return-1");
        assertThat(catchThrowableOfType(() -> controller.refund(req), BizException.class).getCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
        verifyNoInteractions(service);

        admin();
        PayApiDtos.RefundVO vo = new PayApiDtos.RefundVO();
        vo.setRefundNo("R-1");
        when(service.refund(UserContextHolder.get(), req)).thenReturn(vo);
        R<PayApiDtos.RefundVO> r = controller.refund(req);
        assertThat(r.getCode()).isZero();
        assertThat(r.getData().getRefundNo()).isEqualTo("R-1");
        verify(service).refund(UserContextHolder.get(), req);
    }
}
