package com.restaurant.saas.marketing.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.marketing.dto.OtherDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 券与积分报表测试（真实 H2 + Flyway + MockMvc）：
 * 券状态分布/核销率/转赠次数/发放渠道、近 7 日发放与核销趋势（窗口外不计入趋势但计总数）、
 * 发奖记录积分与成长按事件类型汇总（坏 JSON 容错、FAILED 不计入）、积分商城兑换消耗、租户隔离与缺上下文 401。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:saas_marketing_stats_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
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
                        .header("X-User-Id", "1").header("X-Tenant-Id", "1").header("X-Permissions", "*"))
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
                        .header("X-User-Id", "1").header("X-Tenant-Id", "2").header("X-Permissions", "*"))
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
}
