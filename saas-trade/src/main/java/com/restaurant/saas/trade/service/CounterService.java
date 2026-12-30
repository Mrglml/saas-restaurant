package com.restaurant.saas.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeDiningTable;
import com.restaurant.saas.trade.entity.TradeOrder;
import java.util.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CounterService {
    private final JdbcTemplate db;
    private final TradeSupport support;
    private final DiningTableService tables;
    private final OrderService orders;
    private final ProductFeignClient products;
    private final ObjectMapper json = new ObjectMapper();

    @Data
    public static class Tab {
        public Long tableId;
        public String revision;
        public int guests;
        public String remark;
        public List<TradeDtos.OrderItemReq> items;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new BizException(ErrorCode.BAD_REQUEST, message);
    }

    private static void changed(int n) {
        if (n != 1) throw new BizException(ErrorCode.STATE_CHANGED, "挂单已变化，请刷新后取单");
    }

    private TradeDiningTable table(UserContext c, long store, Long id) {
        support.assertStoreAccess(c, store);
        check(id != null, "请选择桌台");
        TradeDiningTable t = tables.requireTable(c.getTenantId(), id);
        check(Objects.equals(t.getStoreId(), store) && Integer.valueOf(1).equals(t.getStatus()), "桌台不可用");
        return t;
    }

    public ProductApiDtos.MenuVO menu(UserContext c, long store) {
        support.assertStoreAccess(c, store);
        return products.menu(c.getTenantId(), store);
    }

    private Tab read(String raw) {
        try { return json.readValue(raw, Tab.class); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    public List<Tab> tabs(UserContext c, long store) {
        support.assertStoreAccess(c, store);
        return db.query("SELECT draft FROM trade_pos_tab WHERE tenant_id=? AND store_id=?",
                (rs,n) -> read(rs.getString(1)), c.getTenantId(), store);
    }

    @Transactional
    public Tab save(UserContext c, long store, Tab draft) {
        support.assertStoreAccess(c,store);
        check(!db.queryForList("SELECT id FROM trade_dining_table WHERE tenant_id=? AND store_id=? AND id=? AND status=1 FOR UPDATE",
                Long.class,c.getTenantId(),store,draft.tableId).isEmpty(),"桌台不可用");
        check(draft.guests >= 1 && draft.guests <= 99, "就餐人数范围 1~99");
        check(draft.remark == null || draft.remark.length() <= 200, "备注最多 200 字");
        check(draft.items != null && draft.items.size() <= 200, "挂单最多 200 项");
        if (!draft.items.isEmpty()) TradeCalcService.validateItems(draft.items);
        String previous = draft.revision;
        draft.revision = UUID.randomUUID().toString().replace("-", "");
        String raw;
        try { raw = json.writeValueAsString(draft); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
        check(raw.length() <= 16000, "挂单内容过长，请拆单");
        if (previous == null) {
            try {
                db.update("INSERT INTO trade_pos_tab(tenant_id,store_id,table_id,revision,draft,operator_id) VALUES(?,?,?,?,?,?)",
                        c.getTenantId(),store,draft.tableId,draft.revision,raw,c.getUserId());
            } catch (DuplicateKeyException e) {
                throw new BizException(ErrorCode.STATE_CHANGED, "该桌已有挂单，请刷新后取单");
            }
        } else {
            changed(db.update("UPDATE trade_pos_tab SET revision=?,draft=?,operator_id=? WHERE tenant_id=? AND store_id=? AND table_id=? AND revision=?",
                    draft.revision,raw,c.getUserId(),c.getTenantId(),store,draft.tableId,previous));
        }
        return draft;
    }

    public void discard(UserContext c, long store, long tableId, String revision) {
        support.assertStoreAccess(c,store);
        changed(db.update("DELETE FROM trade_pos_tab WHERE tenant_id=? AND store_id=? AND table_id=? AND revision=?",
                c.getTenantId(),store,tableId,revision));
    }

    private Tab load(UserContext c, long store, long id, String revision) {
        List<String> rows = db.queryForList("SELECT draft FROM trade_pos_tab WHERE tenant_id=? AND store_id=? AND table_id=? AND revision=?",
                String.class,c.getTenantId(),store,id,revision);
        changed(rows.size());
        return read(rows.get(0));
    }

    public TradeDtos.CalculateVO quote(UserContext c, long store, long id, String revision) {
        table(c,store,id);
        TradeDtos.CalculateReq req = new TradeDtos.CalculateReq();
        req.setDineIn(true);
        req.setMemberId(0L);
        req.setStoreId(store);
        req.setUsePoints(0);
        req.setItems(load(c,store,id,revision).items);
        return orders.calculate(c,req);
    }

    public TradeDtos.OrderCreateVO submit(UserContext c, long store, long id, String revision, String hash) {
        TradeDiningTable t = table(c,store,id);
        check(hash != null && !hash.trim().isEmpty(), "请先试算");
        Tab tab = load(c,store,id,revision);
        TradeDtos.OrderCreateReq req = new TradeDtos.OrderCreateReq();
        req.setCalcHash(hash);
        req.setItems(tab.items);
        OrderService.DineInMeta meta = new OrderService.DineInMeta(id,t.getTableNo(),tab.guests,tab.remark);
        meta.posRevision = tab.revision;
        return orders.createDineIn(c.getTenantId(),store,0L,"pos-"+tab.revision,meta,req);
    }

    /** 一次查询取得门店未结堂食及明细，屏蔽占位订单和已取消、已全退、已送达订单。 */
    public List<Map<String,Object>> tickets(UserContext c, long store) {
        support.assertStoreAccess(c,store);
        String sql = "SELECT o.order_no,o.table_id,o.table_no,o.guest_count,o.remark,o.status,o.payable_amount,o.refunded_amount,"
                + " TIMESTAMPDIFF(SECOND,COALESCE(o.paid_time,o.created_at),NOW()) age_seconds,"
                + " COALESCE((SELECT MAX(stage) FROM trade_kitchen_event WHERE tenant_id=o.tenant_id AND order_id=o.id),0) stage,"
                + " i.product_name,i.spec,i.qty,i.is_gift FROM trade_order o JOIN trade_order_item i ON i.order_id=o.id AND i.tenant_id=o.tenant_id"
                + " WHERE o.tenant_id=? AND o.store_id=? AND o.order_type='DINE_IN' AND o.status IN ('PAID','CREATED') AND o.calc_hash<>''";
        List<Object> args = new ArrayList<>(Arrays.asList(c.getTenantId(),store));
        if ("BRAND".equals(c.getDataScope())) {
            sql += " AND o.brand_id=?";
            args.add(c.getBrandId());
        }
        List<Map<String,Object>> rows = db.queryForList(sql+" ORDER BY COALESCE(o.paid_time,o.created_at),o.id,i.id",args.toArray());
        for (Map<String,Object> row : rows) row.put("pay_no",support.payNoOf((String)row.get("order_no")));
        return rows;
    }

    @Transactional
    public void advance(UserContext c, long store, String no, int stage) {
        support.assertStoreAccess(c,store);
        check(stage >= 1 && stage <= 3, "无效的出餐步骤");
        Long tenant = c.getTenantId();
        List<Long> ids = db.queryForList("SELECT id FROM trade_order WHERE tenant_id=? AND store_id=? AND order_no=? AND order_type='DINE_IN' AND status='PAID' FOR UPDATE",
                Long.class,tenant,store,no);
        check(ids.size()==1,"仅已付款且未完成的堂食单可以出餐");
        TradeOrder order = support.requireOrderByNo(tenant,no);
        support.checkAccess(c,order);
        Integer last = db.queryForObject("SELECT COALESCE(MAX(stage),0) FROM trade_kitchen_event WHERE tenant_id=? AND order_id=?",
                Integer.class,tenant,order.getId());
        check(stage == last + 1,"其他终端已操作或步骤错误，请刷新");
        db.update("INSERT INTO trade_kitchen_event(tenant_id,order_id,stage,operator_id) VALUES(?,?,?,?)",
                tenant,order.getId(),stage,c.getUserId());
        if (stage == 3) orders.complete(c,no);
    }
}
