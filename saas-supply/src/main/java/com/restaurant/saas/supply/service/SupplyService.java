package com.restaurant.saas.supply.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.api.supply.SupplyFeignClient.Booking;
import com.restaurant.saas.api.product.ProductFeignClient;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import static com.restaurant.saas.supply.service.ChainConfigGuard.check;

@Service
@RequiredArgsConstructor
public class SupplyService {
    private final JdbcTemplate db;
    private final ProductFeignClient catalog;
    private static final String KEY=" WHERE tenant_id=? AND store_id=? AND biz_no=?";
    private final OrgStoreLookupService org;

    Map<Long,Integer> capacity(long tenant, long store) {
        Map<Long,Integer> result = new HashMap<>();
        db.query("SELECT r.product_id, LEAST(2147483647,MIN(FLOOR(COALESCE(s.qty,0)/r.usage_qty)))"
                + " FROM prod_recipe r LEFT JOIN prod_material_stock s ON s.tenant_id=r.tenant_id"
                + " AND s.store_id=r.store_id AND s.material_id=r.material_id"
                + " WHERE r.tenant_id=? AND r.store_id=? GROUP BY r.product_id",
                rs -> { result.put(rs.getLong(1),rs.getInt(2)); }, tenant, store);
        return result;
    }

    @Data
    public static class Catalog {
        public Long id;
        public String name, unit, contact;
        public boolean enabled=true;
    }
    @Data
    public static class Movement {
        public String kind, ref, note;
        public Long material, supplier, target, revision;
        public BigDecimal qty, price;
    }
    @Data
    public static class Part {
        public Long material;
        public BigDecimal qty;
    }
    @Data
    public static class Recipe {
        public Long product, version;
        public List<Part> parts;
    }

    public void access(UserContext c,long store) {
        check(store>0,"请选择门店");
        if(!Arrays.asList("ALL","BRAND","STORE","CUSTOM").contains(c.getDataScope()))
            throw new BizException(ErrorCode.FORBIDDEN,"无库存权限");
        org.checkStoreAccess(c,store);
        if("STORE".equals(c.getDataScope()) || "CUSTOM".equals(c.getDataScope()))
            org.requireStore(c.getTenantId(),store);
    }

    public Map<String,Object> overview(UserContext c,long store) {
        access(c,store);
        Long t=c.getTenantId();
        Map<String,Object> out=new HashMap<>();
        out.put("materials",db.queryForList("SELECT m.id,m.name,m.unit,COALESCE(s.qty,0) qty,s.avg_cost,"
                +"COALESCE(s.minimum,0) minimum,COALESCE(s.revision,0) revision FROM prod_material m"
                +" LEFT JOIN prod_material_stock s ON s.material_id=m.id AND s.tenant_id=m.tenant_id AND s.store_id=?"
                +" WHERE m.tenant_id=? ORDER BY m.id DESC",store,t));
        out.put("suppliers",db.queryForList("SELECT id,name,contact,enabled FROM prod_supplier WHERE tenant_id=? ORDER BY id DESC",t));
        Map<Long,Long> versions=new HashMap<>();
        db.query("SELECT product_id,version FROM supply_recipe_version WHERE tenant_id=? AND store_id=?",
                rs->{versions.put(rs.getLong(1),rs.getLong(2));},t,store);
        List<Map<String,Object>> products=new ArrayList<>();
        for(Map<String,Object> row:catalog.recipeProducts(t,store)) {
            Map<String,Object> item=new HashMap<>(row);
            item.put("recipe_version",versions.getOrDefault(((Number)row.get("id")).longValue(),0L));
            products.add(item);
        }
        out.put("products",products);
        out.put("parts",db.queryForList("SELECT product_id,material_id,usage_qty FROM prod_recipe WHERE tenant_id=? AND store_id=?",t,store));
        return out;
    }

    public List<Map<String,Object>> flows(UserContext c,long store,Long before,Long material) {
        access(c,store);
        return db.queryForList("SELECT id,material_id,kind,ref_no,delta,after_qty,unit_cost,supplier_id,peer_id,actor,note,created_at"
                +" FROM prod_material_flow WHERE tenant_id=? AND store_id=? AND id<? AND (? IS NULL OR material_id=?) ORDER BY id DESC LIMIT 50",
                c.getTenantId(),store,before==null?Long.MAX_VALUE:before,material,material);
    }

