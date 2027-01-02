package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 拼团集成测试：CI 临时 MySQL 实例 + Flyway 落库，远端 Feign（org / product / marketing / member / pay）全部 Mock。
 * 覆盖：开团成功落库（团 + 订单 + 明细 + 活动明细 + 团长记录）、活动/商品/限购校验、开团与参团库存/支付失败补偿、
 * 参团名额条件更新（OPEN→SUCCESS 满员）、重复参团/过期团/已满团/非本租户、查询降级、过期任务。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class GroupBuyServiceTest {

    private static final Long TENANT = 1L;
    private static final Long STORE = 101L;
    private static final Long ACTIVITY = 7L;
    private static final Long PRODUCT = 1001L;

    @Autowired
    private GroupBuyService groupBuyService;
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

    private MarketingApiDtos.ActivitySnapshot currentSnap;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM trade_group_buy_member");
        jdbc.update("DELETE FROM trade_group_buy_group");
        jdbc.update("DELETE FROM trade_order_promo");
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("DELETE FROM trade_order");

        OrgStoreDTO store = new OrgStoreDTO();
        store.setId(STORE);
        store.setTenantId(TENANT);
        store.setBrandId(11L);
        when(orgFeignClient.getStore(STORE)).thenReturn(store);

        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq preq = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : preq.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId());
                p.setQty(it.getQty());
                p.setSaleable(true);
                p.setEffectivePrice(new BigDecimal("100.00"));
                p.setPriceSource("STORE");
                p.setProductName("招牌牛肉面");
                p.setSpec("大份");
                p.setUnit("份");
                out.add(p);
            }
            return out;
        });
        when(productFeignClient.reserve(any())).thenReturn(stockOk());
        when(productFeignClient.release(any())).thenReturn(stockOk());
        when(payFeignClient.createPayment(any())).thenReturn(new PayApiDtos.PaymentVO());
        when(payFeignClient.closePayment(any(), any())).thenReturn(new PayApiDtos.PaymentVO());

        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":3,\"validMinutes\":30,\"perLimit\":0}",
                item("PRODUCT", PRODUCT, "60.00"));
        when(marketingFeignClient.activitySnapshot(any(), any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            if (ACTIVITY.equals(id)) return currentSnap;
            return null;
        });
    }

    // ===================== 工具 =====================

    private static ProductApiDtos.StockOpResult stockOk() {
        ProductApiDtos.StockOpResult r = new ProductApiDtos.StockOpResult();
        r.setSuccess(true);
        return r;
    }

    private static ProductApiDtos.StockOpResult stockFail(String reason) {
        ProductApiDtos.StockOpResult r = new ProductApiDtos.StockOpResult();
        r.setSuccess(false);
        ProductApiDtos.Failed f = new ProductApiDtos.Failed();
        f.setId(PRODUCT);
        f.setReason(reason);
        r.setFailed(Collections.singletonList(f));
        return r;
    }

    private static MarketingApiDtos.ItemSnap item(String type, Long itemId, String activityPrice) {
        MarketingApiDtos.ItemSnap it = new MarketingApiDtos.ItemSnap();
        it.setItemType(type);
        it.setItemId(itemId);
        it.setActivityPrice(new BigDecimal(activityPrice));
        return it;
    }

    private static MarketingApiDtos.ActivitySnapshot snap(Long id, String type, String status, String ruleJson,
                                                           MarketingApiDtos.ItemSnap... items) {
        MarketingApiDtos.ActivitySnapshot s = new MarketingApiDtos.ActivitySnapshot();
        s.setId(id);
        s.setTenantId(TENANT);
        s.setName("双人拼团享6折");
        s.setActivityType(type);
        s.setScopeType("TENANT");
        s.setRuleJson(ruleJson);
        s.setStatus(status);
        s.setStartTime(LocalDateTime.now().minusDays(1));
        s.setEndTime(LocalDateTime.now().plusDays(1));
        s.setItems(new ArrayList<>());
        Collections.addAll(s.getItems(), items);
        return s;
    }

    private static UserContext ctx(Long userId) {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setDataScope("ALL");
        return c;
    }

    private static TradeDtos.GroupBuyCreateReq createReq(Long memberId, Integer qty) {
        TradeDtos.GroupBuyCreateReq r = new TradeDtos.GroupBuyCreateReq();
        r.setActivityId(ACTIVITY);
        r.setProductId(PRODUCT);
        r.setQty(qty);
        r.setStoreId(STORE);
        r.setMemberId(memberId);
        return r;
    }

    private static TradeDtos.GroupBuyJoinReq joinReq(Long memberId, Integer qty) {
        TradeDtos.GroupBuyJoinReq r = new TradeDtos.GroupBuyJoinReq();
        r.setProductId(PRODUCT);
        r.setQty(qty);
        r.setStoreId(STORE);
        r.setMemberId(memberId);
        return r;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // ===================== 开团 =====================

    @Test
    @DisplayName("开团成功：落团(OPEN/joined=1) + 订单(GROUP_BUY/活动价) + 明细 + 活动明细 + 团长记录，建支付单")
    void createGroupSuccess() {
        TradeDtos.GroupBuyGroupVO vo = groupBuyService.createGroup(ctx(7L), createReq(null, 2));

        assertThat(vo.getId()).isNotNull();
        assertThat(vo.getStatus()).isEqualTo("OPEN");
        assertThat(vo.getTeamSize()).isEqualTo(3);
        assertThat(vo.getJoined()).isEqualTo(1);
        assertThat(vo.getNeed()).isEqualTo(2);
        assertThat(vo.getLeaderMemberId()).isEqualTo(7L);
        assertThat(vo.getActivityName()).isEqualTo("双人拼团享6折");
        assertThat(vo.getPayableAmount()).isEqualByComparingTo("120.00");
        assertThat(vo.getPayStatus()).isEqualTo("INIT");
        assertThat(vo.getOrderNo()).startsWith("O").hasSize(19);
        assertThat(vo.getPayNo()).isEqualTo("P" + vo.getOrderNo().substring(1));
        assertThat(vo.getLeaderOrderNo()).isEqualTo(vo.getOrderNo());
        assertThat(vo.getMembers()).hasSize(1);
        assertThat(vo.getMembers().get(0).getIsLeader()).isEqualTo(1);
        assertThat(vo.getMembers().get(0).getMemberId()).isEqualTo(7L);
        assertThat(vo.getMembers().get(0).getOrderNo()).isEqualTo(vo.getOrderNo());

        // 订单落库：原价 100×2=200，活动价 60×2=120，优惠 80
        assertThat(count("SELECT COUNT(*) FROM trade_order WHERE order_no = ?", vo.getOrderNo())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT order_type FROM trade_order WHERE order_no = ?", String.class, vo.getOrderNo()))
                .isEqualTo("GROUP_BUY");
        assertThat(jdbc.queryForObject("SELECT activity_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo()))
                .isEqualTo(ACTIVITY);
        assertThat(jdbc.queryForObject("SELECT group_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo()))
                .isEqualTo(vo.getId());
        assertThat(jdbc.queryForObject("SELECT total_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, vo.getOrderNo()))
                .isEqualByComparingTo("200.00");
        assertThat(jdbc.queryForObject("SELECT promo_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, vo.getOrderNo()))
                .isEqualByComparingTo("80.00");
        assertThat(jdbc.queryForObject("SELECT payable_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, vo.getOrderNo()))
                .isEqualByComparingTo("120.00");
        assertThat(jdbc.queryForObject("SELECT store_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo()))
                .isEqualTo(STORE);

        // 明细：单价 60、数量 2、金额 120
        assertThat(jdbc.queryForObject("SELECT promo_unit_price FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                BigDecimal.class, vo.getOrderNo())).isEqualByComparingTo("60.00");
        assertThat(jdbc.queryForObject("SELECT qty FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                Integer.class, vo.getOrderNo())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT amount FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                BigDecimal.class, vo.getOrderNo())).isEqualByComparingTo("120.00");
        // 活动优惠明细
        assertThat(jdbc.queryForObject("SELECT promo_type FROM trade_order_promo WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("GROUP_BUY");
        assertThat(jdbc.queryForObject("SELECT discount_amount FROM trade_order_promo WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                BigDecimal.class, vo.getOrderNo())).isEqualByComparingTo("80.00");

        // 团与成员
        assertThat(jdbc.queryForObject("SELECT status FROM trade_group_buy_group WHERE id = ?", String.class, vo.getId()))
                .isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT joined FROM trade_group_buy_group WHERE id = ?", Integer.class, vo.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_leader FROM trade_group_buy_member WHERE group_id = ?", Integer.class, vo.getId())).isEqualTo(1);

        // 远端调用：预占库存 qty=2、建支付单金额 120
        ArgumentCaptor<ProductApiDtos.StockOpReq> stockCap = ArgumentCaptor.forClass(ProductApiDtos.StockOpReq.class);
        verify(productFeignClient, times(1)).reserve(stockCap.capture());
        assertThat(stockCap.getValue().getStoreId()).isEqualTo(STORE);
        assertThat(stockCap.getValue().getBizNo()).isEqualTo(vo.getOrderNo());
        assertThat(stockCap.getValue().getItems().get(0).getQty()).isEqualTo(2);

        ArgumentCaptor<PayApiDtos.PaymentCreateReq> payCap = ArgumentCaptor.forClass(PayApiDtos.PaymentCreateReq.class);
        verify(payFeignClient, times(1)).createPayment(payCap.capture());
        assertThat(payCap.getValue().getPayNo()).isEqualTo(vo.getPayNo());
        assertThat(payCap.getValue().getBizNo()).isEqualTo(vo.getOrderNo());
        assertThat(payCap.getValue().getBizType()).isEqualTo("ORDER");
        assertThat(payCap.getValue().getAmount()).isEqualByComparingTo("120.00");
        assertThat(payCap.getValue().getMemberId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("开团活动/参数校验：类型不符/未启用/未开始/商品不在范围/超限购/快照不存在/依赖异常")
    void createGroupValidation() {
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), null), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        TradeDtos.GroupBuyCreateReq noActivity = createReq(null, 1);
        noActivity.setActivityId(null);
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), noActivity), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 0)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 1000)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 活动类型非 GROUP_BUY
        currentSnap = snap(ACTIVITY, "FULL_REDUCE", "ENABLED", "{}", item("PRODUCT", PRODUCT, "60.00"));
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 未启用 / 未到时间
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "DISABLED", "{}", item("PRODUCT", PRODUCT, "60.00"));
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{}", item("PRODUCT", PRODUCT, "60.00"));
        currentSnap.setStartTime(LocalDateTime.now().plusHours(1));
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());

        // 每人限购 1 件
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":3,\"perLimit\":1}", item("PRODUCT", PRODUCT, "60.00"));
        BizException limit = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 2)), BizException.class);
        assertThat(limit.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(limit.getMessage()).contains("超过每人限购 1 件");

        // 商品不在活动范围（仅指定 PRODUCT 1001，请求 9999）
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":3}", item("PRODUCT", PRODUCT, "60.00"));
        TradeDtos.GroupBuyCreateReq otherProduct = createReq(null, 1);
        otherProduct.setProductId(9999L);
        assertThat(catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), otherProduct), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 未登录会员
        BizException noMember = catchThrowableOfType(
                () -> groupBuyService.createGroup(ctx(null), createReq(null, 1)), BizException.class);
        assertThat(noMember.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        // 活动快照不存在 / 营销异常
        BizException notFound = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L),
                createGroupReqFor(99L, null, 1)), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        when(marketingFeignClient.activitySnapshot(eq(ACTIVITY), any())).thenThrow(new RuntimeException("marketing down"));
        BizException down = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 1)), BizException.class);
        assertThat(down.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_group")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
        verify(productFeignClient, never()).reserve(any());
        verify(payFeignClient, never()).createPayment(any());
    }

    private static TradeDtos.GroupBuyCreateReq createGroupReqFor(Long activityId, Long memberId, Integer qty) {
        TradeDtos.GroupBuyCreateReq r = createReq(memberId, qty);
        r.setActivityId(activityId);
        return r;
    }

    @Test
    @DisplayName("开团按每人限购累计校验：仅统计非 CLOSED 订单；关闭后额度释放")
    void createGroupMemberLimitCountsNonClosedOrders() {
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":2,\"perLimit\":2}", item("PRODUCT", PRODUCT, "60.00"));

        TradeDtos.GroupBuyGroupVO first = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        BizException over = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 2)), BizException.class);
        assertThat(over.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(over.getMessage()).contains("超过每人限购 2 件");

        // 关闭已存在订单后，不再占用限购额度
        jdbc.update("UPDATE trade_order SET status = 'CLOSED' WHERE order_no = ?", first.getOrderNo());
        TradeDtos.GroupBuyGroupVO second = groupBuyService.createGroup(ctx(7L), createReq(null, 2));
        assertThat(second.getStatus()).isEqualTo("OPEN");
        assertThat(second.getPayableAmount()).isEqualByComparingTo("120.00");
    }

    @Test
    @DisplayName("开团库存不足：40901，不建支付单、不落任何库")
    void createGroupStockInsufficient() {
        when(productFeignClient.reserve(any())).thenReturn(stockFail("库存不足"));

        BizException ex = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 2)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH.getCode());
        verify(payFeignClient, never()).createPayment(any());
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_group")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order_item")).isZero();
    }

    @Test
    @DisplayName("开团建支付单失败：释放预占库存，不落库，异常归一 50301")
    void createGroupPayFailureReleasesStock() {
        when(payFeignClient.createPayment(any())).thenThrow(new RuntimeException("pay service down"));

        BizException ex = catchThrowableOfType(() -> groupBuyService.createGroup(ctx(7L), createReq(null, 2)), BizException.class);

        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        ArgumentCaptor<ProductApiDtos.StockOpReq> relCap = ArgumentCaptor.forClass(ProductApiDtos.StockOpReq.class);
        verify(productFeignClient, times(1)).release(relCap.capture());
        assertThat(relCap.getValue().getStoreId()).isEqualTo(STORE);
        assertThat(relCap.getValue().getBizNo()).startsWith("O");
        assertThat(relCap.getValue().getItems().get(0).getQty()).isEqualTo(2);
        verify(payFeignClient, never()).closePayment(any(), any());
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_group")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order")).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_member")).isZero();
    }

    @Test
    @DisplayName("开团未指定门店且活动为 TENANT 范围：storeId=0，不占门店库存、不查价，仍建支付单")
    void createGroupWithoutStoreSkipsStockAndPrice() {
        TradeDtos.GroupBuyCreateReq req = createReq(null, 1);
        req.setStoreId(null);

        TradeDtos.GroupBuyGroupVO vo = groupBuyService.createGroup(ctx(7L), req);

        assertThat(vo.getPayableAmount()).isEqualByComparingTo("60.00");
        assertThat(jdbc.queryForObject("SELECT store_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo())).isZero();
        verify(productFeignClient, never()).reserve(any());
        verify(productFeignClient, never()).priceBatch(any());
        verify(payFeignClient, times(1)).createPayment(any());
    }

    @Test
    @DisplayName("开团按活动 STORE 范围补全 storeId；图片/规格来自商品价接口")
    void createGroupStoreFromActivityScope() {
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":2}", item("PRODUCT", PRODUCT, "60.00"));
        currentSnap.setScopeType("STORE");
        currentSnap.setScopeId(STORE);
        TradeDtos.GroupBuyCreateReq req = createReq(null, 1);
        req.setStoreId(null);

        TradeDtos.GroupBuyGroupVO vo = groupBuyService.createGroup(ctx(7L), req);
        assertThat(jdbc.queryForObject("SELECT store_id FROM trade_order WHERE order_no = ?", Long.class, vo.getOrderNo())).isEqualTo(STORE);
        assertThat(jdbc.queryForObject("SELECT product_name FROM trade_order_item WHERE order_id = (SELECT id FROM trade_order WHERE order_no = ?)",
                String.class, vo.getOrderNo())).isEqualTo("招牌牛肉面");
        verify(productFeignClient, times(1)).reserve(any());
    }

    // ===================== 参团 =====================

    @Test
    @DisplayName("参团：名额条件更新，第 3 人加入时团置 SUCCESS；重复参团 40001；满员后再参团 40910")
    void joinGroupUntilFull() {
        TradeDtos.GroupBuyGroupVO created = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        Long groupId = created.getId();

        // 已参加者再参团 → 40001
        BizException dup = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(7L), groupId, joinReq(7L, 1)), BizException.class);
        assertThat(dup.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(dup.getMessage()).contains("已参加");

        TradeDtos.GroupBuyGroupVO second = groupBuyService.joinGroup(ctx(8L), groupId, joinReq(8L, 2));
        assertThat(second.getStatus()).isEqualTo("OPEN");
        assertThat(second.getJoined()).isEqualTo(2);
        assertThat(second.getNeed()).isEqualTo(1);
        assertThat(second.getMembers()).hasSize(2);
        assertThat(second.getPayableAmount()).isEqualByComparingTo("120.00");
        assertThat(count("SELECT joined FROM trade_group_buy_group WHERE id = ?", groupId)).isEqualTo(2);

        TradeDtos.GroupBuyGroupVO third = groupBuyService.joinGroup(ctx(9L), groupId, joinReq(9L, 1));
        assertThat(third.getStatus()).isEqualTo("SUCCESS");
        assertThat(third.getJoined()).isEqualTo(3);
        assertThat(third.getNeed()).isZero();
        assertThat(third.getMembers()).hasSize(3);
        assertThat(third.getMembers().get(0).getIsLeader()).isEqualTo(1);
        assertThat(third.getMembers().get(2).getIsLeader()).isZero();
        assertThat(count("SELECT COUNT(*) FROM trade_order WHERE order_type = 'GROUP_BUY' AND activity_id = ?", ACTIVITY)).isEqualTo(3);

        // 满员后第 4 人 → 40910
        BizException full = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(10L), groupId, joinReq(10L, 1)), BizException.class);
        assertThat(full.getCode()).isEqualTo(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED.getCode());
        assertThat(full.getMessage()).contains("已拼满");
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_member WHERE group_id = ?", groupId)).isEqualTo(3);
        verify(productFeignClient, times(3)).reserve(any());
        verify(payFeignClient, times(3)).createPayment(any());
    }

    @Test
    @DisplayName("参团校验：团不存在/跨租户 40401；已过期团置 EXPIRED 并 40910；FAILED 团 40910；超限购 40001")
    void joinGroupValidationAndExpired() {
        TradeDtos.GroupBuyGroupVO created = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        Long groupId = created.getId();

        assertThat(catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), 99999L, joinReq(8L, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
        UserContext otherTenant = ctx(8L);
        otherTenant.setTenantId(2L);
        assertThat(catchThrowableOfType(() -> groupBuyService.joinGroup(otherTenant, groupId, joinReq(8L, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());

        // 过期团：参团被拒并把团状态改为 EXPIRED
        jdbc.update("UPDATE trade_group_buy_group SET expire_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), groupId);
        BizException expired = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), groupId, joinReq(8L, 1)), BizException.class);
        assertThat(expired.getCode()).isEqualTo(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED.getCode());
        assertThat(expired.getMessage()).contains("已过期");
        assertThat(jdbc.queryForObject("SELECT status FROM trade_group_buy_group WHERE id = ?", String.class, groupId))
                .isEqualTo("EXPIRED");
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_member WHERE group_id = ?", groupId)).isEqualTo(1);

        // FAILED 团
        jdbc.update("UPDATE trade_group_buy_group SET status = 'FAILED' WHERE id = ?", groupId);
        BizException failed = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), groupId, joinReq(8L, 1)), BizException.class);
        assertThat(failed.getCode()).isEqualTo(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED.getCode());
        assertThat(failed.getMessage()).contains("已结束");

        // 超限购（活动 perLimit=1，参团 qty=2）
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":3,\"perLimit\":1}", item("PRODUCT", PRODUCT, "60.00"));
        TradeDtos.GroupBuyGroupVO open = groupBuyService.createGroup(ctx(11L), createReq(null, 1));
        BizException over = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), open.getId(), joinReq(8L, 2)), BizException.class);
        assertThat(over.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(over.getMessage()).contains("超过每人限购 1 件");

        // 商品不在活动范围
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "ENABLED", "{\"teamSize\":3}", item("PRODUCT", PRODUCT, "60.00"));
        TradeDtos.GroupBuyJoinReq wrongProduct = joinReq(8L, 1);
        wrongProduct.setProductId(9999L);
        assertThat(catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), open.getId(), wrongProduct), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 参团时活动已停用
        currentSnap = snap(ACTIVITY, "GROUP_BUY", "DISABLED", "{\"teamSize\":3}", item("PRODUCT", PRODUCT, "60.00"));
        assertThat(catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), open.getId(), joinReq(8L, 1)), BizException.class).getCode())
                .isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        assertThat(count("SELECT joined FROM trade_group_buy_group WHERE id = ?", open.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("参团补偿：库存不足 40901 不建支付单；建支付单失败释放库存且成员/名额不变")
    void joinGroupCompensation() {
        TradeDtos.GroupBuyGroupVO created = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        Long groupId = created.getId();

        when(productFeignClient.reserve(any())).thenReturn(stockFail("库存不足"));
        BizException stockEx = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), groupId, joinReq(8L, 1)), BizException.class);
        assertThat(stockEx.getCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH.getCode());
        verify(payFeignClient, times(1)).createPayment(any()); // 仅开团那一次
        assertThat(count("SELECT joined FROM trade_group_buy_group WHERE id = ?", groupId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_member WHERE group_id = ?", groupId)).isEqualTo(1);

        // 恢复库存，但建支付单失败
        when(productFeignClient.reserve(any())).thenReturn(stockOk());
        when(payFeignClient.createPayment(any())).thenThrow(new RuntimeException("pay down"));
        BizException payEx = catchThrowableOfType(() -> groupBuyService.joinGroup(ctx(8L), groupId, joinReq(8L, 2)), BizException.class);
        assertThat(payEx.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        ArgumentCaptor<ProductApiDtos.StockOpReq> relCap = ArgumentCaptor.forClass(ProductApiDtos.StockOpReq.class);
        verify(productFeignClient, times(1)).release(relCap.capture());
        assertThat(relCap.getValue().getItems().get(0).getQty()).isEqualTo(2);
        assertThat(relCap.getValue().getBizNo()).startsWith("O");
        verify(payFeignClient, never()).closePayment(any(), any());
        // 成员占位与团名额均未变化
        assertThat(count("SELECT joined FROM trade_group_buy_group WHERE id = ?", groupId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM trade_group_buy_member WHERE group_id = ?", groupId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM trade_order WHERE order_type = 'GROUP_BUY'")).isEqualTo(1);
    }

    // ===================== 查询 / 过期任务 =====================

    @Test
    @DisplayName("团详情：返回成员与缺口；活动快照不可用时降级（activityName 为空）；不存在/跨租户 40401")
    void getGroupDetailAndDegrade() {
        TradeDtos.GroupBuyGroupVO created = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        groupBuyService.joinGroup(ctx(8L), created.getId(), joinReq(8L, 1));

        TradeDtos.GroupBuyGroupVO detail = groupBuyService.getGroup(ctx(9L), created.getId());
        assertThat(detail.getActivityName()).isEqualTo("双人拼团享6折");
        assertThat(detail.getJoined()).isEqualTo(2);
        assertThat(detail.getNeed()).isEqualTo(1);
        assertThat(detail.getMembers()).hasSize(2);
        assertThat(detail.getOrderNo()).isNull();

        when(marketingFeignClient.activitySnapshot(eq(ACTIVITY), any())).thenThrow(new RuntimeException("marketing down"));
        TradeDtos.GroupBuyGroupVO degraded = groupBuyService.getGroup(ctx(9L), created.getId());
        assertThat(degraded.getActivityName()).isNull();
        assertThat(degraded.getJoined()).isEqualTo(2);

        assertThat(catchThrowableOfType(() -> groupBuyService.getGroup(ctx(9L), 99999L), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
        UserContext otherTenant = ctx(9L);
        otherTenant.setTenantId(2L);
        assertThat(catchThrowableOfType(() -> groupBuyService.getGroup(otherTenant, created.getId()), BizException.class).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("过期任务：开启后把超时 OPEN 团置 EXPIRED，未超时团保持 OPEN")
    void expireJobMarksOnlyExpiredOpenGroups() {
        TradeDtos.GroupBuyGroupVO created = groupBuyService.createGroup(ctx(7L), createReq(null, 1));
        jdbc.update("INSERT INTO trade_group_buy_group (tenant_id, activity_id, leader_member_id, team_size, joined, status, expire_time, leader_order_no, created_at, updated_at) "
                        + "VALUES (1, 7, 12, 2, 1, 'OPEN', ?, '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)));
        Integer expiredId = jdbc.queryForObject("SELECT MAX(id) FROM trade_group_buy_group", Integer.class);

        Object old = ReflectionTestUtils.getField(groupBuyService, "expireEnabled");
        ReflectionTestUtils.setField(groupBuyService, "expireEnabled", true);
        try {
            groupBuyService.expireJob();
        } finally {
            ReflectionTestUtils.setField(groupBuyService, "expireEnabled", old);
        }

        assertThat(jdbc.queryForObject("SELECT status FROM trade_group_buy_group WHERE id = ?", String.class, expiredId))
                .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM trade_group_buy_group WHERE id = ?", String.class, created.getId()))
                .isEqualTo("OPEN");
    }
}
