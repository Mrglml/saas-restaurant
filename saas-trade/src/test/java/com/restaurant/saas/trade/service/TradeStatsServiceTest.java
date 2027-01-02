package com.restaurant.saas.trade.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 订单统计聚合集成测试：CI 临时 MySQL 实例 + Flyway + MyBatis-Plus 查询条件，验证数据范围（ALL/BRAND/STORE/会员）
 * 与指标定义（已支付含后续退款、营销让利=促销+券+积分、7 日趋势、门店 TOP5）。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
class TradeStatsServiceTest {

    private static final Long TENANT = 1L;

    @Autowired
    private TradeStatsService statsService;
    @Autowired
    private com.restaurant.saas.trade.controller.BusinessReportController business;

    @Autowired
    private TradeInsightService insight;

    @Test
    void brandAndStoreMustBothMatch() {
        String date=LocalDate.now().toString();
        assertThat(insight.report(1L,date,date,"BRAND",11L,java.util.Collections.singletonList(102L))
                .getCurrent().getOrderCount()).isZero();
        assertThat(insight.report(1L,date,date,"BRAND",11L,java.util.Collections.singletonList(101L))
                .getCurrent().getOrderCount()).isPositive();
    }

    @Test
    void financeScopeAndRange() {
        String today=LocalDate.now().toString();
        UserContext store=ctx(1L,"STORE",null,3L,101L);
        java.util.Map<String,Object> r=business.summary(store,today,today,null);
        assertThat(r.get("orders").toString()).contains("O-S1").doesNotContain("O-T2");
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,
                ()->business.summary(store,today,today,102L));
        org.junit.jupiter.api.Assertions.assertThrows(com.restaurant.saas.common.exception.BizException.class,
                ()->business.summary(store,LocalDate.now().minusDays(90).toString(),today,null));
    }
    @Autowired
    private TradeOrderMapper orderMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM trade_order");
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();

        // 门店 101 / 品牌 11：今日已支付，含促销 10 + 券 5 + 积分 2
        insert("O-S1", 101L, 11L, 0L, "NORMAL", "PAID", "100.00", "10.00", "5.00", "2.00", "100.00",
                today.atTime(1, 0), today.atTime(1, 5), now.withHour(0).withMinute(10).plusSeconds(1));
        // 门店 101 / 品牌 11：昨日已支付秒杀单
        insert("O-S2", 101L, 11L, 0L, "SECKILL", "PAID", "50.00", "0.00", "0.00", "0.00", "50.00",
                today.minusDays(1).atTime(12, 0), today.minusDays(1).atTime(12, 1), today.atTime(9, 0));
        // 门店 101 / 品牌 11：昨日已支付后今日退款（仍计入已支付金额，另计退款额）
        insert("O-S3", 101L, 11L, 0L, "NORMAL", "REFUNDED", "30.00", "0.00", "0.00", "0.00", "30.00",
                today.minusDays(1).atTime(13, 0), today.minusDays(1).atTime(13, 1), today.atTime(10, 0));
        // 门店 102 / 品牌 11：3 天前未支付订单（拼团）
        insert("O-S4", 102L, 11L, 0L, "GROUP_BUY", "CREATED", "20.00", "0.00", "0.00", "0.00", "0.00",
                today.minusDays(3).atTime(18, 0), null, today.minusDays(3).atTime(18, 5));
        // 门店 102 / 品牌 22：10 天前已支付（超出 7 日窗口，但计入总指标），会员 9001
        insert("O-S5", 102L, 22L, 9001L, "NORMAL", "PAID", "80.00", "0.00", "0.00", "0.00", "80.00",
                today.minusDays(10).atTime(11, 0), today.minusDays(10).atTime(11, 1), today.minusDays(10).atTime(11, 2));
        // 其他租户：不应被租户 1 统计到
        insert("O-T2", 101L, 11L, 0L, "NORMAL", "PAID", "999.00", "0.00", "0.00", "0.00", "999.00",
                today.atTime(2, 0), today.atTime(2, 1), today.atTime(2, 2));
        // 上面最后一条写入 tenant 2，修正
        jdbc.update("UPDATE trade_order SET tenant_id = 2 WHERE order_no = 'O-T2'");
    }

    private void insert(String orderNo, Long storeId, Long brandId, Long memberId, String type, String status,
                        String total, String promo, String coupon, String points, String paid,
                        LocalDateTime createdAt, LocalDateTime paidTime, LocalDateTime updatedAt) {
        TradeOrder o = new TradeOrder();
        o.setTenantId(TENANT);
        o.setOrderNo(orderNo);
        o.setIdempotentToken("idem-" + orderNo);
        o.setRequestHash("rh");
        o.setCalcHash("ch");
        o.setStoreId(storeId);
        o.setBrandId(brandId);
        o.setMemberId(memberId);
        o.setOrderType(type);
        o.setActivityId(0L);
        o.setGroupId(0L);
        o.setStatus(status);
        o.setTotalAmount(new BigDecimal(total));
        o.setPromoAmount(new BigDecimal(promo));
        o.setCouponAmount(new BigDecimal(coupon));
        o.setPointsAmount(new BigDecimal(points));
        o.setPayableAmount(new BigDecimal(total));
        o.setPaidAmount(new BigDecimal(paid));
        o.setCouponInstanceId(0L);
        o.setUsedPoints(0);
        o.setExpireTime(createdAt.plusMinutes(15));
        o.setPaidTime(paidTime);
        o.setClosedTime(null);
        o.setCloseReason("");
        o.setStockSettled(0);
        o.setMqPublished(0);
        o.setReleaseDone(0);
        o.setCreatedAt(createdAt);
        o.setUpdatedAt(updatedAt);
        orderMapper.insert(o);
    }

    private static UserContext ctx(Long tenantId, String scope, Long brandId, Long userId, Long... stores) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setDataScope(scope);
        c.setBrandId(brandId);
        c.setStoreIds(stores == null ? null : Arrays.asList(stores));
        return c;
    }

    @Test
    @DisplayName("ALL 数据范围：总单量/已支付/退款/营销让利/客单价/状态/类型/趋势/门店 TOP")
    void allScopeAggregation() {
        TradeDtos.OrderStatsVO vo = statsService.stats(ctx(TENANT, "ALL", null, 1L));

        // 租户 1 共 5 单：已支付 4 单（S1 100 + S2 50 + S3 30 + S5 80 = 260），其中 S3 已退款
        assertThat(vo.getTotalOrders()).isEqualTo(5L);
        assertThat(vo.getTodayOrders()).isEqualTo(1L);
        assertThat(vo.getPaidOrders()).isEqualTo(4L);
        assertThat(vo.getRefundOrders()).isEqualTo(1L);
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("260.00");
        assertThat(vo.getTodayPaidAmount()).isEqualByComparingTo("100.00");
        assertThat(vo.getRefundAmount()).isEqualByComparingTo("30.00");
        // 营销让利仅已支付订单：S1 = 10 + 5 + 2 = 17
        assertThat(vo.getPromoAmount()).isEqualByComparingTo("17.00");
        // 客单价 = 260 / 4
        assertThat(vo.getAvgTicket()).isEqualByComparingTo("65.00");

        TradeDtos.StatusStatVO paid = vo.getByStatus().stream().filter(s -> "PAID".equals(s.getStatus())).findFirst().orElseThrow(AssertionError::new);
        assertThat(paid.getCount()).isEqualTo(3L);
        assertThat(paid.getAmount()).isEqualByComparingTo("230.00");
        TradeDtos.StatusStatVO refunded = vo.getByStatus().stream().filter(s -> "REFUNDED".equals(s.getStatus())).findFirst().orElseThrow(AssertionError::new);
        assertThat(refunded.getCount()).isEqualTo(1L);
        assertThat(refunded.getAmount()).isEqualByComparingTo("30.00");
        TradeDtos.StatusStatVO created = vo.getByStatus().stream().filter(s -> "CREATED".equals(s.getStatus())).findFirst().orElseThrow(AssertionError::new);
        assertThat(created.getCount()).isEqualTo(1L);
        assertThat(created.getAmount()).isEqualByComparingTo("0.00");

        TradeDtos.TypeStatVO normal = vo.getByType().stream().filter(t -> "NORMAL".equals(t.getOrderType())).findFirst().orElseThrow(AssertionError::new);
        assertThat(normal.getCount()).isEqualTo(3L);
        assertThat(normal.getAmount()).isEqualByComparingTo("210.00");
        TradeDtos.TypeStatVO seckill = vo.getByType().stream().filter(t -> "SECKILL".equals(t.getOrderType())).findFirst().orElseThrow(AssertionError::new);
        assertThat(seckill.getCount()).isEqualTo(1L);
        assertThat(seckill.getAmount()).isEqualByComparingTo("50.00");
        TradeDtos.TypeStatVO groupBuy = vo.getByType().stream().filter(t -> "GROUP_BUY".equals(t.getOrderType())).findFirst().orElseThrow(AssertionError::new);
        assertThat(groupBuy.getCount()).isEqualTo(1L);
        assertThat(groupBuy.getAmount()).isEqualByComparingTo("0.00");

        // 近 7 天（含今日） daily 固定 7 条
        assertThat(vo.getDaily()).hasSize(7);
        String todayKey = LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("MM-dd"));
        TradeDtos.DailyStatVO todayRow = vo.getDaily().get(6);
        assertThat(todayRow.getDate()).isEqualTo(todayKey);
        assertThat(todayRow.getPaidAmount()).isEqualByComparingTo("100.00");
        assertThat(todayRow.getOrderCount()).isEqualTo(1L);
        // 昨日：S2(50) + S3(30) 两单支付，但 S2/S3 创建也在昨日 → orderCount 2（S2,S3 创建昨日；S1 今日创建）
        TradeDtos.DailyStatVO yesterdayRow = vo.getDaily().get(5);
        assertThat(yesterdayRow.getPaidAmount()).isEqualByComparingTo("80.00");
        assertThat(yesterdayRow.getOrderCount()).isEqualTo(2L);
        // 10 天前的 S5 不进入 7 日窗口
        assertThat(vo.getDaily().stream().mapToInt(d -> d.getPaidAmount().intValue()).sum()).isEqualTo(180);

        // 门店 TOP：仅已支付订单，按金额倒序
        assertThat(vo.getTopStores()).hasSize(2);
        assertThat(vo.getTopStores().get(0).getStoreId()).isEqualTo(101L);
        assertThat(vo.getTopStores().get(0).getOrderCount()).isEqualTo(3L);
        assertThat(vo.getTopStores().get(0).getPaidAmount()).isEqualByComparingTo("180.00");
        assertThat(vo.getTopStores().get(1).getStoreId()).isEqualTo(102L);
        assertThat(vo.getTopStores().get(1).getOrderCount()).isEqualTo(1L);
        assertThat(vo.getTopStores().get(1).getPaidAmount()).isEqualByComparingTo("80.00");
    }

    @Test
    @DisplayName("BRAND 数据范围：仅统计该品牌订单；brandId 为空返回空结果")
    void brandScope() {
        TradeDtos.OrderStatsVO vo = statsService.stats(ctx(TENANT, "BRAND", 11L, 2L));
        // 品牌 11：S1、S2、S3、S4
        assertThat(vo.getTotalOrders()).isEqualTo(4L);
        assertThat(vo.getPaidOrders()).isEqualTo(3L);
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("180.00");
        assertThat(vo.getPromoAmount()).isEqualByComparingTo("17.00");

        TradeDtos.OrderStatsVO empty = statsService.stats(ctx(TENANT, "BRAND", null, 2L));
        assertThat(empty.getTotalOrders()).isEqualTo(0L);
        assertThat(empty.getByStatus()).isEmpty();
        assertThat(empty.getDaily()).isEmpty();
        assertThat(empty.getPaidAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("STORE 数据范围：仅统计授权门店；门店列表为空返回空结果")
    void storeScope() {
        TradeDtos.OrderStatsVO vo = statsService.stats(ctx(TENANT, "STORE", null, 3L, 102L));
        // 门店 102：S4（未支付）、S5（已支付 80）
        assertThat(vo.getTotalOrders()).isEqualTo(2L);
        assertThat(vo.getPaidOrders()).isEqualTo(1L);
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("80.00");
        assertThat(vo.getTodayOrders()).isEqualTo(0L);

        TradeDtos.OrderStatsVO empty = statsService.stats(ctx(TENANT, "STORE", null, 3L));
        assertThat(empty.getTotalOrders()).isEqualTo(0L);
        assertThat(empty.getPaidAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("会员数据范围（非 ALL/BRAND/STORE）：按 memberId = userId 统计；userId 为空返回空结果")
    void memberScope() {
        TradeDtos.OrderStatsVO vo = statsService.stats(ctx(TENANT, "MEMBER", null, 9001L));
        assertThat(vo.getTotalOrders()).isEqualTo(1L);
        assertThat(vo.getPaidOrders()).isEqualTo(1L);
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("80.00");

        TradeDtos.OrderStatsVO empty = statsService.stats(ctx(TENANT, "MEMBER", null, null));
        assertThat(empty.getTotalOrders()).isEqualTo(0L);
    }

    @Test
    @DisplayName("租户隔离：其他租户订单不进入统计")
    void tenantIsolation() {
        TradeDtos.OrderStatsVO vo = statsService.stats(ctx(TENANT + 1, "ALL", null, 1L));
        // 租户 2 只有 O-T2 一单
        assertThat(vo.getTotalOrders()).isEqualTo(1L);
        assertThat(vo.getPaidAmount()).isEqualByComparingTo("999.00");
    }

    @Test
    void dineInPartialRefundAndCustomScope() {
        jdbc.update("UPDATE trade_order SET order_type='DINE_IN', refunded_amount=30 WHERE order_no='O-S1'");
        jdbc.update("UPDATE trade_order SET order_type='FUTURE' WHERE order_no='O-S2'");
        UserContext custom = ctx(TENANT, "CUSTOM", null, 9001L, 101L);
        TradeDtos.OrderStatsVO stats = statsService.stats(custom);
        assertThat(stats.getTotalOrders()).isEqualTo(3L);
        assertThat(stats.getRefundOrders()).isEqualTo(2L);
        assertThat(stats.getRefundAmount()).isEqualByComparingTo("60.00");
        assertThat(stats.getByType()).filteredOn(t -> "DINE_IN".equals(t.getOrderType()))
                .extracting(TradeDtos.TypeStatVO::getCount).containsExactly(1L);
        assertThat(statsService.stats(ctx(TENANT, "CUSTOM", null, 9001L)).getTotalOrders()).isZero();
    }

    @Test
    void productNetAndScope() {
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("UPDATE trade_order SET total_amount=100,refunded_amount=20 WHERE order_no='O-S1'");
        jdbc.update("INSERT INTO trade_order_item(tenant_id,order_id,product_id,product_name,unit_price,promo_unit_price,"
                + "final_unit_price,qty,amount,cost_price) SELECT tenant_id,id,42,'奶茶',25,25,25,2,50,10 FROM trade_order");
        java.util.Map<String,Object> row = statsService.productSales(ctx(1L,"ALL",0L,1L),1).get(0);
        String date=LocalDate.now().toString();
        assertThat(business.summary(ctx(1L,"ALL",null,1L),date,date,null).get("products").toString()).contains("40.00","20.00");
        assertThat(business.summary(ctx(1L,"STORE",null,1L,101L),date,date,null).get("products").toString()).contains("cost=null");
        assertThat(row.get("net").toString()).isEqualTo("40.00");
        assertThat(row.get("cost").toString()).isEqualTo("20.00");
        assertThat(statsService.productSales(ctx(1L,"STORE",0L,1L,102L),1)).isEmpty();
        assertThat(statsService.productSales(ctx(1L,"CUSTOM",0L,1L,101L),1).get(0).get("cost")).isNull();
    }
}
