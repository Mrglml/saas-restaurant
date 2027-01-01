package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CouponDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktCouponGrantLog;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.entity.MktCouponTransferLog;
import com.restaurant.saas.marketing.mapper.MktActivityItemMapper;
import com.restaurant.saas.marketing.mapper.MktActivityMapper;
import com.restaurant.saas.marketing.mapper.MktCouponGrantLogMapper;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import com.restaurant.saas.marketing.mapper.MktCouponTransferLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 券模板 / 发券 / 券状态机（UNUSED→LOCKED→USED/UNUSED，UNUSED→EXPIRED）/ 转赠 / 券包。 */
@Service
public class CouponService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate guardDb;

    private void guard(MarketingApiDtos.CouponOpReq req,boolean cancel) {
        Object[] key={req.getTenantId(),req.getInstanceId(),req.getOrderNo()};
        guardDb.update("INSERT INTO mkt_coupon_guard(tenant_id,instance_id,order_no) VALUES(?,?,?) "
                +"ON DUPLICATE KEY UPDATE order_no=order_no",key);
        String where=" WHERE tenant_id=? AND instance_id=? AND order_no=?";
        if(cancel)guardDb.update("UPDATE mkt_coupon_guard SET cancelled=1"+where,key);
        else if(guardDb.queryForObject("SELECT cancelled FROM mkt_coupon_guard"+where+" FOR UPDATE",Integer.class,key)==1)
            throw new BizException(ErrorCode.STATE_CHANGED,"订单已撤销，不能再次锁券");
    }

    private static final Logger log = LoggerFactory.getLogger(CouponService.class);
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ActivityService activityService;
    private final MktActivityMapper activityMapper;
    private final MktActivityItemMapper itemMapper;
    private final MktCouponInstanceMapper instanceMapper;
    private final MktCouponGrantLogMapper grantLogMapper;
    private final MktCouponTransferLogMapper transferLogMapper;
    private final MemberFeignClient memberFeignClient;

    public CouponService(ActivityService activityService, MktActivityMapper activityMapper,
                         MktActivityItemMapper itemMapper, MktCouponInstanceMapper instanceMapper,
                         MktCouponGrantLogMapper grantLogMapper, MktCouponTransferLogMapper transferLogMapper,
                         MemberFeignClient memberFeignClient) {
        this.activityService = activityService;
        this.activityMapper = activityMapper;
        this.itemMapper = itemMapper;
        this.instanceMapper = instanceMapper;
        this.grantLogMapper = grantLogMapper;
        this.transferLogMapper = transferLogMapper;
        this.memberFeignClient = memberFeignClient;
    }

    // ===================== 券模板（mkt_activity type=COUPON） =====================

    public ActivityDtos.ActivityVO createTemplate(UserContext ctx, CouponDtos.CouponTemplateReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        ActivityDtos.ActivityReq ar = new ActivityDtos.ActivityReq();
        ar.setName(req.getName());
        ar.setActivityType("COUPON");
        ar.setScopeType(StringUtils.hasText(req.getScopeType()) ? req.getScopeType() : "TENANT");
        // 券适用门店：TENANT 时 scope_id 归一为租户 id，由 ActivityService 处理
        ar.setScopeId(req.getScopeId());
        ar.setRuleJson(req.getRuleJson());
        ar.setStartTime(req.getStartTime());
        ar.setEndTime(req.getEndTime());
        ar.setQuotaTotal(req.getQuotaTotal());
        ar.setDescription(req.getDescription());
        return activityService.create(ctx, ar, "COUPON");
    }

    public ActivityDtos.ActivityVO updateTemplate(UserContext ctx, Long id, CouponDtos.CouponTemplateReq req) {
        requireType(ctx.getTenantId(), id, "COUPON");
        ActivityDtos.ActivityReq ar = new ActivityDtos.ActivityReq();
        ar.setName(req.getName());
        ar.setScopeType(req.getScopeType());
        ar.setScopeId(req.getScopeId());
        ar.setRuleJson(req.getRuleJson());
        ar.setStartTime(req.getStartTime());
        ar.setEndTime(req.getEndTime());
        ar.setQuotaTotal(req.getQuotaTotal());
        ar.setDescription(req.getDescription());
        return activityService.update(ctx, id, ar);
    }

    public ActivityDtos.ActivityVO updateTemplateStatus(UserContext ctx, Long id, String status) {
        requireType(ctx.getTenantId(), id, "COUPON");
        return activityService.updateStatus(ctx, id, status);
    }

    public PageResult<ActivityDtos.ActivityVO> pageTemplates(UserContext ctx, long pageNum, long pageSize,
                                                             String keyword, String status) {
        return activityService.page(ctx, pageNum, pageSize, "COUPON", status, keyword, null);
    }

    public PageResult<MktCouponInstance> pageInstances(UserContext ctx, long pageNum, long pageSize,
                                                       Long memberId, Long activityId, String status) {
        String ds = ctx.getDataScope();
        if ("ALL".equals(ds)) {
            return pageInstancesQuery(ctx.getTenantId(), pageNum, pageSize, null, memberId, activityId, status);
        }
        List<Long> allowed = scopedMemberIds(ctx, 5000);
        if (allowed.isEmpty()) return PageResult.of(0, new ArrayList<>());
        if (memberId != null && !allowed.contains(memberId)) return PageResult.of(0, new ArrayList<>());
        return pageInstancesQuery(ctx.getTenantId(), pageNum, pageSize, allowed, memberId, activityId, status);
    }

    /** 按租户分页查询券实例（内部只读：无 UserContext 场景，如 AI 客服查会员券）。 */
    public PageResult<MktCouponInstance> pageInstancesByTenant(Long tenantId, long pageNum, long pageSize,
                                                               Long memberId, Long activityId, String status) {
        return pageInstancesQuery(tenantId, pageNum, pageSize, null, memberId, activityId, status);
    }

    private PageResult<MktCouponInstance> pageInstancesQuery(Long tenantId, long pageNum, long pageSize,
                                                             List<Long> allowedMemberIds, Long memberId,
                                                             Long activityId, String status) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MktCouponInstance> qw = new LambdaQueryWrapper<MktCouponInstance>()
                .eq(MktCouponInstance::getTenantId, tenantId)
                .orderByDesc(MktCouponInstance::getId);
        if (allowedMemberIds != null) qw.in(MktCouponInstance::getMemberId, allowedMemberIds);
        if (memberId != null) qw.eq(MktCouponInstance::getMemberId, memberId);
        if (activityId != null) qw.eq(MktCouponInstance::getActivityId, activityId);
        if (StringUtils.hasText(status)) {
            String st = status.trim().toUpperCase();
            if ("USABLE".equals(st)) {
                // 可用券语义：未使用 + 当前在有效期内（库内状态枚举为 UNUSED/LOCKED/USED/EXPIRED，无 USABLE）
                LocalDateTime now = LocalDateTime.now();
                qw.eq(MktCouponInstance::getStatus, "UNUSED")
                        .le(MktCouponInstance::getValidFrom, now)
                        .ge(MktCouponInstance::getValidTo, now);
            } else {
                qw.eq(MktCouponInstance::getStatus, st);
            }
        }
        Page<MktCouponInstance> page = instanceMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    /** 发券前校验会员存在且启用：不存在 40401、停用 40001。 */
    private void requireMemberForGrant(Long tenantId, Long memberId) {
        if (memberId == null || memberId <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "memberId 非法");
        }
        MemberApiDtos.MemberBrief m;
        try {
            m = memberFeignClient.getMember(memberId, tenantId);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (m == null || m.getId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "会员不存在: " + memberId);
        }
        if (m.getStatus() != null && m.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用: " + memberId);
        }
    }

    /** 当前数据范围内的会员 ID（ALL 返回 null 表示不限；BRAND 按品牌；STORE/CUSTOM 按注册门店；无范围返回空列表）。 */
    public List<Long> scopedMemberIds(UserContext ctx, int limit) {
        String ds = ctx.getDataScope();
        if ("ALL".equals(ds)) return null;
        if ("BRAND".equals(ds)) {
            if (ctx.getBrandId() == null) return new ArrayList<>();
            try {
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, limit);
                return ids == null ? new ArrayList<>() : ids;
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        }
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return new ArrayList<>();
            try {
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), limit);
                return ids == null ? new ArrayList<>() : ids;
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        }
        return new ArrayList<>();
    }

    // ===================== 发券（统一入口，幂等键 grant_log(tenant, activity, member, bizNo)） =====================

    /** 后台批量发券。 */
    public CouponDtos.GrantBatchVO grantBatch(UserContext ctx, CouponDtos.GrantRequest req) {
        if (req == null || req.getTemplateId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "templateId 必填");
        }
        Long tenantId = ctx.getTenantId();
        MktActivity tpl = requireTemplateAccessible(ctx, req.getTemplateId());
        String bizNo = StringUtils.hasText(req.getBizNo()) ? req.getBizNo().trim()
                : "GRANT" + System.currentTimeMillis();
        List<Long> memberIds = new ArrayList<>();
        if (Boolean.TRUE.equals(req.getAll())) {
            try {
                if ("ALL".equals(ctx.getDataScope())) {
                    memberIds = memberFeignClient.allMemberIds(tenantId, 1000);
                } else {
                    memberIds = scopedMemberIds(ctx, 1000);
                }
            } catch (BizException e) {
                throw e;
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        } else {
            if (req.getMemberIds() == null || req.getMemberIds().isEmpty()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "memberIds 与 all 至少提供一项");
            }
            if (req.getMemberIds().size() > 500) {
                throw new BizException(ErrorCode.BAD_REQUEST, "批量发券单次最多 500 个会员（超过请走异步任务）");
            }
            memberIds = req.getMemberIds();
            if (!"ALL".equals(ctx.getDataScope())) {
                List<Long> allowed = scopedMemberIds(ctx, 5000);
                for (Long mid : memberIds) {
                    if (mid != null && !allowed.contains(mid)) {
                        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围: 会员 " + mid);
                    }
                }
            }
        }
        CouponDtos.GrantBatchVO vo = new CouponDtos.GrantBatchVO();
        for (Long memberId : memberIds) {
            if (memberId == null) continue;
            try {
                // 会员存在性/启用校验：不存在/已停用记入 failed，不生成孤儿券实例
                requireMemberForGrant(tenantId, memberId);
                MarketingApiDtos.GrantResp r = grantOne(tenantId, tpl.getId(), memberId, "MANUAL", bizNo, ctx.getUserId(), 1);
                if (Boolean.TRUE.equals(r.getSkipped())) {
                    vo.getSkippedIds().add(memberId);
                } else {
                    vo.getSuccessIds().add(memberId);
                }
            } catch (BizException e) {
                vo.getFailed().add(new CouponDtos.FailedItem(memberId, e.getMessage()));
            } catch (Exception e) {
                log.error("发券失败 templateId={} memberId={}", tpl.getId(), memberId, e);
                vo.getFailed().add(new CouponDtos.FailedItem(memberId, "发券异常"));
            }
        }
        return vo;
    }

    /** 给单个会员发 1 张券；同一 bizNo 重复调用返回 skipped。 */
    public MarketingApiDtos.GrantResp grantOne(Long tenantId, Long activityId, Long memberId,
                                               String grantType, String bizNo, Long operatorId, int qty) {
        if (tenantId == null || activityId == null || memberId == null || !StringUtils.hasText(bizNo)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/activityId/memberId/bizNo 必填");
        }
        MktActivity tpl = requireType(tenantId, activityId, "COUPON");
        // 券有效期列为秒精度，统一截断纳秒，避免 MySQL 对小数秒四舍五入后 validFrom 略大于当前时间
        LocalDateTime now = LocalDateTime.now().withNano(0);
        List<MktCouponGrantLog> existed = grantLogMapper.selectList(new LambdaQueryWrapper<MktCouponGrantLog>()
                .eq(MktCouponGrantLog::getTenantId, tenantId)
                .eq(MktCouponGrantLog::getActivityId, activityId)
                .eq(MktCouponGrantLog::getMemberId, memberId)
                .eq(MktCouponGrantLog::getBizNo, bizNo));
        if (!existed.isEmpty()) {
            MktCouponInstance inst = instanceMapper.selectById(existed.get(0).getInstanceId());
            MarketingApiDtos.GrantResp r = new MarketingApiDtos.GrantResp();
            r.setSkipped(true);
            r.setInstanceId(existed.get(0).getInstanceId());
            r.setCode(inst == null ? null : inst.getCode());
            r.setReason("已发放（幂等跳过）");
            return r;
        }
        if (!"ENABLED".equals(tpl.getStatus())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "券模板未启用: " + tpl.getName());
        }
        if (now.isBefore(tpl.getStartTime()) || now.isAfter(tpl.getEndTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "券模板不在发放时间窗内: " + tpl.getName());
        }
        JsonNode rule = activityService.parse(tpl.getRuleJson());
        int perMemberLimit = rule.path("perMemberLimit").asInt(0);
        if (perMemberLimit > 0) {
            Integer count = instanceMapper.selectCount(new LambdaQueryWrapper<MktCouponInstance>()
                    .eq(MktCouponInstance::getTenantId, tenantId)
                    .eq(MktCouponInstance::getActivityId, activityId)
                    .eq(MktCouponInstance::getMemberId, memberId));
            if (count != null && count >= perMemberLimit) {
                throw new BizException(ErrorCode.COUPON_LIMIT_EXCEEDED, "超过每人限领 " + perMemberLimit + " 张");
            }
        }
        int rows = activityMapper.increaseQuota(tenantId, activityId, 1);
        if (rows == 0) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券已发完");
        }
        LocalDateTime validFrom;
        LocalDateTime validTo;
        String validType = rule.path("validType").asText("DAYS_AFTER_GRANT");
        if ("FIXED".equals(validType)) {
            validFrom = parseTime(rule.path("fixedFrom").asText());
            validTo = parseTime(rule.path("fixedTo").asText());
            if (validFrom == null || validTo == null || !validTo.isAfter(validFrom)) {
                activityMapper.decreaseQuota(tenantId, activityId, 1);
                throw new BizException(ErrorCode.BAD_REQUEST, "券模板 fixedFrom/fixedTo 非法");
            }
        } else {
            int validDays = rule.path("validDays").asInt(30);
            validFrom = now;
            validTo = now.plusDays(validDays);
        }
        String couponType = rule.path("couponType").asText("FIXED");
        MktCouponInstance inst = new MktCouponInstance();
        inst.setTenantId(tenantId);
        inst.setActivityId(activityId);
        inst.setCode(generateCode());
        inst.setMemberId(memberId);
        inst.setName(tpl.getName());
        inst.setCouponType(couponType);
        inst.setThresholdAmount(rule.path("thresholdAmount").decimalValue());
        inst.setDiscountAmount(rule.path("discountAmount").decimalValue());
        inst.setDiscountRate(rule.has("discountRate") ? rule.get("discountRate").decimalValue() : new BigDecimal("1.00"));
        inst.setScopeType(tpl.getScopeType());
        inst.setScopeId(tpl.getScopeId());
        inst.setValidFrom(validFrom);
        inst.setValidTo(validTo);
        inst.setStatus("UNUSED");
        inst.setGrantedBy(operatorId == null ? 0L : operatorId);
        inst.setGrantType(StringUtils.hasText(grantType) ? grantType : "MANUAL");
        inst.setTransferCount(0);
        inst.setCreatedAt(now);
        inst.setUpdatedAt(now);
        instanceMapper.insert(inst);

        MktCouponGrantLog gl = new MktCouponGrantLog();
        gl.setTenantId(tenantId);
        gl.setActivityId(activityId);
        gl.setMemberId(memberId);
        gl.setInstanceId(inst.getId());
        gl.setGrantType(inst.getGrantType());
        gl.setBizNo(bizNo);
        gl.setOperatorId(operatorId == null ? 0L : operatorId);
        gl.setCreatedAt(now);
        grantLogMapper.insert(gl);

        MarketingApiDtos.GrantResp resp = new MarketingApiDtos.GrantResp();
        resp.setSkipped(false);
        resp.setInstanceId(inst.getId());
        resp.setCode(inst.getCode());
        return resp;
    }

    /** 内部发券（qty 支持多张，bizNo 追加序号）。 */
    public List<MarketingApiDtos.GrantResp> grantQty(Long tenantId, Long activityId, Long memberId,
                                                     String grantType, String bizNo, Long operatorId, int qty) {
        int n = Math.max(qty, 1);
        List<MarketingApiDtos.GrantResp> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String biz = n == 1 ? bizNo : bizNo + "#" + (i + 1);
            out.add(grantOne(tenantId, activityId, memberId, grantType, biz, operatorId, 1));
        }
        return out;
    }

    /** 券包发放（带调用人上下文）：校验券包与目标会员是否在当前数据范围内。 */
    public List<MarketingApiDtos.GrantResp> grantPack(UserContext ctx, Long packId, Long memberId,
                                                      String bizNo, Long operatorId) {
        MktActivity pack = activityService.requireAccessible(ctx, packId);
        if (!"COUPON_PACK".equals(pack.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不是券包活动: " + packId);
        }
        if (!"ALL".equals(ctx.getDataScope())) {
            List<Long> allowed = scopedMemberIds(ctx, 5000);
            if (memberId == null || !allowed.contains(memberId)) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围: 会员 " + memberId);
            }
        }
        return grantPackItems(ctx.getTenantId(), packId, memberId, bizNo, operatorId);
    }

    /** 券包发放（内部/受信任场景，按租户）。 */
    public List<MarketingApiDtos.GrantResp> grantPack(Long tenantId, Long packId, Long memberId,
                                                      String bizNo, Long operatorId) {
        return grantPackItems(tenantId, packId, memberId, bizNo, operatorId);
    }

    private List<MarketingApiDtos.GrantResp> grantPackItems(Long tenantId, Long packId, Long memberId,
                                                            String bizNo, Long operatorId) {
        MktActivity pack = activityService.requireActivity(tenantId, packId);
        if (!"COUPON_PACK".equals(pack.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不是券包活动: " + packId);
        }
        if (!"ENABLED".equals(pack.getStatus())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "券包未启用");
        }
        // 券包目标会员同样校验存在性/启用
        requireMemberForGrant(tenantId, memberId);
        List<MktActivityItem> items = activityService.itemsOf(tenantId, packId);
        if (items.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "券包内无券");
        List<MarketingApiDtos.GrantResp> out = new ArrayList<>();
        for (MktActivityItem it : items) {
            if (!"COUPON".equals(it.getItemType())) continue;
            int qty = it.getQty() == null || it.getQty() < 1 ? 1 : it.getQty();
            for (int i = 0; i < qty; i++) {
                String biz = bizNo + "-" + it.getItemId() + "-" + (i + 1);
                out.add(grantOne(tenantId, it.getItemId(), memberId, "PACK", biz, operatorId, 1));
            }
        }
        return out;
    }

    // ===================== 转赠 =====================

    public MktCouponInstance transfer(UserContext ctx, Long instanceId, Long toMemberId) {
        if (toMemberId == null) throw new BizException(ErrorCode.BAD_REQUEST, "toMemberId 必填");
        MktCouponInstance inst = instanceMapper.selectById(instanceId);
        if (inst == null || !ctx.getTenantId().equals(inst.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "券不存在");
        }
        if (toMemberId.equals(inst.getMemberId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能转赠给自己");
        }
        if (!"ALL".equals(ctx.getDataScope())) {
            List<Long> allowed = scopedMemberIds(ctx, 5000);
            if (!allowed.contains(inst.getMemberId()) || !allowed.contains(toMemberId)) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            }
        }
        try {
            MemberApiDtos.MemberBrief target = memberFeignClient.getMember(toMemberId, ctx.getTenantId());
            if (target == null || target.getId() == null) throw new BizException(ErrorCode.NOT_FOUND, "接收会员不存在");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (!"UNUSED".equals(inst.getStatus())) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "仅未使用的券可转赠");
        }
        int rows = instanceMapper.transfer(ctx.getTenantId(), instanceId, toMemberId);
        if (rows == 0) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不可转赠（已锁定/已过期/已转赠过）");
        }
        MktCouponTransferLog logRow = new MktCouponTransferLog();
        logRow.setTenantId(ctx.getTenantId());
        logRow.setInstanceId(instanceId);
        logRow.setFromMemberId(inst.getMemberId());
        logRow.setToMemberId(toMemberId);
        logRow.setCreatedAt(LocalDateTime.now());
        transferLogMapper.insert(logRow);
        return instanceMapper.selectById(instanceId);
    }

    // ===================== 状态机：lock / release / use（trade 内部调用） =====================

    @org.springframework.transaction.annotation.Transactional
    public MarketingApiDtos.CouponOpResp lock(MarketingApiDtos.CouponOpReq req) {
        validateCouponOp(req);
        guard(req,false);
        MktCouponInstance inst = requireInstance(req.getTenantId(), req.getInstanceId());
        if (req.getMemberId() != null && req.getMemberId() > 0 && !req.getMemberId().equals(inst.getMemberId())) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不属于当前会员");
        }
        if ("LOCKED".equals(inst.getStatus()) && req.getOrderNo().equals(inst.getLockedOrderNo())) {
            return opResp(inst);
        }
        LocalDateTime now = LocalDateTime.now().withNano(0);
        if (!"UNUSED".equals(inst.getStatus())) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券状态不可用: " + inst.getStatus());
        }
        if (now.isBefore(inst.getValidFrom()) || now.isAfter(inst.getValidTo())) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券不在有效期内");
        }
        int ttl = req.getTtlSeconds() == null || req.getTtlSeconds() <= 0 ? 900 : req.getTtlSeconds();
        LocalDateTime until = now.plusSeconds(ttl);
        if (until.isAfter(inst.getValidTo())) until = inst.getValidTo();
        int rows = instanceMapper.lock(req.getTenantId(), req.getInstanceId(), req.getOrderNo(), until);
        if (rows == 0) throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券已被占用或状态已变化");
        return opResp(requireInstance(req.getTenantId(), req.getInstanceId()));
    }

    @org.springframework.transaction.annotation.Transactional
    public MarketingApiDtos.CouponOpResp release(MarketingApiDtos.CouponOpReq req) {
        validateCouponOp(req);
        if(req.isCompensate())guard(req,true);
        MktCouponInstance inst = requireInstance(req.getTenantId(), req.getInstanceId());
        if(req.isCompensate() && !req.getOrderNo().equals(inst.getLockedOrderNo())
                && !req.getOrderNo().equals(inst.getUsedOrderNo()))return opResp(inst);
        if ("UNUSED".equals(inst.getStatus()) || "EXPIRED".equals(inst.getStatus())) {
            // 幂等：已经释放/过期
            return opResp(inst);
        }
        if ("USED".equals(inst.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "券已核销，无法释放");
        }
        int rows = instanceMapper.release(req.getTenantId(), req.getInstanceId(), req.getOrderNo());
        if (rows == 0) {
            MktCouponInstance latest = requireInstance(req.getTenantId(), req.getInstanceId());
            if ("UNUSED".equals(latest.getStatus()) || "EXPIRED".equals(latest.getStatus())) return opResp(latest);
            throw new BizException(ErrorCode.STATE_CHANGED, "券锁定单号不匹配，无法释放");
        }
        return opResp(requireInstance(req.getTenantId(), req.getInstanceId()));
    }

    public MarketingApiDtos.CouponOpResp use(MarketingApiDtos.CouponOpReq req) {
        validateCouponOp(req);
        MktCouponInstance inst = requireInstance(req.getTenantId(), req.getInstanceId());
        if ("USED".equals(inst.getStatus()) && req.getOrderNo().equals(inst.getUsedOrderNo())) {
            return opResp(inst);
        }
        if (!"LOCKED".equals(inst.getStatus()) || !req.getOrderNo().equals(inst.getLockedOrderNo())) {
            throw new BizException(ErrorCode.COUPON_UNAVAILABLE, "券未锁定到当前订单，无法核销");
        }
        int rows = instanceMapper.use(req.getTenantId(), req.getInstanceId(), req.getOrderNo());
        if (rows == 0) throw new BizException(ErrorCode.STATE_CHANGED, "券状态已变化，核销失败");
        return opResp(requireInstance(req.getTenantId(), req.getInstanceId()));
    }

    // ===================== 券可用性/抵扣计算（试算用） =====================

    public boolean usableForOrder(MktCouponInstance inst, Long tenantId, Long storeId, LocalDateTime now) {
        if (inst == null || !tenantId.equals(inst.getTenantId())) return false;
        if (!"UNUSED".equals(inst.getStatus())) return false;
        if (now.isBefore(inst.getValidFrom()) || now.isAfter(inst.getValidTo())) return false;
        if ("TENANT".equals(inst.getScopeType())) return tenantId.equals(inst.getScopeId());
        if ("STORE".equals(inst.getScopeType())) return storeId != null && storeId.equals(inst.getScopeId());
        return false;
    }

    /** 按券后基数计算抵扣金额（不超过基数）。 */
    public BigDecimal deductOf(MktCouponInstance inst, BigDecimal base) {
        if (base == null || base.signum() <= 0) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal deduct;
        if ("PERCENT".equals(inst.getCouponType())) {
            BigDecimal rate = inst.getDiscountRate() == null ? BigDecimal.ONE : inst.getDiscountRate();
            deduct = base.multiply(BigDecimal.ONE.subtract(rate));
        } else {
            deduct = inst.getDiscountAmount() == null ? BigDecimal.ZERO : inst.getDiscountAmount();
        }
        deduct = deduct.setScale(2, RoundingMode.HALF_UP);
        if (deduct.compareTo(base) > 0) deduct = base.setScale(2, RoundingMode.HALF_UP);
        if (deduct.signum() < 0) deduct = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return deduct;
    }

    public MktCouponInstance findInstance(Long tenantId, Long instanceId) {
        if (instanceId == null) return null;
        MktCouponInstance inst = instanceMapper.selectById(instanceId);
        if (inst == null || tenantId == null || !tenantId.equals(inst.getTenantId())) return null;
        return inst;
    }

    public List<MktCouponInstance> memberUnusedCoupons(Long tenantId, Long memberId, LocalDateTime now) {
        return instanceMapper.selectList(new LambdaQueryWrapper<MktCouponInstance>()
                .eq(MktCouponInstance::getTenantId, tenantId)
                .eq(MktCouponInstance::getMemberId, memberId)
                .eq(MktCouponInstance::getStatus, "UNUSED")
                .le(MktCouponInstance::getValidFrom, now)
                .ge(MktCouponInstance::getValidTo, now)
                .orderByDesc(MktCouponInstance::getId));
    }

    // ===================== 定时任务：过期 / 解锁超时 =====================

    @Scheduled(fixedDelayString = "${saas.coupon.expire-interval-ms:300000}")
    public void expireJob() {
        Runnable task = this::expireOnce;
        if (distributedLock == null) {
            task.run();
            return;
        }
        if (!distributedLock.runWithLock("coupon-expire", 180000L, task)) {
            log.debug("coupon expireJob 未获取到分布式锁，跳过本轮");
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.restaurant.saas.framework.redis.DistributedLock distributedLock;

    private void expireOnce() {
        try {
            int expired = instanceMapper.expireAllUnused();
            int unlocked = instanceMapper.unlockAllExpired();
            if (expired > 0 || unlocked > 0) {
                log.info("coupon expireJob expired={} unlocked={}", expired, unlocked);
            }
        } catch (Exception e) {
            log.error("coupon expireJob error", e);
        }
    }

    // ===================== 工具 =====================

    private MktActivity requireTemplateAccessible(UserContext ctx, Long activityId) {
        MktActivity tpl = activityService.requireAccessible(ctx, activityId);
        if (!"COUPON".equals(tpl.getActivityType())) {
            throw new BizException(ErrorCode.NOT_FOUND, "COUPON 活动不存在: " + activityId);
        }
        return tpl;
    }

    private MktActivity requireType(Long tenantId, Long activityId, String type) {
        MktActivity a = activityMapper.selectById(activityId);
        if (a == null || !tenantId.equals(a.getTenantId()) || !type.equals(a.getActivityType())) {
            throw new BizException(ErrorCode.NOT_FOUND, type + " 活动不存在: " + activityId);
        }
        return a;
    }

    private MktCouponInstance requireInstance(Long tenantId, Long instanceId) {
        MktCouponInstance inst = instanceMapper.selectById(instanceId);
        if (inst == null || !tenantId.equals(inst.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "券不存在: " + instanceId);
        }
        return inst;
    }

    private void validateCouponOp(MarketingApiDtos.CouponOpReq req) {
        if (req == null || req.getTenantId() == null || req.getInstanceId() == null
                || !StringUtils.hasText(req.getOrderNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/instanceId/orderNo 必填");
        }
    }

    private MarketingApiDtos.CouponOpResp opResp(MktCouponInstance inst) {
        MarketingApiDtos.CouponOpResp r = new MarketingApiDtos.CouponOpResp();
        r.setInstanceId(inst.getId());
        r.setStatus(inst.getStatus());
        r.setLockedOrderNo(inst.getLockedOrderNo());
        return r;
    }

    private String generateCode() {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS"));
        String rand = UUID.randomUUID().toString().replace("-", "").substring(0, 4).toUpperCase();
        return "CP" + ts + rand;
    }

    private LocalDateTime parseTime(String text) {
        if (!StringUtils.hasText(text)) return null;
        try {
            return LocalDateTime.parse(text.trim(), DT);
        } catch (Exception e) {
            try {
                return LocalDateTime.parse(text.trim());
            } catch (Exception ex) {
                return null;
            }
        }
    }
}
