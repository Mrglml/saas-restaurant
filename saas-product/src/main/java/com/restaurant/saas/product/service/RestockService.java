package com.restaurant.saas.product.service;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static com.restaurant.saas.product.service.MenuPolicy.check;

/** 从真实原料预扣记录推算备货，排除已释放的订单。未配置的配方不能推算用量。 */
@Service
@RequiredArgsConstructor
public class RestockService {
    private final JdbcTemplate db;

    @Data
    public static class Row {
        public long id;
        public String name, unit;
        public BigDecimal qty, minimum, used, waste, wasteCost, incoming, pending, later, overdue, demand, gap, avgCost;
        public List<Quote> quotes = new ArrayList<>();
    }

    @Data
    public static class Quote {
        public long supplier;
        public String name, date;
        public BigDecimal price;
    }

    @Transactional(readOnly=true)
    public List<Row> plan(long tenant, long store, int days) {
        check(days >= 1 && days <= 7, "备货天数应在1至7之间");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        LocalDate end = today.plusDays(days);
        String sql = "SELECT m.id,m.name,m.unit,s.avg_cost,COALESCE(s.qty,0) qty,COALESCE(s.minimum,0) minimum,"
                + "COALESCE(h.used,0) used_qty,COALESCE(h.waste,0) waste,COALESCE(h.loss,0) loss,"
                + "COALESCE(p.incoming,0) incoming,COALESCE(p.pending,0) pending,COALESCE(p.later,0) later,COALESCE(p.overdue,0) overdue"
                + " FROM prod_material m LEFT JOIN prod_material_stock s ON s.tenant_id=m.tenant_id AND s.store_id=? AND s.material_id=m.id"
                + " LEFT JOIN (SELECT f.material_id,SUM(IF(f.kind='SALE' AND b.released=0,-f.delta,0)) used,"
                + " SUM(IF(f.kind='WASTE',-f.delta,0)) waste,SUM(IF(f.kind='WASTE',-f.delta*f.unit_cost,0)) loss"
                + " FROM prod_material_flow f LEFT JOIN prod_stock_booking b ON b.tenant_id=f.tenant_id AND b.store_id=f.store_id AND b.biz_no=f.ref_no"
                + " WHERE f.tenant_id=? AND f.store_id=? AND f.created_at>=NOW()-INTERVAL 7 DAY AND f.kind IN ('SALE','WASTE') GROUP BY f.material_id"
                + " ) h ON h.material_id=m.id"
                + " LEFT JOIN (SELECT l.material_id,"
                + " SUM(IF(o.state<>'PENDING' AND o.due_date BETWEEN ? AND ?,l.qty-l.received,0)) incoming,"
                + " SUM(IF(o.state='PENDING',l.qty-l.received,0)) pending,"
                + " SUM(IF(o.state<>'PENDING' AND o.due_date>?,l.qty-l.received,0)) later,"
                + " SUM(IF(o.state<>'PENDING' AND o.due_date<?,l.qty-l.received,0)) overdue"
                + " FROM prod_purchase o JOIN prod_purchase_line l ON l.tenant_id=o.tenant_id AND l.store_id=o.store_id AND l.order_id=o.id"
                + " WHERE o.tenant_id=? AND o.store_id=? AND o.state IN ('PENDING','ORDERED','PARTIAL') GROUP BY l.material_id"
                + " ) p ON p.material_id=m.id WHERE m.tenant_id=? ORDER BY m.id";
        List<Row> result = db.query(sql, (rs,i) -> {
            Row r = new Row();
            r.id = rs.getLong("id");
            r.name = rs.getString("name");
            r.unit = rs.getString("unit");
            r.qty = rs.getBigDecimal("qty");
            r.minimum = rs.getBigDecimal("minimum");
            r.used = rs.getBigDecimal("used_qty");
            r.waste = rs.getBigDecimal("waste");
            r.wasteCost = rs.getBigDecimal("loss");
            r.incoming = rs.getBigDecimal("incoming");
            r.pending = rs.getBigDecimal("pending");
            r.later = rs.getBigDecimal("later");
            r.overdue = rs.getBigDecimal("overdue");
            r.avgCost = rs.getBigDecimal("avg_cost");
            r.demand = r.used.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(7),3,RoundingMode.CEILING);
            r.gap = r.demand.add(r.minimum).subtract(r.qty).subtract(r.incoming).max(BigDecimal.ZERO);
            return r;
        },store,tenant,store,today,end,end,today,tenant,store,tenant);
        Map<Long,Row> index = new HashMap<>();
        result.forEach(r -> index.put(r.id,r));
        db.query("SELECT f.material_id,f.supplier_id,s.name,f.unit_cost,f.created_at FROM prod_material_flow f"
                + " JOIN (SELECT MAX(id) latest FROM prod_material_flow WHERE tenant_id=? AND store_id=? AND kind='BUY'"
                + " AND created_at>=NOW()-INTERVAL 90 DAY GROUP BY material_id,supplier_id) a ON a.latest=f.id"
                + " JOIN prod_supplier s ON f.tenant_id=s.tenant_id AND f.supplier_id=s.id AND s.enabled=1"
                + " ORDER BY f.unit_cost,f.id DESC",rs -> {
            Row r = index.get(rs.getLong(1));
            if (r == null) return;
            Quote quote = new Quote();
            quote.supplier = rs.getLong(2);
            quote.name = rs.getString(3);
            quote.price = rs.getBigDecimal(4);
            quote.date = rs.getDate(5).toString();
            r.quotes.add(quote);
        },tenant,store);
        result.sort(Comparator.comparing((Row r) -> r.gap.signum()).reversed().thenComparing(r -> r.name));
        return result;
    }

    /** 只提供决策数字，不传供应商、联系方式、经办人或自由输入的备注。 */
    @Transactional(readOnly=true)
    public List<String> tomorrow(long tenant, long store) {
        List<Row> rows = plan(tenant,store,1);
        if (rows.isEmpty()) return Collections.singletonList("本店未建原料，无法计算明日采购，请先建原料、录库存并配菜品用量。");
        List<String> facts = new ArrayList<>();
        int count = 0, missing = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (Row r : rows) {
            if (r.gap.signum() <= 0) continue;
            count++;
            BigDecimal price = r.quotes.isEmpty() ? r.avgCost : r.quotes.get(0).price;
            if (price != null) total = total.add(price.multiply(r.gap));
            else missing++;
            if (count <= 8) {
                facts.add(r.name + " 缺 " + r.gap + r.unit + "，库存 " + r.qty + "，预计用 " + r.demand + "，安全量 "
                        + r.minimum + "，已扣预计到货 " + r.incoming + "，另有待批 " + r.pending + "、逾期 " + r.overdue
                        + (price == null ? "，价格未知" : "，参考单价 " + price + " 元"));
            }
        }
        facts.add(0,"明日补货试算共 " + count + " 种缺口，列出前八种。有价格的合计约 " + total.setScale(2,RoundingMode.HALF_UP)
                + " 元，另有 " + missing + " 种无价格。按近7天未释放订单的原料预扣日均推算，未配方菜品不计；参考近90天各供应商最近入库价中的最低价或库存均价，非报价。待批和逾期先核实，避免重买。");
        if (rows.stream().noneMatch(r -> r.used.signum() > 0))
            facts.add("没有可用的近期用料记录，只能按安全库存估算，不能断言不用买。");
        return facts;
    }
}
