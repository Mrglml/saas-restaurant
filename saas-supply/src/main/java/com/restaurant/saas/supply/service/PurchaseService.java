package com.restaurant.saas.supply.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static com.restaurant.saas.supply.service.ChainConfigGuard.check;

/** 单据在门店内流转，审批只改变在途数量，不向外部供应商发单。 */
@Service
@RequiredArgsConstructor
public class PurchaseService {
    private final JdbcTemplate db;
    private final SupplyService supply;
    private static final String KEY = " WHERE tenant_id=? AND store_id=? AND id=?";
    private static final String LINES = " WHERE tenant_id=? AND store_id=? AND order_id=?";
    private static final Set<String> STATES = new HashSet<>(Arrays.asList(
            "PENDING", "ORDERED", "PARTIAL", "RECEIVED", "CLOSED", "REJECTED"));

    @Data
    public static class Item {
        public Long material;
        public BigDecimal qty, price;
    }

    @Data
    public static class Request {
        public String ref, note;
        public Long supplier;
        public LocalDate due;
        public Integer version;
        public List<Item> items;
    }

    private static String note(Request r) {
        String note = r.note == null ? "" : r.note.trim();
        check(note.length() <= 160, "备注不能超过160字");
        return note;
    }

    private static Map<Long,Item> items(Request r, boolean purchase) {
        check(r.ref != null && r.ref.matches("[a-zA-Z0-9_-]{8,44}"), "需要有效的单据号");
        check(r.items != null && !r.items.isEmpty() && r.items.size() <= 80, "每张单据须有1至80种原料");
        Map<Long,Item> items = new TreeMap<>();
        for (Item item : r.items) {
            check(item != null && item.material != null && items.put(item.material,item) == null, "原料为空或重复");
            check(SupplyService.valid(item.qty,3) && item.qty.signum() > 0, "数量应大于0，最多3位小数");
            if (purchase) check(SupplyService.valid(item.price,6) && item.price.signum() > 0, "采购单价应大于0，最多6位小数");
        }
        return items;
    }

    private String supplier(long tenant, Long supplier) {
        List<String> rows = db.queryForList("SELECT name FROM prod_supplier WHERE tenant_id=? AND id=? AND enabled=1 FOR UPDATE",
                String.class,tenant,supplier);
        check(!rows.isEmpty(), "请选择本租户启用中的供应商");
        return rows.get(0);
    }

