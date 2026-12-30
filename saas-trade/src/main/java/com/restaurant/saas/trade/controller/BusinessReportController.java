package com.restaurant.saas.trade.controller;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.support.FinanceScope;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/trade/finance")
@RequiresPermission(value={"trade:stats:read","pay:payment:list"},logical=Logical.AND)
public class BusinessReportController {
    private final NamedParameterJdbcTemplate db;
    private final OrgFeignClient org;

    @GetMapping
    public R<?> report(@RequestParam String from,@RequestParam String to,@RequestParam(required=false) Long storeId) {
        return R.ok(summary(UserContextHolder.require(),from,to,storeId));
    }

    public Map<String,Object> summary(UserContext c,String from,String to,Long store) {
        Map<String,Object> args=FinanceScope.range(c,org,store,from,to);
        String filter=" WHERE o.tenant_id=:tenant AND o.paid_time>=:start AND o.paid_time<:end"
                +(args.containsKey("stores")?" AND o.store_id IN (:stores)":"");
        if ("BRAND".equals(c.getDataScope())) {
            args.put("brand",c.getBrandId());
            filter+=" AND o.brand_id=:brand";
        }
        String refund="IF(o.status='REFUNDED',o.paid_amount,o.refunded_amount)";
        List<Map<String,Object>> orders=db.queryForList("SELECT o.order_no AS number,o.store_id AS store,DATE_FORMAT(o.paid_time,'%Y-%m-%d') AS day,"
                +" o.paid_amount AS paid,"+refund+" AS returned FROM trade_order o"+filter+" ORDER BY o.paid_time DESC,o.id DESC LIMIT 10001",args);
        FinanceScope.limit(orders);
        String cost="ALL".equals(c.getDataScope())?"IF(COUNT(i.cost_price)=COUNT(*),SUM(i.cost_price*i.qty),NULL)":"NULL";
        List<Map<String,Object>> products=db.queryForList("SELECT i.product_id AS id,MAX(i.product_name) AS name,SUM(i.qty) AS qty,"
                +" ROUND(SUM(IF(o.total_amount>0,i.amount*GREATEST(o.paid_amount-"+refund+",0)/o.total_amount,0)),2) AS net,"
                +cost+" AS cost FROM trade_order o JOIN trade_order_item i ON o.id=i.order_id AND o.tenant_id=i.tenant_id"
                +filter+" AND i.is_gift=0 AND o.status<>'REFUNDED' GROUP BY i.product_id ORDER BY net DESC LIMIT 10001",args);
        FinanceScope.limit(products);
        Map<String,Object> result=new HashMap<>();
        result.put("orders",orders);
        result.put("products",products);
        return result;
    }
}
