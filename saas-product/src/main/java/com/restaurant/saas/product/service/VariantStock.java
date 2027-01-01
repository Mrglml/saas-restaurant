package com.restaurant.saas.product.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.InternalDtos;
import com.restaurant.saas.product.dto.ProductDtos.Variant;
import com.restaurant.saas.product.mapper.ProdProductStoreMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.util.*;

@Component
class VariantStock {
    private final JdbcTemplate jdbc;
    private final ProdProductStoreMapper stores;
    private final ObjectMapper json;
    private final IngredientBridge supply;

    VariantStock(JdbcTemplate jdbc, ProdProductStoreMapper stores, ObjectMapper json, IngredientBridge supply) {
        this.supply = supply;
        this.jdbc = jdbc;
        this.stores = stores;
        this.json = json;
    }

    Map<Long,Variant> list(Long tenant, Long store, Long product) {
        Map<Long,Variant> result = new HashMap<>();
        String sql = "SELECT product_id, sku_id, stock, price FROM prod_store_variant WHERE tenant_id=? AND store_id=?";
        List<Object> args = new ArrayList<>(Arrays.asList(tenant, store));
        if (product != null) {
            sql += " AND product_id=?";
            args.add(product);
        }
        jdbc.query(sql, rs -> {
            Variant v = new Variant();
            v.setProductId(rs.getLong(1));
            v.setSkuId(rs.getLong(2));
            v.setStock((Integer) rs.getObject(3));
            v.setPrice(rs.getBigDecimal(4));
            result.put(v.getSkuId(), v);
        }, args.toArray());
        return result;
    }

    void save(Long tenant, Long store, Long product, Variant v, boolean stockOnly) {
        if (!stockOnly) {
            List<Integer> stock = jdbc.queryForList("SELECT stock FROM prod_store_variant WHERE tenant_id=? AND store_id=? "
                    + "AND product_id=? AND sku_id=? FOR UPDATE", Integer.class, tenant, store, product, v.getSkuId());
            Integer current = stock.isEmpty() ? null : stock.get(0);
            if (!Objects.equals(current, v.getPreviousStock())) {
                throw new BizException(ErrorCode.STATE_CHANGED, "规格库存已变化，请刷新后重试");
            }
            if (v.getPrice() == null && v.getStock() == null) {
                jdbc.update("DELETE FROM prod_store_variant WHERE tenant_id=? AND store_id=? AND product_id=? AND sku_id=?",
                        tenant, store, product, v.getSkuId());
                return;
            }
        }
        String changes = stockOnly ? "stock=VALUES(stock)" : "stock=VALUES(stock), price=VALUES(price)";
        jdbc.update("INSERT INTO prod_store_variant(tenant_id,store_id,product_id,sku_id,stock,price) VALUES(?,?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE " + changes, tenant, store, product, v.getSkuId(), v.getStock(), v.getPrice());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String,Integer> parse(String value) {
        try {
            return json.readValue(value, new TypeReference<TreeMap<String,Integer>>() {});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String KEY = " WHERE tenant_id=? AND store_id=? AND biz_no=?";

    // 先抢占业务号，再按固定顺序扣减。重复请求等待原事务结束后读取原结果。
    boolean begin(InternalDtos.StockOpReq req) {
        String payload = encode(req.getItems());
        Object[] key = {req.getTenantId(), req.getStoreId(), req.getBizNo()};
        jdbc.update("INSERT INTO prod_stock_booking(tenant_id,store_id,biz_no,request_items,allocations) "
                + "VALUES(?,?,?,?,'') ON DUPLICATE KEY UPDATE biz_no=biz_no", key[0],key[1],key[2],payload);
        Map<String,Object> row = jdbc.queryForMap("SELECT request_items,allocations,released FROM prod_stock_booking" + KEY + " FOR UPDATE", key);
        if (!payload.equals(row.get("request_items")) || !"0".equals(row.get("released").toString())) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "库存请求与原单不一致或已释放");
        }
        return "".equals(row.get("allocations"));
    }

    void finish(InternalDtos.StockOpReq req, Map<String,Integer> amounts) {
        jdbc.update("UPDATE prod_stock_booking SET allocations=?" + KEY, encode(amounts), req.getTenantId(), req.getStoreId(), req.getBizNo());
    }

    boolean adjust(Long tenant, Long store, String key, int qty, boolean release) {
        String[] parts = key.split(":");
        Long product = Long.valueOf(parts[0]);
        long sku = Long.parseLong(parts[1]);
        if (sku == 0) {
            return (release ? stores.addStock(tenant, store, product, qty) : stores.deductStock(tenant, store, product, qty)) == 1;
        }
        int changed = jdbc.update("UPDATE prod_store_variant SET stock=stock+? WHERE tenant_id=? AND store_id=? "
                + "AND product_id=? AND sku_id=? AND stock>=?", release ? qty : -qty, tenant, store, product, sku, release ? 0 : qty);
        // 独立库存已改回共享模式时，历史订单也归还至现行共享池。
        return changed == 1 || (release && stores.addStock(tenant, store, product, qty) == 1);
    }

    boolean restore(InternalDtos.StockOpReq req) {
        Object[] key = {req.getTenantId(), req.getStoreId(), req.getBizNo()};
        List<String> rows = jdbc.queryForList("SELECT allocations FROM prod_stock_booking" + KEY + " FOR UPDATE", String.class, key);
        if(rows.isEmpty() && req.isBookingOnly()) {
            // 未确认的预扣可能迟到，记录取消但绝不凭请求数量增加库存。
            jdbc.update("INSERT INTO prod_stock_booking(tenant_id,store_id,biz_no,request_items,allocations,released) VALUES(?,?,?,'[]','{}',1)",key);
            return true;
        }
        if (rows.isEmpty()) return false; // 升级前没有预扣记录的订单走原回补逻辑
        if (jdbc.update("UPDATE prod_stock_booking SET released=1" + KEY + " AND released=0", key) == 0) return true;
        supply.restore(req);
        for (Map.Entry<String,Integer> entry : parse(rows.get(0)).entrySet()) {
            if (!adjust(req.getTenantId(), req.getStoreId(), entry.getKey(), entry.getValue(), true)) {
                throw new BizException(ErrorCode.STATE_CHANGED, "预扣库存记录无法回补");
            }
        }
        return true;
    }
}
