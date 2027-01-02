package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.MemberDtos;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.when;

/**
 * C 端扫码入会测试（CI 临时 MySQL 实例 + Flyway）：新手机号幂等入会（JOIN_MEMBER 场景，默认称呼）、
 * 已有会员不重复建档且不覆盖已有归属、停用会员拒绝入会、参数校验。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_member?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.member.tag-auto-enabled=false",
        "saas.member.tag-auto-interval-ms=3600000",
        "saas.member.tag-auto-initial-delay-ms=3600000",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerJoinServiceTest {

    private static final Long TENANT = 1L;

    @Autowired
    private MemberService memberService;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mem_invite");
        jdbc.update("DELETE FROM mem_member WHERE phone IN ('13800009001','13800009002','13800009003','13800009004')");
        when(orgFeignClient.getStore(101L)).thenReturn(store(101L, TENANT, 11L));
    }

    private static OrgStoreDTO store(Long id, Long tenantId, Long brandId) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(tenantId);
        s.setBrandId(brandId);
        s.setName("门店" + id);
        s.setStatus(1);
        return s;
    }

    @Test
    @DisplayName("新手机号扫码入会：创建会员并返回简要信息，默认称呼「扫码顾客」；同手机号重复入会幂等不重复建档")
    void joinCreatesMemberAndIsIdempotent() {
        MemberDtos.MemberBriefVO first = memberService.customerJoin(TENANT, 101L, "13800009001", null);
        assertThat(first.getId()).isPositive();
        assertThat(first.getStatus()).isEqualTo(1);
        assertThat(first.getName()).isEqualTo("扫码顾客");
        assertThat(first.getPhoneMask()).isEqualTo("138****9001");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member WHERE tenant_id = 1 AND phone = '13800009001'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE tenant_id = 1 AND phone = '13800009001'", Long.class))
                .isEqualTo(101L);

        MemberDtos.MemberBriefVO second = memberService.customerJoin(TENANT, 101L, "13800009001", "新称呼");
        assertThat(second.getId()).isEqualTo(first.getId());
        // 已有会员不覆盖姓名
        assertThat(second.getName()).isEqualTo("扫码顾客");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_member WHERE tenant_id = 1 AND phone = '13800009001'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("已有会员入会：返回原会员，不覆盖已有归属门店/品牌；超长称呼截断为 32 字符")
    void joinKeepsExistingMemberAttribution() {
        MemberDtos.MemberBriefVO created = memberService.customerJoin(TENANT, 101L, "13800009002", "初始");
        jdbc.update("UPDATE mem_member SET register_store_id = 102, brand_id = 11, name = '老会员' WHERE id = ?", created.getId());

        MemberDtos.MemberBriefVO again = memberService.customerJoin(TENANT, 101L, "13800009002", "覆盖尝试");
        assertThat(again.getId()).isEqualTo(created.getId());
        assertThat(again.getName()).isEqualTo("老会员");
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE id = ?", Long.class, created.getId()))
                .isEqualTo(102L);
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE id = ?", Long.class, created.getId()))
                .isEqualTo(11L);

        String longName = "这是一个超过三十二个字符的很长很长的顾客称呼用于测试截断逻辑是否正确处理长度边界问题";
        MemberDtos.MemberBriefVO third = memberService.customerJoin(TENANT, 101L, "13800009003", longName);
        assertThat(third.getName()).hasSize(32);
    }

    @Test
    @DisplayName("停用会员扫码入会：40001 会员已停用；手机号/租户/门店参数非法 40001")
    void joinRejectsDisabledAndInvalidParams() {
        MemberDtos.MemberBriefVO created = memberService.customerJoin(TENANT, 101L, "13800009004", "待停用");
        jdbc.update("UPDATE mem_member SET status = 0 WHERE id = ?", created.getId());

        BizException eDisabled = catchThrowableOfType(
                () -> memberService.customerJoin(TENANT, 101L, "13800009004", null), BizException.class);
        assertThat(eDisabled.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eDisabled.getMessage()).contains("会员已停用");

        assertThat(catchThrowableOfType(() -> memberService.customerJoin(TENANT, 101L, "12345", null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> memberService.customerJoin(null, 101L, "13800009001", null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> memberService.customerJoin(TENANT, 0L, "13800009001", null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    void directAndDifferentBrandsShareAssetsButKeepRegistrationAndTenantBoundaries() {
        when(orgFeignClient.getStore(103L)).thenReturn(store(103L,TENANT,0L));
        when(orgFeignClient.getStore(104L)).thenReturn(store(104L,TENANT,12L));
        when(orgFeignClient.getStore(201L)).thenReturn(store(201L,2L,0L));
        String phone = "13800009004";
        Long id = memberService.customerJoin(TENANT,103L,phone,"直属会员").getId();
        jdbc.update("UPDATE mem_member SET points=120,balance=68.50 WHERE id=?",id);
        for (long store : new long[]{101L,104L,103L}) {
            MemberDtos.MemberBriefVO profile = memberService.customerJoin(TENANT,store,phone,null);
            assertThat(profile.getId()).isEqualTo(id);
            assertThat(profile.getPoints()).isEqualTo(120);
            assertThat(profile.getBalance()).isEqualByComparingTo("68.50");
        }
        assertThat(jdbc.queryForObject("SELECT register_store_id FROM mem_member WHERE id=?",Long.class,id)).isEqualTo(103L);
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE id=?",Long.class,id)).isZero();
        MemberDtos.MemberBriefVO other = memberService.customerJoin(2L,201L,phone,null);
        assertThat(other.getId()).isNotEqualTo(id);
        assertThat(other.getPoints()).isZero();
        assertThat(other.getBalance()).isEqualByComparingTo("0");
    }
}
