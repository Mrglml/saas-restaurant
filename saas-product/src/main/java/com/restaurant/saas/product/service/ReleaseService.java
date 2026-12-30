package com.restaurant.saas.product.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ReleaseService {
    private final JdbcTemplate db;
    private final OrgStoreLookupService org;
    private final ProductCache cache;
    private final ObjectMapper mapper = new ObjectMapper();

    @Data
    public static class Selection {
        public String kind, name;
        public List<Long> ids;
    }
    @Data
    public static class Plan {
        public String title, key, stamp;
        public List<Long> stores, products;
        public List<String> reset = new ArrayList<>();
        public long runAt;
    }
    @Data
    public static class Preview {
        public int added, changed, kept;
        public String stamp;
        public List<Map<String,Object>> differences = new ArrayList<>();
    }

    private static void check(boolean condition, String msg) {
        if (!condition) throw new BizException(ErrorCode.BAD_REQUEST,msg);
    }

    private Long tenant(UserContext ctx) {
        if (!"CHAIN".equals(ctx.getTenantMode()) || !"ALL".equals(ctx.getDataScope())
                || ctx.getTenantId()==null || ctx.getUserId()==null
                || !(ctx.getPermissions().contains("*") || ctx.getPermissions().contains("product:product:write")))
            throw new BizException(ErrorCode.FORBIDDEN,"仅连锁总部可以下发");
        return ctx.getTenantId();
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private Plan parse(String config) {
        try { return mapper.readValue(config,Plan.class); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private String ids(List<Long> ids) {
        check(ids!=null && !ids.isEmpty() && ids.size()<=500 && ids.stream().allMatch(n -> n!=null && n>0)
                && new HashSet<>(ids).size()==ids.size(),"请选择 1 至 500 个不同的对象");
        return ids.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
    }

    private Map<Long,String> stores(Long tenant,List<Long> ids) {
        ids(ids);
        Map<Long,String> names = new TreeMap<>();
        for(int i=0;i<ids.size();i+=80) {
            for (OrgStoreDTO s : org.listStoresByIds(tenant,ids.subList(i,Math.min(i+80,ids.size())))) {
                if (Integer.valueOf(1).equals(s.getStatus())) names.put(s.getId(),s.getName());
            }
        }
        check(names.keySet().equals(new HashSet<>(ids)),"部分门店已停用或不属于本商户");
        return names;
    }

    private List<Map<String,Object>> products(Long tenant,List<Long> ids, boolean lock) {
        List<Map<String,Object>> rows = db.queryForList("SELECT id,name,suggest_price FROM prod_product WHERE tenant_id=?"
                +" AND source='CHAIN' AND status=1 AND id IN ("+ids(ids)+") ORDER BY id"+(lock?" FOR UPDATE":""),tenant);
        check(rows.size()==ids.size(),"请选择本商户在售的连锁商品");
        return rows;
    }

    public List<Map<String,Object>> selections(UserContext ctx) {
        return db.queryForList("SELECT id,kind,name,selected_ids FROM prod_selection WHERE tenant_id=? ORDER BY id DESC",tenant(ctx));
    }

    public void save(UserContext ctx, Selection req) {
        Long t = tenant(ctx);
        check(req.name!=null && !req.name.trim().isEmpty() && req.name.length()<=48,"名称须为 1 至 48 字");
        if ("STORE".equals(req.kind)) stores(t,req.ids);
        else {
            check("MENU".equals(req.kind),"类型无效");
            products(t,req.ids,false);
        }
        db.update("INSERT INTO prod_selection(tenant_id,kind,name,selected_ids,operator_id) VALUES(?,?,?,?,?) "
                +"ON DUPLICATE KEY UPDATE selected_ids=VALUES(selected_ids),operator_id=VALUES(operator_id)",
                t,req.kind,req.name.trim(),json(req.ids),ctx.getUserId());
    }

    public boolean remove(UserContext ctx,long id) {
        return db.update("DELETE FROM prod_selection WHERE tenant_id=? AND id=?",tenant(ctx),id)==1;
    }

    private static final String HISTORY = "SELECT id,title,state,operator_id,run_at,created_at,finished_at,reversed_by,added,changed,kept,reason,config FROM prod_release_job WHERE tenant_id=?";
    public List<Map<String,Object>> history(UserContext ctx) {
        return db.queryForList(HISTORY+" ORDER BY id DESC LIMIT 50",tenant(ctx));
    }

    public Map<String,Object> detail(UserContext ctx,long id) {
        List<Map<String,Object>> rows = db.queryForList(HISTORY+" AND id=?",tenant(ctx),id);
        check(!rows.isEmpty(),"任务不存在");
        Map<String,Object> job = rows.get(0);
        job.put("lines",db.queryForList("SELECT store_id,product_id,action,old_name,old_category,old_hours,old_override,old_price FROM prod_release_line WHERE job_id=? ORDER BY store_id,product_id LIMIT 500",id));
        return job;
    }

    public boolean cancel(UserContext ctx,long id) {
        check(db.update("UPDATE prod_release_job SET state='CANCELLED',reversed_by=?,finished_at=? WHERE tenant_id=? AND id=? AND state='WAITING'",
                ctx.getUserId(),System.currentTimeMillis(),tenant(ctx),id)==1,"任务已执行或不存在");
        return true;
    }

    private static boolean reset(Plan p,String field) { return p.reset.contains(field); }
    private static long num(Map<String,Object> row,String key) {
        Object value = row.get(key);
        if(value instanceof Boolean) return Boolean.TRUE.equals(value)?1:0;
        return ((Number)value).longValue();
    }
    private static boolean overridden(Map<String,Object> row, String field) {
        return "price".equals(field) ? num(row,"price_override")==1 : !"".equals(row.get("local_"+field));
    }
    private static final List<String> FIELDS=Arrays.asList("name","hours","category","price");

    Preview menuCoverage(UserContext ctx, Plan p) {
        ChainConfigGuard.requireChainManage(ctx,"菜单配置");
        return analyze(ctx.getTenantId(),p,null);
    }

    private Preview analyze(long t, Plan p, Long jobId) {
        check(p.reset!=null && FIELDS.containsAll(p.reset) && p.reset.size()<=4,"覆盖字段无效");
        String shopIds=ids(p.stores), itemIds=ids(p.products);
        check(p.stores.size()*p.products.size()<=20000,"每批最多 20,000 条门店商品");
        Map<Long,String> storeNames=stores(t,p.stores);
        List<Map<String,Object>> products=products(t,p.products,jobId!=null);
        List<Map<String,Object>> rows=db.queryForList("SELECT id,store_id,product_id,local_name,local_category,local_hours,"
                +"price_override,sale_price,status FROM prod_product_store WHERE tenant_id=? AND store_id IN ("+shopIds
                +") AND product_id IN ("+itemIds+") ORDER BY store_id,product_id"+(jobId==null?"":" FOR UPDATE"),t);
        Map<String,Map<String,Object>> index=new HashMap<>();
        for(Map<String,Object> r:rows) index.put(num(r,"store_id")+":"+num(r,"product_id"),r);
        Preview result=new Preview();
        List<Object[]> batch=new ArrayList<>();
        for(long store:storeNames.keySet()) for(Map<String,Object> product:products) {
            long item=num(product,"id");
            Map<String,Object> r=index.get(store+":"+item);
            boolean add=r==null;
            List<String> fields=new ArrayList<>();
            if(!add) for(String f:FIELDS) if(overridden(r,f)) fields.add(f);
            boolean change=!Collections.disjoint(fields,p.reset);
            if(add) result.added++;
            else if(change) result.changed++;
            else result.kept++;
            if(!fields.isEmpty() && result.differences.size()<500) {
                Map<String,Object> diff=new LinkedHashMap<>(r);
                diff.put("store",storeNames.get(store));
                diff.put("product",product.get("name"));
                diff.put("fields",fields);
                diff.put("change",change);
                result.differences.add(diff);
            }
            if(jobId!=null && (add||change)) {
                batch.add(new Object[]{jobId,store,item,add?"ADD":"RESET",add?null:r.get("id"),
                        add?"":r.get("local_name"),add?"":r.get("local_category"),add?"":r.get("local_hours"),
                        add?0:num(r,"price_override"),add?product.get("suggest_price"):r.get("sale_price"),add?1:num(r,"status")});
            }
        }
        try {
            byte[] bytes=mapper.writeValueAsBytes(Arrays.asList(t,storeNames,products,rows,p.reset));
            result.stamp=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) { throw new IllegalStateException(ex); }
        if(jobId!=null) {
            check(result.stamp.equals(p.stamp),"门店或商品配置已变化，请重新预览");
            // 每批一次往返，避免依赖 JDBC 客户端的批量重写开关。
            for(int start=0;start<batch.size();start+=250) {
                List<Object[]> chunk=batch.subList(start,Math.min(start+250,batch.size()));
                String values=String.join(",",Collections.nCopies(chunk.size(),"(?,?,?,?,?,?,?,?,?,?,?)"));
                db.update("INSERT INTO prod_release_line(job_id,store_id,product_id,action,row_id,old_name,old_category,old_hours,"
                        +"old_override,old_price,old_status) VALUES "+values,chunk.stream().flatMap(Arrays::stream).toArray());
            }
        }
        return result;
    }

    public Preview preview(UserContext ctx,Plan p) { return analyze(tenant(ctx),p,null); }
    @Transactional
    public Long publish(UserContext ctx,Plan p) {
        Long t=tenant(ctx);
        check(p.key!=null && p.key.matches("[a-zA-Z0-9-]{12,64}") && p.stamp!=null && p.stamp.length()==44,"请先预览");
        check(p.title!=null && !p.title.trim().isEmpty() && p.title.length()<=64,"填写任务名称，最多 64 字");
        long now=System.currentTimeMillis();
        check(p.runAt>=0 && p.runAt<=now+90L*86400000,"定时范围不能超过 90 天");
        ids(p.products);
        ids(p.stores);
        check(p.reset!=null && p.reset.size()<=4 && FIELDS.containsAll(p.reset),"无效设置");
        int created=db.update("INSERT INTO prod_release_job(tenant_id,operator_id,title,request_key,config,state,run_at,created_at)"
                +" VALUES(?,?,?,?,?,'WAITING',?,?) ON DUPLICATE KEY UPDATE id=id",t,ctx.getUserId(),p.title,p.key,json(p),Math.max(now,p.runAt),now);
        Map<String,Object> job=db.queryForMap("SELECT * FROM prod_release_job WHERE tenant_id=? AND request_key=? FOR UPDATE",t,p.key);
        check(json(p).equals(job.get("config")) && num(job,"operator_id")==ctx.getUserId(),"请求编号已使用");
        long id=num(job,"id");
        if("WAITING".equals(job.get("state")) && num(job,"run_at")<=now && created>0) apply(t,id,p);
        return id;
    }

    private static final String JOIN=" FROM prod_product_store s JOIN prod_release_line l ON l.store_id=s.store_id AND l.product_id=s.product_id WHERE s.tenant_id=? AND l.job_id=?";
    private void apply(long t,long id,Plan p) {
        Preview r=analyze(t,p,id);
        if(r.added>0) {
            db.update("INSERT INTO prod_product_store(tenant_id,store_id,product_id,sale_price,price_override,status,stock)"
                    +" SELECT ?,store_id,product_id,old_price,0,1,0 FROM prod_release_line WHERE job_id=? AND action='ADD'",t,id);
            db.update("UPDATE prod_release_line l JOIN prod_product_store s ON s.product_id=l.product_id AND s.store_id=l.store_id"
                    +" SET l.row_id=s.id WHERE s.tenant_id=? AND l.job_id=? AND l.action='ADD'",t,id);
        }
        if(r.changed>0) updateFields(t,id,p,false);
        db.update("UPDATE prod_release_job SET state='DONE',added=?,changed=?,kept=?,finished_at=? WHERE id=? AND tenant_id=?",
                r.added,r.changed,r.kept,System.currentTimeMillis(),id,t);
        invalidate(t);
    }

    void invalidate(long tenant) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { cache.evictTenant(tenant); }
        });
    }

    private void updateFields(long tenant,long id,Plan p,boolean undo) {
        List<String> assignments=new ArrayList<>();
        for(String f:FIELDS) if(reset(p,f)) {
            if("price".equals(f)) assignments.add("s.price_override="+(undo?"l.old_override":"0"));
            else assignments.add("s.local_"+f+"="+(undo?"l.old_"+f:"''"));
        }
        if(assignments.isEmpty()) return;
        db.update("UPDATE prod_product_store s JOIN prod_release_line l ON l.row_id=s.id SET "
                +String.join(",",assignments)+", s.updated_at=NOW() WHERE s.tenant_id=? AND l.job_id=? AND l.action='RESET'",tenant,id);
    }

    @Transactional
    public void undo(UserContext ctx,long id) {
        long t=tenant(ctx);
        List<Map<String,Object>> jobs=db.queryForList("SELECT * FROM prod_release_job WHERE tenant_id=? AND id=? AND state='DONE' FOR UPDATE",t,id);
        check(!jobs.isEmpty(),"任务不可回滚");
        Map<String,Object> job=jobs.get(0);
        Plan p=parse((String)job.get("config"));
        List<Map<String,Object>> current=db.queryForList("SELECT s.id,l.row_id,s.local_name,s.local_hours,s.local_category,s.price_override,s.stock,"
                +"s.status,s.sale_price,l.action,l.old_price,l.old_status"+JOIN+" FOR UPDATE",t,id);
        check(current.size()==num(job,"added")+num(job,"changed"),"铺货记录已变化");
        for(Map<String,Object> row:current) {
            boolean add="ADD".equals(row.get("action"));
            check(num(row,"id")==num(row,"row_id"),"配置已被替换");
            for(String f:FIELDS) if(add||reset(p,f)) check(!overridden(row,f),"门店已重新修改配置，不能回滚");
            if(add||reset(p,"price")) check(row.get("sale_price").equals(row.get("old_price")),"价格已变化");
            if(add) check(num(row,"stock")==0 && num(row,"status")==1,"库存或上下架状态已变化");
        }
        if(num(job,"added")>0) {
            check(db.queryForList("SELECT v.sku_id FROM prod_store_variant v JOIN prod_release_line l ON v.product_id=l.product_id"
                    +" AND v.store_id=l.store_id WHERE v.tenant_id=? AND l.job_id=? AND l.action='ADD' LIMIT 1 FOR UPDATE",t,id).isEmpty(),
                    "已设置规格库存或价格，不能撤销铺货");
            db.update("DELETE s"+JOIN+" AND l.action='ADD'",t,id);
        }
        updateFields(t,id,p,true);
        db.update("UPDATE prod_release_job SET state='UNDONE',reversed_by=? WHERE id=? AND tenant_id=?",ctx.getUserId(),id,t);
        invalidate(t);
    }

    @Transactional
    public void scheduled(long id,UserContext current) {
        long t=tenant(current);
        List<Map<String,Object>> rows=db.queryForList("SELECT config FROM prod_release_job WHERE tenant_id=? AND operator_id=?"
                +" AND id=? AND state='WAITING' AND run_at<=? FOR UPDATE",t,current.getUserId(),id,System.currentTimeMillis());
        if(!rows.isEmpty()) apply(t,id,parse((String)rows.get(0).get("config")));
    }
}
