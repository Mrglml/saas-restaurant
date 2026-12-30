package com.restaurant.saas.trade.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.Logical;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.trade.service.CounterService;
import com.restaurant.saas.trade.service.CounterService.Tab;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/trade/counter/{store}")
@RequiresPermission(value={"trade:order:list","trade:order:write"}, logical=Logical.AND)
@RequiredArgsConstructor
public class CounterController {
    private final CounterService service;
    private UserContext user() { return UserContextHolder.require(); }

    @GetMapping("/menu")
    public R<?> menu(@PathVariable long store) { return R.ok(service.menu(user(),store)); }

    @GetMapping("/tabs")
    public R<?> tabs(@PathVariable long store) { return R.ok(service.tabs(user(),store)); }

    @PostMapping("/tabs")
    public R<?> save(@PathVariable long store,@RequestBody Tab tab) {
        return R.ok(service.save(user(),store,tab));
    }

    @PostMapping("/tabs/{id}/{revision}/discard")
    public R<?> discard(@PathVariable long store,@PathVariable long id,@PathVariable String revision) {
        service.discard(user(),store,id,revision);
        return R.ok(true);
    }

    @PostMapping("/tabs/{id}/{revision}/quote")
    public R<?> quote(@PathVariable long store,@PathVariable long id,@PathVariable String revision) {
        return R.ok(service.quote(user(),store,id,revision));
    }

    @PostMapping("/tabs/{id}/{revision}/submit")
    public R<?> submit(@PathVariable long store,@PathVariable long id,@PathVariable String revision,
                       @RequestBody com.restaurant.saas.trade.dto.TradeDtos.OrderCreateReq request) {
        return R.ok(service.submit(user(),store,id,revision,request.getCalcHash()));
    }

    @GetMapping("/tickets")
    public R<?> tickets(@PathVariable long store) { return R.ok(service.tickets(user(),store)); }

    @PostMapping("/tickets/{no}/{stage}")
    public R<?> advance(@PathVariable long store,@PathVariable String no,@PathVariable int stage) {
        service.advance(user(),store,no,stage);
        return R.ok(true);
    }
}
