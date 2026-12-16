package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityJoin;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import com.restaurant.saas.marketing.mapper.MktActivityJoinMapper;
import com.restaurant.saas.marketing.mapper.MktActivitySkuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/** 秒杀活动库存预占/回补（mkt_activity_sku 独立于日常库存；Redis Lua 版 TODO(M3)）。 */
@Service
public class SeckillService {

    private final ActivityService activityService;
    private final MktActivitySkuMapper skuMapper;
    private final MktActivityJoinMapper joinMapper;

    public SeckillService(ActivityService activityService, MktActivitySkuMapper skuMapper,
                          MktActivityJoinMapper joinMapper) {
        this.activityService = activityService;
        this.skuMapper = skuMapper;
        this.joinMapper = joinMapper;
    }

    @Transactional
    public MarketingApiDtos.SeckillResp reserve(MarketingApiDtos.SeckillReq req) {
        if (req == null || req.getTenantId() == null || req.getActivityId() == null
                || req.getSkuId() == null || req.getQty() == null || req.getQty() <= 0
                || req.getQty() > 999 || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/activityId/skuId/qty(1~999)/bizNo 必填");
        }
        Long tenantId = req.getTenantId();
        MktActivity a = activityService.requireActivity(tenantId, req.getActivityId());
        if (!"SECKILL".equals(a.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "活动不是秒杀类型");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!"ENABLED".equals(a.getStatus()) || now.isBefore(a.getStartTime()) || now.isAfter(a.getEndTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "秒杀活动未开始/已结束/未启用");
        }
        MktActivitySku sku = findSku(tenantId, a.getId(), req.getSkuId());
        if (sku == null) throw new BizException(ErrorCode.NOT_FOUND, "秒杀 SKU 不存在: " + req.getSkuId());

        Long memberId = req.getMemberId();
        if (memberId != null && memberId > 0) {
            MktActivityJoin existing = findJoin(tenantId, a.getId(), memberId, req.getBizNo());
            if (existing != null && "JOINED".equals(existing.getStatus())) {
                return toResp(sku, req.getQty());
            }
            int perLimit = sku.getPerLimit() == null || sku.getPerLimit() < 1 ? 1 : sku.getPerLimit();
            JsonNode rule = activityService.parse(a.getRuleJson());
            if (rule.has("perLimit") && rule.get("perLimit").asInt(0) > 0) {
                perLimit = rule.get("perLimit").asInt();
            }
            Integer bought = joinMapper.selectCount(new LambdaQueryWrapper<MktActivityJoin>()
                    .eq(MktActivityJoin::getTenantId, tenantId)
                    .eq(MktActivityJoin::getActivityId, a.getId())
                    .eq(MktActivityJoin::getMemberId, memberId)
                    .eq(MktActivityJoin::getStatus, "JOINED"));
            if (bought != null && bought + req.getQty() > perLimit) {
                throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "超过每人限购 " + perLimit + " 件");
            }
        }
        int rows = skuMapper.deductStock(tenantId, sku.getId(), req.getQty());
        if (rows == 0) {
            throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "秒杀库存不足");
        }
        if (memberId != null && memberId > 0) {
            MktActivityJoin join = new MktActivityJoin();
            join.setTenantId(tenantId);
            join.setActivityId(a.getId());
            join.setMemberId(memberId);
            join.setBizNo(req.getBizNo());
            join.setStatus("JOINED");
            join.setCouponInstanceId(0L);
            join.setReason("");
            join.setCreatedAt(now);
            joinMapper.insert(join);
        }
        return toResp(sku, req.getQty());
    }

    @Transactional
    public void release(MarketingApiDtos.SeckillReleaseReq req) {
        if (req == null || req.getTenantId() == null || req.getActivityId() == null
                || req.getSkuId() == null || req.getQty() == null || req.getQty() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/activityId/skuId/qty 必填");
        }
        Long tenantId = req.getTenantId();
        MktActivitySku sku = findSku(tenantId, req.getActivityId(), req.getSkuId());
        if (sku == null) return;
        // 幂等：先看该 bizNo 是否还有 JOINED 记录
        if (StringUtils.hasText(req.getBizNo())) {
            MktActivityJoin join = joinMapper.selectList(new LambdaQueryWrapper<MktActivityJoin>()
                    .eq(MktActivityJoin::getTenantId, tenantId)
                    .eq(MktActivityJoin::getActivityId, req.getActivityId())
                    .eq(MktActivityJoin::getBizNo, req.getBizNo())
                    .eq(MktActivityJoin::getStatus, "JOINED")).stream().findFirst().orElse(null);
            if (join == null) return;
            joinMapper.update(null, new LambdaUpdateWrapper<MktActivityJoin>()
                    .eq(MktActivityJoin::getTenantId, tenantId)
                    .eq(MktActivityJoin::getActivityId, req.getActivityId())
                    .eq(MktActivityJoin::getBizNo, req.getBizNo())
                    .set(MktActivityJoin::getStatus, "CANCELLED"));
        }
        skuMapper.addStock(tenantId, sku.getId(), req.getQty());
    }

    private MktActivityJoin findJoin(Long tenantId, Long activityId, Long memberId, String bizNo) {
        return joinMapper.selectList(new LambdaQueryWrapper<MktActivityJoin>()
                .eq(MktActivityJoin::getTenantId, tenantId)
                .eq(MktActivityJoin::getActivityId, activityId)
                .eq(MktActivityJoin::getMemberId, memberId)
                .eq(MktActivityJoin::getBizNo, bizNo)).stream().findFirst().orElse(null);
    }

    private MktActivitySku findSku(Long tenantId, Long activityId, Long skuId) {
        List<MktActivitySku> list = activityService.skusOf(tenantId, activityId);
        for (MktActivitySku s : list) {
            if (skuId.equals(s.getSkuId())) return s;
        }
        for (MktActivitySku s : list) {
            if (skuId.equals(s.getId())) return s;
        }
        return null;
    }

    private MarketingApiDtos.SeckillResp toResp(MktActivitySku sku, int qty) {
        MarketingApiDtos.SeckillResp resp = new MarketingApiDtos.SeckillResp();
        resp.setActivityId(sku.getActivityId());
        resp.setSkuId(sku.getSkuId());
        resp.setProductId(sku.getProductId());
        resp.setActivityPrice(sku.getActivityPrice());
        resp.setStockLeft(Math.max(0, (sku.getStockLeft() == null ? 0 : sku.getStockLeft()) - qty));
        return resp;
    }
}
