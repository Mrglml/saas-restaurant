package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import java.math.BigDecimal;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.InternalDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * 会员成长值扣减接口（退款追回奖励用）集成测试：CI 临时 MySQL 实例 + Flyway。
 * 覆盖：负数扣减落库+流水、最低扣到 0、同一 bizNo 幂等、正数拒绝 40001、会员不存在 40401。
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
class MemberGrowthChangeTest {

    private static final Long TENANT = 1L;
    private static final Long MEMBER = 1001L;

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
        jdbc.update("DELETE FROM mem_point_log WHERE biz_no LIKE 'test-gc-%'");
        jdbc.update("UPDATE mem_member SET growth = 100 WHERE id = ?", MEMBER);
    }

    private static InternalDtos.GrowthChangeReq req(Long memberId, Integer delta, String bizNo) {
        InternalDtos.GrowthChangeReq r = new InternalDtos.GrowthChangeReq();
        r.setTenantId(TENANT);
        r.setMemberId(memberId);
        r.setDelta(delta);
        r.setBizNo(bizNo);
        r.setRemark("退款追回成长值");
        return r;
    }

    private int growthOf(long memberId) {
        Integer g = jdbc.queryForObject("SELECT growth FROM mem_member WHERE id = ?", Integer.class, memberId);
        return g == null ? 0 : g;
    }

    @Test
    @DisplayName("负数扣减：100 - 30 = 70，写 GROWTH_CHANGE 流水；同 bizNo 重复调用幂等")
    void deductGrowthAndIdempotent() {
        InternalDtos.GrowthResultVO vo = memberService.growthChange(req(MEMBER, -30, "test-gc-1"));
        assertThat(vo.getGrowth()).isEqualTo(70);
        assertThat(vo.getLevelUp()).isFalse();
        assertThat(growthOf(MEMBER)).isEqualTo(70);

        Integer delta = jdbc.queryForObject(
                "SELECT growth_delta FROM mem_point_log WHERE tenant_id = ? AND biz_no = 'test-gc-1' AND biz_type = 'GROWTH_CHANGE'",
                Integer.class, TENANT);
        assertThat(delta).isEqualTo(-30);

        InternalDtos.GrowthResultVO again = memberService.growthChange(req(MEMBER, -30, "test-gc-1"));
        assertThat(again.getGrowth()).isEqualTo(70);
        assertThat(growthOf(MEMBER)).isEqualTo(70);
        Integer logs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mem_point_log WHERE tenant_id = ? AND biz_no = 'test-gc-1'", Integer.class, TENANT);
        assertThat(logs).isEqualTo(1);
    }

    @Test
    @DisplayName("扣减超过当前成长值：最低扣到 0 且等级不降")
    void deductFloorsAtZeroAndKeepsTier() {
        Integer tierBefore = jdbc.queryForObject("SELECT tier_no FROM mem_member WHERE id = ?", Integer.class, MEMBER);
        InternalDtos.GrowthResultVO vo = memberService.growthChange(req(MEMBER, -500, "test-gc-2"));
        assertThat(vo.getGrowth()).isZero();
        assertThat(growthOf(MEMBER)).isZero();
        Integer tierAfter = jdbc.queryForObject("SELECT tier_no FROM mem_member WHERE id = ?", Integer.class, MEMBER);
        assertThat(tierAfter).isEqualTo(tierBefore);
        Integer applied = jdbc.queryForObject(
                "SELECT growth_delta FROM mem_point_log WHERE biz_no = 'test-gc-2'", Integer.class);
        assertThat(applied).isEqualTo(-100);
    }

    @Test
    @DisplayName("正数 delta 拒绝（40001）；会员不存在 40401；缺参数 40001")
    void validationAndNotFound() {
        BizException positive = catchThrowableOfType(
                () -> memberService.growthChange(req(MEMBER, 10, "test-gc-3")), BizException.class);
        assertThat(positive.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(growthOf(MEMBER)).isEqualTo(100);

        BizException missing = catchThrowableOfType(
                () -> memberService.growthChange(req(999999L, -10, "test-gc-4")), BizException.class);
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        BizException noBiz = catchThrowableOfType(
                () -> memberService.growthChange(req(MEMBER, -10, " ")), BizException.class);
        assertThat(noBiz.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    @Test
    void baseRewardsFollowCumulativeRefundEvenWithReplay() {
        jdbc.update("UPDATE mem_member SET points=100 WHERE id=?", MEMBER);
        InternalDtos.InternalPointsReq points = new InternalDtos.InternalPointsReq();
        points.setTenantId(TENANT);
        points.setMemberId(MEMBER);
        points.setBizNo("test-gc-earn-EARN");
        points.setPoints(11);
        memberService.pointsAdd(points);
        InternalDtos.GrowthReq growth = new InternalDtos.GrowthReq();
        growth.setTenantId(TENANT);
        growth.setMemberId(MEMBER);
        growth.setBizNo("test-gc-earn-GROWTH");
        growth.setGrowth(7);
        memberService.growthAdd(growth);
        MarketingApiDtos.RevokeReq r = new MarketingApiDtos.RevokeReq();
        r.setTenantId(TENANT);
        r.setMemberId(MEMBER);
        r.setPaidAmount(new BigDecimal("20.00"));
        r.setOrderNo("test-gc-earn");
        r.setRefundNo("r1");
        r.setRefundedTotal(BigDecimal.TEN);
        memberService.revokeBaseRewards(r);
        memberService.revokeBaseRewards(r);
        assertThat(growthOf(MEMBER)).isEqualTo(104);
        assertThat(jdbc.queryForObject("SELECT points FROM mem_member WHERE id=?", Integer.class, MEMBER)).isEqualTo(106);
        r.setRefundNo("r2");
        r.setRefundedTotal(r.getPaidAmount());
        memberService.revokeBaseRewards(r);
        assertThat(growthOf(MEMBER)).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT points FROM mem_member WHERE id=?", Integer.class, MEMBER)).isEqualTo(100);
    }

    @Test
    void releaseOnlyCreditsMatchingDebitOnce() {
        jdbc.update("UPDATE mem_member SET points=100 WHERE id=?",MEMBER);
        InternalDtos.InternalPointsReq r=new InternalDtos.InternalPointsReq();
        r.setTenantId(TENANT);
        r.setMemberId(MEMBER);
        r.setBizNo("test-gc-early");
        r.setPoints(30);
        assertThat(memberService.pointsRelease(r).getPoints()).isEqualTo(100);
        assertThat(catchThrowableOfType(()->memberService.pointsDeduct(r),BizException.class)).isNotNull();
        r.setBizNo("test-gc-normal");
        assertThat(memberService.pointsDeduct(r).getPoints()).isEqualTo(70);
        r.setPoints(31);
        assertThat(catchThrowableOfType(()->memberService.pointsRelease(r),BizException.class)).isNotNull();
        r.setPoints(30);
        assertThat(memberService.pointsRelease(r).getPoints()).isEqualTo(100);
        assertThat(memberService.pointsRelease(r).getPoints()).isEqualTo(100);
    }
}
