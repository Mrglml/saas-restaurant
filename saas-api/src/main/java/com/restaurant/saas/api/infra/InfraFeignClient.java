package com.restaurant.saas.api.infra;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** auth / 其它服务调用 saas-infra 的内部审计日志写入接口。 */
@FeignClient(name = "saas-infra", url = "${saas.infra.url:http://localhost:8103}", path = "/internal/infra")
public interface InfraFeignClient {

    @PostMapping("/login-logs")
    void recordLoginLog(@RequestBody InfraLogDtos.LoginLogDTO dto);

    @PostMapping("/oper-logs")
    void recordOperLog(@RequestBody InfraLogDtos.OperLogDTO dto);
}
