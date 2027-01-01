package com.restaurant.saas.supply.service;

import com.restaurant.saas.api.supply.SupplyFeignClient.Booking;
import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/supply")
@RequiredArgsConstructor
public class SupplyInternalController {
    private final SupplyService stock;
    private final RestockService restock;

    @GetMapping("/restock")
    public List<String> restock(@RequestParam long tenantId,@RequestParam long storeId) {
        return restock.tomorrow(tenantId,storeId);
    }
    @GetMapping("/capacity")
    public Map<Long,Integer> capacity(@RequestParam long tenantId,@RequestParam long storeId) {
        return stock.capacity(tenantId,storeId);
    }
    @GetMapping("/costs")
    public Map<Long,String> costs(@RequestParam long tenantId,@RequestParam long storeId) {
        return stock.costs(tenantId,storeId);
    }
    @PostMapping("/reserve")
    public Long reserve(@RequestBody Booking request) {
        return stock.reserve(request);
    }
    @PostMapping("/release")
    public Boolean release(@RequestBody Booking request) {
        stock.restore(request);
        return true;
    }
}
