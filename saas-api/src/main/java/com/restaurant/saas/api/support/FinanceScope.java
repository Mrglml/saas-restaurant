package com.restaurant.saas.api.support;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import java.time.*;
import java.util.*;

/** 交易、支付两侧统一使用门店范围和左闭右开时间窗口。 */
public final class FinanceScope {
    private FinanceScope() {}

    public static Map<String,Object> range(UserContext c, OrgFeignClient org, Long store, String from, String to) {
        Map<String,Object> args = stores(c,org,store);
        try {
            LocalDate a=LocalDate.parse(from), b=LocalDate.parse(to);
            if (a.isAfter(b) || !b.isBefore(a.plusDays(90))) throw new DateTimeException("range");
            args.put("start",a.atStartOfDay());
            args.put("end",b.plusDays(1).atStartOfDay());
        } catch (DateTimeException e) {
            throw new BizException(ErrorCode.BAD_REQUEST,"请选择 1 至 90 天");
        }
        return args;
    }

    public static Map<String,Object> stores(UserContext c, OrgFeignClient org, Long store) {
        Map<String,Object> args = new HashMap<>();
        args.put("tenant",c.getTenantId());
        String scope=c.getDataScope();
        Set<Long> allowed=new HashSet<>();
        if ("BRAND".equals(scope) && c.getBrandId()!=null) {
            for (OrgStoreDTO s:org.listStores(null,c.getBrandId())) {
                if (c.getTenantId().equals(s.getTenantId()) && c.getBrandId().equals(s.getBrandId()))
                    allowed.add(s.getId());
            }
        } else if (("STORE".equals(scope)||"CUSTOM".equals(scope)) && c.getStoreIds()!=null) {
            allowed.addAll(c.getStoreIds());
        }
        allowed.removeIf(id->id==null || id<=0);
        if (!"ALL".equals(scope) && (allowed.isEmpty() || store!=null && !allowed.contains(store)))
            throw new BizException(ErrorCode.FORBIDDEN,"无该门店财务权限");
        if (store!=null) args.put("stores",Collections.singletonList(store));
        else if (!allowed.isEmpty()) args.put("stores",allowed);
        return args;
    }

    public static void limit(List<?> rows) {
        if (rows.size()>10000) throw new BizException(ErrorCode.BAD_REQUEST,"明细超过一万条，请缩小日期或门店范围");
    }
}
