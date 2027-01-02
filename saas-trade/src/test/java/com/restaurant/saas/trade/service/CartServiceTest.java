package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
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
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * 购物车集成测试（CI 临时 MySQL 实例 + Flyway，Mock ProductFeignClient 批量算价）：
 * 加入/同商品合并数量（上限 99）、列表实时算价与小计、算价失败降级、改数量/删除/清空、租户隔离、参数校验。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_trade?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.trade.close-expired-enabled=false",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class CartServiceTest {

    private static final Long TENANT = 1L;
    private static final Long STORE = 101L;
    private static final Long MEMBER = 1001L;

    @Autowired
    private CartService cartService;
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
        jdbc.update("DELETE FROM trade_cart_item");
        when(productFeignClient.priceBatch(any())).thenAnswer(inv -> {
            ProductApiDtos.PriceBatchReq req = inv.getArgument(0);
            List<ProductApiDtos.PriceItem> out = new ArrayList<>();
            for (ProductApiDtos.Item it : req.getItems()) {
                ProductApiDtos.PriceItem p = new ProductApiDtos.PriceItem();
                p.setProductId(it.getProductId());
                p.setSkuId(it.getSkuId() == null ? 0L : it.getSkuId());
                p.setQty(it.getQty());
                if (it.getProductId() == 999999L) {
                    p.setReason("商品不存在");
                } else if (it.getProductId() == 1004L) {
                    p.setProductName("未铺货商品");
                    p.setReason("门店未铺货");
                } else if (it.getProductId() == 1005L) {
                    p.setProductName("已下架商品");
                    p.setEffectivePrice(new BigDecimal("12.00"));
                    p.setSaleable(false);
                    p.setReason("门店已下架");
                } else if (it.getProductId() == 1001L && it.getSkuId() != null && it.getSkuId() == 9999L) {
                    p.setProductName("招牌牛肉面");
                    p.setReason("规格不存在或已停售");
                } else if (it.getProductId() == 1001L) {
                    p.setProductName("招牌牛肉面");
                    p.setSpec("大份");
                    p.setUnit("份");
                    p.setEffectivePrice(new BigDecimal("28.50"));
                    p.setSaleable(true);
                } else if (it.getProductId() == 1002L) {
                    p.setProductName("古法酸梅汤");
                    p.setSpec("500ml");
                    p.setUnit("杯");
                    p.setEffectivePrice(new BigDecimal("8.00"));
                    p.setSaleable(true);
                } else {
                    p.setProductName("下架商品");
                    p.setEffectivePrice(new BigDecimal("10.00"));
                    p.setSaleable(false);
                }
                out.add(p);
            }
            return out;
        });
    }

    private static UserContext ctx(long tenantId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(1L);
        c.setDataScope("ALL");
        return c;
    }

    private static TradeDtos.CartAddReq addReq(Long storeId, Long productId, Integer qty) {
        TradeDtos.CartAddReq r = new TradeDtos.CartAddReq();
        r.setStoreId(storeId);
        r.setProductId(productId);
        r.setQty(qty);
        r.setMemberId(MEMBER);
        return r;
    }

    @Test
    @DisplayName("加入购物车：同商品同规格累加数量，上限 99")
    void addMergesQtyAndCapsAt99() {
        TradeDtos.CartVO v1 = cartService.add(ctx(TENANT), addReq(STORE, 1001L, 2));
        assertThat(v1.getItems()).hasSize(1);
        assertThat(v1.getTotalQty()).isEqualTo(2);

        TradeDtos.CartVO v2 = cartService.add(ctx(TENANT), addReq(STORE, 1001L, 3));
        assertThat(v2.getItems()).hasSize(1);
        assertThat(v2.getItems().get(0).getQty()).isEqualTo(5);

        TradeDtos.CartVO v3 = cartService.add(ctx(TENANT), addReq(STORE, 1001L, 99));
        assertThat(v3.getItems().get(0).getQty()).isEqualTo(99);
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM trade_cart_item", Integer.class);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    @DisplayName("列表实时算价：名称/规格/生效价/小计/合计/可售标记")
    void listEnrichesPriceAndTotals() {
        cartService.add(ctx(TENANT), addReq(STORE, 1001L, 2));
        cartService.add(ctx(TENANT), addReq(STORE, 1002L, 1));
        TradeDtos.CartVO vo = cartService.list(ctx(TENANT), STORE, MEMBER);

        assertThat(vo.getItems()).hasSize(2);
        assertThat(vo.getTotalQty()).isEqualTo(3);
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("65.00");
        assertThat(vo.isAllSaleable()).isTrue();
        TradeDtos.CartItemVO noodle = vo.getItems().stream().filter(i -> i.getProductId() == 1001L).findFirst().orElse(null);
        assertThat(noodle).isNotNull();
        assertThat(noodle.getProductName()).isEqualTo("招牌牛肉面");
        assertThat(noodle.getSpec()).isEqualTo("大份");
        assertThat(noodle.getPrice()).isEqualByComparingTo("28.50");
        assertThat(noodle.getAmount()).isEqualByComparingTo("57.00");
        assertThat(noodle.getSaleable()).isTrue();
    }

    @Test
    @DisplayName("下架商品标记不可售 allSaleable=false；算价接口异常降级返回条目不阻断")
    void unsaleableAndPriceFailureDegrade() {
        cartService.add(ctx(TENANT), addReq(STORE, 1003L, 1));
        TradeDtos.CartVO vo = cartService.list(ctx(TENANT), STORE, MEMBER);
        assertThat(vo.getItems()).hasSize(1);
        assertThat(vo.getItems().get(0).getSaleable()).isFalse();
        assertThat(vo.isAllSaleable()).isFalse();

        doThrow(new RuntimeException("product down")).when(productFeignClient).priceBatch(any());
        TradeDtos.CartVO degraded = cartService.list(ctx(TENANT), STORE, MEMBER);
        assertThat(degraded.getItems()).hasSize(1);
        assertThat(degraded.getItems().get(0).getPrice()).isNull();
        assertThat(degraded.getItems().get(0).getSaleable()).isFalse();
        assertThat(degraded.getTotalAmount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("修改数量（0 删除）、删除条目、清空购物车")
    void updateQtyRemoveAndClear() {
        TradeDtos.CartVO added = cartService.add(ctx(TENANT), addReq(STORE, 1001L, 1));
        Long id1 = added.getItems().get(0).getId();
        TradeDtos.CartQtyReq qtyReq = new TradeDtos.CartQtyReq();
        qtyReq.setQty(4);
        TradeDtos.CartVO updated = cartService.updateQty(ctx(TENANT), id1, qtyReq);
        assertThat(updated.getItems().get(0).getQty()).isEqualTo(4);

        TradeDtos.CartVO added2 = cartService.add(ctx(TENANT), addReq(STORE, 1002L, 1));
        Long id2 = added2.getItems().stream().filter(i -> i.getProductId() == 1002L).findFirst().get().getId();
        TradeDtos.CartVO removed = cartService.remove(ctx(TENANT), id2);
        assertThat(removed.getItems()).hasSize(1);

        qtyReq.setQty(0);
        TradeDtos.CartVO deletedByZero = cartService.updateQty(ctx(TENANT), id1, qtyReq);
        assertThat(deletedByZero.getItems()).isEmpty();

        cartService.add(ctx(TENANT), addReq(STORE, 1001L, 2));
        TradeDtos.CartVO cleared = cartService.clear(ctx(TENANT), STORE, MEMBER);
        assertThat(cleared.getItems()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_cart_item", Integer.class)).isZero();
    }

    @Test
    @DisplayName("租户隔离与参数校验：他租户看不到；缺店铺/商品/数量越界返回 40001；删除不存在 40401")
    void tenantIsolationAndValidation() {
        cartService.add(ctx(TENANT), addReq(STORE, 1001L, 1));
        assertThat(cartService.list(ctx(2L), STORE, MEMBER).getItems()).isEmpty();

        BizException noProduct = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, null, 1)), BizException.class);
        assertThat(noProduct.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException badQty = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, 1001L, 0)), BizException.class);
        assertThat(badQty.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException tooMany = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, 1001L, 100)), BizException.class);
        assertThat(tooMany.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException noStore = catchThrowableOfType(
                () -> cartService.list(ctx(TENANT), null, MEMBER), BizException.class);
        assertThat(noStore.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException notFound = catchThrowableOfType(
                () -> cartService.remove(ctx(TENANT), 999999L), BizException.class);
        assertThat(notFound.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("加购校验商品存在性/SKU 归属/门店适用性：不存在 40401、SKU 不匹配 40001、未铺货 40301，均不入车")
    void addValidatesProductSkuAndStoreApplicability() {
        BizException missing = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, 999999L, 1)), BizException.class);
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(missing.getMessage()).contains("商品不存在");

        TradeDtos.CartAddReq badSku = addReq(STORE, 1001L, 1);
        badSku.setSkuId(9999L);
        BizException sku = catchThrowableOfType(() -> cartService.add(ctx(TENANT), badSku), BizException.class);
        assertThat(sku.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(sku.getMessage()).contains("SKU");

        BizException notStocked = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, 1004L, 1)), BizException.class);
        assertThat(notStocked.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(notStocked.getMessage()).contains("未铺货");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_cart_item", Integer.class)).isZero();
    }

    @Test
    @DisplayName("已铺货但已下架商品允许加购，列表按 saleable=false 展示；算价接口异常按 50301 抛出且不入车")
    void addAllowsStockedUnsaleableAndPropagatesPriceFailure() {
        TradeDtos.CartVO vo = cartService.add(ctx(TENANT), addReq(STORE, 1005L, 2));
        assertThat(vo.getItems()).hasSize(1);
        assertThat(vo.getItems().get(0).getSaleable()).isFalse();
        assertThat(vo.getItems().get(0).getQty()).isEqualTo(2);
        assertThat(vo.isAllSaleable()).isFalse();

        doThrow(new RuntimeException("product down")).when(productFeignClient).priceBatch(any());
        BizException ex = catchThrowableOfType(
                () -> cartService.add(ctx(TENANT), addReq(STORE, 1001L, 1)), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_cart_item WHERE product_id = 1001", Integer.class)).isZero();
    }
}