    public void catalog(UserContext c,boolean supplier,Catalog r) {
        ChainConfigGuard.requireChainManage(c,"供应链档案");
        check(r.name!=null && !r.name.trim().isEmpty() && r.name.length()<=64,"请填写名称，最多 64 字");
        Long t=c.getTenantId();
        try {
            if(supplier){
                String contact=r.contact==null?"":r.contact.trim();
                check(contact.length()<=80,"联系方式过长");
                if(r.id==null) db.update("INSERT INTO prod_supplier(tenant_id,name,contact) VALUES(?,?,?)",t,r.name.trim(),contact);
                else check(db.update("UPDATE prod_supplier SET name=?,contact=?,enabled=? WHERE tenant_id=? AND id=?",
                        r.name.trim(),contact,r.enabled?1:0,t,r.id)==1,"供应商不存在");
            } else {
                check(r.unit!=null && !r.unit.trim().isEmpty() && r.unit.length()<=12,"请填写计量单位");
                if(r.id==null) db.update("INSERT INTO prod_material(tenant_id,name,unit) VALUES(?,?,?)",t,r.name.trim(),r.unit.trim());
                else check(db.update("UPDATE prod_material SET name=? WHERE tenant_id=? AND id=? AND unit=?",
                        r.name.trim(),t,r.id,r.unit)==1,"原料不存在或单位已变化");
            }
        } catch(DuplicateKeyException e){throw new BizException(ErrorCode.BAD_REQUEST,"档案已存在");}
    }

    static boolean valid(BigDecimal n,int scale) {
        return n!=null && n.scale()<=scale && n.signum()>=0 && n.compareTo(BigDecimal.valueOf(100000000))<0;
    }
    private void material(long tenant,Long id) {
        check(id!=null && db.queryForObject("SELECT COUNT(*) FROM prod_material WHERE tenant_id=? AND id=?",Integer.class,tenant,id)==1,
                "原料不存在");
    }

    @Transactional
    public void recipe(UserContext c,long store,Recipe r) {
        access(c,store);
        Long t=c.getTenantId();
        check(r.parts!=null && r.parts.size()<=80,"每份配方最多 80 项");
        check(r.product!=null && catalog.recipeProducts(t,store).stream()
                .anyMatch(row->((Number)row.get("id")).longValue()==r.product.longValue()),"门店商品不存在");
        if(!r.parts.isEmpty()) check(Boolean.TRUE.equals(catalog.requireSupply(t,store)),"商品服务未确认配方校验，保存失败");
        db.update("INSERT IGNORE INTO supply_recipe_version(tenant_id,store_id,product_id) VALUES(?,?,?)",t,store,r.product);
        check(db.update("UPDATE supply_recipe_version SET version=version+1 WHERE tenant_id=? AND store_id=? AND product_id=? AND version=?",
                t,store,r.product,r.version)==1,"门店商品或配方已变化，请刷新");
        db.update("DELETE FROM prod_recipe WHERE tenant_id=? AND store_id=? AND product_id=?",t,store,r.product);
        Set<Long> seen=new HashSet<>();
        for(Part p:r.parts){
            check(p!=null && seen.add(p.material) && valid(p.qty,3) && p.qty.signum()>0,"用量无效或原料重复");
            material(t,p.material);
            db.update("INSERT INTO prod_recipe(tenant_id,store_id,product_id,material_id,usage_qty) VALUES(?,?,?,?,?)",t,store,r.product,p.material,p.qty);
        }
    }

    private static class Stock {
        long tenant,store,material,revision;
        BigDecimal qty,cost;
    }

    private Stock lock(long tenant,long store,long material) {
        db.update("INSERT INTO prod_material_stock(tenant_id,store_id,material_id) VALUES(?,?,?) ON DUPLICATE KEY UPDATE revision=revision",
                tenant,store,material);
        return db.queryForObject("SELECT qty,avg_cost,revision FROM prod_material_stock WHERE tenant_id=? AND store_id=? AND material_id=? FOR UPDATE",
                (rs,n)->{
                    Stock s=new Stock();
                    s.tenant=tenant;s.store=store;s.material=material;
                    s.qty=rs.getBigDecimal(1);s.cost=rs.getBigDecimal(2);s.revision=rs.getLong(3);
                    return s;
                },tenant,store,material);
    }

