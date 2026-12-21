package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import com.restaurant.saas.marketing.entity.MktRewardRevoke;
import com.restaurant.saas.marketing.mapper.MktRewardRecordMapper;
import com.restaurant.saas.marketing.mapper.MktRewardRevokeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 退款追回活动奖励（M3 业务补全）：
 * <ul>
 *   <li>按订单支付成功时发放的奖励记录（mkt_reward_record.bizKey = orderNo）计算累计应追回积分/成长值：floor(总奖励 × 累计退款 / 实付)；</li>
 *   <li>每次退款只追回「累计应追回 − 已追回」的差额（增量追回，全额退完则追回剩余全部）；</li>
 *   <li>幂等：会员侧按 bizNo 去重 + mkt_reward_revoke 记录已追回进度；会员积分不足等失败只告警不阻断退款；</li>
 *   <li>券类奖励不追回（已发放/可能已核销），仅追回积分与成长值。</li>
 * </ul>
 */
@Service
public class RewardRevokeService {

    private static final Logger log = LoggerFactory.getLogger(RewardRevokeService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MktRewardRecordMapper rewardRecordMapper;
    private final MktRewardRevokeMapper revokeMapper;
    private final MemberFeignClient memberFeignClient;

    public RewardRevokeService(MktRewardRecordMapper rewardRecordMapper, MktRewardRevokeMapper revokeMapper,
                               MemberFeignClient memberFeignClient) {
        this.rewardRecordMapper = rewardRecordMapper;
        this.revokeMapper = revokeMapper;
        this.memberFeignClient = memberFeignClient;
    }

    public MarketingApiDtos.RevokeResp revoke(MarketingApiDtos.RevokeReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || !StringUtils.hasText(req.getOrderNo()) || !StringUtils.hasText(req.getRefundNo())
                || req.getRefundAmount() == null || req.getPaidAmount() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/orderNo/refundNo/refundAmount/paidAmount 必填");
        }
        MarketingApiDtos.RevokeResp resp = new MarketingApiDtos.RevokeResp();
        BigDecimal paid = req.getPaidAmount();
        if (paid.signum() <= 0) {
            resp.setMessage("实付金额为 0，无可追回奖励");
            return resp;
        }
        String orderNo = req.getOrderNo().trim();
        String refundNo = req.getRefundNo().trim();
        boolean full = Boolean.TRUE.equals(req.getFullRefund());
        BigDecimal refundedTotal = req.getRefundedTotal() == null ? req.getRefundAmount() : req.getRefundedTotal();
        BigDecimal ratio = full ? BigDecimal.ONE : clampRatio(refundedTotal.divide(paid, 6, RoundingMode.HALF_UP));

        List<MktRewardRecord> records = rewardRecordMapper.selectList(new LambdaQueryWrapper<MktRewardRecord>()
                .eq(MktRewardRecord::getTenantId, req.getTenantId())
                .eq(MktRewardRecord::getMemberId, req.getMemberId())
                .eq(MktRewardRecord::getBizKey, orderNo)
                .eq(MktRewardRecord::getStatus, "SUCCESS"));
        if (records.isEmpty()) {
            resp.setMessage("该订单无成功发放的活动奖励记录");
            return resp;
        }
        int recordsTouched = 0;
        int pointsRevoked = 0;
        int growthRevoked = 0;
        StringBuilder notes = new StringBuilder();
        for (MktRewardRecord rec : records) {
            int[] totals = sumRewards(rec.getRewardsJson());
            int totalPoints = totals[0];
            int totalGrowth = totals[1];
            if (totalPoints <= 0 && totalGrowth <= 0) continue;

            int[] already = sumRevoked(req.getTenantId(), rec.getId());
            int targetPoints = full ? totalPoints
                    : BigDecimal.valueOf(totalPoints).multiply(ratio).setScale(0, RoundingMode.FLOOR).intValue();
            int targetGrowth = full ? totalGrowth
                    : BigDecimal.valueOf(totalGrowth).multiply(ratio).setScale(0, RoundingMode.FLOOR).intValue();
            int deltaPoints = Math.max(0, targetPoints - already[0]);
            int deltaGrowth = Math.max(0, targetGrowth - already[1]);
            if (deltaPoints == 0 && deltaGrowth == 0) continue;

            String recordBiz = orderNo + "-RVK-" + refundNo + "-R" + rec.getId();
            int donePoints = 0;
            int doneGrowth = 0;
            if (deltaPoints > 0) {
                try {
                    MemberApiDtos.PointsChangeReq pr = new MemberApiDtos.PointsChangeReq();
                    pr.setTenantId(req.getTenantId());
                    pr.setMemberId(req.getMemberId());
                    pr.setDelta(-deltaPoints);
                    pr.setBizType("ORDER_REFUND_REVOKE");
                    pr.setBizNo(recordBiz + "-P");
                    pr.setRemark("退款追回活动奖励积分 orderNo=" + orderNo);
                    memberFeignClient.pointsChange(pr);
                    donePoints = deltaPoints;
                } catch (Exception e) {
                    log.warn("[REVOKE] 积分追回失败 orderNo={} recordId={} points={} err={}",
                            orderNo, rec.getId(), deltaPoints, e.getMessage());
                    notes.append("积分追回失败(").append(deltaPoints).append("):").append(e.getMessage()).append("; ");
                }
            }
            if (deltaGrowth > 0) {
                try {
                    MemberApiDtos.GrowthChangeReq gr = new MemberApiDtos.GrowthChangeReq();
                    gr.setTenantId(req.getTenantId());
                    gr.setMemberId(req.getMemberId());
                    gr.setDelta(-deltaGrowth);
                    gr.setBizNo(recordBiz + "-G");
                    gr.setRemark("退款追回活动奖励成长值 orderNo=" + orderNo);
                    memberFeignClient.growthChange(gr);
                    doneGrowth = deltaGrowth;
                } catch (Exception e) {
                    log.warn("[REVOKE] 成长值追回失败 orderNo={} recordId={} growth={} err={}",
                            orderNo, rec.getId(), deltaGrowth, e.getMessage());
                    notes.append("成长值追回失败(").append(deltaGrowth).append("):").append(e.getMessage()).append("; ");
                }
            }
            if (donePoints == 0 && doneGrowth == 0) continue;

            MktRewardRevoke row = new MktRewardRevoke();
            row.setTenantId(req.getTenantId());
            row.setMemberId(req.getMemberId());
            row.setRewardRecordId(rec.getId());
            row.setOrderNo(orderNo);
            row.setRefundNo(refundNo);
            row.setBizNo(orderNo + "-" + refundNo);
            row.setRefundAmount(req.getRefundAmount());
            row.setPointsRevoked(donePoints);
            row.setGrowthRevoked(doneGrowth);
            row.setCreatedAt(LocalDateTime.now());
            try {
                revokeMapper.insert(row);
            } catch (Exception e) {
                // 唯一键冲突说明同一次退款已记录过（会员侧 bizNo 幂等保证未重复扣减）
                log.warn("[REVOKE] 追回记录已存在 orderNo={} refundNo={} recordId={}", orderNo, refundNo, rec.getId());
            }
            recordsTouched++;
            pointsRevoked += donePoints;
            growthRevoked += doneGrowth;
            log.info("[REVOKE] orderNo={} refundNo={} recordId={} points={} growth={} ratio={}",
                    orderNo, refundNo, rec.getId(), donePoints, doneGrowth, ratio);
        }
        resp.setRecords(recordsTouched);
        resp.setPointsRevoked(pointsRevoked);
        resp.setGrowthRevoked(growthRevoked);
        resp.setRevoked(recordsTouched > 0);
        resp.setMessage(notes.length() > 0 ? notes.toString().trim() : "已追回奖励");
        return resp;
    }

