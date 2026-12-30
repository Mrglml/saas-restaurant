package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.product.service.ReleaseService;
import com.restaurant.saas.product.service.ReleaseService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/product/releases")
@RequiresPermission("product:product:write")
@RequiredArgsConstructor
public class ReleaseController {
    private final ReleaseService service;
    private UserContext user() { return UserContextHolder.require(); }

    @GetMapping
    public R<List<Map<String,Object>>> history() { return R.ok(service.history(user())); }

    @GetMapping("/{id}")
    public R<Map<String,Object>> detail(@PathVariable("id") long id) { return R.ok(service.detail(user(),id)); }

    @GetMapping("/selections")
    public R<List<Map<String,Object>>> selections() { return R.ok(service.selections(user())); }

    @PostMapping("/selections")
    public R<Boolean> save(@RequestBody Selection req) {
        service.save(user(),req);
        return R.ok(true);
    }

    @DeleteMapping("/selections/{id}")
    public R<Boolean> remove(@PathVariable("id") long id) { return R.ok(service.remove(user(),id)); }

    @PostMapping("/preview")
    public R<Preview> preview(@RequestBody Plan req) { return R.ok(service.preview(user(),req)); }

    @PostMapping
    public R<Long> publish(@RequestBody Plan req) { return R.ok(service.publish(user(),req)); }

    @PostMapping("/{id}/cancel")
    public R<Boolean> cancel(@PathVariable("id") long id) { return R.ok(service.cancel(user(),id)); }

    @PostMapping("/{id}/undo")
    public R<Boolean> undo(@PathVariable("id") long id) {
        service.undo(user(),id);
        return R.ok(true);
    }
}
