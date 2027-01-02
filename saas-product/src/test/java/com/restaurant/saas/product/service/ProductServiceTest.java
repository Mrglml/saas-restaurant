package com.restaurant.saas.product.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.product.dto.InternalDtos;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdCategory;
import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdSku;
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

/**
 * 商品中心服务集成测试（CI 临时 MySQL 实例 + Flyway + MyBatis-Plus，Mock OrgFeignClient）：
 * 分类树增删改校验、商品创建/更新/上下架权限与价格校验、SKU 生命周期、
 * 连锁商品下发（幂等/越权/失败明细）、批量价格查询各失败原因与生效价来源。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_product?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductServiceTest {
    @MockBean private com.restaurant.saas.api.supply.SupplyFeignClient ingredients;

    @Autowired
    private ProductService productService;
    @Autowired
    private CategoryService categoryService;
    @Autowired
    private ProductCache productCache;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private OrgFeignClient orgFeignClient;

    @BeforeEach
    void resetFixtures() {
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
        // 品牌 1 下门店 101/102（供 BRAND 视角门店自建商品过滤）
        doReturn(Arrays.asList(storeDto(101, 1, 1), storeDto(102, 1, 1)))
                .when(orgFeignClient).listStores(isNull(), eq(1L));
    }

    // ===================== 工具 =====================

    private UserContext ctx(long tenantId, String scope, Long brandId, List<Long> storeIds) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(9001L);
        c.setDataScope(scope);
        c.setBrandId(brandId);
        c.setStoreIds(storeIds);
        return c;
    }

    private UserContext all() {
        return ctx(1L, "ALL", 0L, null);
    }

    private ProductDtos.SkuReq skuReq(String name, String price, Integer status, Integer sort) {
        ProductDtos.SkuReq r = new ProductDtos.SkuReq();
        r.setName(name);
        r.setPrice(price == null ? null : new BigDecimal(price));
        r.setStatus(status);
        r.setSort(sort);
        return r;
    }

    private ProductDtos.ProductReq productReq(String name, String price, Long categoryId) {
        ProductDtos.ProductReq r = new ProductDtos.ProductReq();
        r.setName(name);
        r.setSuggestPrice(price == null ? null : new BigDecimal(price));
        r.setCategoryId(categoryId);
        return r;
    }

    private InternalDtos.ItemReq item(Long productId, Long skuId, Integer qty) {
        InternalDtos.ItemReq r = new InternalDtos.ItemReq();
        r.setProductId(productId);
        r.setSkuId(skuId);
        r.setQty(qty);
        return r;
    }

    private InternalDtos.PriceBatchReq priceReq(Long tenantId, Long storeId, InternalDtos.ItemReq... items) {
        InternalDtos.PriceBatchReq r = new InternalDtos.PriceBatchReq();
        r.setTenantId(tenantId);
        r.setStoreId(storeId);
        r.setItems(new ArrayList<>(Arrays.asList(items)));
        return r;
    }

    private Long addSku(Long productId, String name, String price, Integer status, Integer sort) {
        return productService.addSku(all(), productId, skuReq(name, price, status, sort)).getId();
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

    // ===================== 分类 =====================

    @Test
    @DisplayName("分类树：多级嵌套与排序；增改校验（空名/父分类不存在/跨租户/父为自己）；删除拦截子分类与在售商品")
    void categoryTreeCrudAndGuards() {
        List<ProductDtos.CategoryNode> tree = categoryService.tree(all());
        assertThat(tree).extracting(ProductDtos.CategoryNode::getId).containsExactly(1L, 2L);

        // 新增根分类与子分类（默认字段与裁剪）
        ProdCategory rootReq = new ProdCategory();
        rootReq.setName(" 套餐 ");
        rootReq.setSort(3);
        ProdCategory root = categoryService.create(all(), rootReq);
        assertThat(root.getName()).isEqualTo("套餐");
        assertThat(root.getParentId()).isZero();
        assertThat(root.getSort()).isEqualTo(3);
        assertThat(root.getStatus()).isEqualTo(1);
        ProdCategory childReq = new ProdCategory();
        childReq.setName("儿童餐");
        childReq.setParentId(root.getId());
        childReq.setSort(3);
        ProdCategory child = categoryService.create(all(), childReq);

        tree = categoryService.tree(all());
        assertThat(tree).extracting(ProductDtos.CategoryNode::getId).containsExactly(1L, 2L, root.getId());
        ProductDtos.CategoryNode rootNode = tree.get(2);
        assertThat(rootNode.getChildren()).extracting(ProductDtos.CategoryNode::getId).containsExactly(child.getId());

        // 创建校验
        BizException eNull = catchThrowableOfType(() -> categoryService.create(all(), null), BizException.class);
        assertThat(eNull.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eNull.getMessage()).isEqualTo("分类名称不能为空");
        BizException eBlank = catchThrowableOfType(() -> {
            ProdCategory r = new ProdCategory();
            r.setName("   ");
            categoryService.create(all(), r);
        }, BizException.class);
        assertThat(eBlank.getMessage()).isEqualTo("分类名称不能为空");
        BizException eParent = catchThrowableOfType(() -> {
            ProdCategory r = new ProdCategory();
            r.setName("坏父级");
            r.setParentId(99999L);
            categoryService.create(all(), r);
        }, BizException.class);
        assertThat(eParent.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eParent.getMessage()).isEqualTo("分类不存在");
        jdbc.update("INSERT INTO prod_category (id, tenant_id, parent_id, name) VALUES (50, 2, 0, '别家分类')");
        BizException eCross = catchThrowableOfType(() -> {
            ProdCategory r = new ProdCategory();
            r.setName("跨租户父级");
            r.setParentId(50L);
            categoryService.create(all(), r);
        }, BizException.class);
        assertThat(eCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        // 更新校验
        BizException eUpdNull = catchThrowableOfType(() -> categoryService.update(all(), root.getId(), null), BizException.class);
        assertThat(eUpdNull.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException eUpdBlank = catchThrowableOfType(() -> {
            ProdCategory r = new ProdCategory();
            r.setName(" ");
            categoryService.update(all(), root.getId(), r);
        }, BizException.class);
        assertThat(eUpdBlank.getMessage()).isEqualTo("分类名称不能为空");
        BizException eSelf = catchThrowableOfType(() -> {
            ProdCategory r = new ProdCategory();
            r.setParentId(root.getId());
            categoryService.update(all(), root.getId(), r);
        }, BizException.class);
        assertThat(eSelf.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eSelf.getMessage()).isEqualTo("父分类不能是自己");
        BizException eMissing = catchThrowableOfType(() -> categoryService.update(all(), 88888L, new ProdCategory()), BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        ProdCategory upd = new ProdCategory();
        upd.setName(" 主食 ");
        upd.setSort(9);
        upd.setStatus(0);
        ProdCategory updated = categoryService.update(all(), root.getId(), upd);
        assertThat(updated.getName()).isEqualTo("主食");
        assertThat(updated.getSort()).isEqualTo(9);
        assertThat(updated.getStatus()).isZero();

        // 删除拦截
        BizException eHasProduct = catchThrowableOfType(() -> categoryService.delete(all(), 1L), BizException.class);
        assertThat(eHasProduct.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eHasProduct.getMessage()).isEqualTo("分类下存在商品，不能删除");
        BizException eHasChild = catchThrowableOfType(() -> categoryService.delete(all(), root.getId()), BizException.class);
        assertThat(eHasChild.getMessage()).isEqualTo("存在子分类，不能删除");
        categoryService.delete(all(), child.getId());
        assertThat(categoryService.tree(all()).get(2).getChildren()).isEmpty();
        BizException eDelMissing = catchThrowableOfType(() -> categoryService.delete(all(), 88888L), BizException.class);
        assertThat(eDelMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eDelCross = catchThrowableOfType(() -> categoryService.delete(all(), 50L), BizException.class);
        assertThat(eDelCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 商品创建 / 更新 / 状态 =====================

    @Test
    @DisplayName("商品创建：权限（仅 ALL）、字段校验（名称/价格/两位小数/分类归属/会员折扣标记/SKU 校验）与事务回滚")
    void productCreateValidationAndRollback() {
        BizException eScope = catchThrowableOfType(
                () -> productService.create(ctx(1L, "STORE", 0L, Collections.singletonList(101L)), productReq("x", "10", 1L)), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eScope.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");
        BizException eBrandScope = catchThrowableOfType(
                () -> productService.create(ctx(1L, "BRAND", 1L, null), productReq("品牌越权", "10", 1L)), BizException.class);
        assertThat(eBrandScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrandScope.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");

        BizException eNull = catchThrowableOfType(() -> productService.create(all(), null), BizException.class);
        assertThat(eNull.getMessage()).isEqualTo("商品名称不能为空");
        BizException eBlank = catchThrowableOfType(() -> productService.create(all(), productReq("  ", "10", 1L)), BizException.class);
        assertThat(eBlank.getMessage()).isEqualTo("商品名称不能为空");
        BizException eNoPrice = catchThrowableOfType(() -> productService.create(all(), productReq("无价", null, 1L)), BizException.class);
        assertThat(eNoPrice.getMessage()).isEqualTo("suggestPrice 不能为空");
        BizException eNeg = catchThrowableOfType(() -> productService.create(all(), productReq("负价", "-0.01", 1L)), BizException.class);
        assertThat(eNeg.getMessage()).isEqualTo("suggestPrice 不能为负");
        BizException eScale = catchThrowableOfType(() -> productService.create(all(), productReq("三位小数", "12.345", 1L)), BizException.class);
        assertThat(eScale.getMessage()).isEqualTo("suggestPrice 最多两位小数");
        BizException eCat = catchThrowableOfType(() -> productService.create(all(), productReq("坏分类", "10", 9999L)), BizException.class);
        assertThat(eCat.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eCat.getMessage()).contains("分类不存在");
        jdbc.update("INSERT INTO prod_category (id, tenant_id, parent_id, name) VALUES (50, 2, 0, '别家分类')");
        BizException eCatCross = catchThrowableOfType(() -> productService.create(all(), productReq("别家分类商品", "10", 50L)), BizException.class);
        assertThat(eCatCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eJoin = catchThrowableOfType(() -> {
            ProductDtos.ProductReq r = productReq("坏标记", "10", 1L);
            r.setJoinMemberDiscount(2);
            productService.create(all(), r);
        }, BizException.class);
        assertThat(eJoin.getMessage()).isEqualTo("joinMemberDiscount 仅支持 0/1");

        // SKU 校验失败整单回滚（商品不落库）
        BizException eSkuName = catchThrowableOfType(() -> {
            ProductDtos.ProductReq r = productReq("带坏SKU", "10", 1L);
            r.setSkus(Collections.singletonList(skuReq("", "5", 1, 1)));
            productService.create(all(), r);
        }, BizException.class);
        assertThat(eSkuName.getMessage()).isEqualTo("SKU 名称不能为空");
        BizException eSkuPrice = catchThrowableOfType(() -> {
            ProductDtos.ProductReq r = productReq("带坏SKU", "10", 1L);
            r.setSkus(Collections.singletonList(skuReq("A", null, 1, 1)));
            productService.create(all(), r);
        }, BizException.class);
        assertThat(eSkuPrice.getMessage()).isEqualTo("SKU 价格不能为空");
        BizException eSkuScale = catchThrowableOfType(() -> {
            ProductDtos.ProductReq r = productReq("带坏SKU", "10", 1L);
            r.setSkus(Collections.singletonList(skuReq("A", "1.234", 1, 1)));
            productService.create(all(), r);
        }, BizException.class);
        assertThat(eSkuScale.getMessage()).isEqualTo("price 最多两位小数");
        BizException eSkuDup = catchThrowableOfType(() -> {
            ProductDtos.ProductReq r = productReq("带坏SKU", "10", 1L);
            r.setSkus(Arrays.asList(skuReq("A", "5", 1, 1), skuReq(" A ", "6", 1, 2)));
            productService.create(all(), r);
        }, BizException.class);
        assertThat(eSkuDup.getMessage()).contains("同商品下 SKU 名称重复");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_product", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_sku", Integer.class)).isZero();

        // 成功创建（连锁管理员 ALL）
        ProductDtos.ProductReq good = productReq(" 新品牛肉饭 ", "28.5", 1L);
        good.setSpec("大碗");
        good.setSkus(Arrays.asList(skuReq("小碗", "25.5", 1, 2), skuReq("大碗", "30", null, 0), skuReq("下架款", "20", 0, null)));
        ProductDtos.ProductDetailVO created = productService.create(all(), good);
        ProdProduct p = created.getProduct();
        assertThat(p.getName()).isEqualTo("新品牛肉饭");
        assertThat(p.getSource()).isEqualTo("CHAIN");
        assertThat(p.getStoreId()).isZero();
        assertThat(p.getUnit()).isEqualTo("份");
        assertThat(p.getSpec()).isEqualTo("大碗");
        assertThat(p.getImage()).isEmpty();
        assertThat(p.getSuggestPrice()).isEqualByComparingTo("28.50");
        assertThat(p.getJoinMemberDiscount()).isEqualTo(1);
        assertThat(p.getStatus()).isEqualTo(1);
        assertThat(p.getCreatedBy()).isEqualTo(9001L);
        assertThat(created.getSkus()).hasSize(3);
        // 按 sort asc, id asc：大碗(sort0 先插? 实际先插小碗 sort2、再大碗 sort0、下架款 sort0)
        assertThat(created.getSkus()).extracting(ProdSku::getName).containsExactly("大碗", "下架款", "小碗");
        assertThat(created.getSkus().get(0).getPrice()).isEqualByComparingTo("30.00");
        assertThat(created.getSkus().get(2).getPrice()).isEqualByComparingTo("25.50");
        assertThat(created.getSkus().get(1).getStatus()).isZero();
    }

    @Test
    @DisplayName("商品更新与上下架：权限、门店自建不可改、字段/价格校验、状态 0/1 校验、跨租户 404")
    void productUpdateStatusAndGuards() {
        BizException eStoreScope = catchThrowableOfType(
                () -> productService.update(ctx(1L, "STORE", 0L, Collections.singletonList(101L)), 501L, productReq("x", "10", 1L)), BizException.class);
        assertThat(eStoreScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        BizException eSelfStore = catchThrowableOfType(() -> productService.update(all(), 503L, productReq("x", "10", 2L)), BizException.class);
        assertThat(eSelfStore.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eSelfStore.getMessage()).isEqualTo("门店自建商品请到门店商品接口修改");
        BizException eSelfStoreStatus = catchThrowableOfType(() -> {
            ProductDtos.StatusReq r = new ProductDtos.StatusReq();
            r.setStatus(0);
            productService.updateStatus(all(), 503L, r);
        }, BizException.class);
        assertThat(eSelfStoreStatus.getMessage()).isEqualTo("门店自建商品请到门店商品接口修改");

        BizException eNull = catchThrowableOfType(() -> productService.update(all(), 501L, null), BizException.class);
        assertThat(eNull.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException eBlank = catchThrowableOfType(() -> productService.update(all(), 501L, productReq(" ", null, null)), BizException.class);
        assertThat(eBlank.getMessage()).isEqualTo("商品名称不能为空");
        BizException eMissing = catchThrowableOfType(() -> productService.update(all(), 88888L, productReq("x", "10", null)), BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eMissing.getMessage()).isEqualTo("商品不存在");
        BizException eCat = catchThrowableOfType(() -> productService.update(all(), 501L, productReq(null, null, 9999L)), BizException.class);
        assertThat(eCat.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException ePrice = catchThrowableOfType(() -> productService.update(all(), 501L, productReq(null, "-1", null)), BizException.class);
        assertThat(ePrice.getMessage()).isEqualTo("suggestPrice 不能为负");

        ProductDtos.ProductReq upd = productReq(" 招牌牛肉面Plus ", "35.5", 2L);
        upd.setSpec("超大份");
        upd.setUnit("碗");
        upd.setImage("/img/x.png");
        upd.setJoinMemberDiscount(0);
        ProductDtos.ProductDetailVO updated = productService.update(all(), 501L, upd);
        assertThat(updated.getProduct().getName()).isEqualTo("招牌牛肉面Plus");
        assertThat(updated.getProduct().getCategoryId()).isEqualTo(2L);
        assertThat(updated.getProduct().getSpec()).isEqualTo("超大份");
        assertThat(updated.getProduct().getUnit()).isEqualTo("碗");
        assertThat(updated.getProduct().getImage()).isEqualTo("/img/x.png");
        assertThat(updated.getProduct().getSuggestPrice()).isEqualByComparingTo("35.50");
        assertThat(updated.getProduct().getJoinMemberDiscount()).isZero();

        // 状态校验
        BizException eStatusNull = catchThrowableOfType(() -> productService.updateStatus(all(), 501L, null), BizException.class);
        assertThat(eStatusNull.getMessage()).isEqualTo("status 仅支持 0/1");
        BizException eStatusBad = catchThrowableOfType(() -> {
            ProductDtos.StatusReq r = new ProductDtos.StatusReq();
            r.setStatus(2);
            productService.updateStatus(all(), 501L, r);
        }, BizException.class);
        assertThat(eStatusBad.getMessage()).isEqualTo("status 仅支持 0/1");
        ProductDtos.StatusReq down = new ProductDtos.StatusReq();
        down.setStatus(0);
        ProdProduct stopped = productService.updateStatus(all(), 501L, down);
        assertThat(stopped.getStatus()).isZero();
        assertThat(productService.detail(all(), 501L).getProduct().getStatus()).isZero();

        // 跨租户/不存在
        UserContext tenant2 = ctx(2L, "ALL", 0L, null);
        BizException eDetailMissing = catchThrowableOfType(() -> productService.detail(all(), 88888L), BizException.class);
        assertThat(eDetailMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eDetailCross = catchThrowableOfType(() -> productService.detail(tenant2, 501L), BizException.class);
        assertThat(eDetailCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("商品分页：默认只查 CHAIN、source 校验、关键字/分类/状态筛选、门店自建按数据范围收口、分页边界")
    void pageFiltersSourceAndStoreScope() {
        PageResult<ProdProduct> chain = productService.page(all(), 1, 10, null, null, null, null);
        assertThat(chain.getTotal()).isEqualTo(2);
        assertThat(chain.getList()).extracting(ProdProduct::getId).containsExactly(502L, 501L);
        assertThat(productService.page(all(), 1, 10, "牛肉", null, null, null).getList())
                .extracting(ProdProduct::getId).containsExactly(501L);
        assertThat(productService.page(all(), 1, 10, null, 2L, null, null).getList())
                .extracting(ProdProduct::getId).containsExactly(502L);
        assertThat(productService.page(all(), 1, 10, null, null, 0, null).getTotal()).isZero();
        assertThat(productService.page(all(), 1, 10, null, null, 1, null).getTotal()).isEqualTo(2);

        assertThat(productService.page(all(), 1, 10, null, null, null, "STORE").getList())
                .extracting(ProdProduct::getId).containsExactly(503L);
        assertThat(productService.page(ctx(1L, "STORE", 0L, Collections.singletonList(101L)), 1, 10, null, null, null, "STORE")
                .getList()).extracting(ProdProduct::getId).containsExactly(503L);
        assertThat(productService.page(ctx(1L, "STORE", 0L, Collections.singletonList(102L)), 1, 10, null, null, null, "STORE")
                .getTotal()).isZero();
        assertThat(productService.page(ctx(1L, "STORE", 0L, null), 1, 10, null, null, null, "STORE").getTotal()).isZero();
        assertThat(productService.page(ctx(1L, "BRAND", 1L, null), 1, 10, null, null, null, "STORE").getTotal()).isEqualTo(1);
        // 品牌 2 无门店/无自建商品，按品牌门店过滤后为空；品牌 1 查不到其他品牌门店自建商品
        assertThat(productService.page(ctx(1L, "BRAND", 2L, null), 1, 10, null, null, null, "STORE").getTotal()).isZero();

        BizException eBadSource = catchThrowableOfType(
                () -> productService.page(all(), 1, 10, null, null, null, "BAD"), BizException.class);
        assertThat(eBadSource.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eBadSource.getMessage()).isEqualTo("source 仅支持 CHAIN/STORE");

        assertThat(productService.page(all(), 1, 0, null, null, null, null).getList()).hasSize(1);
        assertThat(productService.page(all(), 0, 1000, null, null, null, null).getList()).hasSize(2);
        assertThat(productService.page(ctx(2L, "ALL", 0L, null), 1, 10, null, null, null, null).getTotal()).isZero();
    }

    // ===================== 下发铺货 =====================

    @Test
    @DisplayName("连锁商品下发：去重新建、重复下发幂等跳过、跨门店不存在/越权进失败明细、门店自建/停售/空参/超 500 拦截")
    void distributeIdempotentAndFailures() {
        mockStore(101, 1, 1);
        mockStore(102, 1, 1);
        mockStore(105, 1, 2);
        doReturn(null).when(orgFeignClient).getStore(999L);

        ProductDtos.ProductDetailVO created = productService.create(all(), productReq("新品卤蛋", "3.50", 1L));
        Long pid = created.getProduct().getId();

        // 权限与参数拦截
        BizException eScope = catchThrowableOfType(() -> productService.distribute(
                ctx(1L, "STORE", 0L, Collections.singletonList(101L)), pid, new ProductDtos.DistributeReq()), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        BizException eSelf = catchThrowableOfType(() -> {
            ProductDtos.DistributeReq r = new ProductDtos.DistributeReq();
            r.setStoreIds(Collections.singletonList(101L));
            productService.distribute(all(), 503L, r);
        }, BizException.class);
        assertThat(eSelf.getMessage()).isEqualTo("仅连锁商品支持下发");

        BizException eEmpty = catchThrowableOfType(() -> productService.distribute(all(), pid, new ProductDtos.DistributeReq()), BizException.class);
        assertThat(eEmpty.getMessage()).isEqualTo("storeIds 不能为空");
        BizException eNullReq = catchThrowableOfType(() -> productService.distribute(all(), pid, null), BizException.class);
        assertThat(eNullReq.getMessage()).isEqualTo("storeIds 不能为空");

        ProductDtos.DistributeReq tooMany = new ProductDtos.DistributeReq();
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= 501; i++) ids.add(i);
        tooMany.setStoreIds(ids);
        BizException eTooMany = catchThrowableOfType(() -> productService.distribute(all(), pid, tooMany), BizException.class);
        assertThat(eTooMany.getMessage()).isEqualTo("单次最多下发 500 家门店");

        BizException eStopped = catchThrowableOfType(() -> {
            ProductDtos.StatusReq s = new ProductDtos.StatusReq();
            s.setStatus(0);
            productService.updateStatus(all(), 502L, s);
            ProductDtos.DistributeReq r = new ProductDtos.DistributeReq();
            r.setStoreIds(Collections.singletonList(101L));
            productService.distribute(all(), 502L, r);
        }, BizException.class);
        assertThat(eStopped.getMessage()).isEqualTo("商品已停售，不能下发");

        BizException eMissing = catchThrowableOfType(() -> {
            ProductDtos.DistributeReq r = new ProductDtos.DistributeReq();
            r.setStoreIds(Collections.singletonList(101L));
            productService.distribute(all(), 88888L, r);
        }, BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        // 下发 [101,102,101,999]：去重后新建 2 条，999 门店不存在进失败明细
        ProductDtos.DistributeReq req = new ProductDtos.DistributeReq();
        req.setStoreIds(Arrays.asList(101L, 102L, 101L, 999L));
        ProductDtos.DistributeVO vo = productService.distribute(all(), pid, req);
        assertThat(vo.getCreated()).isEqualTo(2);
        assertThat(vo.getSkipped()).isZero();
        assertThat(vo.getFailed()).hasSize(1);
        assertThat(vo.getFailed().get(0).getId()).isEqualTo(999L);
        assertThat(vo.getFailed().get(0).getReason()).isEqualTo("门店不存在: 999");
        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "SELECT store_id, sale_price, price_override, status, stock FROM prod_product_store WHERE product_id = ? ORDER BY store_id", pid);
        assertThat(rows).hasSize(2);
        assertThat(((Number) rows.get(0).get("STORE_ID")).longValue()).isEqualTo(101L);
        assertThat(new BigDecimal(rows.get(0).get("SALE_PRICE").toString())).isEqualByComparingTo("3.50");
        assertThat(((Number) rows.get(0).get("PRICE_OVERRIDE")).intValue()).isZero();
        assertThat(((Number) rows.get(0).get("STATUS")).intValue()).isEqualTo(1);
        assertThat(((Number) rows.get(0).get("STOCK")).intValue()).isZero();

        // 重复下发幂等跳过
        ProductDtos.DistributeReq again = new ProductDtos.DistributeReq();
        again.setStoreIds(Arrays.asList(101L, 102L));
        ProductDtos.DistributeVO vo2 = productService.distribute(all(), pid, again);
        assertThat(vo2.getCreated()).isZero();
        assertThat(vo2.getSkipped()).isEqualTo(2);
        assertThat(vo2.getFailed()).isEmpty();

        // 品牌管理员不再是配置主体：铺货 40301
        UserContext brand = ctx(1L, "BRAND", 1L, null);
        ProductDtos.DistributeReq brandReq = new ProductDtos.DistributeReq();
        brandReq.setStoreIds(Collections.singletonList(105L));
        BizException eBrandDist = catchThrowableOfType(() -> productService.distribute(brand, pid, brandReq), BizException.class);
        assertThat(eBrandDist.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrandDist.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");
    }

    // ===================== SKU =====================

    @Test
    @DisplayName("SKU 生命周期：新增校验与默认值、同商品重名拦截、列表按 sort/id 排序、更新重名校验与跨商品 404")
    void skuLifecycle() {
        BizException eScope = catchThrowableOfType(() -> productService.addSku(
                ctx(1L, "STORE", 0L, Collections.singletonList(101L)), 501L, skuReq("x", "10", 1, 0)), BizException.class);
        assertThat(eScope.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eProd = catchThrowableOfType(() -> productService.addSku(all(), 88888L, skuReq("x", "10", 1, 0)), BizException.class);
        assertThat(eProd.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());

        BizException eNull = catchThrowableOfType(() -> productService.addSku(all(), 501L, null), BizException.class);
        assertThat(eNull.getMessage()).isEqualTo("SKU 名称不能为空");
        BizException eName = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq(" ", "10", 1, 0)), BizException.class);
        assertThat(eName.getMessage()).isEqualTo("SKU 名称不能为空");
        BizException ePrice = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq("A", null, 1, 0)), BizException.class);
        assertThat(ePrice.getMessage()).isEqualTo("SKU 价格不能为空");
        BizException eNeg = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq("A", "-1", 1, 0)), BizException.class);
        assertThat(eNeg.getMessage()).isEqualTo("price 不能为负");
        BizException eScale = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq("A", "1.234", 1, 0)), BizException.class);
        assertThat(eScale.getMessage()).isEqualTo("price 最多两位小数");
        BizException eStatus = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq("A", "10", 2, 0)), BizException.class);
        assertThat(eStatus.getMessage()).isEqualTo("status 仅支持 0/1");

        ProdSku big = productService.addSku(all(), 501L, skuReq("大份", "30", null, 0));
        assertThat(big.getPrice()).isEqualByComparingTo("30.00");
        assertThat(big.getStatus()).isEqualTo(1);
        assertThat(big.getSort()).isZero();
        ProdSku small = productService.addSku(all(), 501L, skuReq(" 小份 ", "25.5", 1, 1));
        assertThat(small.getName()).isEqualTo("小份");
        assertThat(small.getPrice()).isEqualByComparingTo("25.50");
        ProdSku off = productService.addSku(all(), 501L, skuReq("下架款", "20", 0, 1));

        BizException eDup = catchThrowableOfType(() -> productService.addSku(all(), 501L, skuReq("小份", "10", 1, 0)), BizException.class);
        assertThat(eDup.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eDup.getMessage()).isEqualTo("同商品下 SKU 名称重复: 小份");

        List<ProdSku> skus = productService.listSkus(all(), 501L);
        assertThat(skus).extracting(ProdSku::getName).containsExactly("大份", "小份", "下架款");
        assertThat(skus.get(2).getStatus()).isZero();

        // 更新校验
        BizException eUpdNull = catchThrowableOfType(() -> productService.updateSku(all(), 501L, big.getId(), null), BizException.class);
        assertThat(eUpdNull.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        BizException eWrongProduct = catchThrowableOfType(() -> productService.updateSku(all(), 502L, big.getId(), skuReq("新名", "10", 1, 0)), BizException.class);
        assertThat(eWrongProduct.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(eWrongProduct.getMessage()).isEqualTo("SKU 不存在");
        BizException eUpdMissingProd = catchThrowableOfType(() -> productService.updateSku(all(), 88888L, big.getId(), skuReq("新名", "10", 1, 0)), BizException.class);
        assertThat(eUpdMissingProd.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eUpdBlank = catchThrowableOfType(() -> productService.updateSku(all(), 501L, big.getId(), skuReq("  ", "10", 1, 0)), BizException.class);
        assertThat(eUpdBlank.getMessage()).isEqualTo("SKU 名称不能为空");
        BizException eUpdDup = catchThrowableOfType(() -> productService.updateSku(all(), 501L, small.getId(), skuReq("大份", "10", 1, 0)), BizException.class);
        assertThat(eUpdDup.getMessage()).isEqualTo("同商品下 SKU 名称重复");
        BizException eUpdStatus = catchThrowableOfType(() -> productService.updateSku(all(), 501L, big.getId(), skuReq("大份", "10", 3, 0)), BizException.class);
        assertThat(eUpdStatus.getMessage()).isEqualTo("status 仅支持 0/1");

        ProdSku renamed = productService.updateSku(all(), 501L, small.getId(), skuReq("中份", "26.5", 0, 5));
        assertThat(renamed.getName()).isEqualTo("中份");
        assertThat(renamed.getPrice()).isEqualByComparingTo("26.50");
        assertThat(renamed.getStatus()).isZero();
        assertThat(renamed.getSort()).isEqualTo(5);
        assertThat(productService.listSkus(all(), 501L)).extracting(ProdSku::getName).containsExactly("大份", "下架款", "中份");
        assertThat(off.getId()).isNotNull();
        BizException eListMissing = catchThrowableOfType(() -> productService.listSkus(all(), 88888L), BizException.class);
        assertThat(eListMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ===================== 批量价格查询 =====================

    @Test
    @DisplayName("批量查价：门店覆盖价优先、SKU 最低价/指定 SKU、停售与下架与未铺货与库存不足原因、会员折扣标记")
    void priceBatchResolution() {
        org.mockito.Mockito.when(ingredients.costs(1L,101L)).thenReturn(java.util.Collections.emptyMap());
        Long smallSku = addSku(501L, "小份", "26.00", 1, 1);
        Long bigSku = addSku(501L, "大份", "30.00", 1, 2);
        Long offSku = addSku(501L, "停售份", "20.00", 0, 3);

        List<InternalDtos.PriceBatchItemVO> out = productService.priceBatch(priceReq(1L, 101L,
                item(501L, null, 2),      // 0 门店 101 覆盖价
                item(501L, bigSku, 1),    // 1 覆盖价优先于指定 SKU
                item(502L, null, 1)));    // 2 无 SKU 取建议价
        assertThat(out).hasSize(3);
        InternalDtos.PriceBatchItemVO a0 = out.get(0);
        assertThat(a0.getSaleable()).isTrue();
        assertThat(a0.getEffectivePrice()).isEqualByComparingTo("28.00");
        assertThat(a0.getPriceSource()).isEqualTo("OVERRIDE");
        assertThat(a0.getSkuId()).isZero();
        assertThat(a0.getQty()).isEqualTo(2);
        assertThat(a0.getProductName()).isEqualTo("招牌牛肉面");
        assertThat(a0.getSpec()).isEqualTo("大份");
        assertThat(a0.getUnit()).isEqualTo("份");
        assertThat(a0.getCategoryId()).isEqualTo(1L);
        assertThat(a0.getJoinMemberDiscount()).isTrue();
        assertThat(out.get(1).getEffectivePrice()).isEqualByComparingTo("28.00");
        assertThat(out.get(1).getPriceSource()).isEqualTo("OVERRIDE");
        assertThat(out.get(1).getSkuId()).isEqualTo(bigSku);
        InternalDtos.PriceBatchItemVO a2 = out.get(2);
        assertThat(a2.getSaleable()).isTrue();
        assertThat(a2.getEffectivePrice()).isEqualByComparingTo("12.00");
        assertThat(a2.getPriceSource()).isEqualTo("SUGGEST");
        assertThat(a2.getJoinMemberDiscount()).isFalse();

        List<InternalDtos.PriceBatchItemVO> out102 = productService.priceBatch(priceReq(1L, 102L,
                item(501L, null, 2),        // 0 无覆盖 → 有效 SKU 最低价（忽略停售 20.00）
                item(501L, bigSku, 2),      // 1 指定 SKU 价
                item(501L, offSku, 1),      // 2 指定 SKU 已停售
                item(501L, 99999L, 1),      // 3 指定 SKU 不存在
                item(501L, null, 81),       // 4 库存不足（库存 80）
                item(503L, null, 1)));      // 5 门店未铺货
        assertThat(out102.get(0).getSaleable()).isTrue();
        assertThat(out102.get(0).getEffectivePrice()).isEqualByComparingTo("26.00");
        assertThat(out102.get(0).getPriceSource()).isEqualTo("SKU");
        assertThat(out102.get(1).getEffectivePrice()).isEqualByComparingTo("30.00");
        assertThat(out102.get(1).getPriceSource()).isEqualTo("SKU");
        for (int i = 2; i <= 5; i++) {
            assertThat(out102.get(i).getSaleable()).isFalse();
            assertThat(out102.get(i).getEffectivePrice()).isNull();
            assertThat(out102.get(i).getPriceSource()).isNull();
        }
        assertThat(out102.get(2).getReason()).isEqualTo("规格不存在或已停售");
        assertThat(out102.get(3).getReason()).isEqualTo("规格不存在或已停售");
        assertThat(out102.get(4).getReason()).isEqualTo("库存不足");
        assertThat(out102.get(5).getReason()).isEqualTo("门店未铺货");

        // 商品停售 / 门店下架 / 跨租户 / 商品不存在
        jdbc.update("UPDATE prod_product SET status = 0 WHERE id = 502");
        jdbc.update("UPDATE prod_product_store SET status = 0 WHERE store_id = 102 AND product_id = 502");
        List<InternalDtos.PriceBatchItemVO> bad = productService.priceBatch(priceReq(1L, 102L,
                item(502L, null, 1),   // 0 商品已停售（先于门店下架判断）
                item(88888L, null, 1)));// 1 商品不存在
        assertThat(bad.get(0).getSaleable()).isFalse();
        assertThat(bad.get(0).getReason()).isEqualTo("商品已停售");
        assertThat(bad.get(0).getProductName()).isEqualTo("古法酸梅汤");
        assertThat(bad.get(1).getSaleable()).isFalse();
        assertThat(bad.get(1).getReason()).isEqualTo("商品不存在");

        jdbc.update("UPDATE prod_product SET status = 1 WHERE id = 502");
        List<InternalDtos.PriceBatchItemVO> off = productService.priceBatch(priceReq(1L, 102L, item(502L, null, 1)));
        assertThat(off.get(0).getReason()).isEqualTo("门店已下架");

        List<InternalDtos.PriceBatchItemVO> cross = productService.priceBatch(priceReq(2L, 101L, item(501L, null, 1)));
        assertThat(cross.get(0).getSaleable()).isFalse();
        assertThat(cross.get(0).getReason()).isEqualTo("商品不存在");

        // 参数校验
        BizException eReq = catchThrowableOfType(() -> productService.priceBatch(null), BizException.class);
        assertThat(eReq.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eReq.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        InternalDtos.PriceBatchReq noStore = priceReq(1L, null, item(501L, null, 1));
        BizException eNoStore = catchThrowableOfType(() -> productService.priceBatch(noStore), BizException.class);
        assertThat(eNoStore.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        InternalDtos.PriceBatchReq noTenant = priceReq(null, 101L, item(501L, null, 1));
        BizException eNoTenant = catchThrowableOfType(() -> productService.priceBatch(noTenant), BizException.class);
        assertThat(eNoTenant.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");
        InternalDtos.PriceBatchReq emptyItems = priceReq(1L, 101L);
        BizException eNoItems = catchThrowableOfType(() -> productService.priceBatch(emptyItems), BizException.class);
        assertThat(eNoItems.getMessage()).isEqualTo("tenantId/storeId/items 不能为空");

        for (InternalDtos.ItemReq badItem : Arrays.asList(
                item(null, null, 1), item(501L, null, 0), item(501L, null, 1000), item(501L, null, null))) {
            BizException e = catchThrowableOfType(() -> productService.priceBatch(priceReq(1L, 101L, badItem)), BizException.class);
            assertThat(e.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
            assertThat(e.getMessage()).isEqualTo("items 中 productId/qty 非法");
        }
        jdbc.update("UPDATE prod_product_store SET stock = 1000 WHERE store_id = 101 AND product_id = 501");
        InternalDtos.PriceBatchItemVO maxQty = productService.priceBatch(priceReq(1L, 101L, item(501L, smallSku, 999))).get(0);
        assertThat(maxQty.getSaleable()).isTrue();
        assertThat(maxQty.getPriceSource()).isEqualTo("OVERRIDE");
    }

    @Test
    @DisplayName("商品详情门店自建范围：STORE/CUSTOM 仅授权门店，越权 40301；BRAND 仅本品牌门店；ALL 不限；CHAIN 不受限；不存在/跨租户 40401")
    void detailStoreSourceScopedByOperatorStores() {
        mockStore(101, 1, 1);
        mockStore(102, 1, 1);
        jdbc.update("INSERT INTO prod_product (id, tenant_id, source, store_id, category_id, name, spec, unit, suggest_price, join_member_discount, status) "
                + "VALUES (504,1,'STORE',102,2,'102 店限定饮品','400ml','杯',9.00,0,1)");
        productCache.evictTenant(1L);

        UserContext store101 = ctx(1L, "STORE", 0L, Collections.singletonList(101L));
        UserContext store102 = ctx(1L, "STORE", 0L, Collections.singletonList(102L));
        UserContext custom102 = ctx(1L, "CUSTOM", 0L, Collections.singletonList(102L));
        UserContext brand1 = ctx(1L, "BRAND", 1L, null);

        // 503 为 101 店自建商品：101 店可读，102 店（含 CUSTOM 限定 102）40301
        assertThat(productService.detail(store101, 503L).getProduct().getId()).isEqualTo(503L);
        BizException e503 = catchThrowableOfType(() -> productService.detail(store102, 503L), BizException.class);
        assertThat(e503.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(e503.getMessage()).isEqualTo("超出数据范围");
        BizException eCustom = catchThrowableOfType(() -> productService.detail(custom102, 503L), BizException.class);
        assertThat(eCustom.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // 102 店可读本店自建商品 504；101 店读 504 40301
        assertThat(productService.detail(store102, 504L).getProduct().getId()).isEqualTo(504L);
        BizException e504 = catchThrowableOfType(() -> productService.detail(store101, 504L), BizException.class);
        assertThat(e504.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // ALL 可读任意门店自建；品牌 1 仅可读本品牌门店（102 属品牌 1），品牌 2 读品牌 1 门店自建 40301；CHAIN 商品对 STORE 不限制
        assertThat(productService.detail(all(), 503L).getProduct().getId()).isEqualTo(503L);
        assertThat(productService.detail(brand1, 504L).getProduct().getId()).isEqualTo(504L);
        BizException eBrandCross = catchThrowableOfType(
                () -> productService.detail(ctx(1L, "BRAND", 2L, null), 503L), BizException.class);
        assertThat(eBrandCross.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrandCross.getMessage()).isEqualTo("超出数据范围");
        assertThat(productService.detail(store102, 501L).getProduct().getId()).isEqualTo(501L);

        // 不存在/跨租户仍 40401
        BizException eMissing = catchThrowableOfType(() -> productService.detail(store101, 999999L), BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException eCross = catchThrowableOfType(
                () -> productService.detail(ctx(2L, "STORE", 0L, Collections.singletonList(101L)), 503L), BizException.class);
        assertThat(eCross.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("连锁配置范围：门店/品牌/自定义范围不可增改删分类、不可改/删连锁商品与 SKU、不可铺货；仅连锁管理员(ALL)可维护")
    void chainConfigScopeGuardsForCategoryAndProduct() {
        UserContext store = ctx(1L, "STORE", 0L, Collections.singletonList(101L));
        UserContext custom = ctx(1L, "CUSTOM", 0L, Collections.singletonList(101L));
        UserContext brand = ctx(1L, "BRAND", 1L, null);

        // ===== 分类：门店/自定义 40301，且不落库 =====
        ProdCategory catReq = new ProdCategory();
        catReq.setName("门店私建分类");
        BizException eCatCreate = catchThrowableOfType(() -> categoryService.create(store, catReq), BizException.class);
        assertThat(eCatCreate.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eCatCreate.getMessage()).isEqualTo("仅连锁管理员可管理商品分类");
        BizException eCatCreateCustom = catchThrowableOfType(() -> categoryService.create(custom, catReq), BizException.class);
        assertThat(eCatCreateCustom.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        ProdCategory catUpd = new ProdCategory();
        catUpd.setName("门店改名");
        BizException eCatUpdate = catchThrowableOfType(() -> categoryService.update(store, 1L, catUpd), BizException.class);
        assertThat(eCatUpdate.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eCatUpdate.getMessage()).isEqualTo("仅连锁管理员可管理商品分类");
        BizException eCatDelete = catchThrowableOfType(() -> categoryService.delete(store, 2L), BizException.class);
        assertThat(eCatDelete.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eCatDelete.getMessage()).isEqualTo("仅连锁管理员可管理商品分类");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_category", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT name FROM prod_category WHERE id = 1", String.class)).isEqualTo("招牌面食");

        // 品牌管理员同样不是配置主体：分类、商品、SKU、铺货一律 40301；自定义范围删除也 40301
        ProdCategory brandCatReq = new ProdCategory();
        brandCatReq.setName("品牌级新分类");
        BizException eBrandCatCreate = catchThrowableOfType(() -> categoryService.create(brand, brandCatReq), BizException.class);
        assertThat(eBrandCatCreate.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrandCatCreate.getMessage()).isEqualTo("仅连锁管理员可管理商品分类");
        BizException eBrandCatDelete = catchThrowableOfType(() -> categoryService.delete(brand, 2L), BizException.class);
        assertThat(eBrandCatDelete.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        // 连锁管理员可维护分类；自定义范围不可删
        ProdCategory allCat = categoryService.create(all(), brandCatReq);
        assertThat(categoryService.tree(all())).extracting(ProductDtos.CategoryNode::getId)
                .containsExactlyInAnyOrder(1L, 2L, allCat.getId());
        BizException eCustomDelete = catchThrowableOfType(() -> categoryService.delete(custom, allCat.getId()), BizException.class);
        assertThat(eCustomDelete.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        categoryService.delete(all(), allCat.getId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_category", Integer.class)).isEqualTo(2);

        // ===== 连锁商品 / SKU / 铺货：门店 40301 =====
        BizException eSku = catchThrowableOfType(
                () -> productService.addSku(store, 501L, skuReq("门店自加规格", "9", 1, 1)), BizException.class);
        assertThat(eSku.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eSku.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");
        BizException eSkuUpd = catchThrowableOfType(
                () -> productService.updateSku(store, 501L, 1L, skuReq("改名", "9", 1, 1)), BizException.class);
        assertThat(eSkuUpd.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eStatus = catchThrowableOfType(() -> {
            ProductDtos.StatusReq r = new ProductDtos.StatusReq();
            r.setStatus(0);
            productService.updateStatus(store, 501L, r);
        }, BizException.class);
        assertThat(eStatus.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        ProductDtos.DistributeReq distReq = new ProductDtos.DistributeReq();
        distReq.setStoreIds(Collections.singletonList(101L));
        BizException eDist = catchThrowableOfType(() -> productService.distribute(store, 501L, distReq), BizException.class);
        assertThat(eDist.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eDist.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_sku", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM prod_product WHERE id = 501", Integer.class)).isEqualTo(1);

        // 门店仍可读取连锁商品（用于选品/营销配置），但不能配置
        assertThat(productService.detail(store, 501L).getProduct().getId()).isEqualTo(501L);
        assertThat(productService.page(store, 1, 10, null, null, null, "CHAIN").getTotal()).isEqualTo(2);

        // 品牌管理员越权写商品/SKU/铺货同样 40301
        BizException eBrandCreate = catchThrowableOfType(() -> productService.create(brand, productReq("品牌越权商品", "10", 1L)), BizException.class);
        assertThat(eBrandCreate.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eBrandUpdate = catchThrowableOfType(
                () -> productService.update(brand, 501L, productReq("品牌越权改名", null, null)), BizException.class);
        assertThat(eBrandUpdate.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eBrandSku = catchThrowableOfType(
                () -> productService.addSku(brand, 501L, skuReq("品牌越权规格", "9", 1, 1)), BizException.class);
        assertThat(eBrandSku.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eBrandDist = catchThrowableOfType(() -> productService.distribute(brand, 501L, distReq), BizException.class);
        assertThat(eBrandDist.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(eBrandDist.getMessage()).isEqualTo("仅连锁管理员可管理连锁商品");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prod_sku", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT name FROM prod_product WHERE id = 501", String.class)).isEqualTo("招牌牛肉面");
    }

    @Test
    void costsAreRestrictedToAllScope() {
        jdbc.update("UPDATE prod_product SET cost_price=10 WHERE id=501");
        UserContext store = ctx(1L,"STORE",0L,Collections.singletonList(101L));
        assertThat(productService.detail(store,501L).getProduct().getCostPrice()).isNull();
        assertThat(productService.page(store,1,10,null,null,null,null).getList())
                .allMatch(p -> p.getCostPrice() == null);
        assertThat(productService.detail(all(),501L).getProduct().getCostPrice()).isNotNull();
    }

    @Test
    void singleShopAutomaticallyReceivesNewProducts() {
        UserContext owner = all();
        owner.setTenantMode("SINGLE");
        doReturn(java.util.Arrays.asList(storeDto(101L,1L,0L),storeDto(201L,2L,11L)))
                .when(orgFeignClient).listStores(null,null);
        mockStore(101L,1L,0L);
        Long id = productService.create(owner,productReq("单店新品","12",1L)).getProduct().getId();
        assertThat(jdbc.queryForList("SELECT store_id FROM prod_product_store WHERE product_id=?",Long.class,id))
                .containsExactly(101L);
    }

    @Autowired
    private ReleaseService releases;

    @Test
    void releaseAtDemoScaleAndSelectionLifecycle() {
        UserContext c=headquarters();
        ReleaseService.Plan p=plan();
        p.stores=new java.util.ArrayList<>();
        p.products=new java.util.ArrayList<>();
        for(long i=0;i<102;i++) p.stores.add(2000+i);
        for(int from=0;from<102;from+=80) {
            List<Long> ids=p.stores.subList(from,Math.min(from+80,102));
            doReturn(ids.stream().map(i->storeDto(i,1L,i%2)).collect(java.util.stream.Collectors.toList()))
                    .when(orgFeignClient).listStores(ids,null);
        }
        for(long i=0;i<133;i++) {
            p.products.add(i+3000);
            jdbc.update("INSERT INTO prod_product(id,tenant_id,source,name,suggest_price) VALUES(?,1,'CHAIN',?,19.90)",i+3000,"餐品"+i);
        }
        ReleaseService.Selection selection=new ReleaseService.Selection();
        selection.name="区域门店";
        selection.kind="STORE";
        selection.ids=p.stores;
        releases.save(c,selection);
        long groupId=((Number)releases.selections(c).get(0).get("id")).longValue();
        assertThat(releases.remove(c,groupId)).isTrue();
        p.stamp=releases.preview(c,p).stamp;
        long id=releases.publish(c,p);
        assertThat(releases.preview(c,p).kept).isEqualTo(13566);
        releases.undo(c,id);
        assertThat(releases.preview(c,p).added).isEqualTo(13566);
    }

    private UserContext headquarters() {
        UserContext c=all();
        c.setTenantMode("CHAIN");
        c.setPermissions(Collections.singletonList("product:product:write"));
        return c;
    }

    private ReleaseService.Plan plan() {
        ReleaseService.Plan p=new ReleaseService.Plan();
        p.title="夏季菜单";
        p.key=java.util.UUID.randomUUID().toString();
        p.products=Arrays.asList(501L,502L);
        p.stores=Arrays.asList(101L,103L);
        doReturn(Arrays.asList(storeDto(101,1,1),storeDto(103,1,0)))
                .when(orgFeignClient).listStores(p.stores,null);
        return p;
    }

    @Test
    void releaseSkipsOverridesAndReplaysAndUndoes() {
        UserContext c=headquarters();
        ReleaseService.Plan p=plan();
        ReleaseService.Preview diff=releases.preview(c,p);
        assertThat(diff.added).isEqualTo(2);
        assertThat(diff.kept).isEqualTo(2);
        assertThat(diff.differences).hasSize(1);
        p.stamp=diff.stamp;
        Long id=releases.publish(c,p);
        assertThat(releases.publish(c,p)).isEqualTo(id);
        assertThat(releases.detail(c,id).get("state")).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM prod_product_store WHERE store_id=103 AND stock=0",Integer.class)).isEqualTo(2);
        releases.undo(c,id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM prod_product_store WHERE store_id=103",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT price_override FROM prod_product_store WHERE store_id=101 AND product_id=501",Integer.class)).isEqualTo(1);
    }

    @Test
    void releaseResetsSelectedFieldsOnlyAndRejectsStaleSnapshot() {
        UserContext c=headquarters();
        ReleaseService.Plan p=plan();
        p.reset=Arrays.asList("price","name");
        p.stamp=releases.preview(c,p).stamp;
        jdbc.update("UPDATE prod_product_store SET local_name='特供',local_category='小吃' WHERE store_id=101 AND product_id=501");
        assertThat(catchThrowableOfType(()->releases.publish(c,p),BizException.class)).isNotNull();
        p.stamp=releases.preview(c,p).stamp;
        Long id=releases.publish(c,p);
        String select="SELECT CONCAT(local_name,local_category,price_override,stock) FROM prod_product_store WHERE store_id=101 AND product_id=501";
        assertThat(jdbc.queryForObject(select,String.class)).isEqualTo("小吃0100");
        releases.undo(c,id);
        assertThat(jdbc.queryForObject(select,String.class)).isEqualTo("特供小吃1100");
    }

    @Test
    void releaseScopeAndScheduledExecution() {
        UserContext c=headquarters();
        ReleaseService.Plan p=plan();
        c.setTenantMode("SINGLE");
        assertThat(catchThrowableOfType(()->releases.preview(c,p),BizException.class)).isNotNull();
        c.setTenantMode("CHAIN");
        p.runAt=System.currentTimeMillis()+3600000;
        p.stamp=releases.preview(c,p).stamp;
        Long id=releases.publish(c,p);
        assertThat(releases.detail(c,id).get("state")).isEqualTo("WAITING");
        jdbc.update("UPDATE prod_release_job SET run_at=0 WHERE id=?",id);
        releases.scheduled(id,c);
        assertThat(releases.detail(c,id).get("state")).isEqualTo("DONE");
        jdbc.update("UPDATE prod_product_store SET stock=10 WHERE store_id=103");
        assertThat(catchThrowableOfType(()->releases.undo(c,id),BizException.class)).isNotNull();
        p.stores=Arrays.asList(101L,201L);
        assertThat(catchThrowableOfType(()->releases.preview(c,p),BizException.class)).isNotNull();
        p.stores=Arrays.asList(101L,103L);
        p.products=Collections.singletonList(503L);
        assertThat(catchThrowableOfType(()->releases.preview(c,p),BizException.class)).isNotNull();
    }
}
