package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.Logical;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.product.service.PurchaseService;
import com.restaurant.saas.product.service.PurchaseService.Request;
import com.restaurant.saas.product.service.RestockService;
import com.restaurant.saas.product.service.SupplyService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/product/supply/{store}/purchases")
@RequiredArgsConstructor
@RequiresPermission(value={"product:store:list","product:store:write"},logical=Logical.AND)
public class PurchaseController {
    private final PurchaseService purchases;
    private final RestockService restock;
    private final SupplyService supply;
    private final SupplyJson json;

    @GetMapping("/plan")
    public R<?> plan(@PathVariable long store,@RequestParam(defaultValue="1") int days) {
        UserContext c = UserContextHolder.require();
        supply.access(c,store);
        return R.ok(json.of(restock.plan(c.getTenantId(),store,days)));
    }

    @GetMapping
    public R<?> orders(@PathVariable long store,@RequestParam(required=false) Long before,
                       @RequestParam(required=false) String state) {
        return R.ok(json.of(purchases.orders(UserContextHolder.require(),store,before,state)));
    }

    @GetMapping("/{id}/receipts")
    public R<?> receipts(@PathVariable long store,@PathVariable long id) {
        return R.ok(json.of(purchases.receipts(UserContextHolder.require(),store,id)));
    }

    @PostMapping
    public R<?> create(@PathVariable long store,@RequestBody Request request) {
        return R.ok(purchases.create(UserContextHolder.require(),store,request));
    }

    @PostMapping("/{id}/receive")
    public R<?> receive(@PathVariable long store,@PathVariable long id,@RequestBody Request request) {
        return R.ok(purchases.receive(UserContextHolder.require(),store,id,request));
    }

    @PostMapping("/{id}/{action:approve|reject|close}")
    public R<?> decide(@PathVariable long store,@PathVariable long id,@PathVariable String action,
                       @RequestBody Request request) {
        purchases.decide(UserContextHolder.require(),store,id,action,request);
        return R.ok(true);
    }
}
