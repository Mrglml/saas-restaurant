package com.restaurant.saas.member.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.common.context.TraceIdHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Component
@Primary
@lombok.RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class MemberOutbox implements MemberEventPublisher {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final MemberEventRelayPublisher relay;

    // 与会员业务共用本地事务，事务回滚时不会留下待发事件。
    @Override public void publish(MemberEventMessage message) {
        if(message==null || !MemberEventRelayPublisher.DISPATCH_EVENTS.contains(message.getEventType()))return;
        message.setTraceId(TraceIdHolder.normalize(TraceIdHolder.get()));
        message.setBizKey(MemberEventRelayPublisher.bizKeyOf(message));
        try {
            db.update("INSERT INTO mem_event_outbox(tenant_id,member_id,event_type,biz_key,payload) "
                    +"VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",message.getTenantId(),message.getMemberId(),
                    message.getEventType(),message.getBizKey(),json.writeValueAsString(message));
        } catch(com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("会员事件无法序列化",e);
        }
    }

    @Scheduled(initialDelayString="${saas.member.outbox-initial-ms:5000}",fixedDelay=1500)
    public void drain() {
        for(Long id:db.queryForList("SELECT id FROM mem_event_outbox WHERE due_at<=NOW() ORDER BY due_at,id LIMIT 32",Long.class)) {
            if(db.update("UPDATE mem_event_outbox SET due_at=TIMESTAMPADD(SECOND,60,NOW()),attempts=attempts+1 "
                    +"WHERE id=? AND due_at<=NOW()",id)!=1)continue;
            try {
                String payload=db.queryForObject("SELECT payload FROM mem_event_outbox WHERE id=?",String.class,id);
                MemberEventMessage msg=json.readValue(payload,MemberEventMessage.class);
                TraceIdHolder.set(msg.getTraceId());
                org.slf4j.MDC.put("traceId",msg.getTraceId());
                if(relay.dispatchQuietly(msg)){
                    db.update("UPDATE mem_event_outbox SET sent_at=NOW(),due_at=NULL WHERE id=?",id);
                    log.info("event=MEMBER_EVENT trace={} id={} sent",msg.getTraceId(),id);
                } else log.warn("event=MEMBER_EVENT trace={} id={} pending",msg.getTraceId(),id);
            } catch(Exception failure) {
                log.warn("会员消息待重试 id={}",id,failure);
            } finally {
                TraceIdHolder.clear();
                org.slf4j.MDC.remove("traceId");
            }
        }
    }

    @Scheduled(initialDelay=60000,fixedDelay=3600000)
    public void cleanup() {
        db.update("DELETE FROM mem_event_outbox WHERE sent_at < DATE_SUB(NOW(),INTERVAL 30 DAY) LIMIT 1000");
    }
}