    private static BigDecimal clampRatio(BigDecimal r) {
        if (r.signum() < 0) return BigDecimal.ZERO;
        if (r.compareTo(BigDecimal.ONE) > 0) return BigDecimal.ONE;
        return r;
    }

    /** 解析 rewards_json（{rewards:[{type,points|growth}]}）汇总 POINT 与 GROWTH 总量。 */
    private int[] sumRewards(String json) {
        int points = 0;
        int growth = 0;
        if (!StringUtils.hasText(json)) return new int[]{0, 0};
        try {
            JsonNode arr = MAPPER.readTree(json).path("rewards");
            if (arr.isArray()) {
                for (JsonNode n : arr) {
                    String type = n.path("type").asText("");
                    if ("POINT".equals(type)) points += n.path("points").asInt(0);
                    else if ("GROWTH".equals(type)) growth += n.path("growth").asInt(0);
                }
            }
        } catch (Exception e) {
            log.warn("[REVOKE] rewards_json 解析失败: {}", e.getMessage());
        }
        return new int[]{points, growth};
    }

    private int[] sumRevoked(Long tenantId, Long recordId) {
        List<MktRewardRevoke> rows = revokeMapper.selectList(new LambdaQueryWrapper<MktRewardRevoke>()
                .eq(MktRewardRevoke::getTenantId, tenantId)
                .eq(MktRewardRevoke::getRewardRecordId, recordId));
        int p = 0;
        int g = 0;
        for (MktRewardRevoke r : rows) {
            p += r.getPointsRevoked() == null ? 0 : r.getPointsRevoked();
            g += r.getGrowthRevoked() == null ? 0 : r.getGrowthRevoked();
        }
        return new int[]{p, g};
    }
}
