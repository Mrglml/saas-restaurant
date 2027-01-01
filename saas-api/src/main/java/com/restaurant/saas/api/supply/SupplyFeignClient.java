package com.restaurant.saas.api.supply;

import lombok.Data;
import java.util.List;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name="saas-supply",url="${saas.supply.url:http://localhost:8111}",path="/internal/supply")
public interface SupplyFeignClient {
    @Data
    class Booking {
        private Long tenantId,storeId;
        private String bizNo;
        private Map<String,Integer> allocations;
    }
    @GetMapping("/restock")
    List<String> restock(@RequestParam("tenantId") long tenant,@RequestParam("storeId") long store);
    @GetMapping("/capacity")
    Map<Long,Integer> capacity(@RequestParam("tenantId") long tenant,@RequestParam("storeId") long store);
    @GetMapping("/costs")
    Map<Long,String> costs(@RequestParam("tenantId") long tenant,@RequestParam("storeId") long store);
    @PostMapping("/reserve")
    Long reserve(@RequestBody Booking request);
    @PostMapping("/release")
    Boolean release(@RequestBody Booking request);
}
