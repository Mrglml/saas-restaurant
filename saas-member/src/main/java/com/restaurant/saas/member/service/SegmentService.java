package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.SegmentDtos;
import com.restaurant.saas.member.entity.MemMember;
import com.restaurant.saas.member.entity.MemMemberStats;
import com.restaurant.saas.member.entity.MemMemberTag;
import com.restaurant.saas.member.entity.MemSegment;
import com.restaurant.saas.member.entity.MemSegmentMember;
import com.restaurant.saas.member.mapper.MemMemberMapper;
import com.restaurant.saas.member.mapper.MemMemberStatsMapper;
import com.restaurant.saas.member.mapper.MemMemberTagMapper;
import com.restaurant.saas.member.mapper.MemSegmentMapper;
import com.restaurant.saas.member.mapper.MemSegmentMemberMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 会员分群：条件 DSL 解析（支持 and/or/not 嵌套）。
 * 字段：level, growth, points, balance, total_amount, order_count, avg_amount,
 * last_order_days, register_days, tag, store；操作符：= != >= <= > < in not_in。
 * TODO(容量)：当前为演示量级全量内存计算，数据量大时下推 SQL 并走离线任务固化。
 */
@Service
public class SegmentService {

    private static final Set<String> FIELDS = new HashSet<>(java.util.Arrays.asList(
            "level", "growth", "points", "balance", "total_amount", "order_count",
            "avg_amount", "last_order_days", "register_days", "tag", "store"));
    private static final Set<String> OPS = new HashSet<>(java.util.Arrays.asList(
            "=", "!=", ">=", "<=", ">", "<", "in", "not_in", "eq", "ne", "gt", "gte", "lt", "lte"));
    private static final Set<String> TAG_OPS = new HashSet<>(java.util.Arrays.asList("in", "not_in", "=", "!=", "eq", "ne"));

    private final MemSegmentMapper segmentMapper;
    private final MemSegmentMemberMapper segmentMemberMapper;
    private final MemMemberMapper memberMapper;
    private final MemMemberStatsMapper statsMapper;
    private final MemMemberTagMapper memberTagMapper;

    public SegmentService(MemSegmentMapper segmentMapper, MemSegmentMemberMapper segmentMemberMapper,
                          MemMemberMapper memberMapper, MemMemberStatsMapper statsMapper,
                          MemMemberTagMapper memberTagMapper) {
        this.segmentMapper = segmentMapper;
        this.segmentMemberMapper = segmentMemberMapper;
        this.memberMapper = memberMapper;
        this.statsMapper = statsMapper;
        this.memberTagMapper = memberTagMapper;
    }

    public List<MemSegment> list(UserContext ctx) {
        String ds = ctx.getDataScope();
        if (!"ALL".equals(ds) && !"BRAND".equals(ds) && !"STORE".equals(ds) && !"CUSTOM".equals(ds)) {
            return new ArrayList<>();
        }
        List<MemSegment> rows = segmentMapper.selectList(new LambdaQueryWrapper<MemSegment>()
                .eq(MemSegment::getTenantId, ctx.getTenantId())
                .orderByDesc(MemSegment::getId));
        if ("ALL".equals(ds)) return rows;
        // 非 ALL：memberCount 按调用人数据范围实时计算（登记门店/品牌），不泄露跨店/跨品牌会员数
        for (MemSegment seg : rows) {
            JsonNode rule = com.restaurant.saas.common.util.JsonUtil.fromJson(seg.getRuleJson(), JsonNode.class);
            if (rule == null) {
                seg.setMemberCount(0);
                continue;
            }
            checkRuleTree(rule);
            seg.setMemberCount(evaluateScoped(ctx.getTenantId(), rule, ds, ctx.getBrandId(), ctx.getStoreIds()).size());
        }
        return rows;
    }

