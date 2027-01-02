package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 秒杀下单集成测试：CI 临时 MySQL 实例 + Flyway 落库，远端 Feign（marketing / product / pay 等）全部 Mock。
 * 覆盖：成功下单（占秒杀库存→建支付单→落单）、幂等重放/冲突/处理中、参数与登录校验、预占失败、
 * 支付失败回补秒杀库存、无门店跳过查价、查价异常降级。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class SeckillOrderServiceTest {

    private static final Long TENANT = 1L;
    private static final Long STORE = 101L;
    private static final Long ACTIVITY = 8L;
    private static final Long SKU = 5001L;
    private static final Long PRODUCT = 1001L;

    @Autowired
    private SeckillOrderService seckillOrderService;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private ProductFeignClient productFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private PayFeignClient payFeignClient;

    @BeforeEach
    void setUp() {
        com.restaurant.saas.api.org.OrgStoreDTO shop = new com.restaurant.saas.api.org.OrgStoreDTO();
        shop.setId(STORE);
        shop.setTenantId(TENANT);
        shop.setBusinessStatus(1);
        when(orgFeignClient.getStore(STORE)).thenReturn(shop);
        jdbc.update("DELETE FROM trade_order_promo");
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("DELETE FROM trade_order");

        when(marketingFeignClient.reserveSeckill(any())).thenReturn(seckillResp(5));
        when(marketingFeignClient.activitySnapshot(any(), any())).thenReturn(activitySnap("TENANT", null));
        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq preq = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : preq.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId());
                p.setQty(it.getQty());
                p.setSaleable(true);
                p.setEffectivePrice(new BigDecimal("45.00"));
                p.setProductName("秘制烤鱼");
                p.setSpec("中份");
                out.add(p);
            }
            return out;
        });
        when(payFeignClient.createPayment(any())).thenReturn(new PayApiDtos.PaymentVO());
        when(payFeignClient.closePayment(any(), any())).thenReturn(new PayApiDtos.PaymentVO());
    }

    // ===================== 工具 =====================

    private static MarketingApiDtos.ActivitySnapshot activitySnap(String scopeType, Long scopeId) {
        MarketingApiDtos.ActivitySnapshot snap = new MarketingApiDtos.ActivitySnapshot();
        snap.setId(ACTIVITY);
        snap.setTenantId(TENANT);
        snap.setName("限时秒杀");
        snap.setActivityType("SECKILL");
        snap.setScopeType(scopeType);
        snap.setScopeId(scopeId);
        snap.setStatus("ENABLED");
        snap.setStartTime(LocalDateTime.now().minusDays(1));
        snap.setEndTime(LocalDateTime.now().plusDays(1));
        return snap;
    }

    private static UserContext storeCtx(Long userId, Long... storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setDataScope("STORE");
        c.setStoreIds(new ArrayList<>(java.util.Arrays.asList(storeIds)));
        return c;
    }

    private static MarketingApiDtos.SeckillResp seckillResp(Integer stockLeft) {
        MarketingApiDtos.SeckillResp r = new MarketingApiDtos.SeckillResp();
        r.setActivityId(ACTIVITY);
        r.setSkuId(SKU);
        r.setProductId(PRODUCT);
        r.setActivityPrice(new BigDecimal("39.90"));
        r.setStockLeft(stockLeft);
        return r;
    }

    private static UserContext ctx(Long userId) {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setDataScope("ALL");
        return c;
    }

    private static TradeDtos.SeckillOrderReq req(Integer qty) {
        TradeDtos.SeckillOrderReq r = new TradeDtos.SeckillOrderReq();
        r.setActivityId(ACTIVITY);
        r.setSkuId(SKU);
        r.setQty(qty);
        r.setStoreId(STORE);
        r.setMemberId(7L);
        return r;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // ===================== 成功链路 =====================

    @Test
    @DisplayName("秒杀成功：预占秒杀库存 → 建支付单 → 本地落单（订单/明细/活动明细/试算步骤）")
    void seckillOrderSuccess() {
        TradeDtos.SeckillOrderVO vo = seckillOrderService.seckillOrder(ctx(7L), "sk-ok-1", req(2));

        assertThat(vo.getOrderNo()).startsWith("O").hasSize(19);
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        assertThat(vo.getOrderType()).isEqualTo("SECKILL");
        assertThat(vo.getActivityId()).isEqualTo(ACTIVITY);
        assertThat(vo.getSkuId()).isEqualTo(SKU);
        assertThat(vo.getProductId()).isEqualTo(PRODUCT);
        assertThat(vo.getQty()).isEqualTo(2);
        assertThat(vo.getActivityPrice()).isEqualByComparingTo("39.90");
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("79.80");
        assertThat(vo.getPayableAmount()).isEqualByComparingTo("79.80");
        assertThat(vo.getPayNo()).isEqualTo("P" + vo.getOrderNo().substring(1));
        assertThat(vo.getPayStatus()).isEqualTo("INIT");
        assertThat(vo.getStockLeft()).isEqualTo(5);
        assertThat(vo.getExpireTime()).isAfter(LocalDateTime.now().plusMinutes(5));
        assertThat(vo.getSteps()).hasSize(1);
        assertThat(vo.getSteps().get(0).getStage()).isEqualTo("ITEM_PRICE");
        assertThat(vo.getSteps().get(0).getHits().get(0).getType()).isEqualTo("SECKILL");

        // 订单落库
        assertThat(count("SELECT COUNT(*) FROM trade_order WHERE order_no = ?", vo.getOrderNo())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT order_type FROM trade_order WHERE order_no = ?", String.class, vo.getOrderNo()))
                .isEqualTo("SECKILL");
        assertThat(jdbc.queryForObject("SELECT activity_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo()))
                .isEqualTo(ACTIVITY);
        assertThat(jdbc.queryForObject("SELECT idempotent_token FROM trade_order WHERE order_no = ?", String.class, vo.getOrderNo()))
                .isEqualTo("sk-ok-1");
        assertThat(jdbc.queryForObject("SELECT payable_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, vo.getOrderNo()))
                .isEqualByComparingTo("79.80");
        assertThat(jdbc.queryForObject("SELECT stock_settled FROM trade_order WHERE order_no = ?", Integer.class, vo.getOrderNo())).isZero();

        // 明细（商品名取自价格服务）与活动优惠明细
        assertThat(jdbc.queryForObject("SELECT product_name FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("秘制烤鱼");
        assertThat(jdbc.queryForObject("SELECT unit_price FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                BigDecimal.class, vo.getOrderNo())).isEqualByComparingTo("39.90");
        assertThat(jdbc.queryForObject("SELECT qty FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                Integer.class, vo.getOrderNo())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT promo_type FROM trade_order_promo WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("SECKILL");

        // 远端调用：营销预占（bizNo=orderNo）、支付建单（金额=应付）、不走门店库存预占
        ArgumentCaptor<MarketingApiDtos.SeckillReq> reserveCap = ArgumentCaptor.forClass(MarketingApiDtos.SeckillReq.class);
        verify(marketingFeignClient, times(1)).reserveSeckill(reserveCap.capture());
        MarketingApiDtos.SeckillReq sreq = reserveCap.getValue();
        assertThat(sreq.getTenantId()).isEqualTo(TENANT);
        assertThat(sreq.getActivityId()).isEqualTo(ACTIVITY);
        assertThat(sreq.getSkuId()).isEqualTo(SKU);
        assertThat(sreq.getQty()).isEqualTo(2);
        assertThat(sreq.getMemberId()).isEqualTo(7L);
        assertThat(sreq.getBizNo()).isEqualTo(vo.getOrderNo());

        ArgumentCaptor<PayApiDtos.PaymentCreateReq> payCap = ArgumentCaptor.forClass(PayApiDtos.PaymentCreateReq.class);
        verify(payFeignClient, times(1)).createPayment(payCap.capture());
        PayApiDtos.PaymentCreateReq preq = payCap.getValue();
        assertThat(preq.getPayNo()).isEqualTo(vo.getPayNo());
        assertThat(preq.getBizType()).isEqualTo("ORDER");
        assertThat(preq.getBizNo()).isEqualTo(vo.getOrderNo());
        assertThat(preq.getAmount()).isEqualByComparingTo("79.80");
        assertThat(preq.getStoreId()).isEqualTo(STORE);
        assertThat(preq.getMemberId()).isEqualTo(7L);
        verify(productFeignClient, never()).reserve(any());
        verify(marketingFeignClient, never()).releaseSeckill(any());
    }

    @Test
    @DisplayName("幂等重放：同 key 同请求返回同一订单且不重复预占/建支付单；同 key 不同请求 40902")
    void seckillIdempotentReplayAndConflict() {
        TradeDtos.SeckillOrderReq req = req(2);
        TradeDtos.SeckillOrderVO first = seckillOrderService.seckillOrder(ctx(7L), "sk-idem-1", req);
        TradeDtos.SeckillOrderVO replay = seckillOrderService.seckillOrder(ctx(7L), "sk-idem-1", req);

        assertThat(replay.getOrderNo()).isEqualTo(first.getOrderNo());
        assertThat(replay.getPayableAmount()).isEqualByComparingTo("79.80");
        assertThat(replay.getStockLeft()).isNull();
        verify(marketingFeignClient, times(1)).reserveSeckill(any());
        verify(payFeignClient, times(1)).createPayment(any());
        assertThat(count("SELECT COUNT(*) FROM trade_order WHERE idempotent_token = 'sk-idem-1'")).isEqualTo(1);

        BizException conflict = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-idem-1", req(3)), BizException.class);
        assertThat(conflict.getCode()).isEqualTo(ErrorCode.IDEMPOTENT_CONFLICT.getCode());
        verify(marketingFeignClient, times(1)).reserveSeckill(any());
    }

    @Test
    @DisplayName("重放异常：同 key 记录为处理中（calc_hash 为空）→ 40909；订单类型不符 → 40902")
    void seckillReplayProcessingAndTypeConflict() {
        String reqHash = TradeSupport.sha256("SECKILL|" + ACTIVITY + "|" + SKU + "|2|7|" + STORE);
        insertRawOrder("O202612179990000001", "sk-proc", "SECKILL", reqHash, "");
        insertRawOrder("O202612179990000002", "sk-type", "NORMAL", reqHash, "done-hash");

        BizException processing = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-proc", req(2)), BizException.class);
        assertThat(processing.getCode()).isEqualTo(ErrorCode.IDEMPOTENT_PROCESSING.getCode());

        BizException typeConflict = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-type", req(2)), BizException.class);
        assertThat(typeConflict.getCode()).isEqualTo(ErrorCode.IDEMPOTENT_CONFLICT.getCode());
        verify(marketingFeignClient, never()).reserveSeckill(any());
    }

    private void insertRawOrder(String orderNo, String token, String orderType, String reqHash, String calcHash) {
        jdbc.update("INSERT INTO trade_order (tenant_id, order_no, idempotent_token, request_hash, calc_hash, store_id, member_id, "
                        + "order_type, activity_id, status, total_amount, payable_amount, calc_steps_json, expire_time, created_at, updated_at) "
                        + "VALUES (1, ?, ?, ?, ?, ?, 7, ?, 8, 'CREATED', 79.80, 79.80, NULL, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                orderNo, token, reqHash, calcHash, STORE, orderType,
                java.sql.Timestamp.valueOf(LocalDateTime.now().plusMinutes(15)));
    }

    // ===================== 校验 =====================

    @Test
    @DisplayName("参数与登录校验：缺字段/数量非法/超长 key → 40001；无会员身份 → 40101")
    void seckillValidation() {
        assertThat(catchThrowableOfType(() -> seckillOrderService.seckillOrder(ctx(7L), "sk-v-1", null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        TradeDtos.SeckillOrderReq noSku = req(1);
        noSku.setSkuId(null);
        assertThat(catchThrowableOfType(() -> seckillOrderService.seckillOrder(ctx(7L), "sk-v-1", noSku), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> seckillOrderService.seckillOrder(ctx(7L), "sk-v-1", req(0)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> seckillOrderService.seckillOrder(ctx(7L), "sk-v-1", req(1000)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        StringBuilder longKey = new StringBuilder();
        for (int i = 0; i < 65; i++) longKey.append('k');
        assertThat(catchThrowableOfType(() -> seckillOrderService.seckillOrder(ctx(7L), longKey.toString(), req(1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        TradeDtos.SeckillOrderReq noMember = req(1);
        noMember.setMemberId(null);
        BizException noLogin = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(null), "sk-v-2", noMember), BizException.class);
        assertThat(noLogin.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        verify(marketingFeignClient, never()).reserveSeckill(any());
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
    }

    // ===================== 失败与补偿 =====================

    @Test
    @DisplayName("预占秒杀库存失败：业务异常原样透传（40901）/ 未知异常归一 50301 / 响应为空 50301，均不落库不建支付单")
    void seckillReserveFailure() {
        doThrow(new BizException(ErrorCode.STOCK_NOT_ENOUGH, "秒杀库存不足")).when(marketingFeignClient).reserveSeckill(any());
        BizException stockEx = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-f-1", req(1)), BizException.class);
        assertThat(stockEx.getCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH.getCode());
        assertThat(stockEx.getMessage()).contains("秒杀库存不足");

        doThrow(new RuntimeException("marketing down")).when(marketingFeignClient).reserveSeckill(any());
        BizException downEx = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-f-2", req(1)), BizException.class);
        assertThat(downEx.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        doReturn(null).when(marketingFeignClient).reserveSeckill(any());
        BizException nullEx = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-f-3", req(1)), BizException.class);
        assertThat(nullEx.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        verify(payFeignClient, never()).createPayment(any());
        verify(marketingFeignClient, never()).releaseSeckill(any());
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
    }

    @Test
    @DisplayName("建支付单失败：回补秒杀库存（bizNo=orderNo、qty 一致），不落库、不关支付单")
    void seckillPayFailureReleasesSeckillStock() {
        when(payFeignClient.createPayment(any())).thenThrow(new RuntimeException("pay down"));

        BizException ex = catchThrowableOfType(
                () -> seckillOrderService.seckillOrder(ctx(7L), "sk-payfail", req(2)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        ArgumentCaptor<MarketingApiDtos.SeckillReleaseReq> relCap = ArgumentCaptor.forClass(MarketingApiDtos.SeckillReleaseReq.class);
        verify(marketingFeignClient, times(1)).releaseSeckill(relCap.capture());
        MarketingApiDtos.SeckillReleaseReq rel = relCap.getValue();
        assertThat(rel.getTenantId()).isEqualTo(TENANT);
        assertThat(rel.getActivityId()).isEqualTo(ACTIVITY);
        assertThat(rel.getSkuId()).isEqualTo(SKU);
        assertThat(rel.getQty()).isEqualTo(2);
        assertThat(rel.getBizNo()).startsWith("O").hasSize(19);
        verify(payFeignClient, never()).closePayment(any(), any());
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order_item")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order_promo")).isZero();
    }

    // ===================== 分支 =====================

    @Test
    @DisplayName("未指定门店：storeId=0，跳过商品查价（名称兜底），仍预占秒杀库存并建支付单")
    void seckillWithoutStore() {
        TradeDtos.SeckillOrderReq req = req(1);
        req.setStoreId(null);

        TradeDtos.SeckillOrderVO vo = seckillOrderService.seckillOrder(ctx(7L), "sk-nostore", req);

        assertThat(vo.getPayableAmount()).isEqualByComparingTo("39.90");
        assertThat(jdbc.queryForObject("SELECT store_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo())).isZero();
        assertThat(jdbc.queryForObject("SELECT product_name FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("秒杀商品#" + PRODUCT);
        verify(productFeignClient, never()).priceBatch(any());
        verify(marketingFeignClient, times(1)).reserveSeckill(any());
        ArgumentCaptor<PayApiDtos.PaymentCreateReq> payCap = ArgumentCaptor.forClass(PayApiDtos.PaymentCreateReq.class);
        verify(payFeignClient, times(1)).createPayment(payCap.capture());
        assertThat(payCap.getValue().getStoreId()).isZero();
    }

    @Test
    @DisplayName("商品查价异常降级：仍以秒杀价成功下单（商品名兜底、规格为空）")
    void seckillPriceQueryDegrades() {
        doThrow(new RuntimeException("product down")).when(productFeignClient).priceBatch(any());

        TradeDtos.SeckillOrderVO vo = seckillOrderService.seckillOrder(ctx(7L), "sk-degrade", req(1));

        assertThat(vo.getOrderNo()).startsWith("O");
        assertThat(jdbc.queryForObject("SELECT product_name FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("秒杀商品#" + PRODUCT);
        assertThat(jdbc.queryForObject("SELECT spec FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("");
        verify(marketingFeignClient, never()).releaseSeckill(any());
    }
}
