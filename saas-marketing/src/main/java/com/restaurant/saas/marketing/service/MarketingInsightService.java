package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 经营洞察 · 券效果（供 saas-insight 内部调用，只读）。
 * 口径：
 * <ul>
 *   <li>发放 = 券实例创建时间落在窗口内；核销 = 状态 USED 且核销时间落在窗口内；核销率 = 核销 / 发放；</li>
 *   <li>未使用 / 已过期 = 窗口内发放的券实例中状态为 UNUSED / EXPIRED 的张数；</li>
 *   <li>数据范围：券实例按会员收敛（与营销业务报表一致，经会员服务 scope-ids 取范围内会员）；ALL 不限；</li>
 *   <li>同时返回等长上一周期同口径数据，供环比与规则诊断使用。</li>
 * </ul>
 */
@Service
public class MarketingInsightService {

    private static final int SCOPE_MEMBER_LIMIT = 5000;

    private final MktCouponInstanceMapper instanceMapper;
    private final MemberFeignClient memberFeignClient;

    public MarketingInsightService(MktCouponInstanceMapper instanceMapper, MemberFeignClient memberFeignClient) {
        this.instanceMapper = instanceMapper;
        this.memberFeignClient = memberFeignClient;
    }

    public InsightApiDtos.CouponEffect couponEffect(Long tenantId, String fromStr, String toStr,
                                                    String dataScope, Long brandId, List<Long> storeIds) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        LocalDate from = parseDate(fromStr, "from");
        LocalDate to = parseDate(toStr, "to");
        if (from.isAfter(to)) throw new BizException(ErrorCode.BAD_REQUEST, "from 不能晚于 to");
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1);

        // 范围收敛：null = 不限；空列表 = 无可见会员（直接零值）
        List<Long> scopedMemberIds = resolveScopeMembers(tenantId, dataScope, brandId, storeIds);

        InsightApiDtos.CouponEffect cur = compute(tenantId, from, to, scopedMemberIds);
        InsightApiDtos.CouponEffect prev = compute(tenantId, prevFrom, prevTo, scopedMemberIds);
        cur.setPrevious(prev);
        return cur;
    }

    /** ALL 返回 null（不限）；BRAND / STORE / CUSTOM 取范围内会员 ID；其他范围返回空列表。 */
    private List<Long> resolveScopeMembers(Long tenantId, String dataScope, Long brandId, List<Long> storeIds) {
        String scope = dataScope == null ? "ALL" : dataScope.trim().toUpperCase();
        if ("ALL".equals(scope)) return null;
        if ("BRAND".equals(scope)) {
            if (brandId == null) return Collections.emptyList();
            return safeScopeIds(tenantId, brandId, null);
        }
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (storeIds == null || storeIds.isEmpty()) return Collections.emptyList();
            return safeScopeIds(tenantId, null, storeIds);
        }
        return Collections.emptyList();
    }

    private List<Long> safeScopeIds(Long tenantId, Long brandId, List<Long> storeIds) {
        try {
            List<Long> ids = memberFeignClient.memberIdsByScope(tenantId, brandId, storeIds, SCOPE_MEMBER_LIMIT);
            return ids == null ? Collections.<Long>emptyList() : ids;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
    }

    private InsightApiDtos.CouponEffect compute(Long tenantId, LocalDate from, LocalDate to, List<Long> scopedMemberIds) {
        InsightApiDtos.CouponEffect vo = new InsightApiDtos.CouponEffect();
        vo.setFrom(from.toString());
        vo.setTo(to.toString());
        if (scopedMemberIds != null && scopedMemberIds.isEmpty()) return vo;

        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();

        // 窗口内发放的券实例（含状态分布）
        LambdaQueryWrapper<MktCouponInstance> cohortQw = new LambdaQueryWrapper<MktCouponInstance>()
                .eq(MktCouponInstance::getTenantId, tenantId)
                .ge(MktCouponInstance::getCreatedAt, start)
                .lt(MktCouponInstance::getCreatedAt, end)
                .select(MktCouponInstance::getId, MktCouponInstance::getStatus);
        if (scopedMemberIds != null) cohortQw.in(MktCouponInstance::getMemberId, scopedMemberIds);
        List<MktCouponInstance> cohort = instanceMapper.selectList(cohortQw);
        long granted = 0, unused = 0, expired = 0;
        if (cohort != null) {
            for (MktCouponInstance inst : cohort) {
                granted++;
                String st = inst.getStatus();
                if ("UNUSED".equals(st)) unused++;
                else if ("EXPIRED".equals(st)) expired++;
            }
        }

        // 窗口内核销的券实例（按 usedTime 归属）
        LambdaQueryWrapper<MktCouponInstance> usedQw = new LambdaQueryWrapper<MktCouponInstance>()
                .eq(MktCouponInstance::getTenantId, tenantId)
                .eq(MktCouponInstance::getStatus, "USED")
                .ge(MktCouponInstance::getUsedTime, start)
                .lt(MktCouponInstance::getUsedTime, end)
                .select(MktCouponInstance::getId);
        if (scopedMemberIds != null) usedQw.in(MktCouponInstance::getMemberId, scopedMemberIds);
        Integer used = instanceMapper.selectCount(usedQw);
        long usedCount = used == null ? 0 : used;

        vo.setGranted(granted);
        vo.setUsed(usedCount);
        vo.setUnused(unused);
        vo.setExpired(expired);
        vo.setUsedRate(granted == 0 ? 0.0
                : BigDecimal.valueOf(usedCount * 100.0 / granted).setScale(1, RoundingMode.HALF_UP).doubleValue() / 100.0);
        return vo;
    }

    private static LocalDate parseDate(String raw, String field) {
        if (!StringUtils.hasText(raw)) throw new BizException(ErrorCode.BAD_REQUEST, field + " 必填（yyyy-MM-dd）");
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + " 格式应为 yyyy-MM-dd");
        }
    }
}
