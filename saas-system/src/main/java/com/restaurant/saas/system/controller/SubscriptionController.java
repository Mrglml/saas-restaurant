package com.restaurant.saas.system.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.system.service.SubscriptionService;
import com.restaurant.saas.system.service.SubscriptionService.Form;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/system/billing")
public class SubscriptionController {
    private final SubscriptionService billing;

    @GetMapping
    public R<?> view(){ return R.ok(billing.view(UserContextHolder.require())); }

    @PostMapping("/{kind:tenant|plan}")
    public R<?> manage(@PathVariable String kind,@RequestBody Form form){
        billing.manage(UserContextHolder.require(),kind,form);
        return R.ok(true);
    }

    @PostMapping("/onboard")
    public R<?> onboard(@RequestBody Form form){
        billing.onboard(UserContextHolder.require(),form);
        return R.ok(true);
    }

    @PostMapping("/request")
    public R<?> request(@RequestBody Form form){
        billing.request(UserContextHolder.require(),form);
        return R.ok(true);
    }

    @PostMapping("/mock-pay")
    public R<?> mockPay(@RequestBody Form form){
        billing.mockPay(UserContextHolder.require(),form.id);
        return R.ok(true);
    }

    @PostMapping("/decide")
    public R<?> decide(@RequestBody Form form){
        billing.decide(UserContextHolder.require(),form);
        return R.ok(true);
    }
}
