package com.restaurant.saas.insight.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.insight.dto.OwnerDtos.Advice;
import com.restaurant.saas.insight.dto.OwnerDtos.Ask;
import com.restaurant.saas.insight.service.OwnerAdvisor;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/insight/ai/owner")
@RequiresPermission("insight:ai:use")
@RequiredArgsConstructor
public class OwnerAdvisorController {
    private final OwnerAdvisor advisor;

    @PostMapping("/ask")
    public R<Advice> ask(@RequestBody Ask request) {
        return R.ok(advisor.ask(UserContextHolder.require(), request));
    }
}