    private void apply(Stock s,String kind,String ref,BigDecimal delta,BigDecimal price,Long supplier,Long peer,Long actor,String note){
        BigDecimal after=s.qty.add(delta);
        check(after.signum()>=0,"可用原料不足");
        check(price!=null,"该原料尚无成本，请先采购入库");
        BigDecimal cost=s.cost;
        if(delta.signum()>0) cost=s.qty.multiply(s.cost==null?BigDecimal.ZERO:s.cost).add(delta.multiply(price))
                .divide(after,6,RoundingMode.HALF_UP);
        db.update("UPDATE prod_material_stock SET qty=?,avg_cost=?,revision=revision+1 WHERE tenant_id=? AND store_id=? AND material_id=?",
                after,cost,s.tenant,s.store,s.material);
        try {
            db.update("INSERT INTO prod_material_flow(tenant_id,store_id,material_id,kind,ref_no,delta,after_qty,unit_cost,supplier_id,peer_id,actor,note)"
                    +" VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",s.tenant,s.store,s.material,kind,ref,delta,after,price,supplier,peer,actor,note);
        } catch(DuplicateKeyException e){
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"该单据已入账，请刷新流水");
        }
    }

    @Transactional
    public void move(UserContext c,long store,Movement r) {
        access(c,store);
        long t=c.getTenantId();
        material(t,r.material);
        check(valid(r.qty,3) && r.ref!=null && r.ref.matches("[A-Za-z0-9_-]{6,64}"),"请检查单号和数量");
        String note=r.note==null?"":r.note.trim();
        check(note.length()<=160,"备注最多 160 字");
        check(!r.ref.toUpperCase(Locale.ROOT).startsWith("RC_"), "该单号仅用于采购验收");
        boolean transfer="TRANSFER".equals(r.kind);
        if(transfer){
            check(r.target!=null && r.target!=store,"请选择不同的调入门店");
            access(c,r.target);
        }
        Stock dest=transfer && r.target<store?lock(t,r.target,r.material):null;
        Stock s=lock(t,store,r.material);
        if("COUNT".equals(r.kind)||"MIN".equals(r.kind)){
            check(r.revision!=null && s.revision==r.revision,"库存已变化，请刷新后重新核对");
            if("MIN".equals(r.kind)){
                db.update("UPDATE prod_material_stock SET minimum=?,revision=revision+1 WHERE tenant_id=? AND store_id=? AND material_id=?",
                        r.qty,t,store,r.material);
            }else{
                check(!note.isEmpty(),"请记录盘点说明");
                BigDecimal delta=r.qty.subtract(s.qty);
                apply(s,"COUNT",r.ref,delta,s.cost,null,null,c.getUserId(),note);
            }
            return;
        }
        check(r.qty.signum()>0,"数量必须大于零");
        if("BUY".equals(r.kind)){
            check(valid(r.price,6) && r.price.signum()>0,"采购单价必须大于零");
            check(r.supplier!=null && !db.queryForList("SELECT id FROM prod_supplier WHERE tenant_id=? AND id=? AND enabled=1 FOR UPDATE",
                    Long.class,t,r.supplier).isEmpty(),"请选择启用的供应商");
            apply(s,"BUY",r.ref,r.qty,r.price,r.supplier,null,c.getUserId(),note);
        }else if(transfer){
            if(dest==null) dest=lock(t,r.target,r.material);
            apply(s,"OUT",r.ref,r.qty.negate(),s.cost,null,r.target,c.getUserId(),note);
            apply(dest,"IN",r.ref,r.qty,s.cost,null,store,c.getUserId(),note);
        }else{
            check("WASTE".equals(r.kind) && !note.isEmpty(),"报损必须填写原因");
            apply(s,"WASTE",r.ref,r.qty.negate(),s.cost,null,null,c.getUserId(),note);
        }
    }

    // 仅由已校验权限且持有采购单行锁的验收事务调用，单价来自已审批明细。
    void receive(UserContext user, long store, long material, long supplier, String ref,
                 BigDecimal qty, BigDecimal price, String note) {
        apply(lock(user.getTenantId(), store, material), "BUY", ref, qty, price,
                supplier, null, user.getUserId(), note);
    }

    /** 配方按门店商品计量，各规格共用。套餐主品和子品分别计算。 */
    Map<Long,String> costs(long tenant,long store) {
        Map<Long,String> costs=new HashMap<>();
        db.query("SELECT r.product_id,COUNT(*),COUNT(s.avg_cost),SUM(r.usage_qty*s.avg_cost) FROM prod_recipe r"
                +" LEFT JOIN prod_material_stock s ON s.tenant_id=r.tenant_id AND s.store_id=r.store_id AND s.material_id=r.material_id"
                +" WHERE r.tenant_id=? AND r.store_id=? GROUP BY r.product_id",
                rs->{costs.put(rs.getLong(1),rs.getInt(2)!=rs.getInt(3)?"unknown":
                        rs.getBigDecimal(4).setScale(2,RoundingMode.HALF_UP).toPlainString());},tenant,store);
        return costs;
    }

    @Transactional
    public Long reserve(Booking req) {
        Map<String,Integer> allocations=req.getAllocations();
        String payload=new TreeMap<>(allocations).toString();
        Object[] key={req.getTenantId(),req.getStoreId(),req.getBizNo()};
        db.update("INSERT INTO supply_booking(tenant_id,store_id,biz_no,allocations) VALUES(?,?,?,'') ON DUPLICATE KEY UPDATE biz_no=biz_no",key);
        Map<String,Object> row=db.queryForMap("SELECT allocations,released+0 AS done FROM supply_booking"+KEY+" FOR UPDATE",key);
        check(((Number)row.get("done")).intValue()==0,"订单已释放");
        if(!"".equals(row.get("allocations"))) {
            check(payload.equals(row.get("allocations")),"重复订单内容不一致");
            return 0L;
        }
        db.update("UPDATE supply_booking SET allocations=?"+KEY,payload,key[0],key[1],key[2]);
        long t=req.getTenantId(),store=req.getStoreId();
        Map<Long,BigDecimal> need=new TreeMap<>();
        Map<Long,Long> owner=new HashMap<>();
        for(Map.Entry<String,Integer> e:allocations.entrySet()){
            long product=Long.parseLong(e.getKey().split(":")[0]);
            db.query("SELECT material_id,usage_qty FROM prod_recipe WHERE tenant_id=? AND store_id=? AND product_id=?",rs->{
                long id=rs.getLong(1);
                need.merge(id,rs.getBigDecimal(2).multiply(BigDecimal.valueOf(e.getValue())),BigDecimal::add);
                owner.put(id,product);
            },t,store,product);
        }
        for(Map.Entry<Long,BigDecimal> e:need.entrySet()){
            Stock s=lock(t,store,e.getKey());
            if(s.qty.compareTo(e.getValue())<0) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                return owner.get(e.getKey());
            }
            apply(s,"SALE",req.getBizNo(),e.getValue().negate(),s.cost,null,null,null,"订单预扣");
        }
        return 0L;
    }

    @Transactional
    public void restore(Booking req) {
        Object[] key={req.getTenantId(),req.getStoreId(),req.getBizNo()};
        // 先到的取消也要留记录，阻止超时预扣随后生效。
        db.update("INSERT INTO supply_booking(tenant_id,store_id,biz_no,allocations,released) VALUES(?,?,?,'',1) ON DUPLICATE KEY UPDATE biz_no=biz_no",key);
        if(db.update("UPDATE supply_booking SET released=1"+KEY+" AND released=0",key)==0)return;
        long t=req.getTenantId(),store=req.getStoreId();
        db.query("SELECT material_id,delta,unit_cost FROM prod_material_flow WHERE tenant_id=? AND store_id=? AND kind='SALE' AND ref_no=? ORDER BY material_id",
                rs->{
                    Stock s=lock(t,store,rs.getLong(1));
                    apply(s,"RETURN",req.getBizNo(),rs.getBigDecimal(2).negate(),rs.getBigDecimal(3),null,null,null,"订单回补");
                },t,store,req.getBizNo());
    }
}
