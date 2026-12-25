package com.restaurant.saas.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdCategory;
import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.mapper.ProdCategoryMapper;
import com.restaurant.saas.product.mapper.ProdProductMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 商品分类树（租户内两级/多级均可）。 */
@Service
public class CategoryService {

    private final ProdCategoryMapper categoryMapper;
    private final ProdProductMapper productMapper;

    public CategoryService(ProdCategoryMapper categoryMapper, ProdProductMapper productMapper) {
        this.categoryMapper = categoryMapper;
        this.productMapper = productMapper;
    }

    public List<ProductDtos.CategoryNode> tree(UserContext ctx) {
        List<ProdCategory> rows = categoryMapper.selectList(new LambdaQueryWrapper<ProdCategory>()
                .eq(ProdCategory::getTenantId, ctx.getTenantId())
                .orderByAsc(ProdCategory::getSort).orderByAsc(ProdCategory::getId));
        Map<Long, ProductDtos.CategoryNode> nodes = new LinkedHashMap<>();
        for (ProdCategory c : rows) nodes.put(c.getId(), toNode(c));
        List<ProductDtos.CategoryNode> roots = new ArrayList<>();
        for (ProdCategory c : rows) {
            ProductDtos.CategoryNode node = nodes.get(c.getId());
            if (c.getParentId() == null || c.getParentId() == 0 || !nodes.containsKey(c.getParentId())) {
                roots.add(node);
            } else {
                nodes.get(c.getParentId()).getChildren().add(node);
            }
        }
        return roots;
    }

    public ProdCategory create(UserContext ctx, ProdCategory req) {
        ChainConfigGuard.requireChainManage(ctx, "商品分类");
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分类名称不能为空");
        }
        Long tenantId = ctx.getTenantId();
        Long parentId = req.getParentId() == null ? 0L : req.getParentId();
        if (parentId > 0) requireCategory(tenantId, parentId);
        LocalDateTime now = LocalDateTime.now();
        ProdCategory row = new ProdCategory();
        row.setTenantId(tenantId);
        row.setParentId(parentId);
        row.setName(req.getName().trim());
        row.setSort(req.getSort() == null ? 0 : req.getSort());
        row.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        categoryMapper.insert(row);
        return row;
    }

    public ProdCategory update(UserContext ctx, Long id, ProdCategory req) {
        ChainConfigGuard.requireChainManage(ctx, "商品分类");
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        Long tenantId = ctx.getTenantId();
        ProdCategory row = requireCategory(tenantId, id);
        if (req.getName() != null) {
            if (req.getName().trim().isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "分类名称不能为空");
            row.setName(req.getName().trim());
        }
        if (req.getParentId() != null) {
            if (req.getParentId().equals(id)) throw new BizException(ErrorCode.BAD_REQUEST, "父分类不能是自己");
            if (req.getParentId() > 0) requireCategory(tenantId, req.getParentId());
            row.setParentId(req.getParentId());
        }
        if (req.getSort() != null) row.setSort(req.getSort());
        if (req.getStatus() != null) row.setStatus(req.getStatus());
        row.setUpdatedAt(LocalDateTime.now());
        categoryMapper.updateById(row);
        return row;
    }

    public void delete(UserContext ctx, Long id) {
        ChainConfigGuard.requireChainManage(ctx, "商品分类");
        Long tenantId = ctx.getTenantId();
        requireCategory(tenantId, id);
        Integer children = categoryMapper.selectCount(new LambdaQueryWrapper<ProdCategory>()
                .eq(ProdCategory::getTenantId, tenantId).eq(ProdCategory::getParentId, id));
        if (children != null && children > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "存在子分类，不能删除");
        }
        Integer products = productMapper.selectCount(new LambdaQueryWrapper<ProdProduct>()
                .eq(ProdProduct::getTenantId, tenantId).eq(ProdProduct::getCategoryId, id));
        if (products != null && products > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分类下存在商品，不能删除");
        }
        categoryMapper.deleteById(id);
    }

    private ProdCategory requireCategory(Long tenantId, Long id) {
        ProdCategory c = categoryMapper.selectById(id);
        if (c == null || !tenantId.equals(c.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "分类不存在");
        }
        return c;
    }

    private ProductDtos.CategoryNode toNode(ProdCategory c) {
        ProductDtos.CategoryNode n = new ProductDtos.CategoryNode();
        n.setId(c.getId());
        n.setParentId(c.getParentId());
        n.setName(c.getName());
        n.setSort(c.getSort());
        n.setStatus(c.getStatus());
        return n;
    }
}
