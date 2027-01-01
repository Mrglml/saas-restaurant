package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.*;
import com.restaurant.saas.product.service.SupplyService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/product/supply")
@RequiredArgsConstructor
@RequiresPermission(value={"product:store:list","product:store:write"},logical=Logical.AND)
public class SupplyController {
    private final SupplyService supply;
    private final SupplyJson json;
    private UserContext user(){return UserContextHolder.require();}

    @GetMapping("/{store}")
    public R<?> overview(@PathVariable long store){return R.ok(json.of(supply.overview(user(),store)));}

    @GetMapping("/{store}/flows")
    public R<?> flows(@PathVariable long store,@RequestParam(required=false) Long before,@RequestParam(required=false) Long material){
        return R.ok(json.of(supply.flows(user(),store,before,material)));
    }

    @PostMapping("/materials")
    @RequiresPermission(value={"product:store:list","product:store:write","product:product:write"},logical=Logical.AND)
    public R<?> material(@RequestBody SupplyService.Catalog req){
        supply.catalog(user(),false,req);
        return R.ok(true);
    }

    @PostMapping("/suppliers")
    @RequiresPermission(value={"product:store:list","product:store:write","product:product:write"},logical=Logical.AND)
    public R<?> supplier(@RequestBody SupplyService.Catalog req){
        supply.catalog(user(),true,req);
        return R.ok(true);
    }

    @PostMapping("/{store}/movements")
    public R<?> move(@PathVariable long store,@RequestBody SupplyService.Movement req){
        supply.move(user(),store,req);
        return R.ok(true);
    }

    @PostMapping("/{store}/recipe")
    public R<?> recipe(@PathVariable long store,@RequestBody SupplyService.Recipe req){
        supply.recipe(user(),store,req);
        return R.ok(true);
    }
}
