package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.entity.MemMember;
import com.restaurant.saas.member.entity.MemMemberStats;
import com.restaurant.saas.member.mapper.MemMemberMapper;
import com.restaurant.saas.member.mapper.MemMemberStatsMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 经营洞察 · 会员健康度（供 saas-insight 内部调用，只读）。
 * 口径：
 * <ul>
 *   <li>会员范围：ALL 全租户 / BRAND 按注册品牌 / STORE、CUSTOM 按注册门店（register_store_id）；范围为空返回零值；</li>
 *   <li>新增会员：注册时间落在 [from 00:00, to+1 00:00)；</li>
 *   <li>沉睡会员：有过消费（mem_member_stats.last_order_time 非空）且最近一次消费距今超过 dormantDays 天；</li>
 *   <li>从未消费会员：无消费统计或最近一次消费为空；沉睡率 = 沉睡会员 / 会员总数。</li>
 * </ul>
 */
@Service
public class MemberInsightService {

    private final MemMemberMapper memberMapper;
    private final MemMemberStatsMapper statsMapper;

    public MemberInsightService(MemMemberMapper memberMapper, MemMemberStatsMapper statsMapper) {
        this.memberMapper = memberMapper;
        this.statsMapper = statsMapper;
    }

    public InsightApiDtos.MemberHealth health(Long tenantId, String fromStr, String toStr,
                                              String dataScope, Long brandId, List<Long> storeIds, Integer dormantDays) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        LocalDate from = parseDate(fromStr, "from");
        LocalDate to = parseDate(toStr, "to");
        if (from.isAfter(to)) throw new BizException(ErrorCode.BAD_REQUEST, "from 不能晚于 to");
        int days = dormantDays == null ? 30 : Math.max(1, Math.min(dormantDays, 365));

        InsightApiDtos.MemberHealth vo = new InsightApiDtos.MemberHealth();
        vo.setFrom(from.toString());
        vo.setTo(to.toString());
        vo.setDormantDays(days);

        String scope = dataScope == null ? "ALL" : dataScope.trim().toUpperCase();
        LambdaQueryWrapper<MemMember> qw = new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId)
                .select(MemMember::getId, MemMember::getCreatedAt);
        if ("ALL".equals(scope)) {
            // 不限
        } else if ("BRAND".equals(scope)) {
            if (brandId == null) return vo;
            qw.eq(MemMember::getBrandId, brandId);
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (storeIds == null || storeIds.isEmpty()) return vo;
            qw.in(MemMember::getRegisterStoreId, storeIds);
        } else {
            return vo;
        }
        List<MemMember> members = memberMapper.selectList(qw);
        vo.setTotalMembers(members.size());
        if (members.isEmpty()) return vo;

        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        List<Long> ids = new ArrayList<>();
        long newMembers = 0;
        for (MemMember m : members) {
            ids.add(m.getId());
            LocalDateTime ct = m.getCreatedAt();
            if (ct != null && !ct.isBefore(start) && ct.isBefore(end)) newMembers++;
        }
        vo.setNewMembers(newMembers);

        Map<Long, MemMemberStats> statsByMember = new HashMap<>();
        List<MemMemberStats> stats = statsMapper.selectList(new LambdaQueryWrapper<MemMemberStats>()
                .eq(MemMemberStats::getTenantId, tenantId)
                .in(MemMemberStats::getMemberId, ids)
                .select(MemMemberStats::getMemberId, MemMemberStats::getLastOrderTime));
        if (stats != null) {
            for (MemMemberStats s : stats) {
                if (s.getMemberId() != null) statsByMember.put(s.getMemberId(), s);
            }
        }
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        long dormant = 0, purchased = 0;
        for (Long id : ids) {
            MemMemberStats s = statsByMember.get(id);
            if (s == null || s.getLastOrderTime() == null) continue;
            purchased++;
            if (s.getLastOrderTime().isBefore(cutoff)) dormant++;
        }
        vo.setDormantMembers(dormant);
        vo.setNeverPurchasedMembers(ids.size() - purchased);
        vo.setDormantRate(ids.isEmpty() ? 0.0
                : BigDecimal.valueOf(dormant * 100.0 / ids.size()).setScale(1, RoundingMode.HALF_UP).doubleValue() / 100.0);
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
