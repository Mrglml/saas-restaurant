package com.restaurant.saas.product.service;

import com.restaurant.saas.api.supply.SupplyFeignClient;
import com.restaurant.saas.api.supply.SupplyFeignClient.Booking;
import com.restaurant.saas.product.dto.InternalDtos.StockOpReq;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Supplier;
import com.restaurant.saas.product.dto.InternalDtos.StockOpVO;

@Service
@lombok.extern.slf4j.Slf4j
class IngredientBridge {
    private final SupplyFeignClient stock;
    private final JdbcTemplate db;
    private final TransactionTemplate independent;

    IngredientBridge(SupplyFeignClient stock, JdbcTemplate db, PlatformTransactionManager tx) {
        this.stock=stock;
        this.db=db;
        independent=new TransactionTemplate(tx);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private static final String POLICY="SELECT IF(required=0,-1,revision) FROM prod_supply_policy WHERE tenant_id=? AND store_id=?";
    private final java.util.concurrent.ConcurrentMap<String,Snapshot> recent=new java.util.concurrent.ConcurrentHashMap<>();
    private static final class Snapshot {
        final Map<Long,?> data;
        final long time=System.nanoTime();
        Snapshot(Map<Long,?> data){this.data=data;}
    }

    private long policy(long tenant,long store) {
        List<Long> state=db.queryForList(POLICY,Long.class,tenant,store);
        if(state.isEmpty()) {
            // 仅第一次探测可以授予免校验。并发写配方时 INSERT IGNORE 不会覆盖强制校验标记。
            boolean empty=Objects.requireNonNull(stock.capacity(tenant,store)).isEmpty();
            db.update("INSERT IGNORE INTO prod_supply_policy(tenant_id,store_id,required) VALUES(?,?,?)",tenant,store,empty?0:1);
            return db.queryForObject(POLICY,Long.class,tenant,store);
        }
        return state.get(0);
    }

    @SuppressWarnings("unchecked")
    private <T> Map<Long,T> read(long tenant,long store,String kind,Supplier<Map<Long,T>> query) {
        long revision=policy(tenant,store);
        if(revision<0)return Collections.emptyMap();
        String key=tenant+":"+store+":"+revision+":"+kind;
        try {
            Map<Long,T> data=Objects.requireNonNull(query.get());
            if(recent.size()>=512)recent.clear();
            recent.put(key,new Snapshot(data));
            return data;
        } catch(feign.RetryableException down) {
            Snapshot cached=recent.get(key);
            if(cached==null || System.nanoTime()-cached.time>60_000_000_000L)throw down;
            log.warn("供应链读取超时，使用一分钟内快照 key={}",key);
            return (Map<Long,T>)cached.data;
        }
    }

    Map<Long,Integer> capacity(long tenant,long store) {
        return read(tenant,store,"capacity",()->stock.capacity(tenant,store));
    }

    Map<Long,String> costs(long tenant,long store) {
        return read(tenant,store,"costs",()->stock.costs(tenant,store));
    }

    static BigDecimal cost(Map<Long,String> costs,Long id,BigDecimal fallback) {
        String value=costs.get(id);
        return value==null?fallback:"unknown".equals(value)?null:new BigDecimal(value);
    }

    private long enqueue(StockOpReq req,int delay) {
        db.update("INSERT INTO prod_supply_sync(tenant_id,store_id,biz_no,due_at) VALUES(?,?,?,TIMESTAMPADD(SECOND,?,NOW()))",
                req.getTenantId(),req.getStoreId(),req.getBizNo(),delay);
        return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
    }

    // 先提交兜底任务再开启商品事务，避免高并发时每个请求占着连接等第二条连接。
    StockOpVO withBooking(StockOpReq req,Supplier<StockOpVO> action) {
        long tenant=req.getTenantId(),store=req.getStoreId();
        if(policy(tenant,store)<0) {
            StockOpVO local=independent.execute(tx->{
                // 共享锁允许并发点餐，但令首个配方的启用等待当前订单提交。
                if(db.queryForObject(POLICY+" LOCK IN SHARE MODE",Long.class,tenant,store)>=0)return null;
                StockOpVO response=action.get();
                if(!Boolean.TRUE.equals(response.getSuccess()))tx.setRollbackOnly();
                return response;
            });
            if(local!=null)return local;
        }
        long job=independent.execute(tx->enqueue(req,60));
        StockOpVO result=independent.execute(tx->{
            StockOpVO response=action.get();
            if(Boolean.TRUE.equals(response.getSuccess())) {
                db.update("DELETE FROM prod_supply_sync WHERE id=?",job);
            } else {
                tx.setRollbackOnly();
            }
            return response;
        });
        // 明确的库存不足不会产生远端预扣。异常或进程中断时保留任务。
        if(!Boolean.TRUE.equals(result.getSuccess()))db.update("DELETE FROM prod_supply_sync WHERE id=?",job);
        return result;
    }

    Long reserve(StockOpReq req,Map<String,Integer> allocations) {
        if(db.queryForObject(POLICY,Long.class,req.getTenantId(),req.getStoreId())<0)return null;
        Booking request=booking(req.getTenantId(),req.getStoreId(),req.getBizNo());
        request.setAllocations(allocations);
        long shortage=stock.reserve(request);
        return shortage==0?null:shortage;
    }

    void restore(StockOpReq req) {
        // 与商品回补一起提交，后台仅消费已提交的释放任务。
        List<Long> state=db.queryForList(POLICY,Long.class,req.getTenantId(),req.getStoreId());
        if(state.isEmpty() || state.get(0)>=0)enqueue(req,0);
    }

    private Booking booking(long tenant,long store,String biz) {
        Booking b=new Booking();
        b.setTenantId(tenant);
        b.setStoreId(store);
        b.setBizNo(biz);
        return b;
    }

    @Scheduled(fixedDelay=60000,initialDelay=60000)
    public void reportBacklog() {
        Integer count=db.queryForObject("SELECT COUNT(*) FROM prod_supply_sync WHERE due_at<=NOW()",Integer.class);
        if(count>0)log.warn("alert=supply_release_due count={}",count);
    }

    @Scheduled(fixedDelay=2000,initialDelay=2000)
    public void retry() {
        db.queryForList("SELECT id FROM prod_supply_sync WHERE due_at<=NOW() ORDER BY due_at,id LIMIT 50",Long.class)
                .forEach(this::reconcile);
    }

    private void reconcile(long id) {
        try {
            independent.execute(tx->{
                List<Booking> jobs=db.query("SELECT tenant_id,store_id,biz_no FROM prod_supply_sync WHERE id=?",
                        (rs,n)->booking(rs.getLong(1),rs.getLong(2),rs.getString(3)),id);
                if(jobs.isEmpty())return null;
                Booking b=jobs.get(0);
                // 与预扣保持相同锁顺序。等待同业务号的商品事务结束后再判断。
                List<Integer> state=db.queryForList("SELECT released FROM prod_stock_booking WHERE tenant_id=? AND store_id=? AND biz_no=? FOR UPDATE",
                        Integer.class,b.getTenantId(),b.getStoreId(),b.getBizNo());
                if(db.update("DELETE FROM prod_supply_sync WHERE id=?",id)==0)return null;
                if((state.isEmpty() || state.get(0)!=0) && !Boolean.TRUE.equals(stock.release(b)))
                    throw new IllegalStateException("未确认原料释放");
                return null;
            });
        } catch(RuntimeException error) {
            log.warn("原料释放待重试 job={}",id,error);
            independent.execute(tx->db.update("UPDATE prod_supply_sync SET due_at=TIMESTAMPADD(SECOND,30,NOW()) WHERE id=?",id));
        }
    }
}
