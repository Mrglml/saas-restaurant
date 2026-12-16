package com.restaurant.saas.api.org;

import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** member / product / marketing / trade 调用 saas-org 的内部接口（无 Nacos 时按 saas.org.url 直连）。 */
@FeignClient(name = "saas-org", url = "${saas.org.url:http://localhost:8104}", path = "/internal/org")
public interface OrgFeignClient {

    @GetMapping("/stores/{id}")
    OrgStoreDTO getStore(@PathVariable("id") Long id);

    /** ids、brandId 至少传一个；都不传返回全部门店（仅内部使用）。 */
    @GetMapping("/stores")
    List<OrgStoreDTO> listStores(@RequestParam(value = "ids", required = false) List<Long> ids,
                                 @RequestParam(value = "brandId", required = false) Long brandId);
}
