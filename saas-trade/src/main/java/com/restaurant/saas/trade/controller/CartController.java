package com.restaurant.saas.trade.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.service.CartService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 购物车接口（/api/trade/cart/**）：按门店 + 会员维护，实时批量算价；结算走 /api/trade/calculate + /api/trade/orders。 */
@RestController
@RequestMapping("/api/trade/cart")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping
@RequiresPermission("trade:cart:list")
    public R<TradeDtos.CartVO> list(@RequestParam("storeId") Long storeId,
                                    @RequestParam(value = "memberId", required = false) Long memberId) {
        return R.ok(cartService.list(UserContextHolder.require(), storeId, memberId));
    }

    @PostMapping("/items")
@RequiresPermission("trade:cart:write")
    public R<TradeDtos.CartVO> add(@RequestBody TradeDtos.CartAddReq req) {
        return R.ok(cartService.add(UserContextHolder.require(), req));
    }

    @PutMapping("/items/{id}")
@RequiresPermission("trade:cart:write")
    public R<TradeDtos.CartVO> updateQty(@PathVariable("id") Long id, @RequestBody TradeDtos.CartQtyReq req) {
        return R.ok(cartService.updateQty(UserContextHolder.require(), id, req));
    }

    @DeleteMapping("/items/{id}")
@RequiresPermission("trade:cart:write")
    public R<TradeDtos.CartVO> remove(@PathVariable("id") Long id) {
        return R.ok(cartService.remove(UserContextHolder.require(), id));
    }

    @DeleteMapping
@RequiresPermission("trade:cart:write")
    public R<TradeDtos.CartVO> clear(@RequestParam("storeId") Long storeId,
                                     @RequestParam(value = "memberId", required = false) Long memberId) {
        return R.ok(cartService.clear(UserContextHolder.require(), storeId, memberId));
    }
}
