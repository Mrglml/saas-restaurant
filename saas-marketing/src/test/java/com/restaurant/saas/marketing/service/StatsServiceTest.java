package com.restaurant.saas.marketing.service;

import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.dto.OtherDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 券与积分报表测试（CI 临时 MySQL 实例 + Flyway + MockMvc）：
 * 券状态分布/核销率/转赠次数/发放渠道、近 7 日发放与核销趋势（窗口外不计入趋势但计总数）、
 * 发奖记录积分与成长按事件类型汇总（坏 JSON 容错、FAILED 不计入）、积分商城兑换消耗、租户隔离与缺上下文 401。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class StatsServiceTest {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM-dd");

    @Autowired
    private StatsService statsService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private MemberFeignClient memberFeignClient;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM mkt_points_exchange");
        jdbc.update("DELETE FROM mkt_reward_record");
        jdbc.update("DELETE FROM mkt_coupon_transfer_log");
        jdbc.update("DELETE FROM mkt_coupon_grant_log");
        jdbc.update("DELETE FROM mkt_coupon_instance");
        jdbc.update("DELETE FROM mkt_activity_join");
        jdbc.update("DELETE FROM mkt_activity_sku");
        jdbc.update("DELETE FROM mkt_activity_item");
        jdbc.update("DELETE FROM mkt_activity");
        seedFixtures();
    }

    private UserContext ctx(long tenantId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(9001L);
        c.setDataScope("ALL");
        return c;
    }

    private void insertInstance(long tenantId, String code, long memberId, String status, String grantType,
                                LocalDateTime createdAt, LocalDateTime usedTime, int transferCount) {
        jdbc.update("INSERT INTO mkt_coupon_instance (tenant_id, activity_id, code, member_id, name, coupon_type, "
                        + "threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, "
                        + "status, used_time, grant_type, transfer_count, created_at, updated_at) "
                        + "VALUES (?, 1, ?, ?, '测试券', 'FIXED', 50.00, 10.00, 1.00, 'TENANT', ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                tenantId, code, memberId, tenantId, LocalDateTime.now().minusDays(30), LocalDateTime.now().plusDays(30),
                status, usedTime, grantType, transferCount, createdAt, createdAt);
    }

    private void insertReward(long tenantId, long memberId, String bizType, String rewardsJson, String status) {
        jdbc.update("INSERT INTO mkt_reward_record (tenant_id, member_id, activity_id, biz_key, biz_type, rewards_json, "
                        + "status, fail_reason) VALUES (?, ?, 1, ?, ?, ?, ?, '')",
                tenantId, memberId, "K-" + System.nanoTime(), bizType, rewardsJson, status);
    }

    private void insertExchange(long tenantId, String no, int pointsCost, String cashCost, String status) {
        jdbc.update("INSERT INTO mkt_points_exchange (tenant_id, exchange_no, member_id, activity_id, item_id, qty, "
                        + "points_cost, cash_cost, status) VALUES (?, ?, 1001, 10, 1, 1, ?, ?, ?)",
                tenantId, no, pointsCost, new BigDecimal(cashCost), status);
    }

    private void seedFixtures() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime today = now.withHour(10).withMinute(0).withSecond(0).withNano(0);
        // 租户 1：5 张券（2 UNUSED 今日创建；1 USED 昨建今用；1 LOCKED 3 天前；1 EXPIRED 10 天前）
        insertInstance(1L, "CP-T1-A", 1001L, "UNUSED", "MANUAL", today, null, 0);
        insertInstance(1L, "CP-T1-B", 1002L, "UNUSED", "REWARD", today, null, 2);
        insertInstance(1L, "CP-T1-C", 1003L, "USED", "CAMPAIGN", today.minusDays(1), today, 0);
        insertInstance(1L, "CP-T1-D", 1004L, "LOCKED", "REWARD", today.minusDays(3), null, 0);
        insertInstance(1L, "CP-T1-E", 1005L, "EXPIRED", "MANUAL", today.minusDays(10), null, 0);
        // 租户 2：仅 1 张 UNUSED
        insertInstance(2L, "CP-T2-A", 2001L, "UNUSED", "MANUAL", today, null, 0);

        // 租户 1 发奖记录：REGISTER 成功（50 分 + 10 成长）、SIGN_IN 成功（20 分）、ORDER_REWARD 成功（仅券）、一条 FAILED
        insertReward(1L, 1001L, "REGISTER",
                "{\"rewards\":[{\"type\":\"COUPON\",\"activityId\":1,\"qty\":1},{\"type\":\"POINT\",\"points\":50},{\"type\":\"GROWTH\",\"growth\":10}]}",
                "SUCCESS");
        insertReward(1L, 1002L, "SIGN_IN", "{\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}", "SUCCESS");
        insertReward(1L, 1003L, "ORDER_REWARD", "{\"amount\":\"45.00\",\"rewards\":[{\"type\":\"COUPON\",\"activityId\":1,\"qty\":1}]}", "SUCCESS");
        insertReward(1L, 1004L, "ORDER_REWARD", "{\"rewards\":[{\"type\":\"POINT\",\"points\":30}]}", "FAILED");
        // 租户 2：1 条成功（999 分）
        insertReward(2L, 2001L, "REGISTER", "{\"rewards\":[{\"type\":\"POINT\",\"points\":999}]}", "SUCCESS");

        // 租户 1 兑换 2 次（800 分 + 10.00 元）；租户 2 兑换 1 次（999 分 + 5.50 元）
        insertExchange(1L, "EX-T1-1", 500, "0.00", "SUCCESS");
        insertExchange(1L, "EX-T1-2", 300, "10.00", "SUCCESS");
        insertExchange(2L, "EX-T2-1", 999, "5.50", "SUCCESS");
    }

    @Test
    @DisplayName("券报表：状态分布与核销率、转赠次数、发放渠道分组排序、近 7 日趋势（窗口外只计总数不计趋势）")
    void couponAggregation() {
        OtherDtos.CouponPointsReportVO vo = statsService.couponPointsReport(ctx(1L));
        OtherDtos.CouponSummary cs = vo.getCoupon();
        assertThat(cs.getTotal()).isEqualTo(5);
        assertThat(cs.getUnused()).isEqualTo(2);
        assertThat(cs.getLocked()).isEqualTo(1);
        assertThat(cs.getUsed()).isEqualTo(1);
        assertThat(cs.getExpired()).isEqualTo(1);
        assertThat(cs.getTransfers()).isEqualTo(2);
        assertThat(cs.getUsedRate()).isEqualTo(20.0);

        // 发放渠道按数量倒序、同数量按名称升序：MANUAL(2)、REWARD(2)、CAMPAIGN(1)
        List<OtherDtos.NameCount> types = vo.getGrantTypes();
        assertThat(types).extracting(OtherDtos.NameCount::getName).containsExactly("MANUAL", "REWARD", "CAMPAIGN");
        assertThat(types).extracting(OtherDtos.NameCount::getCount).containsExactly(2, 2, 1);

        // 近 7 日趋势：7 天、窗口截止今日；10 天前的过期券不计入趋势
        List<OtherDtos.CouponTrendPoint> trend = vo.getCouponTrend();
        assertThat(trend).hasSize(7);
        LocalDate today = LocalDate.now();
        assertThat(trend.get(6).getDate()).isEqualTo(today.format(DAY));
        assertThat(trend.get(6).getGranted()).isEqualTo(2);
        assertThat(trend.get(6).getUsed()).isEqualTo(1);
        assertThat(trend.get(5).getGranted()).isEqualTo(1);
        assertThat(trend.get(5).getUsed()).isZero();
        assertThat(trend.get(3).getGranted()).isEqualTo(1);
        assertThat(trend.get(3).getUsed()).isZero();
        assertThat(trend.stream().mapToInt(OtherDtos.CouponTrendPoint::getGranted).sum()).isEqualTo(4);
        assertThat(trend.stream().mapToInt(OtherDtos.CouponTrendPoint::getUsed).sum()).isEqualTo(1);
    }

    @Test
    @DisplayName("积分与发奖报表：成功/失败计数、按 rewards 累加积分与成长、按事件类型分组排序、积分商城兑换消耗")
    void pointsAggregation() {
        OtherDtos.CouponPointsReportVO vo = statsService.couponPointsReport(ctx(1L));
        OtherDtos.PointsSummary ps = vo.getPoints();
        assertThat(ps.getRewardSuccessCount()).isEqualTo(3);
        assertThat(ps.getRewardFailedCount()).isEqualTo(1);
        assertThat(ps.getRewardPointsIssued()).isEqualTo(70);
        assertThat(ps.getRewardGrowthIssued()).isEqualTo(10);
        assertThat(ps.getExchangeCount()).isEqualTo(2);
        assertThat(ps.getExchangePointsCost()).isEqualTo(800);
        assertThat(ps.getExchangeCashCost()).isEqualByComparingTo("10.00");

        // 按事件类型按积分倒序：REGISTER(50)、SIGN_IN(20)、ORDER_REWARD(0)
        List<OtherDtos.BizPointsRow> rows = vo.getPointsByBiz();
        assertThat(rows).extracting(OtherDtos.BizPointsRow::getBizType)
                .containsExactly("REGISTER", "SIGN_IN", "ORDER_REWARD");
        assertThat(rows.get(0).getRecords()).isEqualTo(1);
        assertThat(rows.get(0).getPoints()).isEqualTo(50);
        assertThat(rows.get(0).getGrowth()).isEqualTo(10);
        assertThat(rows.get(1).getPoints()).isEqualTo(20);
        assertThat(rows.get(1).getGrowth()).isZero();
        assertThat(rows.get(2).getPoints()).isZero();
    }

    @Test
    @DisplayName("空租户：全 0 与 7 天空趋势；坏/空 rewardsJson 与空 bizType 容错不抛异常")
    void emptyTenantAndBadRewardJsonTolerated() {
        OtherDtos.CouponPointsReportVO empty = statsService.couponPointsReport(ctx(3L));
        assertThat(empty.getCoupon().getTotal()).isZero();
        assertThat(empty.getCoupon().getUsedRate()).isZero();
        assertThat(empty.getCouponTrend()).hasSize(7);
        assertThat(empty.getCouponTrend()).allMatch(p -> p.getGranted() == 0 && p.getUsed() == 0);
        assertThat(empty.getGrantTypes()).isEmpty();
        assertThat(empty.getPoints().getRewardSuccessCount()).isZero();
        assertThat(empty.getPoints().getRewardPointsIssued()).isZero();
        assertThat(empty.getPoints().getExchangeCashCost()).isEqualByComparingTo("0.00");
        assertThat(empty.getPointsByBiz()).isEmpty();

        // 租户 4：坏 JSON / 无 rewards 数组 / null / 空 bizType / 非 SUCCESS 状态
        insertReward(4L, 4001L, "REGISTER", "not-a-json", "SUCCESS");
        insertReward(4L, 4002L, "REGISTER", "{}", "SUCCESS");
        insertReward(4L, 4003L, "", null, "SUCCESS");
        insertReward(4L, 4004L, "SIGN_IN", "{\"rewards\":[{\"type\":\"POINT\",\"points\":15}]}", "FAILED");
        insertExchange(4L, "EX-T4-1", 100, "0.00", "FAILED");
        OtherDtos.CouponPointsReportVO t4 = statsService.couponPointsReport(ctx(4L));
        assertThat(t4.getPoints().getRewardSuccessCount()).isEqualTo(3);
        assertThat(t4.getPoints().getRewardFailedCount()).isEqualTo(1);
        assertThat(t4.getPoints().getRewardPointsIssued()).isZero();
        assertThat(t4.getPoints().getRewardGrowthIssued()).isZero();
        assertThat(t4.getPointsByBiz()).extracting(OtherDtos.BizPointsRow::getBizType).containsExactly("REGISTER", "UNKNOWN");
        assertThat(t4.getPoints().getExchangeCount()).isZero();
        assertThat(t4.getPoints().getExchangePointsCost()).isZero();
    }

    @Test
    @DisplayName("报表接口：按网关租户上下文隔离（租户 2 只见自己的数据），缺上下文 401/40101")
    void reportEndpointTenantIsolation() throws Exception {
        mockMvc.perform(get("/api/marketing/stats/coupon-points")
                        .header("X-User-Id", "1").header("X-Tenant-Id", "1").header("X-Data-Scope", "ALL")
                        .header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.coupon.total").value(5))
                .andExpect(jsonPath("$.data.coupon.unused").value(2))
                .andExpect(jsonPath("$.data.coupon.used").value(1))
                .andExpect(jsonPath("$.data.coupon.usedRate").value(20.0))
                .andExpect(jsonPath("$.data.couponTrend", hasSize(7)))
                .andExpect(jsonPath("$.data.grantTypes", hasSize(3)))
                .andExpect(jsonPath("$.data.grantTypes[0].name").value("MANUAL"))
                .andExpect(jsonPath("$.data.points.rewardPointsIssued").value(70))
                .andExpect(jsonPath("$.data.points.rewardGrowthIssued").value(10))
                .andExpect(jsonPath("$.data.points.exchangeCount").value(2))
                .andExpect(jsonPath("$.data.points.exchangePointsCost").value(800))
                .andExpect(jsonPath("$.data.pointsByBiz[0].bizType").value("REGISTER"));

        mockMvc.perform(get("/api/marketing/stats/coupon-points")
                        .header("X-User-Id", "1").header("X-Tenant-Id", "2").header("X-Data-Scope", "ALL")
                        .header("X-Permissions", "*"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.coupon.total").value(1))
                .andExpect(jsonPath("$.data.points.rewardPointsIssued").value(999))
                .andExpect(jsonPath("$.data.points.exchangeCount").value(1))
                .andExpect(jsonPath("$.data.points.exchangeCashCost").value(5.50))
                .andExpect(jsonPath("$.data.pointsByBiz", hasSize(1)));

        mockMvc.perform(get("/api/marketing/stats/coupon-points"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    // ===================== 数据范围 =====================

    private UserContext scopeCtx(long tenantId, String scope, long userId, Long... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setDataScope(scope);
        c.setStoreIds(new ArrayList<>(Arrays.asList(storeIds)));
        return c;
    }

    private void insertInstanceOnActivity(long tenantId, long activityId, String code, long memberId,
                                          String status, String grantType) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO mkt_coupon_instance (tenant_id, activity_id, code, member_id, name, coupon_type, "
                        + "threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, "
                        + "status, grant_type, transfer_count, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, '测试券', 'FIXED', 50.00, 10.00, 1.00, 'TENANT', ?, ?, ?, ?, ?, 0, ?, ?)",
                tenantId, activityId, code, memberId, tenantId, now.minusDays(30), now.plusDays(30),
                status, grantType, now, now);
    }

    private void insertRewardOnActivity(long tenantId, long activityId, long memberId, String bizType,
                                        String rewardsJson, String status) {
        jdbc.update("INSERT INTO mkt_reward_record (tenant_id, member_id, activity_id, biz_key, biz_type, rewards_json, "
                        + "status, fail_reason) VALUES (?, ?, ?, ?, ?, ?, ?, '')",
                tenantId, memberId, activityId, "K-" + System.nanoTime(), bizType, rewardsJson, status);
    }

    @Test
    @DisplayName("活动报表仅统计范围内活动/会员、越权 activityId 40301；券积分报表按范围会员过滤；ALL 全量；空范围零值")
    void statsAndReportScopedByDataScope() {
        jdbc.update("INSERT INTO mkt_activity (id, tenant_id, name, activity_type, scope_type, scope_id, rule_json, "
                + "start_time, end_time, quota_total, quota_used, status) VALUES "
                + "(1, 1, '租户券模板', 'COUPON', 'TENANT', 1, '{}', '2026-01-01 00:00:00', '2027-12-31 23:59:59', 100, 0, 'ENABLED'),"
                + "(2, 1, '101店活动', 'COUPON', 'STORE', 101, '{}', '2026-01-01 00:00:00', '2027-12-31 23:59:59', 100, 0, 'ENABLED'),"
                + "(3, 1, '102店活动', 'COUPON', 'STORE', 102, '{}', '2026-01-01 00:00:00', '2027-12-31 23:59:59', 100, 0, 'ENABLED'),"
                + "(10, 1, '积分商城', 'POINTS_MALL', 'TENANT', 1, '{}', '2026-01-01 00:00:00', '2027-12-31 23:59:59', 0, 0, 'ENABLED')");
        // 活动 2 的券/发奖：1001（101 店）与 1002（102 店）各一条
        insertInstanceOnActivity(1L, 2L, "CP-A2-101", 1001L, "UNUSED", "MANUAL");
        insertInstanceOnActivity(1L, 2L, "CP-A2-102", 1002L, "UNUSED", "MANUAL");
        insertRewardOnActivity(1L, 2L, 1001L, "SIGN_IN", "{\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}", "SUCCESS");
        insertRewardOnActivity(1L, 2L, 1002L, "SIGN_IN", "{\"rewards\":[{\"type\":\"POINT\",\"points\":30}]}", "SUCCESS");

        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), anyInt())).thenAnswer(inv -> {
            Object brandId = inv.getArgument(1);
            Object storeIds = inv.getArgument(2);
            if (brandId instanceof Number) return new ArrayList<>(Arrays.asList(1001L, 1002L));
            if (storeIds instanceof List) {
                List<?> ids = (List<?>) storeIds;
                List<Long> out = new ArrayList<>();
                if (ids.contains(101L)) out.add(1001L);
                if (ids.contains(102L)) out.add(1002L);
                return out;
            }
            return new ArrayList<Long>();
        });

        UserContext store101 = scopeCtx(1L, "STORE", 3L, 101L);
        UserContext store102 = scopeCtx(1L, "STORE", 4L, 102L);
        UserContext admin = ctx(1L);
        UserContext emptyScope = scopeCtx(1L, "STORE", 5L, 999L);

        // ===== 活动效果：门店仅可见本店 STORE 活动；统计按范围会员过滤 =====
        List<OtherDtos.ActivityStatsVO> s101 = statsService.stats(store101, null);
        assertThat(s101).extracting(OtherDtos.ActivityStatsVO::getActivityId).containsExactly(2L);
        assertThat(s101.get(0).getCouponGranted()).isEqualTo(1);
        assertThat(s101.get(0).getRewardSuccess()).isEqualTo(1);
        List<OtherDtos.ActivityStatsVO> s102 = statsService.stats(store102, null);
        assertThat(s102).extracting(OtherDtos.ActivityStatsVO::getActivityId).containsExactly(3L);
        assertThat(s102.get(0).getCouponGranted()).isZero();

        BizException denied = catchThrowableOfType(() -> statsService.stats(store101, 1L), BizException.class);
        assertThat(denied.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        // 他店活动 #3 对门店 101 越权 40301；对门店 102 可见
        BizException crossStore = catchThrowableOfType(() -> statsService.stats(store101, 3L), BizException.class);
        assertThat(crossStore.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        List<OtherDtos.ActivityStatsVO> own102 = statsService.stats(store102, 3L);
        assertThat(own102).hasSize(1);
        assertThat(own102.get(0).getActivityId()).isEqualTo(3L);
        BizException notFound = catchThrowableOfType(() -> statsService.stats(store101, 99999L), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        List<OtherDtos.ActivityStatsVO> own = statsService.stats(store101, 2L);
        assertThat(own).hasSize(1);
        assertThat(own.get(0).getCouponGranted()).isEqualTo(1);

        List<OtherDtos.ActivityStatsVO> allStats = statsService.stats(admin, null);
        assertThat(allStats).extracting(OtherDtos.ActivityStatsVO::getActivityId).containsExactlyInAnyOrder(1L, 2L, 3L, 10L);
        OtherDtos.ActivityStatsVO a1 = allStats.stream().filter(v -> v.getActivityId() == 1L).findFirst().orElse(null);
        OtherDtos.ActivityStatsVO a2 = allStats.stream().filter(v -> v.getActivityId() == 2L).findFirst().orElse(null);
        OtherDtos.ActivityStatsVO a10 = allStats.stream().filter(v -> v.getActivityId() == 10L).findFirst().orElse(null);
        assertThat(a1).isNotNull();
        assertThat(a1.getCouponGranted()).isEqualTo(5);
        assertThat(a1.getCouponUsed()).isEqualTo(1);
        assertThat(a1.getRewardSuccess()).isEqualTo(3);
        assertThat(a1.getRewardFailed()).isEqualTo(1);
        assertThat(a2.getCouponGranted()).isEqualTo(2);
        assertThat(a2.getRewardSuccess()).isEqualTo(2);
        assertThat(a10.getExchangeCount()).isEqualTo(2);
        List<OtherDtos.ActivityStatsVO> emptyStats = statsService.stats(emptyScope, null);
        assertThat(emptyStats).isEmpty();

        // ===== 券与积分报表：仅范围内会员 =====
        OtherDtos.CouponPointsReportVO r101 = statsService.couponPointsReport(store101);
        assertThat(r101.getCoupon().getTotal()).isEqualTo(2);
        assertThat(r101.getCoupon().getUnused()).isEqualTo(2);
        assertThat(r101.getPoints().getRewardSuccessCount()).isEqualTo(2);
        assertThat(r101.getPoints().getRewardPointsIssued()).isEqualTo(70);
        assertThat(r101.getPoints().getExchangeCount()).isEqualTo(2);
        assertThat(r101.getPoints().getExchangePointsCost()).isEqualTo(800);

        OtherDtos.CouponPointsReportVO r102 = statsService.couponPointsReport(store102);
        assertThat(r102.getCoupon().getTotal()).isEqualTo(2);
        assertThat(r102.getPoints().getRewardSuccessCount()).isEqualTo(2);
        assertThat(r102.getPoints().getRewardPointsIssued()).isEqualTo(50);
        assertThat(r102.getPoints().getExchangeCount()).isZero();

        OtherDtos.CouponPointsReportVO allReport = statsService.couponPointsReport(admin);
        assertThat(allReport.getCoupon().getTotal()).isEqualTo(7);
        assertThat(allReport.getPoints().getRewardSuccessCount()).isEqualTo(5);
        assertThat(allReport.getPoints().getRewardPointsIssued()).isEqualTo(120);
        assertThat(allReport.getPoints().getExchangeCount()).isEqualTo(2);

        // 空范围：零值报表 + 7 天趋势，不抛 IN () 异常
        OtherDtos.CouponPointsReportVO zero = statsService.couponPointsReport(emptyScope);
        assertThat(zero.getCoupon().getTotal()).isZero();
        assertThat(zero.getCoupon().getUsedRate()).isZero();
        assertThat(zero.getCouponTrend()).hasSize(7);
        assertThat(zero.getGrantTypes()).isEmpty();
        assertThat(zero.getPoints().getRewardSuccessCount()).isZero();
        assertThat(zero.getPoints().getExchangeCount()).isZero();
    }
}
