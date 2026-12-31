package com.restaurant.saas.system.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SubscriptionService {
    private final JdbcTemplate db;
    private final com.restaurant.saas.system.mapper.SysTenantMapper tenants;

    @org.springframework.beans.factory.annotation.Value("${saas.pay.mock.enabled:${PAY_MOCK_ENABLED:false}}")
    private boolean mockEnabled;

    public static class Form {
        public Long id, plan, tenant;
        public Integer months;
        public String name, receipt;
        public String code, password, mode;
        public BigDecimal price;
        public Boolean ai, finance, enabled;
    }

    private boolean operator(long tenant,long user) {
        return db.queryForObject("SELECT COUNT(*) FROM sys_operator WHERE tenant_id=? AND user_id=?",Integer.class,tenant,user)==1;
    }

    private void requireOperator(UserContext c) {
        if(!operator(c.getTenantId(),c.getUserId())) throw new BizException(ErrorCode.FORBIDDEN,"仅限平台运营账号");
    }

    private boolean access(UserContext c) {
        if(operator(c.getTenantId(),c.getUserId())) return true;
        if(!"ALL".equals(c.getDataScope()) || !c.getRoleCodes().contains("CHAIN_ADMIN"))
            throw new BizException(ErrorCode.FORBIDDEN,"仅限商户负责人");
        return false;
    }

    public void decorate(long tenant,long user,List<String> permissions) {
        permissions.removeIf(p->p.startsWith("billing:"));
        db.query("SELECT o.user_id,s.ends,p.ai,p.finance,s.ends<=CURRENT_DATE AS expired FROM sys_tenant t"
                +" LEFT JOIN sys_operator o ON o.tenant_id=t.id LEFT JOIN sys_subscription s ON s.tenant_id=t.id"
                +" LEFT JOIN sys_plan p ON p.id=s.plan_id WHERE t.id=?",rs->{
            if(rs.getObject(1)!=null){
                permissions.clear();
                if(rs.getLong(1)==user) permissions.add("billing:operator");
            }else if(rs.getDate(2)!=null){
                if(rs.getBoolean(5)||!rs.getBoolean(3)) permissions.add("billing:no-ai");
                if(rs.getBoolean(5)||!rs.getBoolean(4)) permissions.add("billing:no-finance");
            }
        },tenant);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> view(UserContext c) {
        boolean admin=access(c);
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("operator",admin);
        out.put("mockPayEnabled",mockEnabled);
        out.put("plans",db.queryForList("SELECT * FROM sys_plan"+(admin?"":" WHERE enabled=1")+" ORDER BY price,id"));
        Object[] args=admin?new Object[0]:new Object[]{c.getTenantId()};
        out.put("tenants",db.queryForList("SELECT t.id,t.code,t.name,t.mode,t.status,s.plan_id,p.name plan_name,p.price,"
                +"p.ai,p.finance,s.ends,DATEDIFF(s.ends,CURRENT_DATE) days_left FROM sys_tenant t"
                +" LEFT JOIN sys_subscription s ON s.tenant_id=t.id LEFT JOIN sys_plan p ON p.id=s.plan_id"
                +" WHERE NOT EXISTS (SELECT 1 FROM sys_operator o WHERE o.tenant_id=t.id)"
                +(admin?"":" AND t.id=?")+" ORDER BY t.id",args));
        out.put("orders",db.queryForList("SELECT b.id,t.name merchant,p.name plan_name,b.months,b.amount,b.state,b.created_at,b.ends,b.handled_at"
                +(admin?",b.receipt,b.actor":",CASE WHEN b.state='MOCK_PAID' THEN b.receipt END AS receipt")+" FROM sys_contract b JOIN sys_tenant t ON t.id=b.tenant_id JOIN sys_plan p ON p.id=b.plan_id"
                +(admin?"":" WHERE b.tenant_id=?")+" ORDER BY (b.state='PENDING') DESC,b.id DESC",args));
        if(admin) out.put("received",db.queryForObject("SELECT COALESCE(SUM(amount),0) FROM sys_contract WHERE state='PAID'"
                +" AND handled_at>=DATE_FORMAT(CURRENT_DATE,'%Y-%m-01')",BigDecimal.class));
        if(admin) out.put("simulated",db.queryForObject("SELECT COALESCE(SUM(amount),0) FROM sys_contract WHERE state='MOCK_PAID'"
                +" AND handled_at>=DATE_FORMAT(CURRENT_DATE,'%Y-%m-01')",BigDecimal.class));
        return out;
    }

    private void check(boolean ok,String reason){
        if(!ok) throw new BizException(ErrorCode.BAD_REQUEST,reason);
    }

    @Transactional
    public void onboard(UserContext c,Form f){
        requireOperator(c);
        check(f.code!=null && f.code.matches("[a-z][a-z0-9_]{2,31}"),"租户编码需为小写字母开头的 3 至 32 位字母、数字或下划线");
        check(f.name!=null && !f.name.trim().isEmpty() && f.name.length()<=64,"请填写商户名称");
        check(f.password!=null && f.password.matches("[!-~]{12,64}"),"请使用 12 至 64 位可见英文字符作为初始密码");
        check("CHAIN".equals(f.mode)||"SINGLE".equals(f.mode),"请选择经营类型");
        String hash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(f.password);
        try{
            db.update("INSERT INTO sys_tenant(code,name,mode) VALUES(?,?,?)",f.code,f.name.trim(),f.mode);
        }catch(DuplicateKeyException e){throw new BizException(ErrorCode.BAD_REQUEST,"租户编码已存在");}
        Long t=db.queryForObject("SELECT id FROM sys_tenant WHERE code=?",Long.class,f.code);
        db.update("INSERT INTO sys_user(tenant_id,username,password_hash,display_name) VALUES(?,'admin',?,'商户负责人')",t,hash);
        db.update("INSERT INTO sys_role(tenant_id,code,name,data_scope) VALUES(?,'CHAIN_ADMIN','连锁管理员','ALL')",t);
        db.update("INSERT INTO sys_user_role(tenant_id,user_id,role_id) SELECT u.tenant_id,u.id,r.id FROM sys_user u JOIN sys_role r ON r.tenant_id=u.tenant_id WHERE u.tenant_id=?",t);
        db.update("INSERT INTO sys_subscription(tenant_id,ends,revision) VALUES(?,CURRENT_DATE,1)",t);
    }

    private void lock(Long tenant) {
        check(tenant!=null && !db.queryForList("SELECT id FROM sys_tenant WHERE id=?"
                +" AND NOT EXISTS (SELECT 1 FROM sys_operator WHERE tenant_id=?) FOR UPDATE",tenant,tenant).isEmpty(),"商户不存在");
    }

    @Transactional
    public void manage(UserContext c,String kind,Form f){
        requireOperator(c);
        check(f.enabled!=null,"缺少状态");
        if("tenant".equals(kind)){
            lock(f.id);
            com.restaurant.saas.system.entity.SysTenant update=new com.restaurant.saas.system.entity.SysTenant();
            update.setId(f.id);
            update.setStatus(f.enabled?1:0);
            update.setUpdatedAt(java.time.LocalDateTime.now());
            tenants.updateById(update);
        }else{
            check("plan".equals(kind),"操作无效");
            if(f.id!=null){
                check(db.update("UPDATE sys_plan SET enabled=? WHERE id=?",f.enabled?1:0,f.id)==1,"套餐不存在");
                return;
            }
            check(f.name!=null && !f.name.trim().isEmpty() && f.name.length()<=48,"请填写套餐名称");
            check(f.price!=null && f.price.signum()>0 && f.price.scale()<=2 && f.price.compareTo(new BigDecimal("100000000"))<0,"请检查月费");
            try{
                db.update("INSERT INTO sys_plan(name,price,ai,finance,enabled) VALUES(?,?,?,?,?)",f.name.trim(),f.price,
                        Boolean.TRUE.equals(f.ai)?1:0,Boolean.TRUE.equals(f.finance)?1:0,f.enabled?1:0);
            }catch(DuplicateKeyException e){throw new BizException(ErrorCode.BAD_REQUEST,"套餐名称已存在");}
        }
    }

    @Transactional
    public void request(UserContext c,Form f) {
        boolean admin=access(c);
        check(!admin || f.tenant!=null,"请选择商户");
        long t=admin?f.tenant:c.getTenantId();
        lock(t);
        check(f.months!=null && f.months>=1 && f.months<=36,"请选择 1 至 36 个月");
        check(db.queryForList("SELECT id FROM sys_contract WHERE tenant_id=? AND state='PENDING' FOR UPDATE",t).isEmpty(),"有申请待处理");
        check(db.queryForList("SELECT tenant_id FROM sys_subscription WHERE tenant_id=? AND ends>CURRENT_DATE AND plan_id<>?",t,f.plan).isEmpty(),"有效期内仅支持原套餐续期");
        check(db.update("INSERT INTO sys_contract(tenant_id,plan_id,months,amount,state,revision,requester)"
                +" SELECT ?,id,?,price*?,'PENDING',COALESCE((SELECT revision FROM sys_subscription WHERE tenant_id=?),0),?"
                +" FROM sys_plan WHERE id=? AND enabled=1",t,f.months,f.months,t,c.getUserId(),f.plan)==1,"请选择已上架套餐");
    }

    @Transactional
    public void decide(UserContext c,Form f){
        requireOperator(c);
        List<Long> owners=db.queryForList("SELECT tenant_id FROM sys_contract WHERE id=?",Long.class,f.id);
        check(!owners.isEmpty() && f.enabled!=null,"申请无效");
        long t=owners.get(0);
        lock(t);
        Map<String,Object> row=db.queryForMap("SELECT * FROM sys_contract WHERE id=? FOR UPDATE",f.id);
        check("PENDING".equals(row.get("state")),"该申请已处理");
        if(!f.enabled){
            db.update("UPDATE sys_contract SET state='REJECTED',actor=?,handled_at=NOW() WHERE id=?",c.getUserId(),f.id);
            return;
        }
        check(f.receipt!=null && f.receipt.matches("[A-Za-z0-9_-]{6,64}"),"请输入唯一线下收款凭证号（6 至 64 位字母、数字、横线或下划线）");
        activate(t,row,c.getUserId(),f.receipt,"PAID");
    }

    @Transactional
    public void mockPay(UserContext c,Long id){
        if(!mockEnabled || access(c)) throw new BizException(ErrorCode.FORBIDDEN,"模拟支付不可用");
        long t=c.getTenantId();
        lock(t);
        List<Map<String,Object>> rows=db.queryForList("SELECT * FROM sys_contract WHERE tenant_id=? AND id=? FOR UPDATE",t,id);
        check(!rows.isEmpty(),"申请不存在");
        Map<String,Object> row=rows.get(0);
        if("MOCK_PAID".equals(row.get("state"))) return;
        check("PENDING".equals(row.get("state")),"该申请已处理");
        activate(t,row,c.getUserId(),"SIM-"+UUID.randomUUID(),"MOCK_PAID");
    }

    private void activate(long t,Map<String,Object> row,long actor,String receipt,String state){
        LocalDate base=db.queryForObject("SELECT GREATEST(CURRENT_DATE,COALESCE((SELECT ends FROM sys_subscription WHERE tenant_id=?),CURRENT_DATE))",java.sql.Date.class,t).toLocalDate();
        LocalDate ends=base.plusMonths(((Number)row.get("months")).longValue());
        try{
            db.update("UPDATE sys_contract SET state=?,actor=?,receipt=?,handled_at=NOW(),ends=? WHERE id=?",state,actor,receipt,java.sql.Date.valueOf(ends),row.get("id"));
        }catch(DuplicateKeyException e){throw new BizException(ErrorCode.BAD_REQUEST,"该凭证已使用");}
        long revision=((Number)row.get("revision")).longValue();
        if(revision==0) db.update("INSERT INTO sys_subscription(tenant_id,plan_id,ends,revision) VALUES(?,?,?,1)",t,row.get("plan_id"),java.sql.Date.valueOf(ends));
        else check(db.update("UPDATE sys_subscription SET ends=?,plan_id=?,revision=revision+1 WHERE tenant_id=? AND revision=?",
                java.sql.Date.valueOf(ends),row.get("plan_id"),t,revision)==1,"订阅已变化");
    }
}
