package com.restaurant.saas.trade.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.util.JwtUtil;
import com.restaurant.saas.trade.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * C 端扫码点餐全流程接口测试：桌台管理（数据范围）→ 扫码换取 C 会话 → 菜单 → 试算（游客禁券/积分）→ 堂食下单
 * （幂等重放/冲突、桌台人数备注快照）→ 模拟支付 → 商户完成订单 → 取消/超时关单 → 会话失效（重置二维码/停用/删除）
 * → 手机号入会/用券/积分 → 订单归属校验。CI 临时 MySQL 实例 + Flyway，远端 Feign 全部 Mock。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "saas.c.demo-login-enabled=true", "PAY_MOCK_ENABLED=true",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerOrderApiTest {

    private static final Long TENANT = 1L;
    private static final Long STORE = 101L;
    private static final String HASH = "hash-x";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private OrderService orderService;
    @Value("${saas.jwt.secret}")
    private String jwtSecret;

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
        jdbc.update("DELETE FROM trade_kitchen_event");
        jdbc.update("DELETE FROM trade_pos_tab");
        jdbc.update("DELETE FROM trade_order_promo");
        jdbc.update("DELETE FROM trade_order_item");
        jdbc.update("DELETE FROM trade_order");
        jdbc.update("DELETE FROM trade_dining_table");

        when(orgFeignClient.getStore(anyLong())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            OrgStoreDTO s = new OrgStoreDTO();
            s.setId(id);
            s.setTenantId(TENANT);
            s.setBrandId(11L);
            s.setName(id != null && id == STORE ? "西湖店" : "门店" + id);
            s.setAddress("杭州市西湖区文三路 1 号");
            s.setStatus(1);
            return s;
        });

        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq preq = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : preq.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId());
                p.setQty(it.getQty());
                p.setSaleable(true);
                p.setEffectivePrice(new BigDecimal("28.00"));
                p.setPriceSource("STORE");
                p.setJoinMemberDiscount(true);
                p.setProductName("招牌牛肉面");
                p.setSpec("大份");
                p.setUnit("份");
                p.setCategoryId(500L);
                out.add(p);
            }
            return out;
        });
        when(productFeignClient.reserve(any())).thenReturn(stockOk());
        when(productFeignClient.release(any())).thenReturn(stockOk());
        when(productFeignClient.settle(any())).thenReturn(stockOk());
        when(productFeignClient.menu(anyLong(), anyLong())).thenReturn(menuVO());

        when(marketingFeignClient.calculate(any())).thenAnswer(inv -> {
            MarketingApiDtos.CalculateReq creq = inv.getArgument(0);
            boolean coupon = creq.getCouponInstanceId() != null && creq.getCouponInstanceId() > 0;
            boolean points = creq.getUsePoints() != null && creq.getUsePoints() > 0;
            BigDecimal total = new BigDecimal("28.00");
            BigDecimal couponAmt = coupon ? new BigDecimal("5.00") : BigDecimal.ZERO;
            BigDecimal pointsAmt = points ? new BigDecimal("2.00") : BigDecimal.ZERO;
            BigDecimal payable = total.subtract(couponAmt).subtract(pointsAmt);
            int usedPoints = points ? creq.getUsePoints() : 0;
            MarketingApiDtos.CalculateResp resp = calcResp(total, BigDecimal.ZERO, couponAmt, pointsAmt, payable, usedPoints, HASH);
            MarketingApiDtos.AvailableCoupon ac = new MarketingApiDtos.AvailableCoupon();
            ac.setInstanceId(9L);
            ac.setActivityId(1L);
            ac.setTitle("满 28 减 5");
            ac.setDeduct(new BigDecimal("5.00"));
            resp.setAvailableCoupons(new ArrayList<>(Collections.singletonList(ac)));
            return resp;
        });
        when(marketingFeignClient.lockCoupon(any())).thenReturn(new MarketingApiDtos.CouponOpResp());
        when(marketingFeignClient.useCoupon(any())).thenReturn(new MarketingApiDtos.CouponOpResp());
        when(marketingFeignClient.releaseCoupon(any())).thenReturn(new MarketingApiDtos.CouponOpResp());
        MarketingApiDtos.DispatchResp dispatchResp = new MarketingApiDtos.DispatchResp();
        dispatchResp.setOrderRewardApplied(true);
        when(marketingFeignClient.dispatchRewards(any())).thenReturn(dispatchResp);

        MemberApiDtos.MemberBrief brief = memberBrief(2001L, "138****1234", "桂先生");
        when(memberFeignClient.customerJoin(any())).thenReturn(brief);
        when(memberFeignClient.getMember(eq(2001L), eq(TENANT))).thenReturn(brief);
        when(memberFeignClient.pointsDeduct(any())).thenReturn(new MemberApiDtos.PointsResult());
        when(memberFeignClient.pointsRelease(any())).thenReturn(new MemberApiDtos.PointsResult());
        when(memberFeignClient.memberIdsByScope(anyLong(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new ArrayList<>(Collections.singletonList(2001L)));

        when(payFeignClient.createPayment(any())).thenReturn(new PayApiDtos.PaymentVO());
        PayApiDtos.PaymentVO closed = new PayApiDtos.PaymentVO();
        closed.setStatus("CLOSED");
        when(payFeignClient.closePayment(any(), any())).thenReturn(closed);
        when(payFeignClient.mockPay(anyString(), any())).thenAnswer(inv -> {
            String payNo = inv.getArgument(0);
            PayApiDtos.MockPayReq preq = inv.getArgument(1);
            String orderNo = "O" + payNo.substring(1);
            TradeApiDtos.PaidReq paidReq = new TradeApiDtos.PaidReq();
            paidReq.setTenantId(TENANT);
            paidReq.setPayNo(payNo);
            paidReq.setAmount(preq.getAmount());
            orderService.orderPaid(orderNo, paidReq);
            PayApiDtos.PaymentVO pv = new PayApiDtos.PaymentVO();
            pv.setPayNo(payNo);
            pv.setStatus("SUCCESS");
            return pv;
        });
    }

    // ===================== 工具 =====================

    private static ProductApiDtos.StockOpResult stockOk() {
        ProductApiDtos.StockOpResult r = new ProductApiDtos.StockOpResult();
        r.setSuccess(true);
        return r;
    }

    private static MarketingApiDtos.CalculateResp calcResp(BigDecimal total, BigDecimal promo, BigDecimal coupon,
                                                           BigDecimal points, BigDecimal payable, int usedPoints, String hash) {
        MarketingApiDtos.CalculateResp resp = new MarketingApiDtos.CalculateResp();
        resp.setTotalAmount(total);
        resp.setPromoAmount(promo);
        resp.setCouponAmount(coupon);
        resp.setPointsAmount(points);
        resp.setPayableAmount(payable);
        resp.setUsedPoints(usedPoints);
        resp.setPointsAvailable(100);
        resp.setCalcHash(hash);
        resp.setGiftItems(new ArrayList<>());
        resp.setAvailableCoupons(new ArrayList<>());
        resp.setInvolvedActivityIds(new ArrayList<>());
        resp.setSteps(new ArrayList<>());
        return resp;
    }

    private static MemberApiDtos.MemberBrief memberBrief(long id, String mask, String name) {
        MemberApiDtos.MemberBrief b = new MemberApiDtos.MemberBrief();
        b.setId(id);
        b.setPhoneMask(mask);
        b.setName(name);
        b.setTierNo(1);
        b.setGrowth(0);
        b.setPoints(100);
        b.setBalance(new BigDecimal("20.00"));
        b.setStatus(1);
        return b;
    }

    private static ProductApiDtos.MenuVO menuVO() {
        ProductApiDtos.MenuVO menu = new ProductApiDtos.MenuVO();
        menu.setStoreId(STORE);
        ProductApiDtos.MenuCategory c = new ProductApiDtos.MenuCategory();
        c.setId(1L);
        c.setName("热销");
        c.setSort(1);
        ProductApiDtos.MenuProduct p = new ProductApiDtos.MenuProduct();
        p.setProductId(501L);
        p.setName("招牌牛肉面");
        p.setSpec("大份");
        p.setUnit("份");
        p.setCategoryId(1L);
        p.setPrice(new BigDecimal("28.00"));
        p.setMemberDiscount(true);
        p.setStock(100);
        p.setSoldOut(false);
        ProductApiDtos.MenuSku sku = new ProductApiDtos.MenuSku();
        sku.setSkuId(1001L);
        sku.setName("大份");
        sku.setPrice(new BigDecimal("28.00"));
        sku.setSort(1);
        p.getSkus().add(sku);
        c.getProducts().add(p);
        menu.getCategories().add(c);
        return menu;
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder req) {
        return req.header("X-User-Id", "1").header("X-Tenant-Id", "1")
                .header("X-Username", "admin").header("X-Role-Codes", "CHAIN_ADMIN")
                .header("X-Data-Scope", "ALL").header("X-Permissions", "*");
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String scope, Long brandId, String storeIds) {
        req.header("X-User-Id", "3").header("X-Tenant-Id", "1")
                .header("X-Username", "mgr").header("X-Role-Codes", "STORE_MANAGER")
                .header("X-Data-Scope", scope).header("X-Permissions", "*");
        if (brandId != null) req.header("X-Brand-Id", String.valueOf(brandId));
        if (storeIds != null) req.header("X-Store-Ids", storeIds);
        return req;
    }

    private long createTable(String tableNo, String name) throws Exception {
        mockMvc.perform(admin(post("/api/trade/tables")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"tableNo\":\"" + tableNo + "\",\"name\":\"" + name + "\",\"capacity\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tableNo").value(tableNo))
                .andExpect(jsonPath("$.data.qrToken").isNotEmpty());
        Long id = jdbc.queryForObject("SELECT id FROM trade_dining_table WHERE tenant_id = 1 AND store_id = 101 AND table_no = ?",
                Long.class, tableNo);
        return id == null ? 0L : id;
    }

    private String qrOf(String tableNo) {
        return jdbc.queryForObject("SELECT qr_token FROM trade_dining_table WHERE tenant_id = 1 AND store_id = 101 AND table_no = ?",
                String.class, tableNo);
    }

    private String scan(String qrToken) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qrToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.sessionToken").isNotEmpty())
                .andReturn();
        return read(res, "/data/sessionToken");
    }

    private String createOrder(String sessionToken, String idemKey, String body) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + sessionToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andReturn();
        return read(res, "/data/orderNo");
    }

    private final String counter = "/api/trade/counter/101";

    private String hold(long id, String revision, int qty) throws Exception {
        String body = "{\"tableId\":"+id+",\"guests\":3,\"revision\":"+revision+
                ",\"items\":[{\"productId\":501,\"qty\":"+qty+"}]}";
        return read(mockMvc.perform(admin(post(counter+"/tabs")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn(),"data/revision");
    }

    @Test
    void counterScopeAndVersion() throws Exception {
        long id = createTable("P1","窗口");
        String old = hold(id,"null",1);
        hold(id,"\""+old+"\"",2);
        mockMvc.perform(admin(put("/api/trade/tables/"+id+"/status")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":0}")).andExpect(status().is4xxClientError());
        mockMvc.perform(admin(post(counter+"/tabs/"+id+"/"+old+"/discard"))).andExpect(status().is4xxClientError());
        mockMvc.perform(admin(get(counter+"/tabs"))).andExpect(jsonPath("$.data[0].items[0].qty").value(2));
        for (String route : new String[]{"/tabs","/tickets","/menu"}) {
            mockMvc.perform(as(get(counter+route),"STORE",null,"102")).andExpect(status().isForbidden());
            mockMvc.perform(get(counter+route).header("X-User-Id","3").header("X-Tenant-Id","1")
                    .header("X-Data-Scope","ALL").header("X-Permissions","trade:order:list"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void counterToKitchen() throws Exception {
        long id = createTable("P2","窗边");
        String url = counter+"/tabs/"+id+"/"+hold(id,"null",2);
        String hash = read(mockMvc.perform(admin(post(url+"/quote"))).andExpect(status().isOk()).andReturn(),"data/calcHash");
        String body = "{\"calcHash\":\""+hash+"\"}";
        String no = read(mockMvc.perform(admin(post(url+"/submit")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.guestCount").value(3)).andReturn(),"data/orderNo");
        mockMvc.perform(admin(post(url+"/submit")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(admin(get(counter+"/tabs"))).andExpect(jsonPath("$.data").isEmpty());
        String path = counter+"/tickets/"+no+"/";
        mockMvc.perform(admin(post(path+"1"))).andExpect(status().isBadRequest());
        jdbc.update("UPDATE trade_order SET status='PAID',paid_amount=payable_amount,paid_time=NOW() WHERE order_no=?",no);
        mockMvc.perform(admin(post(path+"2"))).andExpect(status().isBadRequest());
        mockMvc.perform(as(post(path+"1"),"STORE",null,"102")).andExpect(status().isForbidden());
        for(int step=1;step<=3;step++) {
            mockMvc.perform(admin(get(counter+"/tickets"))).andExpect(jsonPath("$.data[0].stage").value(step-1))
                    .andExpect(jsonPath("$.data[0].qty").value(2));
            mockMvc.perform(admin(post(path+step))).andExpect(status().isOk());
            mockMvc.perform(admin(post(path+step))).andExpect(status().isBadRequest());
        }
        mockMvc.perform(admin(get(counter+"/tickets"))).andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(admin(get("/api/trade/orders/"+no))).andExpect(jsonPath("$.data.status").value("COMPLETED"));
    }

    private String read(MvcResult res, String pointer) throws Exception {
        JsonNode cur = objectMapper.readTree(res.getResponse().getContentAsString());
        for (String p : pointer.split("/")) {
            if (!p.isEmpty()) cur = cur.path(p);
        }
        return cur.asText();
    }

    // ===================== 测试 =====================

    @Test
    @DisplayName("桌台管理与游客堂食全流程：创建/筛选/数据范围 → 扫码 → 菜单 → 游客禁券/积分 → 下单幂等 → 查单 → 模拟支付 → 完成订单 → 取消/超时")
    void tableAdminAndGuestOrderLifecycle() throws Exception {
        // 桌台管理：创建、重复桌号 40001、修改、关键字筛选
        long tableId = createTable("A01", "靠窗四人桌");
        mockMvc.perform(admin(post("/api/trade/tables")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"tableNo\":\"A01\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40001));
        mockMvc.perform(admin(post("/api/trade/tables")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":101,\"tableNo\":\"A02\",\"capacity\":0}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40001));
        mockMvc.perform(admin(put("/api/trade/tables/" + tableId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tableNo\":\"A01\",\"name\":\"靠窗卡座\",\"capacity\":6}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("靠窗卡座"))
                .andExpect(jsonPath("$.data.capacity").value(6));
        mockMvc.perform(admin(get("/api/trade/tables")).param("storeId", "101").param("keyword", "卡座"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(tableId))
                .andExpect(jsonPath("$.data[0].name").value("靠窗卡座"));

        // 数据范围：STORE 101 仅本店；跨店创建/查询 40301；BRAND 1 不限本品牌门店
        mockMvc.perform(as(post("/api/trade/tables"), "STORE", null, "101").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeId\":102,\"tableNo\":\"B01\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/trade/tables").param("storeId", "102"), "STORE", null, "101"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(get("/api/trade/tables"), "STORE", null, "101"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        mockMvc.perform(as(get("/api/trade/tables"), "STORE", null, "102"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(0)));

        // 扫码换取 C 会话
        String token = scan(qrOf("A01"));
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.storeId").value(101))
                .andExpect(jsonPath("$.data.storeName").value("西湖店"))
                .andExpect(jsonPath("$.data.storeAddress").value("杭州市西湖区文三路 1 号"))
                .andExpect(jsonPath("$.data.tableId").value(tableId))
                .andExpect(jsonPath("$.data.tableNo").value("A01"))
                .andExpect(jsonPath("$.data.tableName").value("靠窗卡座"))
                .andExpect(jsonPath("$.data.capacity").value(6))
                .andExpect(jsonPath("$.data.memberId").value(0));

        // 菜单透传商品服务
        mockMvc.perform(get("/api/c/menu").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.storeId").value(101))
                .andExpect(jsonPath("$.data.categories[0].name").value("热销"))
                .andExpect(jsonPath("$.data.categories[0].products[0].productId").value(501))
                .andExpect(jsonPath("$.data.categories[0].products[0].name").value("招牌牛肉面"))
                .andExpect(jsonPath("$.data.categories[0].products[0].skus[0].skuId").value(1001))
                .andExpect(jsonPath("$.data.categories[0].products[0].memberDiscount").value(true));

        // 游客试算：正常可用；用券/用积分 40001
        mockMvc.perform(post("/api/c/calculate").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.payableAmount").exists())
                .andExpect(jsonPath("$.data.calcHash").value(HASH));
        mockMvc.perform(post("/api/c/calculate").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}],\"couponInstanceId\":9}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("游客不能使用优惠券，请先手机号入会"));
        mockMvc.perform(post("/api/c/calculate").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}],\"usePoints\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("游客不能使用积分，请先手机号入会"));

        // 游客下单：DINE_IN 快照桌台/人数/备注
        String orderBody = "{\"items\":[{\"productId\":501,\"qty\":1}],\"calcHash\":\"" + HASH
                + "\",\"guestCount\":2,\"remark\":\"少辣不要香菜\"}";
        MvcResult created = mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "c-idem-1")
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.orderType").value("DINE_IN"))
                .andExpect(jsonPath("$.data.tableNo").value("A01"))
                .andExpect(jsonPath("$.data.guestCount").value(2))
                .andExpect(jsonPath("$.data.remark").value("少辣不要香菜"))
                .andReturn();
        String orderNo = read(created, "/data/orderNo");
        assertThat(orderNo).startsWith("O").hasSize(19);

        Map<String, Object> row = jdbc.queryForMap("SELECT order_type, table_id, table_no, guest_count, remark, member_id, "
                + "payable_amount, idempotent_token FROM trade_order WHERE order_no = ?", orderNo);
        assertThat(row.get("order_type")).isEqualTo("DINE_IN");
        assertThat(((Number) row.get("table_id")).longValue()).isEqualTo(tableId);
        assertThat(row.get("table_no")).isEqualTo("A01");
        assertThat(((Number) row.get("guest_count")).intValue()).isEqualTo(2);
        assertThat(row.get("remark")).isEqualTo("少辣不要香菜");
        assertThat(((Number) row.get("member_id")).longValue()).isZero();
        assertThat((BigDecimal) row.get("payable_amount")).isEqualByComparingTo("28.00");
        assertThat(row.get("idempotent_token")).isEqualTo("c-idem-1");

        // 幂等重放：同键同请求返回同订单，不重复落单
        mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "c-idem-1")
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderNo").value(orderNo));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order", Integer.class)).isEqualTo(1);
        // 同键不同请求 → 40902 幂等冲突
        mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "c-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}],\"calcHash\":\"" + HASH
                                + "\",\"guestCount\":3,\"remark\":\"少辣不要香菜\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40902));
        // 缺少幂等键 → 40001
        mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        // 查单
        mockMvc.perform(get("/api/c/orders/" + orderNo).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderNo").value(orderNo))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.orderType").value("DINE_IN"))
                .andExpect(jsonPath("$.data.tableNo").value("A01"))
                .andExpect(jsonPath("$.data.guestCount").value(2))
                .andExpect(jsonPath("$.data.remark").value("少辣不要香菜"))
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].productName").value("招牌牛肉面"))
                .andExpect(jsonPath("$.data.items[0].qty").value(1));

        // 模拟支付：调用支付 mock-pay 内部接口（金额=应付金额），支付回调推进为 PAID
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("PAID"));
        ArgumentCaptor<PayApiDtos.MockPayReq> payCap = ArgumentCaptor.forClass(PayApiDtos.MockPayReq.class);
        verify(payFeignClient, times(1)).mockPay(eq("P" + orderNo.substring(1)), payCap.capture());
        assertThat(payCap.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(payCap.getValue().getAmount()).isEqualByComparingTo("28.00");
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM trade_order WHERE order_no = ?", BigDecimal.class, orderNo))
                .isEqualByComparingTo("28.00");

        // 已支付再次支付幂等：不再调用支付
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"));
        verify(payFeignClient, times(1)).mockPay(anyString(), any());

        // 商户完成订单：跨店 40301；本店 101 PAID→COMPLETED，重复完成幂等
        mockMvc.perform(as(post("/api/trade/orders/" + orderNo + "/complete"), "STORE", null, "102"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(as(post("/api/trade/orders/" + orderNo + "/complete"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));
        mockMvc.perform(as(post("/api/trade/orders/" + orderNo + "/complete"), "STORE", null, "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));
        // 已完成订单取消 → 40904
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40904));

        // 取消：CREATED 订单 → CLOSED 并释放资源
        String orderNo2 = createOrder(token, "c-idem-2", orderBody);
        mockMvc.perform(post("/api/c/orders/" + orderNo2 + "/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        assertThat(jdbc.queryForObject("SELECT release_done FROM trade_order WHERE order_no = ?", Integer.class, orderNo2))
                .isEqualTo(1);
        mockMvc.perform(post("/api/c/orders/" + orderNo2 + "/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        mockMvc.perform(post("/api/c/orders/" + orderNo2 + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40904));

        // 超时订单支付：40904 且自动关单 CLOSED
        String orderNo3 = createOrder(token, "c-idem-3", orderBody);
        jdbc.update("UPDATE trade_order SET expire_time = ? WHERE order_no = ?",
                new Timestamp(System.currentTimeMillis() - 60_000L), orderNo3);
        mockMvc.perform(post("/api/c/orders/" + orderNo3 + "/pay").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40904))
                .andExpect(jsonPath("$.msg").value("订单已超时关闭，请重新下单"));
        assertThat(jdbc.queryForObject("SELECT status FROM trade_order WHERE order_no = ?", String.class, orderNo3))
                .isEqualTo("CLOSED");

        // 不存在的订单 40401
        mockMvc.perform(get("/api/c/orders/O000000000000000000").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    @DisplayName("会话与二维码失效：重置二维码/停用桌台/删除桌台后旧会话与旧桌贴立即失效；缺令牌/无效令牌/后台 JWT 均 40101")
    void sessionLifecycleAndTokenIsolation() throws Exception {
        long tableId = createTable("A02", "窗边双人桌");
        String qr1 = qrOf("A02");
        String token1 = scan(qr1);

        // 重置二维码：旧会话 40101，旧二维码扫码 40401，新二维码可扫
        mockMvc.perform(admin(post("/api/trade/tables/" + tableId + "/reset-qr")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.qrToken").isNotEmpty());
        String qr2 = qrOf("A02");
        assertThat(qr2).isNotEqualTo(qr1);
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + token1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101))
                .andExpect(jsonPath("$.msg").value("二维码已失效，请重新扫码"));
        mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qr1 + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
        String token2 = scan(qr2);

        // 停用桌台：扫码 40301，已建立会话 40301
        mockMvc.perform(admin(put("/api/trade/tables/" + tableId + "/status")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0));
        mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qr2 + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301))
                .andExpect(jsonPath("$.msg").value("该桌台已停用，请联系服务员"));
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + token2))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        // 重新启用后会话恢复；删除桌台后二维码 40401、会话 40101
        mockMvc.perform(admin(put("/api/trade/tables/" + tableId + "/status")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1));
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + token2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tableNo").value("A02"));
        mockMvc.perform(admin(delete("/api/trade/tables/" + tableId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(true));
        mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qr2 + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + token2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));

        // 无效二维码 / 缺 token
        mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"nope\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
        mockMvc.perform(post("/api/c/scan").contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        // 缺令牌 / 无效令牌 / 后台 JWT 都不被 C 端接受
        mockMvc.perform(get("/api/c/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
        UserContext adminCtx = new UserContext();
        adminCtx.setUserId(1L);
        adminCtx.setTenantId(TENANT);
        adminCtx.setUsername("admin");
        adminCtx.setRoleCodes(Collections.singletonList("CHAIN_ADMIN"));
        adminCtx.setDataScope("ALL");
        String adminJwt = JwtUtil.createAccessToken(jwtSecret, 30, adminCtx);
        mockMvc.perform(get("/api/c/me").header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    @DisplayName("会员入会与订单归属：验证码校验、入会后可用券与积分、同桌旧游客会话不可访问会员订单、其他桌会话 40301、同桌重扫沿用会员")
    void memberLoginCouponAndOrderOwnership() throws Exception {
        createTable("A01", "四人桌");
        createTable("B02", "双人桌");
        String guestToken = scan(qrOf("A01"));
        String tokenB = scan(qrOf("B02"));

        // 验证码/手机号校验
        mockMvc.perform(post("/api/c/member/login").header("Authorization", "Bearer " + guestToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"123\",\"code\":\"123456\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40001));
        mockMvc.perform(post("/api/c/member/login").header("Authorization", "Bearer " + guestToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"13800001234\",\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("验证码错误"));
        mockMvc.perform(post("/api/c/member/login").header("Authorization", "Bearer " + guestToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"13800001234\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40001));

        // 正确入会：返回会员信息与新会话令牌
        MvcResult loginRes = mockMvc.perform(post("/api/c/member/login").header("Authorization", "Bearer " + guestToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800001234\",\"code\":\"123456\",\"name\":\"桂先生\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.memberId").value(2001))
                .andExpect(jsonPath("$.data.member.name").value("桂先生"))
                .andExpect(jsonPath("$.data.member.phoneMask").value("138****1234"))
                .andExpect(jsonPath("$.data.member.points").value(100))
                .andExpect(jsonPath("$.data.tableNo").value("A01"))
                .andExpect(jsonPath("$.data.sessionToken").isNotEmpty())
                .andReturn();
        String memberToken = read(loginRes, "/data/sessionToken");
        assertThat(memberToken).isNotEqualTo(guestToken);
        ArgumentCaptor<MemberApiDtos.CustomerJoinReq> joinCap = ArgumentCaptor.forClass(MemberApiDtos.CustomerJoinReq.class);
        verify(memberFeignClient, times(1)).customerJoin(joinCap.capture());
        assertThat(joinCap.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(joinCap.getValue().getStoreId()).isEqualTo(STORE);
        assertThat(joinCap.getValue().getPhone()).isEqualTo("13800001234");
        assertThat(joinCap.getValue().getName()).isEqualTo("桂先生");

        // 会员试算：透传 memberId=2001 / couponInstanceId=9 / usePoints=50，并返回可用券
        mockMvc.perform(post("/api/c/calculate").header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}],\"couponInstanceId\":9,\"usePoints\":50}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.availableCoupons[0].instanceId").value(9))
                .andExpect(jsonPath("$.data.payableAmount").exists());
        ArgumentCaptor<MarketingApiDtos.CalculateReq> calcCap = ArgumentCaptor.forClass(MarketingApiDtos.CalculateReq.class);
        verify(marketingFeignClient, atLeastOnce()).calculate(calcCap.capture());
        MarketingApiDtos.CalculateReq lastCalc = calcCap.getAllValues().get(calcCap.getAllValues().size() - 1);
        assertThat(lastCalc.getMemberId()).isEqualTo(2001L);
        assertThat(lastCalc.getCouponInstanceId()).isEqualTo(9L);
        assertThat(lastCalc.getUsePoints()).isEqualTo(50);

        // 会员下单（用券 + 积分）：锁券、扣积分、金额 28 - 5 - 2 = 21
        MvcResult created = mockMvc.perform(post("/api/c/orders")
                        .header("Authorization", "Bearer " + memberToken)
                        .header("Idempotency-Key", "c-member-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":501,\"qty\":1}],\"couponInstanceId\":9,\"usePoints\":50,"
                                + "\"calcHash\":\"" + HASH + "\",\"guestCount\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andReturn();
        String orderNo = read(created, "/data/orderNo");
        verify(marketingFeignClient, times(1)).lockCoupon(any());
        verify(memberFeignClient, times(1)).pointsDeduct(any());
        Map<String, Object> row = jdbc.queryForMap("SELECT member_id, table_id, coupon_instance_id, used_points, points_amount, "
                + "coupon_amount, payable_amount, order_type FROM trade_order WHERE order_no = ?", orderNo);
        assertThat(((Number) row.get("member_id")).longValue()).isEqualTo(2001L);
        assertThat(((Number) row.get("coupon_instance_id")).longValue()).isEqualTo(9L);
        assertThat(((Number) row.get("used_points")).intValue()).isEqualTo(50);
        assertThat((BigDecimal) row.get("coupon_amount")).isEqualByComparingTo("5.00");
        assertThat((BigDecimal) row.get("points_amount")).isEqualByComparingTo("2.00");
        assertThat((BigDecimal) row.get("payable_amount")).isEqualByComparingTo("21.00");
        assertThat(row.get("order_type")).isEqualTo("DINE_IN");

        // 归属校验：同桌旧游客会话、其他桌会话都不能查看/支付
        mockMvc.perform(get("/api/c/orders/" + orderNo).header("Authorization", "Bearer " + guestToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/pay").header("Authorization", "Bearer " + guestToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(get("/api/c/orders/" + orderNo).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/pay").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/cancel").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40301));

        // 同桌重新扫码并携带原会员令牌：沿用会员身份 2001
        mockMvc.perform(post("/api/c/scan").header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + qrOf("A01") + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(2001))
                .andExpect(jsonPath("$.data.member.phoneMask").value("138****1234"));

        // 会员本人支付成功：券核销，返回 PAID
        mockMvc.perform(post("/api/c/orders/" + orderNo + "/pay").header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.paidAmount").exists());
        verify(marketingFeignClient, times(1)).useCoupon(any());
        verify(payFeignClient, times(1)).mockPay(eq("P" + orderNo.substring(1)), any(PayApiDtos.MockPayReq.class));

        // 其他桌会话访问会员订单的接口全部 40301，且不改动订单数据
        mockMvc.perform(get("/api/c/orders/" + orderNo).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT status FROM trade_order WHERE order_no = ?", String.class, orderNo))
                .isEqualTo("PAID");
    }
}