    public MemSegment create(UserContext ctx, SegmentDtos.SegmentReq req) {
        requireSegmentManage(ctx);
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分群名称不能为空");
        }
        checkRuleTree(req.getRuleJson());
        LocalDateTime now = LocalDateTime.now();
        MemSegment seg = new MemSegment();
        seg.setTenantId(ctx.getTenantId());
        seg.setName(req.getName().trim());
        seg.setRuleJson(req.getRuleJson().toString());
        seg.setMemberCount(0);
        seg.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        seg.setUpdatedBy(ctx.getUserId());
        seg.setCreatedAt(now);
        seg.setUpdatedAt(now);
        segmentMapper.insert(seg);
        return seg;
    }

    public MemSegment update(UserContext ctx, Long id, SegmentDtos.SegmentReq req) {
        requireSegmentManage(ctx);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        MemSegment seg = requireSegment(ctx.getTenantId(), id);
        if (req.getName() != null) {
            if (req.getName().trim().isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "分群名称不能为空");
            seg.setName(req.getName().trim());
        }
        if (req.getRuleJson() != null && !req.getRuleJson().isNull()) {
            checkRuleTree(req.getRuleJson());
            seg.setRuleJson(req.getRuleJson().toString());
        }
        if (req.getStatus() != null) seg.setStatus(req.getStatus());
        seg.setUpdatedBy(ctx.getUserId());
        seg.setUpdatedAt(LocalDateTime.now());
        segmentMapper.updateById(seg);
        return seg;
    }

    @Transactional
    public void delete(UserContext ctx, Long id) {
        requireSegmentManage(ctx);
        requireSegment(ctx.getTenantId(), id);
        segmentMemberMapper.delete(new LambdaQueryWrapper<MemSegmentMember>()
                .eq(MemSegmentMember::getTenantId, ctx.getTenantId()).eq(MemSegmentMember::getSegmentId, id));
        segmentMapper.deleteById(id);
    }

    public SegmentDtos.PreviewVO preview(UserContext ctx, SegmentDtos.PreviewReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        JsonNode rule;
        if (req.getRuleJson() != null && !req.getRuleJson().isNull()) {
            checkRuleTree(req.getRuleJson());
            rule = req.getRuleJson();
        } else if (req.getSegmentId() != null) {
            MemSegment seg = requireSegment(ctx.getTenantId(), req.getSegmentId());
            rule = com.restaurant.saas.common.util.JsonUtil.fromJson(seg.getRuleJson(), JsonNode.class);
        } else {
            throw new BizException(ErrorCode.BAD_REQUEST, "ruleJson 与 segmentId 至少传一个");
        }
        List<Long> ids = evaluateScoped(ctx.getTenantId(), rule, ctx.getDataScope(), ctx.getBrandId(), ctx.getStoreIds());
        SegmentDtos.PreviewVO vo = new SegmentDtos.PreviewVO();
        vo.setCount(ids.size());
        vo.setSample(ids.size() > 20 ? new ArrayList<>(ids.subList(0, 20)) : ids);
        return vo;
    }

    /** 分群成员快照为租户级（供精准营销圈人），仅 ALL 连锁管理员可刷新，避免用单个门店范围覆盖全量快照。 */
    @Transactional
    public int refresh(UserContext ctx, Long id) {
        if (!"ALL".equals(ctx.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅连锁管理员可刷新租户分群快照");
        }
        MemSegment seg = requireSegment(ctx.getTenantId(), id);
        JsonNode rule = com.restaurant.saas.common.util.JsonUtil.fromJson(seg.getRuleJson(), JsonNode.class);
        checkRuleTree(rule);
        List<Long> ids = evaluate(ctx.getTenantId(), rule);
        segmentMemberMapper.delete(new LambdaQueryWrapper<MemSegmentMember>()
                .eq(MemSegmentMember::getTenantId, ctx.getTenantId()).eq(MemSegmentMember::getSegmentId, id));
        LocalDateTime now = LocalDateTime.now();
        for (Long memberId : ids) {
            MemSegmentMember sm = new MemSegmentMember();
            sm.setTenantId(ctx.getTenantId());
            sm.setSegmentId(id);
            sm.setMemberId(memberId);
            sm.setCreatedAt(now);
            segmentMemberMapper.insert(sm);
        }
        seg.setMemberCount(ids.size());
        seg.setLastRefreshAt(now);
        seg.setUpdatedAt(now);
        segmentMapper.updateById(seg);
        return ids.size();
    }

    /** 分群成员游标分页（供 marketing 精准营销调用）。 */
    public List<Long> memberIds(Long tenantId, Long segmentId, int offset, int size) {
        List<MemSegmentMember> rows = segmentMemberMapper.selectList(new LambdaQueryWrapper<MemSegmentMember>()
                .eq(MemSegmentMember::getTenantId, tenantId)
                .eq(MemSegmentMember::getSegmentId, segmentId)
                .orderByAsc(MemSegmentMember::getMemberId));
        List<Long> all = new ArrayList<>();
        for (MemSegmentMember r : rows) all.add(r.getMemberId());
        if (offset >= all.size()) return new ArrayList<>();
        return new ArrayList<>(all.subList(offset, Math.min(all.size(), offset + Math.max(size, 1))));
    }

    public int memberCount(Long tenantId, Long segmentId) {
        Integer count = segmentMemberMapper.selectCount(new LambdaQueryWrapper<MemSegmentMember>()
                .eq(MemSegmentMember::getTenantId, tenantId).eq(MemSegmentMember::getSegmentId, segmentId));
        return count == null ? 0 : count.intValue();
    }

    private MemSegment requireSegment(Long tenantId, Long id) {
        MemSegment seg = segmentMapper.selectById(id);
        if (seg == null || !tenantId.equals(seg.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "分群不存在");
        }
        return seg;
    }

    /** 校验条件树（供分群与 AUTO 标签复用同一套 DSL）。 */
    public void validateRule(JsonNode rule) {
        checkRuleTree(rule);
    }

    /** 按条件树匹配本租户启用会员（供分群刷新与 AUTO 标签自动打标复用）。 */
    public List<Long> matchMemberIds(Long tenantId, JsonNode rule) {
        checkRuleTree(rule);
        return evaluate(tenantId, rule);
    }

    // ===================== DSL 校验与求值 =====================

    private void checkRuleTree(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "ruleJson 需为 {\"and\":[...]} / {\"or\":[...]} / {\"not\":{...}}");
        }
        if (node.has("and") || node.has("or")) {
            JsonNode arr = node.has("and") ? node.get("and") : node.get("or");
            if (!arr.isArray() || arr.size() == 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "and/or 必须为非空条件数组");
            }
            for (JsonNode c : arr) checkRuleTree(c);
            return;
        }
        if (node.has("not")) {
            checkRuleTree(node.get("not"));
            return;
        }
        if (node.has("field") && node.has("op") && node.has("value")) {
            String field = node.path("field").asText("");
            String op = node.path("op").asText("");
            if (!FIELDS.contains(field)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的字段: " + field);
            }
            if (!OPS.contains(op)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的操作符: " + op);
            }
            if ("tag".equals(field) && !TAG_OPS.contains(op)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "tag 字段仅支持 in/not_in/=/!=");
            }
            if (("in".equals(op) || "not_in".equals(op)) && !node.get("value").isArray()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "in/not_in 的 value 必须为数组");
            }
            return;
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "ruleJson 条件节点需包含 field/op/value");
    }

    private void requireSegmentManage(UserContext ctx) {
        String ds = ctx == null ? null : ctx.getDataScope();
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            throw new BizException(ErrorCode.FORBIDDEN, "门店店长不可管理租户级分群");
        }
    }

    private List<Long> evaluateScoped(Long tenantId, JsonNode rule, String ds, Long brandId, List<Long> storeIds) {
        if ("ALL".equals(ds)) return evaluate(tenantId, rule);
        if ("BRAND".equals(ds)) {
            if (brandId == null) return new ArrayList<>();
            return evaluateFiltered(tenantId, rule, w -> w.eq(MemMember::getBrandId, brandId));
        }
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            if (storeIds == null || storeIds.isEmpty()) return new ArrayList<>();
            return evaluateFiltered(tenantId, rule, w -> w.in(MemMember::getRegisterStoreId, storeIds));
        }
        return new ArrayList<>();
    }

    private List<Long> evaluate(Long tenantId, JsonNode rule) {
        return evaluateFiltered(tenantId, rule, null);
    }

    private List<Long> evaluateFiltered(Long tenantId, JsonNode rule,
                                        java.util.function.Consumer<LambdaQueryWrapper<MemMember>> extra) {
        LambdaQueryWrapper<MemMember> mq = new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId).eq(MemMember::getStatus, 1);
        if (extra != null) extra.accept(mq);
        List<MemMember> members = memberMapper.selectList(mq);
        Map<Long, MemMemberStats> statsMap = new HashMap<>();
        for (MemMemberStats s : statsMapper.selectList(new LambdaQueryWrapper<MemMemberStats>()
                .eq(MemMemberStats::getTenantId, tenantId))) {
            statsMap.put(s.getMemberId(), s);
        }
        Map<Long, Set<Long>> tagMap = new HashMap<>();
        for (MemMemberTag t : memberTagMapper.selectList(new LambdaQueryWrapper<MemMemberTag>()
                .eq(MemMemberTag::getTenantId, tenantId))) {
            tagMap.computeIfAbsent(t.getMemberId(), k -> new HashSet<>()).add(t.getTagId());
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> out = new ArrayList<>();
        for (MemMember m : members) {
            if (matches(rule, m, statsMap.get(m.getId()), tagMap.get(m.getId()), now)) out.add(m.getId());
        }
        return out;
    }

    private boolean matches(JsonNode node, MemMember m, MemMemberStats stats, Set<Long> tags, LocalDateTime now) {
        if (node == null) return true;
        if (node.has("and")) {
            for (JsonNode c : node.get("and")) {
                if (!matches(c, m, stats, tags, now)) return false;
            }
            return true;
        }
        if (node.has("or")) {
            for (JsonNode c : node.get("or")) {
                if (matches(c, m, stats, tags, now)) return true;
            }
            return false;
        }
        if (node.has("not")) return !matches(node.get("not"), m, stats, tags, now);
        return leaf(node, m, stats, tags, now);
    }

    private boolean leaf(JsonNode node, MemMember m, MemMemberStats stats, Set<Long> tags, LocalDateTime now) {
        String field = node.path("field").asText("");
        String op = node.path("op").asText("=");
        JsonNode value = node.get("value");
        if (value == null) return false;

        if ("tag".equals(field)) {
            Set<Long> set = tags == null ? new HashSet<>() : tags;
            return setOp(set, op, value);
        }
        BigDecimal actual;
        switch (field) {
            case "level": actual = num(m.getTierNo()); break;
            case "growth": actual = num(m.getGrowth()); break;
            case "points": actual = num(m.getPoints()); break;
            case "balance": actual = m.getBalance() == null ? BigDecimal.ZERO : m.getBalance(); break;
            case "total_amount": actual = stats == null || stats.getTotalAmount() == null ? BigDecimal.ZERO : stats.getTotalAmount(); break;
            case "order_count": actual = num(stats == null ? 0 : stats.getOrderCount()); break;
            case "avg_amount": actual = stats == null || stats.getAvgAmount() == null ? BigDecimal.ZERO : stats.getAvgAmount(); break;
            case "last_order_days":
                if (stats == null || stats.getLastOrderTime() == null) return false;
                actual = BigDecimal.valueOf(Math.max(0, Duration.between(stats.getLastOrderTime(), now).toDays()));
                break;
            case "register_days":
                if (m.getCreatedAt() == null) return false;
                actual = BigDecimal.valueOf(Math.max(0, Duration.between(m.getCreatedAt(), now).toDays()));
                break;
            case "store":
                long store = m.getRegisterStoreId() == null ? 0 : m.getRegisterStoreId();
                if (stats != null && stats.getLastOrderStoreId() != null && stats.getLastOrderStoreId() > 0) {
                    store = stats.getLastOrderStoreId();
                }
                actual = BigDecimal.valueOf(store);
                break;
            default:
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的字段: " + field);
        }
        return numOp(actual, op, value);
    }

    private boolean numOp(BigDecimal actual, String op, JsonNode value) {
        if ("in".equals(op) || "not_in".equals(op)) {
            if (!value.isArray()) throw new BizException(ErrorCode.BAD_REQUEST, "in/not_in 的 value 必须为数组");
            boolean contains = false;
            for (JsonNode v : value) {
                if (v.isNumber() && actual.compareTo(v.decimalValue()) == 0) { contains = true; break; }
                if (v.isTextual() && actual.compareTo(new BigDecimal(v.asText())) == 0) { contains = true; break; }
            }
            return "in".equals(op) == contains;
        }
        BigDecimal expected = value.isNumber() ? value.decimalValue() : new BigDecimal(value.asText());
        int cmp = actual.compareTo(expected);
        switch (op) {
            case "=": case "eq": return cmp == 0;
            case "!=": case "ne": return cmp != 0;
            case ">": case "gt": return cmp > 0;
            case ">=": case "gte": return cmp >= 0;
            case "<": case "lt": return cmp < 0;
            case "<=": case "lte": return cmp <= 0;
            default: throw new BizException(ErrorCode.BAD_REQUEST, "不支持的操作符: " + op);
        }
    }

    private boolean setOp(Set<Long> set, String op, JsonNode value) {
        Set<Long> expected = new HashSet<>();
        if (value.isArray()) {
            for (JsonNode v : value) expected.add(Long.valueOf(v.asText()));
        } else {
            expected.add(Long.valueOf(value.asText()));
        }
        boolean in;
        if ("in".equals(op) || "=".equals(op) || "eq".equals(op)) {
            in = false;
            for (Long e : expected) if (set.contains(e)) { in = true; break; }
            return in;
        }
        if ("not_in".equals(op) || "!=".equals(op) || "ne".equals(op)) {
            for (Long e : expected) if (set.contains(e)) return false;
            return true;
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "tag 字段仅支持 in/not_in/=/!=");
    }

    private BigDecimal num(Integer v) {
        return BigDecimal.valueOf(v == null ? 0 : v);
    }
}
