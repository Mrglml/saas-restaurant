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

    Map<Long,Integer> capacity(long tenant,long store) {
        return Objects.requireNonNull(stock.capacity(tenant,store));
    }

    Map<Long,String> costs(long tenant,long store) {
        return Objects.requireNonNull(stock.costs(tenant,store));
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
        Booking request=booking(req.getTenantId(),req.getStoreId(),req.getBizNo());
        request.setAllocations(allocations);
        long shortage=stock.reserve(request);
        return shortage==0?null:shortage;
    }

    void restore(StockOpReq req) {
        // 与商品回补一起提交，后台仅消费已提交的释放任务。
        enqueue(req,0);
    }

    private Booking booking(long tenant,long store,String biz) {
        Booking b=new Booking();
        b.setTenantId(tenant);
        b.setStoreId(store);
        b.setBizNo(biz);
        return b;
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
