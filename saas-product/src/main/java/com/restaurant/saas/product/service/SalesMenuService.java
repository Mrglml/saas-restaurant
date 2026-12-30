package com.restaurant.saas.product.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import java.util.*;
import java.time.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SalesMenuService {
    private final JdbcTemplate db;
    private final ReleaseService releases;
    private final ObjectMapper mapper=new ObjectMapper();

    @Data
    public static class Menu {
        public Long id;
        public int version, priority;
        public boolean enabled;
        public String name, channel, start, end, fromDate, toDate;
        public List<Integer> days;
        public List<Long> stores, products;
        public int percent=100;

        public boolean active(LocalDateTime time) {
            LocalDate day=time.toLocalDate();
            if(start!=null && !start.isEmpty()) {
                LocalTime a=LocalTime.parse(start),b=LocalTime.parse(end),t=time.toLocalTime();
                if(a.isBefore(b)) {
                    if(t.isBefore(a)||!t.isBefore(b)) return false;
                } else if(t.isBefore(b)) day=day.minusDays(1);
                else if(t.isBefore(a)) return false;
            }
            return days.contains(day.getDayOfWeek().getValue())
                    && (fromDate==null || fromDate.isEmpty() || !day.isBefore(LocalDate.parse(fromDate)))
                    && (toDate==null || toDate.isEmpty() || !day.isAfter(LocalDate.parse(toDate)));
        }
    }

    public static BigDecimal price(Menu m,BigDecimal amount,boolean local) {
        if(m==null || local || m.percent==100) return amount;
        BigDecimal value=amount.multiply(BigDecimal.valueOf(m.percent,2)).setScale(2,RoundingMode.HALF_UP);
        return amount.signum()>0 ? value.max(new BigDecimal("0.01")) : value;
    }

    public Map<Long,Menu> current(Long tenant,Long store,boolean dineIn) {
        LocalDateTime time=LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        Map<Long,Menu> result=new LinkedHashMap<>();
        for(String raw:db.queryForList("SELECT config FROM prod_sales_menu WHERE tenant_id=? AND enabled=1 ORDER BY priority DESC,id DESC",String.class,tenant)) {
            Menu m=read(raw);
            if(!m.stores.contains(store) || !m.active(time)) continue;
            if(!"ALL".equals(m.channel) && !(dineIn?"DINE_IN":"NORMAL").equals(m.channel)) continue;
            for(Long product:m.products) result.putIfAbsent(product,m);
        }
        return result;
    }

    public Long tenant(UserContext c) {
        ChainConfigGuard.requireChainManage(c,"经营菜单");
        return c.getTenantId();
    }

    private Menu read(String raw) {
        try {return mapper.readValue(raw,Menu.class);}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }

    private String encode(Menu m) {
        try {return mapper.writeValueAsString(m);}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }

    public List<Menu> list(UserContext c) {
        return db.query("SELECT config FROM prod_sales_menu WHERE tenant_id=? ORDER BY priority DESC,id DESC",
                (rs,n)->read(rs.getString(1)),tenant(c));
    }

    public List<Menu> history(UserContext c,long id) {
        return db.query("SELECT config FROM prod_menu_history WHERE tenant_id=? AND menu_id=? ORDER BY version DESC LIMIT 30",
                (rs,n)->read(rs.getString(1)),tenant(c),id);
    }

    @Transactional
    public Menu save(UserContext c,Menu m) {
        Long tenant=tenant(c);
        MenuPolicy.check(m.name!=null && !m.name.trim().isEmpty() && m.name.length()<=60,"菜单名须为 1 至 60 字");
        m.name=m.name.trim();
        MenuPolicy.check(Arrays.asList("ALL","DINE_IN","NORMAL").contains(m.channel),"渠道无效");
        MenuPolicy.check(m.percent>=1 && m.percent<=300 && m.priority>=0 && m.priority<=999,"调价比例或优先级无效");
        MenuPolicy.check(m.days!=null && !m.days.isEmpty() && m.days.size()<=7 &&
                m.days.stream().allMatch(d->d!=null && d>=1 && d<=7),"请选择每周生效日");
        try {
            if(m.fromDate!=null && !m.fromDate.isEmpty()) LocalDate.parse(m.fromDate);
            if(m.toDate!=null && !m.toDate.isEmpty()) LocalDate.parse(m.toDate);
            if(m.fromDate!=null && m.toDate!=null && !m.toDate.isEmpty())
                MenuPolicy.check(m.fromDate.compareTo(m.toDate)<=0,"日期范围无效");
            if((m.start!=null && !m.start.isEmpty()) || (m.end!=null && !m.end.isEmpty())) {
                MenuPolicy.check(m.start!=null && m.end!=null && m.start.length()==5 && m.end.length()==5 &&
                        !LocalTime.parse(m.start).equals(LocalTime.parse(m.end)),"请填写不同的起止时间");
            }
        } catch(DateTimeException e) {throw new BizException(ErrorCode.BAD_REQUEST,"日期或时间格式错误");}
        ReleaseService.Plan plan=new ReleaseService.Plan();
        plan.stores=m.stores;
        plan.products=m.products;
        if(m.id==null || m.enabled) {
            ReleaseService.Preview p=releases.menuCoverage(c,plan);
            MenuPolicy.check(!m.enabled || p.added==0,"存在 "+p.added+" 条未铺货的门店商品，请先铺货");
        } else {
            MenuPolicy.check(m.stores!=null && m.products!=null && m.stores.size()<=500 && m.products.size()<=500,"范围无效");
        }
        if(m.id==null) {
            m.version=1;
            db.update("INSERT INTO prod_sales_menu(tenant_id,name,config,priority,enabled,operator_id) VALUES(?,?,'{}',?,?,?)",
                    tenant,m.name,m.priority,m.enabled,c.getUserId());
            m.id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            db.update("UPDATE prod_sales_menu SET config=? WHERE id=? AND tenant_id=?",encode(m),m.id,tenant);
        } else {
            int before=m.version++;
            MenuPolicy.check(db.update("UPDATE prod_sales_menu SET name=?,config=?,priority=?,enabled=?,operator_id=?,version=version+1 WHERE id=? AND tenant_id=? AND version=?",
                    m.name,encode(m),m.priority,m.enabled,c.getUserId(),m.id,tenant,before)==1,"菜单版本已变化，请刷新后编辑");
        }
        db.update("INSERT INTO prod_menu_history(tenant_id,menu_id,version,config,operator_id) VALUES(?,?,?,?,?)",
                tenant,m.id,m.version,encode(m),c.getUserId());
        return m;
    }

    @Data
    public static class Adjustment {
        public Long id;
        public BigDecimal before, after;
    }

    @Transactional
    public void adjust(UserContext ctx,List<Adjustment> items) {
        Long tenant=tenant(ctx);
        MenuPolicy.check(items!=null && !items.isEmpty() && items.size()<=100,"选择 1 至 100 款商品");
        Set<Long> unique=new HashSet<>();
        for(Adjustment a:items) {
            MenuPolicy.check(a!=null && a.id!=null && unique.add(a.id) && a.before!=null && a.before.scale()<=2
                    && a.after!=null && MenuPolicy.amount(a.after) && a.after.signum()>0,"商品重复或金额无效");
        }
        items=new ArrayList<>(items);
        items.sort(Comparator.comparing(Adjustment::getId));
        for(Adjustment a:items) {
            MenuPolicy.check(db.update("UPDATE prod_product SET suggest_price=?,updated_at=NOW() WHERE tenant_id=? AND id=? AND source='CHAIN' AND suggest_price=?",
                    a.after,tenant,a.id,a.before)==1,"价格已变化或商品无效，请刷新后重试");
            db.update("INSERT INTO prod_price_history(tenant_id,product_id,old_price,new_price,operator_id) VALUES(?,?,?,?,?)",
                    tenant,a.id,a.before,a.after,ctx.getUserId());
        }
        releases.invalidate(tenant);
    }
}
