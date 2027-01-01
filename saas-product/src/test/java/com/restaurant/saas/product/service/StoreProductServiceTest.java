package com.restaurant.saas.product.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.InternalDtos;
import com.restaurant.saas.product.controller.SupplyJson;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdProduct;
import feign.FeignException;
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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 门店商品服务集成测试（真实 MySQL 测试库 + Flyway，Mock OrgFeignClient）：
 * 门店商品列表与缓存失效、改价（override 开关）、上下架、门店自建商品、库存查询/设置、
 * 库存预扣（全成功或全回滚）/回补/核销，以及组织服务查询与数据范围的异常归一。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/saas_product_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class StoreProductServiceTest {

    @Autowired private SalesMenuService salesMenus;
    @Autowired private SupplyService supply;
    @Autowired private PurchaseService purchases;
    @Autowired private SupplyJson supplyJson;
    @Autowired private RestockService restock;

    @Test
    void inventoryJsonRetainsFractionsInsteadOfRoundingToCents() {
        PurchaseService.Item item=new PurchaseService.Item();
        item.qty=new BigDecimal("0.125");
        item.price=new BigDecimal("2.123456");
        com.fasterxml.jackson.databind.JsonNode line=supplyJson.of(Collections.singletonList(item)).get(0);
        assertThat(line.get("qty").isNumber()).isTrue();
        assertThat(line.get("qty").decimalValue()).isEqualByComparingTo("0.125");
        assertThat(line.get("price").decimalValue()).isEqualByComparingTo("2.123456");
    }

    private PurchaseService.Request order(SupplyService.Movement m) {
        PurchaseService.Request r = new PurchaseService.Request();
        r.ref="TEST0001";
        r.supplier=m.supplier;
        r.due=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        r.version=0;
        PurchaseService.Item line = new PurchaseService.Item();
        line.material=m.material;
        line.price=new BigDecimal("55");
        line.qty=new BigDecimal("10");
        r.items=Collections.singletonList(line);
        return r;
    }

    private long submit(PurchaseService.Request r) {
        purchases.create(all(),101,r);
        return ((Number)purchases.orders(all(),101,null,"PENDING").get(0).get("id")).longValue();
    }

    @Test
    void purchaseOnlyAddsActualReceiptsAtAgreedCost() {
        SupplyService.Movement m=prepareMaterial();
        PurchaseService.Request r=order(m);
        m.kind="MIN"; m.qty=new BigDecimal("18"); m.revision=1L;
        supply.move(all(),101,m);
        long id=submit(r);
        assertThat(catchThrowableOfType(()->submit(r),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        RestockService.Row plan=restock.plan(1,101,1).get(0);
        assertThat(plan.pending).isEqualByComparingTo("10");
        assertThat(plan.gap).isEqualByComparingTo("13");
        purchases.decide(all(),101,id,"approve",r);
        assertThat(restock.plan(1,101,1).get(0).gap).isEqualByComparingTo("3");
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
        r.items.get(0).qty=new BigDecimal("5");
        r.items.get(0).price=BigDecimal.ONE;
        r.version=1;
        purchases.receive(all(),101,id,r);
        assertThat(materialBalance(101)).isEqualByComparingTo("10");
        assertThat(restock.plan(1,101,1).get(0).avgCost).isEqualByComparingTo("47.5");
        assertThat(purchases.orders(all(),101,null,"PARTIAL")).hasSize(1);
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        r.version=2;
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        r.ref="BATCH002";
        purchases.receive(all(),101,id,r);
        assertThat(materialBalance(101)).isEqualByComparingTo("15");
        assertThat(purchases.orders(all(),101,null,"RECEIVED")).hasSize(1);
        assertThat(purchases.receipts(all(),101,id)).hasSize(2);
        assertThat(restock.plan(1,101,1).get(0).quotes.get(0).price).isEqualByComparingTo("55");
        assertThat(restock.tomorrow(1,101).toString()).contains("165.00");
    }

    @Test
    void purchaseCannotCrossScopeOrBypassReview() {
        SupplyService.Movement m=prepareMaterial();
        PurchaseService.Request r=order(m);
        long id=submit(r);
        UserContext local=ctx("STORE",null,Collections.singletonList(101L));
        assertThat(catchThrowableOfType(()->purchases.decide(local,101,id,"approve",r),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->purchases.orders(local,102,null,null),BizException.class)).isNotNull();
        assertThat(catchThrowableOfType(()->purchases.decide(all(),102,id,"approve",r),BizException.class)).isNotNull();
        assertThat(purchases.orders(all(),102,null,null)).isEmpty();
        UserContext other=all(); other.setTenantId(2L);
        assertThat(catchThrowableOfType(()->purchases.orders(other,101,null,null),BizException.class)).isNotNull();
        assertThat(restock.plan(2,101,1)).isEmpty();
        r.note="核对供应商";
        purchases.decide(all(),101,id,"reject",r);
        assertThat(purchases.orders(all(),101,null,"REJECTED")).hasSize(1);
        r.version=1;
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
    }

    @Test
    void overReceiptRollsBackEntireBatchAndCanCloseOutstanding() {
        SupplyService.Movement m=prepareMaterial();
        PurchaseService.Request r=order(m);
        long id=submit(r);
        purchases.decide(all(),101,id,"approve",r);
        r.version=1;
        PurchaseService.Item wrong=new PurchaseService.Item();
        wrong.material=m.material+1; wrong.qty=BigDecimal.ONE;
        r.items=Arrays.asList(r.items.get(0),wrong);
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
        assertThat(purchases.receipts(all(),101,id)).isEmpty();
        r.items=Collections.singletonList(r.items.get(0));
        r.items.get(0).qty=new BigDecimal("11");
        assertThat(catchThrowableOfType(()->purchases.receive(all(),101,id,r),BizException.class)).isNotNull();
        r.items.get(0).qty=BigDecimal.ONE;
        purchases.receive(all(),101,id,r);
        r.version=2; r.note="供应商余货无法配送";
        purchases.decide(all(),101,id,"close",r);
        assertThat(materialBalance(101)).isEqualByComparingTo("6");
        assertThat(restock.plan(1,101,1).get(0).incoming).isEqualByComparingTo("0");
        assertThat(purchases.orders(all(),101,null,"CLOSED")).hasSize(1);
    }

    @Test
    void concurrentReceiptsUseSameVersionOnlyOnce() throws Exception {
        PurchaseService.Request r=order(prepareMaterial());
        long id=submit(r);
        purchases.decide(all(),101,id,"approve",r);
        r.version=1;
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> receive=()->{
                try { purchases.receive(all(),101,id,r); return 1; }
                catch (BizException e) { return 0; }
            };
            java.util.concurrent.Future<Integer> first=pool.submit(receive), second=pool.submit(receive);
            assertThat(first.get()+second.get()).isEqualTo(1);
            assertThat(materialBalance(101)).isEqualByComparingTo("15");
            assertThat(purchases.receipts(all(),101,id)).hasSize(1);
        } finally { pool.shutdownNow(); }
    }

    private SupplyService.Movement prepareMaterial() {
        SupplyService.Catalog r=new SupplyService.Catalog();
        r.name="采购商";
        supply.catalog(all(),true,r);
        r.name="牛肉";
        r.unit="千克";
        supply.catalog(all(),false,r);
        SupplyService.Movement m=new SupplyService.Movement();
        m.material=jdbc.queryForObject("SELECT id FROM prod_material",Long.class);
        m.supplier=jdbc.queryForObject("SELECT id FROM prod_supplier",Long.class);
        m.kind="BUY";
        m.qty=new BigDecimal("5");
        m.price=new BigDecimal("40");
        m.ref="BUY-001";
        supply.move(all(),101,m);
        return m;
    }

    private BigDecimal materialBalance(long store){
        return jdbc.queryForObject("SELECT qty FROM prod_material_stock WHERE store_id=?",BigDecimal.class,store);
    }

    @Test
    void purchaseAndTransferAreAtomic(){
        SupplyService.Movement m=prepareMaterial();
        assertThat(catchThrowableOfType(()->supply.move(all(),101,m),BizException.class)).isNotNull();
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
        m.ref="BUY-002";
        m.price=new BigDecimal("60");
        supply.move(all(),101,m);
        assertThat(supply.overview(all(),101).get("materials").toString()).contains("50.000000");
        m.kind="TRANSFER";
        m.ref="TRANSFER-001";
        m.target=102L;
        m.qty=new BigDecimal("2.5");
        UserContext local=ctx("STORE",null,Collections.singletonList(101L));
        assertThat(catchThrowableOfType(()->supply.move(local,101,m),BizException.class)).isNotNull();
        supply.move(all(),101,m);
        assertThat(materialBalance(101)).isEqualByComparingTo("7.5");
        assertThat(materialBalance(102)).isEqualByComparingTo("2.5");
        assertThat(supply.flows(all(),102,null,m.material)).hasSize(1);
        assertThat(catchThrowableOfType(()->supply.move(all(),101,m),BizException.class)).isNotNull();
        assertThat(materialBalance(102)).isEqualByComparingTo("2.5");
    }

    @Test
    void staleCountAndWasteCannotOverwriteStock(){
        SupplyService.Movement m=prepareMaterial();
        m.kind="COUNT";
        m.qty=new BigDecimal("2.25");
        m.ref="COUNT-001";
        m.note="月末盘点";
        m.revision=0L;
        assertThat(catchThrowableOfType(()->supply.move(all(),101,m),BizException.class)).isNotNull();
        m.revision=1L;
        supply.move(all(),101,m);
        m.kind="WASTE";
        m.qty=new BigDecimal("3");
        assertThat(catchThrowableOfType(()->supply.move(all(),101,m),BizException.class)).isNotNull();
        assertThat(materialBalance(101)).isEqualByComparingTo("2.25");
        assertThat(catchThrowableOfType(()->supply.overview(ctx("STORE",null,Collections.singletonList(102L)),101),BizException.class)).isNotNull();
    }

    @Test
    void recipeReservationAndRestoreUseOriginalConsumption(){
        SupplyService.Movement m=prepareMaterial();
        SupplyService.Recipe recipe=new SupplyService.Recipe();
        recipe.product=501L;
        recipe.version=0L;
        SupplyService.Part part=new SupplyService.Part();
        part.material=m.material;
        part.qty=new BigDecimal("0.25");
        recipe.parts=Collections.singletonList(part);
        supply.recipe(all(),101,recipe);
        assertThat(storeProductService.menu(1L,101L).getCategories().get(0).getProducts().get(0).getStock()).isEqualTo(20);
        assertThat(productService.resolveBatchItem(1L,101L,item(501L,1)).getCostPrice()).isEqualByComparingTo("10");
        assertThat(storeProductService.reserve(stockOp(1L,101L,item(501L,21))).getSuccess()).isFalse();
        assertThat(stockOf(101,501)).isEqualTo(100);
        InternalDtos.StockOpReq req=stockOp(1L,101L,item(501L,4));
        assertThat(storeProductService.reserve(req).getSuccess()).isTrue();
        assertThat(storeProductService.reserve(req).getSuccess()).isTrue();
        assertThat(materialBalance(101)).isEqualByComparingTo("4");
        assertThat(restock.plan(1,101,1).get(0).demand).isEqualByComparingTo("0.143");
        recipe.version=1L;
        assertThat(supply.capacity(1,101)).containsEntry(501L,16);
        part.qty=new BigDecimal("0.5");
        supply.recipe(all(),101,recipe);
        assertThat(storeProductService.release(req).getSuccess()).isTrue();
        assertThat(storeProductService.release(req).getSuccess()).isTrue();
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
        assertThat(restock.plan(1,101,1).get(0).demand).isEqualByComparingTo("0");
        assertThat(supply.flows(all(),101,null,null)).hasSize(3);
    }

    @Test
    void scheduledMenuUsesOnePriceAcrossDisplayAndQuote() {
        doReturn(Arrays.asList(storeDto(101,1,1),storeDto(102,1,1)))
                .when(orgFeignClient).listStores(Arrays.asList(101L,102L),null);
        SalesMenuService.Menu m=new SalesMenuService.Menu();
        m.stores=Arrays.asList(101L,102L);
        m.products=Arrays.asList(501L,502L);
        m.days=Arrays.asList(1,2,3,4,5,6,7);
        m.enabled=true;
        m.name="扫码午餐";
        m.channel="DINE_IN";
        m.percent=90;
        salesMenus.save(all(),m);
        ProductApiDtos.MenuCategory c=storeProductService.menu(1L,101L).getCategories().get(0);
        assertThat(c.getName()).isEqualTo(m.name);
        InternalDtos.PriceBatchReq quote=new InternalDtos.PriceBatchReq();
        quote.setStoreId(101L);
        quote.setTenantId(1L);
        InternalDtos.ItemReq item=new InternalDtos.ItemReq();
        item.setProductId(502L);
        item.setQty(1);
        quote.setItems(Collections.singletonList(item));
        assertThat(productService.priceBatch(quote).get(0).getEffectivePrice()).isEqualByComparingTo("12");
        quote.setDineIn(true);
        assertThat(productService.priceBatch(quote).get(0).getEffectivePrice()).isEqualByComparingTo("10.80");
        assertThat(c.getProducts().stream().filter(p->p.getProductId()==502L).findFirst().get().getPrice()).isEqualByComparingTo("10.80");
        item.setProductId(501L);
        assertThat(productService.priceBatch(quote).get(0).getEffectivePrice()).isEqualByComparingTo("28");
        quote.setStoreId(102L);
        assertThat(productService.priceBatch(quote).get(0).getEffectivePrice()).isEqualByComparingTo("28.80");
        m.enabled=false;
        salesMenus.save(all(),m);
        assertThat(salesMenus.history(all(),m.id)).hasSize(2);
        assertThat(productService.priceBatch(quote).get(0).getEffectivePrice()).isEqualByComparingTo("32");
        m.version=1;
        assertThat(catchThrowableOfType(()->salesMenus.save(all(),m),BizException.class)).isNotNull();
    }

    @Test
    void midnightMenuUsesOpeningDayAndEndIsExclusive() {
        SalesMenuService.Menu m=new SalesMenuService.Menu();
        m.days=Collections.singletonList(1);
        m.start="22:00";
        m.end="02:00";
        m.fromDate=m.toDate="2026-12-28";
        assertThat(m.active(java.time.LocalDateTime.parse("2026-12-29T01:59"))).isTrue();
        assertThat(m.active(java.time.LocalDateTime.parse("2026-12-29T02:00"))).isFalse();
        assertThat(m.active(java.time.LocalDateTime.parse("2026-12-29T22:00"))).isFalse();
    }

    @Autowired
    private StoreProductService storeProductService;
    @Autowired
    private ProductService productService;
    @Autowired
    private OrgStoreLookupService orgLookup;
    @Autowired
    private ProductCache productCache;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private OrgFeignClient orgFeignClient;

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM prod_purchase_receipt");
        jdbc.update("DELETE FROM prod_purchase_line");
        jdbc.update("DELETE FROM prod_purchase");
        jdbc.update("DELETE FROM prod_material_flow");
        jdbc.update("DELETE FROM prod_recipe");
        jdbc.update("DELETE FROM prod_material_stock");
        jdbc.update("DELETE FROM prod_supplier");
        jdbc.update("DELETE FROM prod_material");
        jdbc.update("DELETE FROM prod_store_variant");
        jdbc.update("DELETE FROM prod_stock_booking");
        jdbc.update("DELETE FROM prod_sales_menu");
        jdbc.update("DELETE FROM prod_sku");
        jdbc.update("DELETE FROM prod_product_store");
        jdbc.update("DELETE FROM prod_product");
        jdbc.update("DELETE FROM prod_category");
        jdbc.update("ALTER TABLE prod_category AUTO_INCREMENT = 100");
        jdbc.update("ALTER TABLE prod_product AUTO_INCREMENT = 1000");
        jdbc.update("ALTER TABLE prod_sku AUTO_INCREMENT = 1000");
        jdbc.update("ALTER TABLE prod_product_store AUTO_INCREMENT = 1000");
        jdbc.update("INSERT INTO prod_category (id, tenant_id, parent_id, name, sort, status) VALUES "
                + "(1,1,0,'招牌面食',1,1),(2,1,0,'饮品',2,1)");
        jdbc.update("INSERT INTO prod_product (id, tenant_id, source, store_id, category_id, name, spec, unit, suggest_price, join_member_discount, status) VALUES "
                + "(501,1,'CHAIN',0,1,'招牌牛肉面','大份','份',32.00,1,1),"
                + "(502,1,'CHAIN',0,2,'古法酸梅汤','400ml','杯',12.00,0,1),"
                + "(503,1,'STORE',101,2,'本店限定酸梅汤','400ml','杯',10.00,0,1)");
        jdbc.update("INSERT INTO prod_product_store (tenant_id, store_id, product_id, sale_price, price_override, status, stock) VALUES "
                + "(1,101,501,28.00,1,1,100),"
                + "(1,102,501,32.00,0,1,80),"
                + "(1,101,502,12.00,0,1,200),"
                + "(1,102,502,12.00,0,1,200),"
                + "(1,101,503,10.00,0,1,50)");
        productCache.evictTenant(1L);
        productCache.evictTenant(2L);
        mockStore(101, 1, 1);
        mockStore(102, 1, 1);
    }

    // ===================== 工具 =====================

    private UserContext ctx(String scope, Long brandId, List<Long> storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(1L);
        c.setUserId(9001L);
        c.setDataScope(scope);
        c.setBrandId(brandId);
        c.setStoreIds(storeIds);
        return c;
    }

    private UserContext all() {
        return ctx("ALL", 0L, null);
    }

    private static OrgStoreDTO storeDto(long id, long tenantId, long brandId) {
        OrgStoreDTO dto = new OrgStoreDTO();
        dto.setId(id);
        dto.setTenantId(tenantId);
        dto.setBrandId(brandId);
        dto.setCode("C" + id);
        dto.setName("门店" + id);
        dto.setStatus(1);
        return dto;
    }

    private void mockStore(long id, long tenantId, long brandId) {
        doReturn(storeDto(id, tenantId, brandId)).when(orgFeignClient).getStore(id);
    }

    private InternalDtos.ItemReq item(Long productId, Integer qty) {
        InternalDtos.ItemReq r = new InternalDtos.ItemReq();
        r.setProductId(productId);
        r.setQty(qty);
        return r;
    }

    private InternalDtos.StockOpReq stockOp(Long tenantId, Long storeId, InternalDtos.ItemReq... items) {
        InternalDtos.StockOpReq r = new InternalDtos.StockOpReq();
        r.setBizNo(java.util.UUID.randomUUID().toString());
        r.setTenantId(tenantId);
        r.setStoreId(storeId);
        r.setItems(new ArrayList<>(Arrays.asList(items)));
        return r;
    }

    private int stockOf(long storeId, long productId) {
        Integer s = jdbc.queryForObject("SELECT stock FROM prod_product_store WHERE store_id = ? AND product_id = ?",
                Integer.class, storeId, productId);
        return s == null ? -1 : s;
    }

    private ProductDtos.StoreProductVO find(List<ProductDtos.StoreProductVO> list, long productId) {
        for (ProductDtos.StoreProductVO vo : list) if (vo.getProductId().equals(productId)) return vo;
        throw new IllegalStateException("not found " + productId);
    }

    // ===================== 列表 / 改价 / 上下架 / 自建 =====================

    @Test
    @DisplayName("门店商品列表：覆盖价/建议价来源与字段、关键字/分类/状态筛选、上下架后缓存失效、数据范围校验")
    void listFiltersAndCacheInvalidation() {
        List<ProductDtos.StoreProductVO> list = storeProductService.list(all(), 101L, null, null, null);
        assertThat(list).extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(503L, 502L, 501L);

        ProductDtos.StoreProductVO p501 = find(list, 501L);
        assertThat(p501.getProductName()).isEqualTo("招牌牛肉面");
        assertThat(p501.getSource()).isEqualTo("CHAIN");
        assertThat(p501.getSalePrice()).isEqualByComparingTo("28.00");
        assertThat(p501.getPriceOverride()).isTrue();
        assertThat(p501.getEffectivePrice()).isEqualByComparingTo("28.00");
        assertThat(p501.getPriceSource()).isEqualTo("OVERRIDE");
        assertThat(p501.getStock()).isEqualTo(100);
        assertThat(p501.getJoinMemberDiscount()).isTrue();
        assertThat(p501.getStoreStatus()).isEqualTo(1);
        assertThat(p501.getProductStatus()).isEqualTo(1);
        assertThat(p501.getCategoryId()).isEqualTo(1L);

        ProductDtos.StoreProductVO p502 = find(list, 502L);
        assertThat(p502.getPriceOverride()).isFalse();
        assertThat(p502.getEffectivePrice()).isEqualByComparingTo("12.00");
        assertThat(p502.getPriceSource()).isEqualTo("SUGGEST");
        assertThat(p502.getJoinMemberDiscount()).isFalse();
        ProductDtos.StoreProductVO p503 = find(list, 503L);
        assertThat(p503.getSource()).isEqualTo("STORE");
        assertThat(p503.getEffectivePrice()).isEqualByComparingTo("10.00");
        assertThat(p503.getStock()).isEqualTo(50);

        assertThat(storeProductService.list(all(), 101L, "牛肉", null, null))
                .extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(501L);
        assertThat(storeProductService.list(all(), 101L, "酸梅", null, null))
                .extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(503L, 502L);
        assertThat(storeProductService.list(all(), 101L, null, 2L, null))
                .extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(503L, 502L);
        assertThat(storeProductService.list(all(), 101L, null, null, 0)).isEmpty();

        // 上下架后缓存失效：501 在 101 下架 → 列表与状态筛选立即反映
        ProductDtos.StatusReq off = new ProductDtos.StatusReq();
        off.setStatus(0);
        storeProductService.updateStatus(all(), 101L, 501L, off);
        List<ProductDtos.StoreProductVO> after = storeProductService.list(all(), 101L, null, null, null);
        assertThat(find(after, 501L).getStoreStatus()).isZero();
        assertThat(storeProductService.list(all(), 101L, null, null, 0))
                .extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(501L);
        assertThat(storeProductService.list(all(), 101L, null, null, 1))
                .extracting(ProductDtos.StoreProductVO::getProductId).containsExactly(503L, 502L);

        // 数据范围
        BizException eScope = catchThrowableOfType(
                () -> storeProductService.list(ctx("STORE", 0L, Collections.singletonList(102L)), 101L, null, null, null), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eScope.getMessage()).isEqualTo("超出数据范围");
        doReturn(null).when(orgFeignClient).getStore(999L);
        BizException eMissing = catchThrowableOfType(() -> storeProductService.list(all(), 999L, null, null, null), BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eMissing.getMessage()).isEqualTo("门店不存在: 999");
    }

    @Test
    @DisplayName("门店改价：override=true 覆盖生效价，false/null 保留售价但不参与计算；参数/未铺货/越权校验")
    void updatePriceOverrideAndValidation() {
        ProductDtos.PriceReq req = new ProductDtos.PriceReq();
        req.setSalePrice(new BigDecimal("9.9"));
        req.setOverride(true);
        ProductDtos.StoreProductVO on = storeProductService.updatePrice(all(), 101L, 502L, req);
        assertThat(on.getSalePrice()).isEqualByComparingTo("9.90");
        assertThat(on.getPriceOverride()).isTrue();
        assertThat(on.getEffectivePrice()).isEqualByComparingTo("9.90");
        assertThat(on.getPriceSource()).isEqualTo("OVERRIDE");

        ProductDtos.PriceReq offReq = new ProductDtos.PriceReq();
        offReq.setSalePrice(new BigDecimal("11.50"));
        offReq.setOverride(false);
        ProductDtos.StoreProductVO off = storeProductService.updatePrice(all(), 101L, 502L, offReq);
        assertThat(off.getSalePrice()).isEqualByComparingTo("11.50");
        assertThat(off.getPriceOverride()).isFalse();
        assertThat(off.getEffectivePrice()).isEqualByComparingTo("12.00");
        assertThat(off.getPriceSource()).isEqualTo("SUGGEST");

        BizException eNullReq = catchThrowableOfType(() -> storeProductService.updatePrice(all(), 101L, 502L, null), BizException.class);
        assertThat(eNullReq.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eNullReq.getMessage()).isEqualTo("salePrice 不能为空且不能为负");
        ProductDtos.PriceReq nullPrice = new ProductDtos.PriceReq();
        BizException eNullPrice = catchThrowableOfType(() -> storeProductService.updatePrice(all(), 101L, 502L, nullPrice), BizException.class);
        assertThat(eNullPrice.getMessage()).isEqualTo("salePrice 不能为空且不能为负");
        ProductDtos.PriceReq neg = new ProductDtos.PriceReq();
        neg.setSalePrice(new BigDecimal("-0.01"));
        BizException eNeg = catchThrowableOfType(() -> storeProductService.updatePrice(all(), 101L, 502L, neg), BizException.class);
        assertThat(eNeg.getMessage()).isEqualTo("salePrice 不能为空且不能为负");
        ProductDtos.PriceReq scale = new ProductDtos.PriceReq();
        scale.setSalePrice(new BigDecimal("9.999"));
        BizException eScale = catchThrowableOfType(() -> storeProductService.updatePrice(all(), 101L, 502L, scale), BizException.class);
        assertThat(eScale.getMessage()).isEqualTo("salePrice 最多两位小数");

        // 未铺货：新建商品未下发到 101
        ProductDtos.ProductReq pr = new ProductDtos.ProductReq();
        pr.setName("未铺货新品");
        pr.setSuggestPrice(new BigDecimal("8.00"));
        ProdProduct created = productService.create(all(), pr).getProduct();
        BizException eNotListed = catchThrowableOfType(() -> storeProductService.updatePrice(all(), 101L, created.getId(), req), BizException.class);
        assertThat(eNotListed.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eNotListed.getMessage()).isEqualTo("门店未铺货该商品");

        // 品牌管理员跨品牌改价
        BizException eBrand = catchThrowableOfType(
                () -> storeProductService.updatePrice(ctx("BRAND", 2L, null), 101L, 502L, req), BizException.class);
        assertThat(eBrand.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("门店上下架与自建商品：状态 0/1 校验、未铺货 404、自建落库 STORE（自动铺货、默认价、SKU）、校验失败回滚")
    void updateStatusAndCreateSelf() {
        BizException eInvalid = catchThrowableOfType(() -> storeProductService.updateStatus(all(), 101L, 501L, null), BizException.class);
        assertThat(eInvalid.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eInvalid.getMessage()).isEqualTo("status 仅支持 0/1");
        ProductDtos.StatusReq bad = new ProductDtos.StatusReq();
        bad.setStatus(2);
        BizException eInvalid2 = catchThrowableOfType(() -> storeProductService.updateStatus(all(), 101L, 501L, bad), BizException.class);
        assertThat(eInvalid2.getMessage()).isEqualTo("status 仅支持 0/1");

        ProductDtos.StatusReq off = new ProductDtos.StatusReq();
        off.setStatus(0);
        ProductDtos.StoreProductVO vo = storeProductService.updateStatus(all(), 101L, 501L, off);
        assertThat(vo.getStoreStatus()).isZero();

        BizException eNotListed = catchThrowableOfType(() -> storeProductService.updateStatus(all(), 102L, 503L, off), BizException.class);
        assertThat(eNotListed.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eNotListed.getMessage()).isEqualTo("门店未铺货该商品");
        BizException eScope = catchThrowableOfType(
                () -> storeProductService.updateStatus(ctx("STORE", 0L, Collections.singletonList(102L)), 101L, 501L, off), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // 自建商品
        ProductDtos.ProductReq selfReq = new ProductDtos.ProductReq();
        selfReq.setName(" 门店限定奶茶 ");
        selfReq.setSuggestPrice(new BigDecimal("15.5"));
        selfReq.setCategoryId(2L);
        ProductDtos.SkuReq s1 = new ProductDtos.SkuReq();
        s1.setName("大杯");
        s1.setPrice(new BigDecimal("18"));
        s1.setSort(1);
        ProductDtos.SkuReq s2 = new ProductDtos.SkuReq();
        s2.setName("中杯");
        s2.setPrice(new BigDecimal("15"));
        s2.setSort(0);
        selfReq.setSkus(Arrays.asList(s1, s2));
        ProductDtos.StoreProductVO self = storeProductService.createSelf(all(), 101L, selfReq);
        assertThat(self.getProductName()).isEqualTo("门店限定奶茶");
        assertThat(self.getSource()).isEqualTo("STORE");
        assertThat(self.getSalePrice()).isEqualByComparingTo("15.50");
        assertThat(self.getPriceOverride()).isFalse();
        // 自建商品带 SKU，未覆盖时生效价取最低 SKU 价（中杯 15.00），而非建议价 15.50
        assertThat(self.getEffectivePrice()).isEqualByComparingTo("15.00");
        assertThat(self.getPriceSource()).isEqualTo("SKU");
        assertThat(self.getStoreStatus()).isEqualTo(1);
        assertThat(self.getStock()).isZero();
        assertThat(self.getJoinMemberDiscount()).isTrue();
        Long newPid = self.getProductId();
        assertThat(jdbc.queryForObject("SELECT store_id FROM prod_product WHERE id = ?", Long.class, newPid)).isEqualTo(101L);
        assertThat(jdbc.queryForObject("SELECT source FROM prod_product WHERE id = ?", String.class, newPid)).isEqualTo("STORE");
        List<ProductDtos.StoreProductVO> list = storeProductService.list(all(), 101L, null, null, null);
        assertThat(list.get(0).getProductId()).isEqualTo(newPid);
        assertThat(productService.detail(all(), newPid).getSkus()).extracting(s -> s.getName()).containsExactly("中杯", "大杯");

        int productCount = jdbc.queryForObject("SELECT COUNT(*) FROM prod_product", Integer.class);
        selfReq.setName("店长自建");
        ProductDtos.StoreProductVO local = storeProductService.createSelf(
                ctx("STORE",0L,Collections.singletonList(101L)),101L,selfReq);
        assertThat(local.getSource()).isEqualTo("STORE");
        assertThat(storeProductService.list(all(),102L,"店长自建",null,null)).isEmpty();
        productCount++;
        BizException eBrandSelf = catchThrowableOfType(
                () -> storeProductService.createSelf(ctx("BRAND", 1L, null), 101L, selfReq), BizException.class);
        assertThat(eBrandSelf.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_product", Integer.class)).isEqualTo(productCount);

        BizException eSelfScope = catchThrowableOfType(
                () -> storeProductService.createSelf(ctx("STORE", 0L, Collections.singletonList(102L)), 101L, selfReq), BizException.class);
        assertThat(eSelfScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_product", Integer.class)).isEqualTo(productCount);
        ProductDtos.ProductReq badReq = new ProductDtos.ProductReq();
        badReq.setName(" ");
        badReq.setSuggestPrice(new BigDecimal("9.9"));
        BizException eBad = catchThrowableOfType(() -> storeProductService.createSelf(all(), 101L, badReq), BizException.class);
        assertThat(eBad.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_product", Integer.class)).isEqualTo(productCount);
    }

    // ===================== 库存 =====================

    @Test
    @DisplayName("库存查询/设置：默认 SKU 0、负数/空值校验、未铺货 404；设置后立即可查")
    void stockGetAndSet() {
        ProductDtos.StockVO vo = storeProductService.getStock(all(), 101L, 501L, null);
        assertThat(vo.getStoreId()).isEqualTo(101L);
        assertThat(vo.getProductId()).isEqualTo(501L);
        assertThat(vo.getSkuId()).isZero();
        assertThat(vo.getStock()).isEqualTo(100);
        assertThat(storeProductService.getStock(all(), 101L, 501L, 55L).getSkuId()).isEqualTo(55L);

        ProductDtos.StockReq req = new ProductDtos.StockReq();
        req.setStock(30);
        ProductDtos.StockVO set = storeProductService.setStock(all(), 101L, 501L, null, req);
        assertThat(set.getStock()).isEqualTo(30);
        assertThat(storeProductService.getStock(all(), 101L, 501L, null).getStock()).isEqualTo(30);

        BizException eNull = catchThrowableOfType(() -> storeProductService.setStock(all(), 101L, 501L, null, null), BizException.class);
        assertThat(eNull.getMessage()).isEqualTo("stock 不能为空且不能为负");
        ProductDtos.StockReq neg = new ProductDtos.StockReq();
        neg.setStock(-1);
        BizException eNeg = catchThrowableOfType(() -> storeProductService.setStock(all(), 101L, 501L, null, neg), BizException.class);
        assertThat(eNeg.getMessage()).isEqualTo("stock 不能为空且不能为负");
        ProductDtos.StockReq nullStock = new ProductDtos.StockReq();
        BizException eNullStock = catchThrowableOfType(() -> storeProductService.setStock(all(), 101L, 501L, null, nullStock), BizException.class);
        assertThat(eNullStock.getMessage()).isEqualTo("stock 不能为空且不能为负");

        BizException eNotListed = catchThrowableOfType(() -> storeProductService.setStock(all(), 102L, 503L, null, req), BizException.class);
        assertThat(eNotListed.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eGetMissing = catchThrowableOfType(() -> storeProductService.getStock(all(), 101L, 88888L, null), BizException.class);
        assertThat(eGetMissing.getMessage()).isEqualTo("门店未铺货该商品");
        BizException eScope = catchThrowableOfType(
                () -> storeProductService.setStock(ctx("STORE", 0L, Collections.singletonList(102L)), 101L, 501L, null, req), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("库存预扣：全成功扣减；任一不足整体回滚并返回失败项；未铺货/参数非法；库存视图缓存同步失效")
    void reserveAllOrNothing() {
        InternalDtos.StockOpVO ok = storeProductService.reserve(stockOp(1L, 101L, item(501L, 5), item(502L, 3)));
        assertThat(ok.getSuccess()).isTrue();
        assertThat(ok.getFailed()).isEmpty();
        assertThat(stockOf(101, 501)).isEqualTo(95);
        assertThat(stockOf(101, 502)).isEqualTo(197);
        // 缓存已失效，列表读到最新库存
        List<ProductDtos.StoreProductVO> list = storeProductService.list(all(), 101L, null, null, null);
        assertThat(find(list, 501L).getStock()).isEqualTo(95);
        assertThat(find(list, 502L).getStock()).isEqualTo(197);

        // 502 库存 197 不足 999 → 失败，且 501 已扣的 1 件回滚
        InternalDtos.StockOpVO fail = storeProductService.reserve(stockOp(1L, 101L, item(501L, 1), item(502L, 999)));
        assertThat(fail.getSuccess()).isFalse();
        assertThat(fail.getFailed()).hasSize(1);
        assertThat(fail.getFailed().get(0).getId()).isEqualTo(502L);
        assertThat(fail.getFailed().get(0).getReason()).isEqualTo("库存不足或未铺货");
        assertThat(stockOf(101, 501)).isEqualTo(95);
        assertThat(stockOf(101, 502)).isEqualTo(197);

        InternalDtos.StockOpVO notListed = storeProductService.reserve(stockOp(1L, 101L, item(88888L, 1)));
        assertThat(notListed.getSuccess()).isFalse();
        assertThat(notListed.getFailed().get(0).getId()).isEqualTo(88888L);

        BizException eNull = catchThrowableOfType(() -> storeProductService.reserve(null), BizException.class);
        assertThat(eNull.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eNull.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        BizException eNoTenant = catchThrowableOfType(() -> storeProductService.reserve(stockOp(null, 101L, item(501L, 1))), BizException.class);
        assertThat(eNoTenant.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        BizException eNoStore = catchThrowableOfType(() -> storeProductService.reserve(stockOp(1L, null, item(501L, 1))), BizException.class);
        assertThat(eNoStore.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        InternalDtos.StockOpReq empty = stockOp(1L, 101L);
        BizException eEmpty = catchThrowableOfType(() -> storeProductService.reserve(empty), BizException.class);
        assertThat(eEmpty.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        for (InternalDtos.ItemReq bad : Arrays.asList(item(501L, 0), item(501L, 1000), item(null, 1), item(501L, null))) {
            BizException e = catchThrowableOfType(() -> storeProductService.reserve(stockOp(1L, 101L, bad)), BizException.class);
            assertThat(e.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
            assertThat(e.getMessage()).isEqualTo("items 中 productId/qty 非法");
        }
        // 跨租户门店：tenant 2 扣不到 tenant 1 的行
        InternalDtos.StockOpVO cross = storeProductService.reserve(stockOp(2L, 101L, item(501L, 1)));
        assertThat(cross.getSuccess()).isFalse();
        assertThat(stockOf(101, 501)).isEqualTo(95);
    }

    @Test
    @DisplayName("库存回补与核销：回补累加并逐项返回未铺货失败；核销不动库存但校验参数")
    void releaseAndSettle() {
        InternalDtos.StockOpVO partial = storeProductService.release(stockOp(1L, 101L, item(501L, 2), item(999L, 1)));
        assertThat(partial.getSuccess()).isFalse();
        assertThat(partial.getFailed()).hasSize(1);
        assertThat(partial.getFailed().get(0).getId()).isEqualTo(999L);
        assertThat(partial.getFailed().get(0).getReason()).isEqualTo("门店未铺货");
        assertThat(stockOf(101, 501)).isEqualTo(102);

        InternalDtos.StockOpVO released = storeProductService.release(stockOp(1L, 101L, item(501L, 3), item(502L, 1)));
        assertThat(released.getSuccess()).isTrue();
        assertThat(released.getFailed()).isEmpty();
        assertThat(stockOf(101, 501)).isEqualTo(105);
        assertThat(stockOf(101, 502)).isEqualTo(201);

        BizException eReleaseNull = catchThrowableOfType(() -> storeProductService.release(null), BizException.class);
        assertThat(eReleaseNull.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");

        InternalDtos.StockOpVO settled = storeProductService.settle(stockOp(1L, 101L, item(501L, 5)));
        assertThat(settled.getSuccess()).isTrue();
        assertThat(settled.getFailed()).isEmpty();
        assertThat(stockOf(101, 501)).isEqualTo(105);
        BizException eSettleBad = catchThrowableOfType(() -> storeProductService.settle(stockOp(1L, 101L, item(501L, -1))), BizException.class);
        assertThat(eSettleBad.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eSettleBad.getMessage()).isEqualTo("items 中 productId/qty 非法");
    }

    // ===================== C 端菜单 =====================

    @Test
    @DisplayName("C 端菜单：仅返回在售且上架商品，按启用分类排序分组；覆盖价/SKU 价、会员折扣、售罄、停用分类归入其他")
    void menuForCustomerScan() {
        jdbc.update("INSERT INTO prod_sku (id, tenant_id, product_id, name, price, status, sort) VALUES "
                + "(2001,1,501,'小份',26.00,1,1),(2002,1,501,'大份',30.00,1,2),(2003,1,503,'默认',10.00,0,1)");
        // 分类 2 停用；502 在 101 下架；503 库存为 0（仍在售但售罄）
        jdbc.update("UPDATE prod_category SET status = 0 WHERE id = 2");
        jdbc.update("UPDATE prod_product_store SET status = 0 WHERE store_id = 101 AND product_id = 502");
        jdbc.update("UPDATE prod_product_store SET stock = 0 WHERE store_id = 101 AND product_id = 503");
        productCache.evictTenant(1L);

        ProductApiDtos.MenuVO menu = storeProductService.menu(1L, 101L);
        assertThat(menu.getStoreId()).isEqualTo(101L);
        assertThat(menu.getCategories()).extracting(ProductApiDtos.MenuCategory::getId).containsExactly(1L, 0L);
        assertThat(menu.getCategories().get(0).getName()).isEqualTo("招牌面食");
        assertThat(menu.getCategories().get(1).getName()).isEqualTo("其他");

        ProductApiDtos.MenuProduct p501 = menu.getCategories().get(0).getProducts().get(0);
        assertThat(p501.getProductId()).isEqualTo(501L);
        assertThat(p501.getPrice()).isEqualByComparingTo("28.00");
        assertThat(p501.getMemberDiscount()).isTrue();
        assertThat(p501.getStock()).isEqualTo(100);
        assertThat(p501.getSoldOut()).isFalse();
        assertThat(p501.getSkus()).extracting(ProductApiDtos.MenuSku::getSkuId).containsExactly(2001L, 2002L);
        // 门店改价覆盖优先：SKU 价也用门店覆盖价 28.00
        assertThat(p501.getSkus()).extracting(ProductApiDtos.MenuSku::getPrice)
                .allMatch(pr -> pr.compareTo(new BigDecimal("28.00")) == 0);

        ProductApiDtos.MenuProduct p503 = menu.getCategories().get(1).getProducts().get(0);
        assertThat(p503.getProductId()).isEqualTo(503L);
        assertThat(p503.getSoldOut()).isTrue();
        assertThat(p503.getStock()).isZero();
        // 停用 SKU 不下发
        assertThat(p503.getSkus()).isEmpty();

        // 502 下架不出现在任何分类
        assertThat(menu.getCategories().stream().flatMap(c -> c.getProducts().stream())
                .map(ProductApiDtos.MenuProduct::getProductId)).doesNotContain(502L);

        // 门店停用 → 40001
        OrgStoreDTO off = storeDto(103, 1, 1);
        off.setStatus(0);
        doReturn(off).when(orgFeignClient).getStore(103L);
        BizException eOff = catchThrowableOfType(() -> storeProductService.menu(1L, 103L), BizException.class);
        assertThat(eOff.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eOff.getMessage()).contains("门店已停用");

        // 缺少参数 → 40001
        assertThat(catchThrowableOfType(() -> storeProductService.menu(null, 101L), BizException.class).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());
    }

    // ===================== 组织服务查询 =====================

    @Test
    @DisplayName("组织服务查询：租户不符/缺失/Feign 404 → 40401；Feign 5xx/未知异常 → 50301；数据范围 ALL/BRAND/STORE 校验；批量按租户过滤")
    void orgLookupBehavior() {
        OrgStoreDTO ok = orgLookup.requireStore(1L, 101L);
        assertThat(ok.getId()).isEqualTo(101L);

        doReturn(storeDto(201, 2, 11)).when(orgFeignClient).getStore(201L);
        BizException eCross = catchThrowableOfType(() -> orgLookup.requireStore(1L, 201L), BizException.class);
        assertThat(eCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eCross.getMessage()).isEqualTo("门店不存在: 201");

        doReturn(null).when(orgFeignClient).getStore(777L);
        BizException eNull = catchThrowableOfType(() -> orgLookup.requireStore(1L, 777L), BizException.class);
        assertThat(eNull.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        FeignException fe404 = mock(FeignException.class);
        when(fe404.status()).thenReturn(404);
        doThrow(fe404).when(orgFeignClient).getStore(404L);
        BizException eFeign404 = catchThrowableOfType(() -> orgLookup.requireStore(1L, 404L), BizException.class);
        assertThat(eFeign404.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eFeign404.getMessage()).isEqualTo("门店不存在: 404");

        FeignException fe500 = mock(FeignException.class);
        when(fe500.status()).thenReturn(500);
        doThrow(fe500).when(orgFeignClient).getStore(500L);
        BizException eFeign500 = catchThrowableOfType(() -> orgLookup.requireStore(1L, 500L), BizException.class);
        assertThat(eFeign500.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(eFeign500.getMessage()).isEqualTo("组织服务不可用");

        doThrow(new RuntimeException("boom")).when(orgFeignClient).getStore(501L);
        BizException eUnknown = catchThrowableOfType(() -> orgLookup.requireStore(1L, 501L), BizException.class);
        assertThat(eUnknown.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());

        // checkStoreAccess
        orgLookup.checkStoreAccess(all(), 101L);
        orgLookup.checkStoreAccess(ctx("BRAND", 1L, null), 101L);
        BizException eBrand = catchThrowableOfType(() -> orgLookup.checkStoreAccess(ctx("BRAND", 2L, null), 101L), BizException.class);
        assertThat(eBrand.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrand.getMessage()).isEqualTo("超出数据范围");
        orgLookup.checkStoreAccess(ctx("STORE", 0L, Collections.singletonList(101L)), 101L);
        BizException eStore = catchThrowableOfType(
                () -> orgLookup.checkStoreAccess(ctx("STORE", 0L, Collections.singletonList(102L)), 101L), BizException.class);
        assertThat(eStore.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eAllMissing = catchThrowableOfType(() -> orgLookup.checkStoreAccess(all(), 777L), BizException.class);
        assertThat(eAllMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        // listStoresByIds：按租户过滤，异常 50301
        List<OrgStoreDTO> raw = new ArrayList<>();
        raw.add(storeDto(101, 1, 1));
        raw.add(storeDto(201, 2, 11));
        raw.add(storeDto(102, 1, 1));
        doReturn(raw).when(orgFeignClient).listStores(anyList(), isNull());
        List<OrgStoreDTO> filtered = orgLookup.listStoresByIds(1L, Arrays.asList(101L, 201L, 102L));
        assertThat(filtered).extracting(OrgStoreDTO::getId).containsExactly(101L, 102L);
        doReturn(null).when(orgFeignClient).listStores(anyList(), isNull());
        assertThat(orgLookup.listStoresByIds(1L, Collections.singletonList(101L))).isEmpty();
        doThrow(new RuntimeException("org down")).when(orgFeignClient).listStores(anyList(), eq(null));
        BizException eListDown = catchThrowableOfType(() -> orgLookup.listStoresByIds(1L, Collections.singletonList(101L)), BizException.class);
        assertThat(eListDown.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(eListDown.getMessage()).isEqualTo("组织服务不可用");
    }

    @Test
    void releaseRetryDoesNotDoubleCreditEvenOnPartialFailure() {
        InternalDtos.StockOpReq op = stockOp(1L, 101L, item(501L, 2), item(501L, 3), item(999L, 1));
        int before = stockOf(101, 501);
        assertThat(storeProductService.release(op).getSuccess()).isFalse();
        assertThat(storeProductService.release(op).getSuccess()).isFalse();
        assertThat(stockOf(101, 501)).isEqualTo(before + 5);
    }

    @Test
    void recipeAndVariantUseOriginalInventoryAfterMenuEdit() {
        jdbc.update("INSERT INTO prod_sku (id,tenant_id,product_id,name,price,status,sort) VALUES "
                + "(2001,1,501,'大份',30,1,1),(2002,1,501,'小份',20,1,2)");
        ProductDtos.Variant variant = new ProductDtos.Variant();
        variant.setSkuId(2001L);
        variant.setStock(5);
        variant.setPrice(new BigDecimal("35.50"));
        storeProductService.updateVariant(all(), 101L, 501L, variant);
        ProductDtos.ProductReq req = new ProductDtos.ProductReq();
        req.setItemCode("N100");
        ProductApiDtos.MenuRules rules = new ProductApiDtos.MenuRules();
        ProductApiDtos.ChoiceGroup group = new ProductApiDtos.ChoiceGroup();
        group.setName("饮品");
        group.setKind("SET");
        group.setRequired(true);
        ProductApiDtos.Choice drink = new ProductApiDtos.Choice();
        drink.setProductId(502L);
        drink.setQty(2);
        drink.setName("酸梅汤");
        drink.setExtra(new BigDecimal("3.00"));
        group.getChoices().add(drink);
        rules.getGroups().add(group);
        req.setMenuRules(rules);
        productService.update(all(), 501L, req);
        ProductApiDtos.MenuProduct noodle = storeProductService.menu(1L,101L).getCategories().get(0).getProducts().get(0);
        assertThat(noodle.getMenuRules().getGroups()).hasSize(1);
        assertThat(noodle.getSkus().get(0).getPrice()).isEqualByComparingTo("35.50");
        assertThat(noodle.getSkus().get(1).getPrice()).isEqualByComparingTo("28");
        InternalDtos.ItemReq line = item(501L,2);
        line.setSkuId(2001L);
        assertThat(productService.resolveBatchItem(1L,101L,line).getSaleable()).isFalse();
        line.setChoices(Arrays.asList("饮品:酸梅汤", "饮品:酸梅汤"));
        assertThat(productService.resolveBatchItem(1L,101L,line).getSaleable()).isFalse();
        line.setChoices(Collections.singletonList("饮品:酸梅汤"));
        InternalDtos.PriceBatchItemVO quote = productService.resolveBatchItem(1L,101L,line);
        assertThat(quote.getEffectivePrice()).isEqualByComparingTo("38.50");
        assertThat(quote.getSpec()).contains("大份", "酸梅汤×2");
        InternalDtos.StockOpReq op = stockOp(1L,101L,line);
        assertThat(storeProductService.reserve(op).getSuccess()).isTrue();
        assertThat(storeProductService.reserve(op).getSuccess()).isTrue();
        assertThat(stockOf(101,501)).isEqualTo(100);
        assertThat(stockOf(101,502)).isEqualTo(196);
        assertThat(storeProductService.getStock(all(),101L,501L,2001L).getStock()).isEqualTo(3);
        assertThat(storeProductService.reserve(stockOp(1L,101L,line,line)).getSuccess()).isFalse();
        assertThat(stockOf(101,502)).isEqualTo(196);
        req.setMenuRules(new ProductApiDtos.MenuRules());
        productService.update(all(),501L,req);
        line.setChoices(null);
        assertThat(storeProductService.release(op).getSuccess()).isTrue();
        assertThat(storeProductService.release(op).getSuccess()).isTrue();
        assertThat(stockOf(101,502)).isEqualTo(200);
        assertThat(storeProductService.getStock(all(),101L,501L,2001L).getStock()).isEqualTo(5);
    }

    @Test
    void overnightAndInvalidComponents() {
        ProductApiDtos.MenuRules r = new ProductApiDtos.MenuRules();
        r.setStart("22:00");
        r.setEnd("02:00");
        assertThat(MenuPolicy.open(r, java.time.LocalTime.of(22,0))).isTrue();
        assertThat(MenuPolicy.open(r, java.time.LocalTime.of(1,59))).isTrue();
        assertThat(MenuPolicy.open(r, java.time.LocalTime.of(2,0))).isFalse();
        ProductDtos.ProductReq req = new ProductDtos.ProductReq();
        req.setMenuRules(r);
        ProductApiDtos.ChoiceGroup group = new ProductApiDtos.ChoiceGroup();
        group.setName("主食");
        group.setKind("SET");
        ProductApiDtos.Choice part = new ProductApiDtos.Choice();
        part.setName("主食");
        part.setProductId(501L);
        group.getChoices().add(part);
        r.getGroups().add(group);
        assertThat(catchThrowableOfType(() -> productService.update(all(),501L,req), BizException.class)).isNotNull();
    }

    @Test
    void storeOverridesSurviveChainChangesAndCanBeCleared() {
        ProductDtos.StoreSettings settings = new ProductDtos.StoreSettings();
        settings.setLocalName("本店招牌");
        settings.setLocalHours("22:00-03:00");
        UserContext manager = ctx("STORE",0L,Collections.singletonList(101L));
        storeProductService.saveSettings(manager,101L,501L,settings);
        jdbc.update("UPDATE prod_product SET name='总部新品' WHERE id=501");
        java.util.function.Function<Long,ProductDtos.StoreProductVO> read = store ->
                storeProductService.list(all(),store,null,null,null).stream()
                    .filter(p -> p.getProductId()==501L).findFirst().get();
        assertThat(read.apply(101L).getProductName()).isEqualTo("本店招牌");
        assertThat(read.apply(102L).getProductName()).isEqualTo("总部新品");
        settings.setLocalName("");
        settings.setLocalHours(null);
        storeProductService.saveSettings(manager,101L,501L,settings);
        assertThat(read.apply(101L).getProductName()).isEqualTo("总部新品");
        assertThat(read.apply(101L).getMenuRules().getStart()).isEqualTo("22:00");
        assertThat(catchThrowableOfType(() -> storeProductService.saveSettings(manager,102L,501L,settings),
                BizException.class)).isNotNull();
    }

    @Test
    void localCategoryOnlyChangesThisStoresMenu() {
        ProductDtos.StoreSettings settings = new ProductDtos.StoreSettings();
        settings.setLocalCategory("本店人气");
        storeProductService.saveSettings(all(),101L,501L,settings);
        assertThat(storeProductService.menu(1L,101L).getCategories())
                .extracting(ProductApiDtos.MenuCategory::getName).contains("本店人气");
        assertThat(storeProductService.menu(1L,102L).getCategories())
                .extracting(ProductApiDtos.MenuCategory::getName).doesNotContain("本店人气");
    }

    @Test
    void staleBulkAdjustmentRollsBackOtherProducts() {
        SalesMenuService.Adjustment a=new SalesMenuService.Adjustment(), b=new SalesMenuService.Adjustment();
        a.id=501L; a.before=new BigDecimal("32"); a.after=new BigDecimal("35");
        b.id=502L; b.before=new BigDecimal("15"); b.after=new BigDecimal("14");
        assertThat(catchThrowableOfType(()->salesMenus.adjust(all(),Arrays.asList(a,b)),BizException.class)).isNotNull();
        assertThat(productService.detail(all(),501L).getProduct().getSuggestPrice()).isEqualByComparingTo("32");
        b.before=new BigDecimal("12");
        salesMenus.adjust(all(),Arrays.asList(a,b));
        assertThat(productService.detail(all(),501L).getProduct().getSuggestPrice()).isEqualByComparingTo("35");
    }
}
