package com.restaurant.saas.supply.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.supply.controller.SupplyJson;
import com.restaurant.saas.api.supply.SupplyFeignClient.Booking;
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

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_supply?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplyServiceTest {


    @Autowired private JdbcTemplate jdbc;
    @MockBean private OrgFeignClient orgFeignClient;
    @MockBean private com.restaurant.saas.api.product.ProductFeignClient catalog;

    @BeforeEach
    void resetFixtures(){
        jdbc.update("DELETE FROM supply_booking");
        jdbc.update("DELETE FROM supply_recipe_version");
        jdbc.update("DELETE FROM prod_purchase_receipt");
        jdbc.update("DELETE FROM prod_purchase_line");
        jdbc.update("DELETE FROM prod_purchase");
        jdbc.update("DELETE FROM prod_material_flow");
        jdbc.update("DELETE FROM prod_recipe");
        jdbc.update("DELETE FROM prod_material_stock");
        jdbc.update("DELETE FROM prod_supplier");
        jdbc.update("DELETE FROM prod_material");
        doReturn(true).when(catalog).requireSupply(1,101);
        mockStore(101,1,1);
        mockStore(102,1,1);
        doReturn(Collections.singletonList(Collections.singletonMap("id",501L))).when(catalog).recipeProducts(1,101);
    }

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
        assertThat(supply.capacity(1,101)).containsEntry(501L,20);
        assertThat(supply.costs(1,101)).containsEntry(501L,"10.00");
        Booking req=new Booking();
        req.setTenantId(1L);
        req.setStoreId(101L);
        req.setBizNo("test-booking");
        req.setAllocations(Collections.singletonMap("501:0",21));
        assertThat(supply.reserve(req)).isEqualTo(501L);
        req.setAllocations(Collections.singletonMap("501:0",4));
        assertThat(supply.reserve(req)).isZero();
        assertThat(supply.reserve(req)).isZero();
        assertThat(materialBalance(101)).isEqualByComparingTo("4");
        assertThat(restock.plan(1,101,1).get(0).demand).isEqualByComparingTo("0.143");
        recipe.version=1L;
        assertThat(supply.capacity(1,101)).containsEntry(501L,16);
        part.qty=new BigDecimal("0.5");
        supply.recipe(all(),101,recipe);
        supply.restore(req);
        supply.restore(req);
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
        assertThat(restock.plan(1,101,1).get(0).demand).isEqualByComparingTo("0");
        assertThat(supply.flows(all(),101,null,null)).hasSize(3);
        req.setBizNo("cancel-before-reserve");
        supply.restore(req);
        assertThat(catchThrowableOfType(()->supply.reserve(req),BizException.class)).isNotNull();
        assertThat(materialBalance(101)).isEqualByComparingTo("5");
    }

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

}