    @Transactional
    public String create(UserContext c, long store, Request r) {
        supply.access(c,store);
        long tenant = c.getTenantId();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        check(r.due != null && !r.due.isBefore(today) && !r.due.isAfter(today.plusYears(1)), "交货日应在今天起一年内");
        Map<Long,Item> requested = items(r,true);
        String no = "PO_" + r.ref;
        String name = supplier(tenant,r.supplier);
        try {
            db.update("INSERT INTO prod_purchase(tenant_id,store_id,order_no,supplier_id,supplier_name,state,due_date,note,actor)"
                    + " VALUES(?,?,?,?,?,'PENDING',?,?,?)",tenant,store,no,r.supplier,name,r.due,note(r),c.getUserId());
        } catch (DuplicateKeyException duplicate) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"采购申请已提交，请刷新采购单");
        }
        Long id = db.queryForObject("SELECT id FROM prod_purchase WHERE tenant_id=? AND store_id=? AND order_no=?",
                Long.class,tenant,store,no);
        for (Item item : requested.values()) {
            check(db.update("INSERT INTO prod_purchase_line(tenant_id,store_id,order_id,material_id,material_name,unit,qty,price)"
                    + " SELECT tenant_id,?,?,id,name,unit,?,? FROM prod_material WHERE tenant_id=? AND id=?",
                    store,id,item.qty,item.price,tenant,item.material) == 1, "原料不存在");
        }
        return no;
    }

    private Map<String,Object> lock(UserContext c, long store, long id, Request r) {
        supply.access(c,store);
        List<Map<String,Object>> rows = db.queryForList("SELECT state,supplier_id,version,actor FROM prod_purchase" + KEY
                + " FOR UPDATE",c.getTenantId(),store,id);
        check(!rows.isEmpty(),"采购单不存在");
        Map<String,Object> row = rows.get(0);
        check(r.version != null && r.version.equals(row.get("version")), "单据已更新，请刷新核对");
        return row;
    }

    private static boolean receiving(String state) {
        return "ORDERED".equals(state) || "PARTIAL".equals(state);
    }

    @Transactional
    public void decide(UserContext c, long store, long id, String action, Request r) {
        Map<String,Object> row = lock(c,store,id,r);
        String state = (String) row.get("state");
        String reason = note(r);
        boolean pending = "PENDING".equals(state);
        Long tenant = c.getTenantId();
        if ("approve".equals(action) || "reject".equals(action)) {
            ChainConfigGuard.requireChainManage(c,"采购审批");
            check(pending,"仅待审批的申请可审核");
            boolean approve = "approve".equals(action);
            if (approve) supplier(tenant,((Number) row.get("supplier_id")).longValue());
            else check(!reason.isEmpty(),"请填写驳回原因");
            db.update("UPDATE prod_purchase SET state=?,reviewer=?,reviewed_at=NOW(),reason=?,version=version+1" + KEY,
                    approve ? "ORDERED" : "REJECTED",c.getUserId(),reason,tenant,store,id);
        } else {
            check("close".equals(action) && (pending || receiving(state)), "当前状态不能关闭");
            if (!pending || !Objects.equals(row.get("actor"),c.getUserId()))
                ChainConfigGuard.requireChainManage(c,"关闭采购单");
            check(!reason.isEmpty(),"请填写关闭原因");
            db.update("UPDATE prod_purchase SET state='CLOSED',closed_by=?,closed_at=NOW(),reason=?,version=version+1" + KEY,
                    c.getUserId(),reason,tenant,store,id);
        }
    }

    @Transactional
    public String receive(UserContext c, long store, long id, Request r) {
        Map<String,Object> row = lock(c,store,id,r);
        check(receiving((String)row.get("state")), "只有已批准且未收齐的采购单才能验收");
        long tenant = c.getTenantId(), supplier = ((Number) row.get("supplier_id")).longValue();
        String note = note(r);
        Map<Long,Item> received = items(r,false);
        String no = "RC_" + r.ref;
        try {
            db.update("INSERT INTO prod_purchase_receipt(tenant_id,store_id,order_id,receipt_no,actor,note) VALUES(?,?,?,?,?,?)",
                    tenant,store,id,no,c.getUserId(),note);
        } catch (DuplicateKeyException duplicate) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"本批货物已入账，请刷新核对");
        }
        // 锁单后按原料 ID 升序写入，防止并发超收、重复收货或部分入账。
        for (Item item : received.values()) {
            Object[] key = {tenant,store,id,item.material};
            String line = LINES + " AND material_id=?";
            check(db.update("UPDATE prod_purchase_line SET received=received+?" + line + " AND received+?<=qty",
                    item.qty,tenant,store,id,item.material,item.qty) == 1, "实收超过未收数量或原料不在本单");
            BigDecimal price = db.queryForObject("SELECT price FROM prod_purchase_line" + line,BigDecimal.class,key);
            supply.receive(c,store,item.material,supplier,no,item.qty,price,note);
        }
        Integer left = db.queryForObject("SELECT COUNT(*) FROM prod_purchase_line" + LINES + " AND received<qty",
                Integer.class,tenant,store,id);
        db.update("UPDATE prod_purchase SET state=?,version=version+1" + KEY,
                left == 0 ? "RECEIVED" : "PARTIAL",tenant,store,id);
        return no;
    }

    @Transactional(readOnly=true)
    public List<Map<String,Object>> orders(UserContext c, long store, Long before, String state) {
        supply.access(c,store);
        check(state == null || STATES.contains(state), "未知采购单状态");
        long tenant = c.getTenantId();
        List<Map<String,Object>> rows = db.queryForList("SELECT id,order_no,supplier_name,state,note,version,actor,"
                + "DATE_FORMAT(created_at,'%Y-%m-%d %H:%i') created,DATE_FORMAT(due_date,'%Y-%m-%d') due,"
                + "reviewer,closed_by,reason,DATE_FORMAT(reviewed_at,'%Y-%m-%d %H:%i') reviewed,"
                + "DATE_FORMAT(closed_at,'%Y-%m-%d %H:%i') closed FROM prod_purchase"
                + " WHERE tenant_id=? AND store_id=? AND id<? AND (? IS NULL OR state=?) ORDER BY id DESC LIMIT 20",
                tenant,store,before == null ? Long.MAX_VALUE : before,state,state);
        if (rows.isEmpty()) return rows;
        Map<Long,List<Map<String,Object>>> lines = new HashMap<>();
        for (Map<String,Object> row : rows) {
            List<Map<String,Object>> details = new ArrayList<>();
            row.put("items",details);
            lines.put(((Number)row.get("id")).longValue(),details);
        }
        List<Object> args = new ArrayList<>(Arrays.asList(tenant,store));
        args.addAll(lines.keySet());
        String slots = String.join(",",Collections.nCopies(lines.size(),"?"));
        for (Map<String,Object> item : db.queryForList("SELECT order_id,material_id,material_name,unit,price,qty,received"
                + " FROM prod_purchase_line WHERE tenant_id=? AND store_id=? AND order_id IN (" + slots + ") ORDER BY material_id",
                args.toArray())) {
            lines.get(((Number)item.get("order_id")).longValue()).add(item);
        }
        return rows;
    }

    public List<Map<String,Object>> receipts(UserContext c, long store, long id) {
        supply.access(c,store);
        return db.queryForList("SELECT r.receipt_no,r.actor,r.note,DATE_FORMAT(r.created_at,'%Y-%m-%d %H:%i') created,"
                + "l.material_name,l.unit,f.delta,f.unit_cost FROM prod_purchase_receipt r"
                + " JOIN prod_material_flow f ON f.tenant_id=r.tenant_id AND f.store_id=r.store_id AND f.kind='BUY' AND f.ref_no=r.receipt_no"
                + " JOIN prod_purchase_line l ON l.tenant_id=r.tenant_id AND l.store_id=r.store_id AND l.order_id=r.order_id AND l.material_id=f.material_id"
                + " WHERE r.tenant_id=? AND r.store_id=? AND r.order_id=? ORDER BY r.id DESC,f.id",c.getTenantId(),store,id);
    }
}
