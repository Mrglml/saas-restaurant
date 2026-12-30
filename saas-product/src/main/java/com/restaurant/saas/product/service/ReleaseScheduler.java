package com.restaurant.saas.product.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.constant.HeaderNames;
import com.restaurant.saas.common.exception.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import java.util.Map;

@Component
@EnableScheduling
public class ReleaseScheduler {
    private final ReleaseService releases;
    private final JdbcTemplate db;
    private final RestTemplate client;
    private final String url;
    private final HttpEntity<Void> request;

    public ReleaseScheduler(ReleaseService releases,JdbcTemplate db,
            @Value("${SAAS_SYSTEM_URL:http://localhost:8102}") String system,
            @Value("${saas.internal.token:${INTERNAL_TOKEN:saas-internal-demo-token}}") String token) {
        this.db=db;
        this.releases=releases;
        this.url=system+"/internal/system/users/current?tenantId={tenant}&userId={user}";
        HttpHeaders headers=new HttpHeaders();
        headers.set(HeaderNames.INTERNAL_TOKEN,token);
        this.request=new HttpEntity<>(headers);
        SimpleClientHttpRequestFactory factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        client=new RestTemplate(factory);
    }

    @Scheduled(initialDelay=30000,fixedDelay=30000)
    public void run() {
        for(Map<String,Object> row:db.queryForList("SELECT id,tenant_id,operator_id FROM prod_release_job WHERE state='WAITING' AND run_at<=? ORDER BY run_at LIMIT 10",System.currentTimeMillis())) {
            long id=((Number)row.get("id")).longValue();
            try {
                UserContext current=client.exchange(url,HttpMethod.GET,request,UserContext.class,row.get("tenant_id"),row.get("operator_id")).getBody();
                if(current==null || !current.getTenantId().equals(row.get("tenant_id")) || !current.getUserId().equals(row.get("operator_id")))
                    throw new IllegalStateException();
                releases.scheduled(id,current);
            } catch (Exception e) {
                String reason=e instanceof BizException?e.getMessage():"执行失败，请检查操作人授权与服务状态后重新预览";
                db.update("UPDATE prod_release_job SET state='FAILED',reason=?,finished_at=? WHERE id=? AND state='WAITING'",
                        reason,System.currentTimeMillis(),id);
            }
        }
    }
}
