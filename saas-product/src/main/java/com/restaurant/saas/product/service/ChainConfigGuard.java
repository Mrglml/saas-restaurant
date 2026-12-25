package com.restaurant.saas.product.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;

/**
 * 连锁配置数据范围校验：连锁商品、商品分类、SKU 等租户级配置仅连锁 / 品牌管理员（ALL / BRAND）可维护，
 * 门店账号（STORE / CUSTOM）只能查看和使用连锁下发的商品，不参与配置。
 */
final class ChainConfigGuard {

    private ChainConfigGuard() {
    }

    static void requireChainManage(UserContext ctx, String target) {
        String scope = ctx == null ? null : ctx.getDataScope();
        if (!"ALL".equals(scope) && !"BRAND".equals(scope)) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅连锁/品牌管理员可管理" + target);
        }
    }
}
