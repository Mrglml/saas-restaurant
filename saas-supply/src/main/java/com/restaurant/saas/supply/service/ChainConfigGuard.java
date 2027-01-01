package com.restaurant.saas.supply.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;

/**
 * 连锁配置数据范围校验：连锁商品、SKU、商品分类属于连锁总部的配置对象，
 * 仅 ALL 范围（连锁管理员；SINGLE 单店租户的老板同样是 ALL）可维护。
 * 品牌管理员、门店店长/店员只能读取和使用，不参与连锁级配置。
 */
final class ChainConfigGuard {

    private ChainConfigGuard() {
    }

    static void requireChainManage(UserContext ctx, String target) {
        String scope = ctx == null ? null : ctx.getDataScope();
        if (!"ALL".equals(scope)) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅连锁管理员可管理" + target);
        }
    }
    static void check(boolean ok,String message) {
        if (!ok) throw new BizException(ErrorCode.BAD_REQUEST,message);
    }
}
