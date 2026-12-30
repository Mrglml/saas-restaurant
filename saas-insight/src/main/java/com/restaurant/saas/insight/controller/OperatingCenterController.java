package com.restaurant.saas.insight.controller;

import com.restaurant.saas.api.insight.InsightApiDtos.TradeReport;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.insight.service.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/insight/ai/center")
@RequiresPermission("insight:ai:use")
@RequiredArgsConstructor
public class OperatingCenterController {
    private final TradeFeignClient trade;
    private final OrgFeignClient org;
    private final InsightDiagnosisRules rules;

    @GetMapping
    public R<?> overview(@RequestParam(defaultValue="last_7_days") String period,
                         @RequestParam(required=false) Long storeId) {
        return R.ok(report(UserContextHolder.require(),period,storeId));
    }

    public Map<String,Object> report(UserContext c,String key,Long selected) {
        InsightPeriod p=InsightPeriod.resolve(key,LocalDate.now(ZoneId.of("Asia/Shanghai")));
        if(!p.getKey().equals(key)) throw new BizException(ErrorCode.BAD_REQUEST,"不支持该统计周期");
        String scope=c.getDataScope();
        boolean limited="STORE".equals(scope)||"CUSTOM".equals(scope);
        List<Long> ids=limited?c.getStoreIds():null;
        Long brand="BRAND".equals(scope)?c.getBrandId():null;
        if (!"ALL".equals(scope) && brand==null && (!limited||ids==null||ids.isEmpty()))
            throw new BizException(ErrorCode.FORBIDDEN,"未授权经营范围");

        InsightSnapshot snapshot=new InsightSnapshot(p);
        Map<Long,String> stores=snapshot.getStoreNames();
        for(OrgStoreDTO s:org.listStores(ids,brand)){
            if(s.getId()==null || !c.getTenantId().equals(s.getTenantId())) continue;
            if(brand!=null && !brand.equals(s.getBrandId())) continue;
            if(limited && !ids.contains(s.getId())) continue;
            stores.put(s.getId(),s.getName());
        }
        if(selected!=null){
            if(!stores.containsKey(selected)) throw new BizException(ErrorCode.FORBIDDEN,"无此门店经营权限");
            ids=Collections.singletonList(selected);
            // 品牌下钻仍需校验订单快照中的品牌，不能只按当前门店归属取数。
            scope=brand==null?"STORE":"BRAND";
        }
        TradeReport current=trade.insightReport(c.getTenantId(),p.getFrom().toString(),p.getTo().toString(),scope,brand,ids);
        if(current==null) throw new BizException(ErrorCode.SERVICE_BUSY,"交易数据暂不可用");
        InsightDataGateway.restrictRanking(current,ids);
        snapshot.setTrade(current);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("stores",stores);
        result.put("trade",current);
        result.put("diagnosis",rules.diagnose(snapshot));
        try {
            TradeReport previous=trade.insightReport(c.getTenantId(),p.getPrevFrom().toString(),p.getPrevTo().toString(),scope,brand,ids);
            if(previous!=null){
                InsightDataGateway.restrictRanking(previous,ids);
                result.put("priorStores",previous.getStoreRanking());
                result.put("priorProducts",previous.getTopProducts());
            }
        } catch(Exception e){
            result.put("warning","上期门店与商品明细暂不可用，已暂停相关对比");
        }
        return result;
    }
}
