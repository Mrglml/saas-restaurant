package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 核销码服务集成测试：CI 临时 MySQL 实例 + Flyway + MyBatis-Plus，
 * 覆盖生成校验与 bizNo 幂等、同/跨租户隔离、核销一码一次、过期自动置 EXPIRED、门店数据范围校验。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class RedeemCodeServiceTest {

    private static final Long TENANT = 1L;

    @Autowired
    private RedeemCodeService redeemCodeService;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private OrgLookupService orgLookup;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM trade_redeem_code");
        reset(orgLookup);
    }

    private TradeApiDtos.RedeemCodeCreateReq req(Long tenantId, String bizType, String bizNo) {
        TradeApiDtos.RedeemCodeCreateReq r = new TradeApiDtos.RedeemCodeCreateReq();
        r.setTenantId(tenantId);
        r.setBizType(bizType);
        r.setBizNo(bizNo);
        r.setMemberId(1001L);
        r.setStoreId(101L);
        r.setExpireTime(LocalDateTime.now().plusDays(7).withNano(0));
        return r;
    }

    private UserContext ctx(Long tenantId, Long userId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setDataScope("ALL");
        return c;
    }

    private Map<String, Object> row(String code) {
        return jdbc.queryForMap("SELECT * FROM trade_redeem_code WHERE code = ?", code);
    }

    private int count() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM trade_redeem_code", Integer.class);
        return c == null ? 0 : c;
    }

    @Test
    @DisplayName("生成参数校验：req 为空 / tenantId / bizType / bizNo 缺失均报 40001")
    void createRejectsMissingRequiredFields() {
        BizException e1 = catchThrowableOfType(() -> redeemCodeService.create(null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("tenantId/bizType/bizNo 必填");

        BizException e2 = catchThrowableOfType(
                () -> redeemCodeService.create(req(null, "POINTS_EXCHANGE", "EX-1")), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException e3 = catchThrowableOfType(
                () -> redeemCodeService.create(req(TENANT, " ", "EX-1")), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        BizException e4 = catchThrowableOfType(
                () -> redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "")), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("生成成功：RC 前缀 12 位码、落库 UNUSED 且 biz / 会员 / 门店 / 过期时间完整")
    void createGeneratesUnusedCodeAndPersists() {
        TradeApiDtos.RedeemCodeCreateReq r = req(TENANT, "POINTS_EXCHANGE", "EX-001");
        TradeApiDtos.RedeemCodeVO vo = redeemCodeService.create(r);

        assertThat(vo.getId()).isNotNull();
        assertThat(vo.getCode()).startsWith("RC").hasSize(12);
        assertThat(vo.getExpireTime()).isEqualTo(r.getExpireTime());

        Map<String, Object> db = row(vo.getCode());
        assertThat(db.get("TENANT_ID")).isEqualTo(TENANT);
        assertThat(db.get("BIZ_TYPE")).isEqualTo("POINTS_EXCHANGE");
        assertThat(db.get("BIZ_NO")).isEqualTo("EX-001");
        assertThat(db.get("MEMBER_ID")).isEqualTo(1001L);
        assertThat(db.get("STORE_ID")).isEqualTo(101L);
        assertThat(db.get("STATUS")).isEqualTo("UNUSED");
        assertThat(db.get("VERIFY_STORE_ID")).isEqualTo(0L);
        assertThat(db.get("VERIFY_BY")).isEqualTo(0L);
        assertThat(db.get("CREATED_AT")).isNotNull();
    }

    @Test
    @DisplayName("bizNo 幂等：同 tenant + bizType + bizNo 重复生成返回同一码且仅落一条")
    void createIsIdempotentByBizKey() {
        TradeApiDtos.RedeemCodeVO first = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-002"));
        TradeApiDtos.RedeemCodeVO second = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-002"));

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.getCode()).isEqualTo(first.getCode());
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("租户隔离：不同租户同 bizType + bizNo 各自生成独立核销码")
    void createScopedByTenant() {
        TradeApiDtos.RedeemCodeVO t1 = redeemCodeService.create(req(1L, "POINTS_EXCHANGE", "EX-SAME"));
        TradeApiDtos.RedeemCodeVO t2 = redeemCodeService.create(req(2L, "POINTS_EXCHANGE", "EX-SAME"));

        assertThat(t2.getId()).isNotEqualTo(t1.getId());
        assertThat(t2.getCode()).isNotEqualTo(t1.getCode());
        assertThat(count()).isEqualTo(2);
    }

    @Test
    @DisplayName("门店核销：UNUSED→USED 记录核销门店/操作人/时间并校验门店范围")
    void verifyMarksUsedOnce() {
        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-003"));
        TradeDtos.RedeemVerifyReq vr = new TradeDtos.RedeemVerifyReq();
        vr.setVerifyStoreId(101L);

        TradeDtos.RedeemCodeVO vo = redeemCodeService.verify(ctx(TENANT, 9001L), created.getCode(), vr);

        verify(orgLookup, times(1)).checkStoreAccess(any(UserContext.class), eq(101L));
        assertThat(vo.getStatus()).isEqualTo("USED");
        assertThat(vo.getVerifyStoreId()).isEqualTo(101L);
        assertThat(vo.getVerifyBy()).isEqualTo(9001L);
        assertThat(vo.getVerifyTime()).isNotNull();

        Map<String, Object> db = row(created.getCode());
        assertThat(db.get("STATUS")).isEqualTo("USED");
        assertThat(db.get("VERIFY_STORE_ID")).isEqualTo(101L);
        assertThat(db.get("VERIFY_BY")).isEqualTo(9001L);
        assertThat(db.get("VERIFY_TIME")).isNotNull();
    }

    @Test
    @DisplayName("重复核销被拒：第二次报 40904 已使用并保留首次核销人与门店")
    void verifySecondTimeRejectedAndKeepsFirstVerifier() {
        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-004"));
        TradeDtos.RedeemVerifyReq first = new TradeDtos.RedeemVerifyReq();
        first.setVerifyStoreId(101L);
        redeemCodeService.verify(ctx(TENANT, 9001L), created.getCode(), first);

        TradeDtos.RedeemVerifyReq second = new TradeDtos.RedeemVerifyReq();
        second.setVerifyStoreId(102L);
        BizException e = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9002L), created.getCode(), second), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(e.getMessage()).contains("核销码已使用（核销时间");
        Map<String, Object> db = row(created.getCode());
        assertThat(db.get("VERIFY_STORE_ID")).isEqualTo(101L);
        assertThat(db.get("VERIFY_BY")).isEqualTo(9001L);
    }

    @Test
    @DisplayName("核销码不存在 / 跨租户核销均报 40401")
    void verifyUnknownOrOtherTenantCodeNotFound() {
        BizException e1 = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), "RC_NOT_EXIST", null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e1.getMessage()).contains("核销码不存在: RC_NOT_EXIST");

        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(req(2L, "POINTS_EXCHANGE", "EX-005"));
        BizException e2 = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), created.getCode(), null), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(row(created.getCode()).get("STATUS")).isEqualTo("UNUSED");
    }

    @Test
    @DisplayName("过期核销：UNUSED 且已过期 → 置 EXPIRED 并报 40904 核销码已过期，不写核销人")
    void verifyExpiredCodeMarksExpired() {
        TradeApiDtos.RedeemCodeCreateReq r = req(TENANT, "POINTS_EXCHANGE", "EX-006");
        r.setExpireTime(LocalDateTime.now().minusMinutes(5).withNano(0));
        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(r);

        BizException e = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), created.getCode(), null), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.STATE_CHANGED.getCode());
        assertThat(e.getMessage()).isEqualTo("核销码已过期");
        Map<String, Object> db = row(created.getCode());
        assertThat(db.get("STATUS")).isEqualTo("EXPIRED");
        assertThat(db.get("VERIFY_BY")).isEqualTo(0L);
        assertThat(db.get("VERIFY_TIME")).isNull();
    }

    @Test
    @DisplayName("核销码为空/空白报 40001，不触发任何落库或门店校验")
    void verifyRejectsBlankCode() {
        BizException e1 = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), null, null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).isEqualTo("核销码必填");

        BizException e2 = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), "   ", null), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        verify(orgLookup, never()).checkStoreAccess(any(), anyLong());
    }

    @Test
    @DisplayName("门店越权：数据范围校验失败报 40301，核销码保持 UNUSED")
    void verifyOutOfScopeStoreForbidden() {
        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-007"));
        doThrow(new BizException(ErrorCode.FORBIDDEN, "超出数据范围"))
                .when(orgLookup).checkStoreAccess(any(UserContext.class), eq(999L));
        TradeDtos.RedeemVerifyReq vr = new TradeDtos.RedeemVerifyReq();
        vr.setVerifyStoreId(999L);

        BizException e = catchThrowableOfType(
                () -> redeemCodeService.verify(ctx(TENANT, 9001L), created.getCode(), vr), BizException.class);

        assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(e.getMessage()).isEqualTo("超出数据范围");
        Map<String, Object> db = row(created.getCode());
        assertThat(db.get("STATUS")).isEqualTo("UNUSED");
        assertThat(db.get("VERIFY_BY")).isEqualTo(0L);
    }

    @Test
    @DisplayName("不传核销门店：跳过门店范围校验，可正常核销（code 前后空格自动去除）")
    void verifyWithoutStoreIdSkipsScopeCheck() {
        TradeApiDtos.RedeemCodeVO created = redeemCodeService.create(req(TENANT, "POINTS_EXCHANGE", "EX-008"));

        TradeDtos.RedeemCodeVO vo = redeemCodeService.verify(ctx(TENANT, 9001L), "  " + created.getCode() + " ", null);

        verify(orgLookup, never()).checkStoreAccess(any(), anyLong());
        assertThat(vo.getStatus()).isEqualTo("USED");
        assertThat(vo.getVerifyStoreId()).isEqualTo(0L);
        assertThat(vo.getVerifyBy()).isEqualTo(9001L);
    }
}
