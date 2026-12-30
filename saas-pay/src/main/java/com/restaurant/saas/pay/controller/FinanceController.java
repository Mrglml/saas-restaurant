package com.restaurant.saas.pay.controller;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.support.FinanceScope;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.*;
import com.restaurant.saas.framework.security.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/pay/finance")
@RequiresPermission(value={"trade:stats:read","pay:payment:list"},logical=Logical.AND)
public class FinanceController {
    private final NamedParameterJdbcTemplate db;
    private final OrgFeignClient org;

    @GetMapping
    public R<?> report(@RequestParam String from,@RequestParam String to,@RequestParam(required=false) Long storeId) {
        return R.ok(receipts(UserContextHolder.require(),from,to,storeId));
    }

    public List<Map<String,Object>> receipts(UserContext c,String from,String to,Long store) {
        Map<String,Object> args=FinanceScope.range(c,org,store,from,to);
        List<Map<String,Object>> rows=db.queryForList("SELECT p.store_id AS store,p.biz_type AS kind,p.biz_no AS number,p.pay_no AS payment,"
                +" p.channel,p.amount AS paid,DATE_FORMAT(p.notify_time,'%Y-%m-%d') AS day,"
                +" COALESCE((SELECT SUM(r.amount) FROM pay_refund r WHERE r.tenant_id=p.tenant_id AND r.pay_no=p.pay_no AND r.status='SUCCESS'),0) AS returned"
                +" FROM pay_payment p WHERE p.tenant_id=:tenant AND p.status='SUCCESS' AND p.notify_time>=:start AND p.notify_time<:end"
                +(args.containsKey("stores")?" AND p.store_id IN (:stores)":"")+" ORDER BY p.notify_time DESC,p.id DESC LIMIT 10001",args);
        FinanceScope.limit(rows);
        return rows;
    }

    @Data
    public static class Shift {
        public Long id;
        public BigDecimal counted;
        public String note;
    }

    private Map<String,Object> scope(long store) {
        UserContext c=UserContextHolder.require();
        Map<String,Object> args=FinanceScope.stores(c,org,store);
        OrgStoreDTO s=org.getStore(store);
        if(store<=0 || s==null || !c.getTenantId().equals(s.getTenantId()) || !Long.valueOf(store).equals(s.getId()))
            throw new BizException(ErrorCode.FORBIDDEN,"门店不可用");
        args.put("store",store);
        args.put("actor",c.getUserId());
        return args;
    }

    private Map<String,Object> totals(Map<String,Object> args) {
        String sql="SELECT COALESCE(SUM(IF(kind='ORDER' AND movement='P',amount,0)),0) sales,"
                +" COALESCE(SUM(IF(kind='TOPUP' AND movement='P',amount,0)),0) topups,"
                +" COALESCE(SUM(IF(movement='R',amount,0)),0) refunds,"
                +" COALESCE(SUM(IF(channel='BALANCE',IF(movement='P',amount,-amount),0)),0) wallet_net FROM ("
                +" SELECT p.biz_type kind,p.channel,p.amount,'P' movement FROM pay_payment p"
                +" WHERE p.tenant_id=:tenant AND p.store_id=:store AND p.status='SUCCESS' AND p.notify_time>=:start AND p.notify_time<:end"
                +" UNION ALL SELECT p.biz_type,p.channel,r.amount,'R' FROM pay_refund r JOIN pay_payment p ON p.tenant_id=r.tenant_id AND p.pay_no=r.pay_no"
                +" WHERE p.tenant_id=:tenant AND p.store_id=:store AND p.status='SUCCESS' AND r.status='SUCCESS' AND r.refunded_time>=:start AND r.refunded_time<:end) x";
        return db.queryForMap(sql,args);
    }

    @GetMapping("/shifts/{store}")
    public R<?> history(@PathVariable long store) {
        Map<String,Object> args=scope(store);
        List<Map<String,Object>> rows=db.queryForList("SELECT * FROM pay_shift WHERE tenant_id=:tenant AND store_id=:store ORDER BY id DESC LIMIT 30",args);
        if(!rows.isEmpty() && rows.get(0).get("active")!=null) {
            args.put("start",rows.get(0).get("opened_at"));
            args.put("end",now());
            rows.get(0).putAll(totals(args));
        }
        return R.ok(rows);
    }

    private LocalDateTime now() {
        return db.getJdbcTemplate().queryForObject("SELECT NOW()",java.sql.Timestamp.class).toLocalDateTime();
    }

    @PostMapping("/shifts/{store}/open")
    @RequiresPermission(value={"trade:stats:read","pay:payment:list","pay:payment:write"},logical=Logical.AND)
    public R<?> open(@PathVariable long store) {
        Map<String,Object> args=scope(store);
        try {
            db.update("INSERT INTO pay_shift(tenant_id,store_id,opened_by,opened_at) VALUES(:tenant,:store,:actor,NOW())",args);
        } catch(DuplicateKeyException e) {
            throw new BizException(ErrorCode.STATE_CHANGED,"本店已开班，请刷新");
        }
        return R.ok(true);
    }

    @PostMapping("/shifts/{store}/close")
    @RequiresPermission(value={"trade:stats:read","pay:payment:list","pay:payment:write"},logical=Logical.AND)
    @Transactional
    public R<?> close(@PathVariable long store,@RequestBody Shift req) {
        Map<String,Object> args=scope(store);
        if(req.id==null || req.counted==null || req.counted.scale()>2 || req.counted.abs().precision()-req.counted.scale()>15
                || req.note!=null && req.note.length()>200) throw new BizException(ErrorCode.BAD_REQUEST,"请检查实收金额和交班备注");
        args.put("id",req.id);
        String filter=" WHERE tenant_id=:tenant AND store_id=:store AND id=:id AND active=1";
        List<java.sql.Timestamp> times=db.queryForList("SELECT opened_at FROM pay_shift"+filter+" FOR UPDATE",args,java.sql.Timestamp.class);
        if(times.isEmpty()) throw new BizException(ErrorCode.STATE_CHANGED,"班次已变化，请刷新");
        args.put("start",times.get(0));
        args.put("end",now());
        args.putAll(totals(args));
        args.put("counted",req.counted);
        args.put("note",req.note==null?"":req.note.trim());
        db.update("UPDATE pay_shift SET active=NULL,closed_at=:end,closed_by=:actor,sales=:sales,topups=:topups,refunds=:refunds,"
                +"wallet_net=:wallet_net,counted=:counted,note=:note"+filter,args);
        return R.ok(true);
    }
}
