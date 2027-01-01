package com.restaurant.saas.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.*;
import com.restaurant.saas.api.member.*;
import com.restaurant.saas.api.product.*;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.List;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/** 订单行是恢复日志。调用前登记，确认后按位清除。远端幂等，重启后按到期时间继续。 */
@Service
@lombok.RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class OrderRecovery {
    static final int STOCK=1, POINTS=2, COUPON=4, REWARD=8, BASE=16;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TradeOrderMapper orders;
    private final TradeSupport support;
    private final ProductFeignClient product;
    private final MemberFeignClient member;
    private final MarketingFeignClient marketing;

    void prepare(TradeOrder o,int bit,long coupon,int points,ProductApiDtos.StockOpReq stock) throws Exception {
        int changed=db.update("UPDATE trade_order SET recovery_steps=recovery_steps|?,coupon_instance_id=?,used_points=?,"
                +"recovery_stock=?,recovery_at=TIMESTAMPADD(SECOND,90,NOW()) "
                +"WHERE id=? AND tenant_id=? AND status='CREATED' AND calc_hash='' AND aborting=0",
                bit,coupon,points,stock==null?null:json.writeValueAsString(stock),o.getId(),o.getTenantId());
        if(changed!=1)throw new BizException(ErrorCode.STATE_CHANGED,"订单已进入补偿流程");
    }

    void confirmed(long id,int bit) {
        db.update("UPDATE trade_order SET recovery_steps=recovery_steps & ? WHERE id=?",~bit,id);
    }

    void abort(long id) {
        // 与落单事务争用同一行，已落单时不能执行任何释放。
        if(db.update("UPDATE trade_order SET aborting=1,recovery_at=NOW() WHERE id=? AND calc_hash='' "
                +"AND status='CREATED' AND aborting=0 AND order_type IN ('NORMAL','DINE_IN')",id)==1)retry(id);
    }

    @Scheduled(initialDelay=15000,fixedDelay=10000)
    public void sweep() {
        Integer stalled=db.queryForObject("SELECT COUNT(*) FROM trade_order WHERE recovery_at IS NOT NULL AND recovery_attempts>=3",Integer.class);
        if(stalled>0)log.warn("alert=order_recovery_backlog attempts_min=3 count={}",stalled);
        List<Long> due=db.queryForList("SELECT id FROM trade_order WHERE recovery_at<=NOW() ORDER BY recovery_at,id LIMIT 50",Long.class);
        for(Long id:due) {
            try { retry(id); }
            catch(Exception ex){log.error("订单恢复失败 id={}",id,ex);}
        }
    }

    private void retry(long id) {
        String previous=com.restaurant.saas.common.context.TraceIdHolder.get();
        try {
            String trace=com.restaurant.saas.common.context.TraceIdHolder.normalize(previous);
            com.restaurant.saas.common.context.TraceIdHolder.set(trace);
            org.slf4j.MDC.put("traceId",trace);
            recover(id,trace);
        } finally {
            if(previous==null) {
                com.restaurant.saas.common.context.TraceIdHolder.clear();
                org.slf4j.MDC.remove("traceId");
            } else {
                com.restaurant.saas.common.context.TraceIdHolder.set(previous);
                org.slf4j.MDC.put("traceId",previous);
            }
        }
    }

    private void recover(long id,String trace) {
        if(db.update("UPDATE trade_order SET aborting=IF(calc_hash='',1,aborting),recovery_attempts=recovery_attempts+1,"
                +"recovery_at=TIMESTAMPADD(SECOND,30,NOW()) WHERE id=? AND recovery_at<=NOW()",id)!=1)return;
        TradeOrder o=orders.selectById(id);
        if(o==null)return;
        Map<String,Object> row=db.queryForMap("SELECT recovery_steps,recovery_stock,aborting+0 AS should_abort FROM trade_order WHERE id=?",id);
        int steps=((Number)row.get("recovery_steps")).intValue();
        log.info("event=ORDER_RECOVERY trace={} tenant={} order={} steps={}",trace,o.getTenantId(),o.getOrderNo(),steps);
        if(((Number)row.get("should_abort")).intValue()==1 && "".equals(o.getCalcHash()) && "CREATED".equals(o.getStatus())) {
            if((steps&STOCK)!=0)attempt(o,STOCK,()->{
                ProductApiDtos.StockOpReq req=json.readValue((String)row.get("recovery_stock"),ProductApiDtos.StockOpReq.class);
                req.setBookingOnly(true);
                return Boolean.TRUE.equals(product.release(req).getSuccess());
            });
            if((steps&POINTS)!=0)attempt(o,POINTS,()->{
                MemberApiDtos.PointsReq req=new MemberApiDtos.PointsReq();
                req.setTenantId(o.getTenantId());
                req.setMemberId(o.getMemberId());
                req.setBizNo(o.getOrderNo());
                req.setPoints(o.getUsedPoints());
                req.setRemark("下单失败返还积分");
                return member.pointsRelease(req)!=null;
            });
            if((steps&COUPON)!=0)attempt(o,COUPON,()->{
                MarketingApiDtos.CouponOpReq req=support.couponOp(o,o.getCouponInstanceId());
                req.setCompensate(true);
                return marketing.releaseCoupon(req)!=null;
            });
            db.update("DELETE FROM trade_order WHERE id=? AND aborting=1 AND calc_hash='' AND recovery_steps=0",id);
        } else if("PAID".equals(o.getStatus()) || "COMPLETED".equals(o.getStatus())) {
            paid(o,steps);
        } else if("REFUNDED".equals(o.getStatus())) {
            db.update("UPDATE trade_order SET recovery_at=NULL WHERE id=?",id);
        }
    }

    void paid(TradeOrder o,int steps) {
        if((steps&COUPON)!=0)attempt(o,COUPON,()->{
            if(o.getCouponInstanceId()==null || o.getCouponInstanceId()<=0)return true;
            return "USED".equals(marketing.useCoupon(support.couponOp(o,o.getCouponInstanceId())).getStatus());
        });
        if((steps&STOCK)!=0)attempt(o,STOCK,()->{
            if(!"SECKILL".equals(o.getOrderType()) && o.getStoreId()!=null && o.getStoreId()>0) {
                List<TradeOrderItem> items=support.itemsOf(o.getId());
                if(!items.isEmpty() && !Boolean.TRUE.equals(product.settle(
                        support.stockReq(o.getTenantId(),o.getStoreId(),o.getOrderNo(),items)).getSuccess()))return false;
            }
            orders.markStockSettled(o.getTenantId(),o.getOrderNo());
            return true;
        });
        if((steps&REWARD)!=0) {
            if(o.getMemberId()==null || o.getMemberId()<=0)confirmed(o.getId(),REWARD);
            else {
                try {
                    MarketingApiDtos.DispatchReq d=new MarketingApiDtos.DispatchReq();
                    d.setTenantId(o.getTenantId());
                    d.setMemberId(o.getMemberId());
                    d.setEventType("PAY_SUCCESS");
                    d.setBizKey(o.getOrderNo());
                    d.setStoreId(o.getStoreId());
                    d.setBrandId(o.getBrandId());
                    d.setOrderNo(o.getOrderNo());
                    d.setAmount(TradeSupport.scale2(o.getPaidAmount()));
                    MarketingApiDtos.DispatchResp result=java.util.Objects.requireNonNull(marketing.dispatchRewards(d));
                    if(Boolean.TRUE.equals(result.getOrderRewardApplied()))confirmed(o.getId(),REWARD);
                    else if(db.update("UPDATE trade_order SET recovery_steps=(recovery_steps & ?) | ? WHERE id=? "
                            +"AND (recovery_steps & ?)<>0",~REWARD,BASE,o.getId(),REWARD)==1)steps|=BASE;
                } catch(Exception e) {
                    // 响应丢失不等于没命中奖励，不能再叠加基础积分。
                    log.warn("支付奖励待核对 order={}",o.getOrderNo(),e);
                }
            }
        }
        if((steps&BASE)!=0)attempt(o,BASE,()->baseEarn(o));
        db.update("UPDATE trade_order SET recovery_at=NULL WHERE id=? AND recovery_steps=0",o.getId());
    }

    private void attempt(TradeOrder o,int bit,java.util.concurrent.Callable<Boolean> action) {
        try {
            if(action.call()) { confirmed(o.getId(),bit); return; }
            log.warn("订单资源未确认 tenant={} order={} step={}",o.getTenantId(),o.getOrderNo(),bit);
        } catch(Exception e) {
            log.warn("订单资源待重试 tenant={} order={} step={}",o.getTenantId(),o.getOrderNo(),bit,e);
        }
    }
    /** 降级兜底：未命中 ORDER_REWARD 活动时按会员规则 POINT.EARN_PER_YUAN / GROWTH.PER_YUAN 发基础积分与成长值。 */
    private boolean baseEarn(TradeOrder o) {
        try {
            MemberApiDtos.EffectiveRules rules = member.effectiveRules(o.getTenantId(), o.getStoreId());
            if(rules==null)return false;
            int earnPerYuan = ruleInt(rules, "POINT.EARN_PER_YUAN");
            int growthPerYuan = ruleInt(rules, "GROWTH.PER_YUAN");
            BigDecimal paid = TradeSupport.scale2(o.getPaidAmount());
            int points = paid.multiply(BigDecimal.valueOf(earnPerYuan)).setScale(0, RoundingMode.FLOOR).intValue();
            int growth = paid.multiply(BigDecimal.valueOf(growthPerYuan)).setScale(0, RoundingMode.FLOOR).intValue();
            if (points > 0) {
                MemberApiDtos.PointsReq pr = new MemberApiDtos.PointsReq();
                pr.setTenantId(o.getTenantId());
                pr.setMemberId(o.getMemberId());
                pr.setPoints(points);
                pr.setBizNo(o.getOrderNo() + "-EARN");
                pr.setRemark("支付基础积分");
                if(member.pointsAdd(pr)==null)return false;
            }
            if (growth > 0) {
                MemberApiDtos.GrowthReq gr = new MemberApiDtos.GrowthReq();
                gr.setTenantId(o.getTenantId());
                gr.setMemberId(o.getMemberId());
                gr.setGrowth(growth);
                gr.setBizNo(o.getOrderNo() + "-GROWTH");
                if(member.growthAdd(gr)==null)return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("基础积分/成长补发失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
            return false;
        }
    }

    private int ruleInt(MemberApiDtos.EffectiveRules rules, String key) {
        if (rules == null || rules.getRules() == null || !rules.getRules().containsKey(key)) return 0;
        MemberApiDtos.RuleItem item = rules.getRules().get(key);
        if (item == null || item.getValue() == null) return 0;
        try {
            return new BigDecimal(item.getValue().trim()).intValue();
        } catch (Exception e) {
            return 0;
        }
    }

}
