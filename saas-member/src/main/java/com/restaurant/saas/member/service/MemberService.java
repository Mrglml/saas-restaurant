package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import java.math.RoundingMode;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.util.MaskUtil;
import com.restaurant.saas.member.dto.InternalDtos;
import com.restaurant.saas.member.dto.MemberDtos;
import com.restaurant.saas.member.entity.MemBalanceLog;
import com.restaurant.saas.member.entity.MemInvite;
import com.restaurant.saas.member.entity.MemMember;
import com.restaurant.saas.member.entity.MemMemberLevel;
import com.restaurant.saas.member.entity.MemMemberStats;
import com.restaurant.saas.member.entity.MemMemberTag;
import com.restaurant.saas.member.entity.MemPointLog;
import com.restaurant.saas.member.entity.MemTag;
import com.restaurant.saas.member.mapper.MemBalanceLogMapper;
import com.restaurant.saas.member.mapper.MemInviteMapper;
import com.restaurant.saas.member.mapper.MemMemberLevelMapper;
import com.restaurant.saas.member.mapper.MemMemberMapper;
import com.restaurant.saas.member.mapper.MemMemberStatsMapper;
import com.restaurant.saas.member.mapper.MemMemberTagMapper;
import com.restaurant.saas.member.mapper.MemPointLogMapper;
import com.restaurant.saas.member.mapper.MemTagMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** 会员账户：开卡、查询、改资料、手工调积分、流水，以及给其他服务用的积分/成长/储值内部操作。 */
@Service
public class MemberService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate guardDb;

    // 同一租户、订单号的扣减和撤销串行化，晚到的扣减不得越过已提交的取消。
    private void guardDeduction(InternalDtos.InternalPointsReq req,int points,boolean cancel) {
        Long tenant=req.getTenantId(),member=req.getMemberId();
        String biz=req.getBizNo();
        if(tenant==null || member==null || !StringUtils.hasText(biz))
            throw new BizException(ErrorCode.BAD_REQUEST,"积分抵扣缺少会员或单号");
        guardDb.update("INSERT INTO mem_deduction_guard(tenant_id,biz_no,member_id,points) VALUES(?,?,?,?) "
                +"ON DUPLICATE KEY UPDATE biz_no=biz_no",tenant,biz,member,points);
        Integer state=guardDb.queryForObject("SELECT IF(member_id=? AND points=?,cancelled,-1) FROM mem_deduction_guard "
                +"WHERE tenant_id=? AND biz_no=? FOR UPDATE",Integer.class,member,points,tenant,biz);
        if(state<0 || (!cancel && state==1))throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"积分操作与原单冲突或已撤销");
        if(cancel)guardDb.update("UPDATE mem_deduction_guard SET cancelled=1 WHERE tenant_id=? AND biz_no=?",tenant,biz);
    }


    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");

    private final MemMemberMapper memberMapper;
    private final MemMemberStatsMapper statsMapper;
    private final MemMemberLevelMapper levelMapper;
    private final MemPointLogMapper pointLogMapper;
    private final MemBalanceLogMapper balanceLogMapper;
    private final MemMemberTagMapper memberTagMapper;
    private final MemTagMapper tagMapper;
    private final MemInviteMapper inviteMapper;
    private final OrgLookupService orgLookup;
    private final MemberEventPublisher eventPublisher;

    public MemberService(MemMemberMapper memberMapper, MemMemberStatsMapper statsMapper,
                         MemMemberLevelMapper levelMapper, MemPointLogMapper pointLogMapper,
                         MemBalanceLogMapper balanceLogMapper, MemMemberTagMapper memberTagMapper,
                         MemTagMapper tagMapper, MemInviteMapper inviteMapper, OrgLookupService orgLookup,
                         MemberEventPublisher eventPublisher) {
        this.memberMapper = memberMapper;
        this.statsMapper = statsMapper;
        this.levelMapper = levelMapper;
        this.pointLogMapper = pointLogMapper;
        this.balanceLogMapper = balanceLogMapper;
        this.memberTagMapper = memberTagMapper;
        this.tagMapper = tagMapper;
        this.inviteMapper = inviteMapper;
        this.orgLookup = orgLookup;
        this.eventPublisher = eventPublisher;
    }

    // ===================== 后台接口 =====================

    public PageResult<MemberDtos.MemberVO> page(UserContext ctx, long pageNum, long pageSize,
                                                String keyword, Integer tierNo, Integer status) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MemMember> qw = new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, ctx.getTenantId())
                .orderByDesc(MemMember::getId);
        if (StringUtils.hasText(keyword)) {
            qw.and(w -> w.like(MemMember::getPhone, keyword)
                    .or().like(MemMember::getName, keyword)
                    .or().like(MemMember::getNickname, keyword));
        }
        if (tierNo != null) qw.eq(MemMember::getTierNo, tierNo);
        if (status != null) qw.eq(MemMember::getStatus, status);
        // 数据范围收敛：ALL=租户全部；BRAND=本品牌会员；STORE/CUSTOM=本店会员
        String dataScope = ctx.getDataScope();
        if ("ALL".equals(dataScope)) {
            // 不限
        } else if ("BRAND".equals(dataScope)) {
            if (ctx.getBrandId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(MemMember::getBrandId, ctx.getBrandId());
        } else if ("STORE".equals(dataScope) || "CUSTOM".equals(dataScope)) {
            List<Long> storeIds = ctx.getStoreIds();
            if (storeIds == null || storeIds.isEmpty()) return PageResult.of(0, new ArrayList<>());
            qw.in(MemMember::getRegisterStoreId, storeIds);
        } else {
            return PageResult.of(0, new ArrayList<>());
        }
        Page<MemMember> page = memberMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        List<MemberDtos.MemberVO> list = new ArrayList<>();
        for (MemMember m : page.getRecords()) list.add(toVO(m));
        return PageResult.of(page.getTotal(), list);
    }

    /** 按数据范围过滤后的会员 ID 列表（供营销按门店/品牌收敛券实例等跨服务查询）。 */
    public List<Long> idsByScope(Long tenantId, Long brandId, List<Long> storeIds, int limit) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 不能为空");
        int lim = Math.min(Math.max(limit, 1), 5000);
        LambdaQueryWrapper<MemMember> qw = new LambdaQueryWrapper<MemMember>()
                .select(MemMember::getId)
                .eq(MemMember::getTenantId, tenantId);
        if (storeIds != null && !storeIds.isEmpty()) qw.in(MemMember::getRegisterStoreId, storeIds);
        if (brandId != null) qw.eq(MemMember::getBrandId, brandId);
        qw.orderByAsc(MemMember::getId).last("LIMIT " + lim);
        List<MemMember> rows = memberMapper.selectList(qw);
        List<Long> ids = new ArrayList<>();
        for (MemMember m : rows) ids.add(m.getId());
        return ids;
    }

    public MemberDtos.MemberDetailVO detail(UserContext ctx, Long id) {
        return toDetail(requireAccessible(ctx, id));
    }

    @Transactional
    public MemberDtos.MemberDetailVO update(UserContext ctx, Long id, MemberDtos.UpdateMemberReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        MemMember m = requireAccessible(ctx, id);
        if (req.getName() != null) m.setName(req.getName().trim());
        if (req.getNickname() != null) m.setNickname(req.getNickname().trim());
        if (req.getGender() != null) {
            if (req.getGender() < 0 || req.getGender() > 2) {
                throw new BizException(ErrorCode.BAD_REQUEST, "gender 仅支持 0/1/2");
            }
            m.setGender(req.getGender());
        }
        if (req.getStatus() != null) {
            if (req.getStatus() != 0 && req.getStatus() != 1) {
                throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0/1");
            }
            m.setStatus(req.getStatus());
        }
        m.setUpdatedAt(LocalDateTime.now());
        memberMapper.updateById(m);
        return toDetail(m);
    }

    @Transactional
    public MemberDtos.PointsAdjustVO adjustPoints(UserContext ctx, Long id, MemberDtos.AdjustPointsReq req) {
        if (req == null || req.getDelta() == null || req.getDelta() == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "delta 不能为空且不能为 0");
        }
        requireAccessible(ctx, id);
        String bizNo = "ADJ-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        String remark = req.getRemark() == null ? "" : req.getRemark();
        InternalDtos.PointsResultVO result = changePoints(ctx.getTenantId(), id, req.getDelta(),
                "ADMIN_ADJUST", bizNo, remark);
        return new MemberDtos.PointsAdjustVO(id, result.getPoints(), req.getDelta());
    }

    public PageResult<MemPointLog> pointLogs(UserContext ctx, Long memberId, long pageNum, long pageSize) {
        requireAccessible(ctx, memberId);
        long size = Math.min(Math.max(pageSize, 1), 100);
        Page<MemPointLog> page = pointLogMapper.selectPage(new Page<>(Math.max(pageNum, 1), size),
                new LambdaQueryWrapper<MemPointLog>()
                        .eq(MemPointLog::getTenantId, ctx.getTenantId())
                        .eq(MemPointLog::getMemberId, memberId)
                        .orderByDesc(MemPointLog::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    public PageResult<MemBalanceLog> balanceLogs(UserContext ctx, Long memberId, long pageNum, long pageSize) {
        requireAccessible(ctx, memberId);
        long size = Math.min(Math.max(pageSize, 1), 100);
        Page<MemBalanceLog> page = balanceLogMapper.selectPage(new Page<>(Math.max(pageNum, 1), size),
                new LambdaQueryWrapper<MemBalanceLog>()
                        .eq(MemBalanceLog::getTenantId, ctx.getTenantId())
                        .eq(MemBalanceLog::getMemberId, memberId)
                        .orderByDesc(MemBalanceLog::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    /** 注册/新建会员（默认 REGISTER 事件；可用 req.scene 指定 OPEN_CARD / JOIN_MEMBER，手机号已存在报 40001）。 */
    @Transactional
    public MemberDtos.MemberDetailVO create(UserContext ctx, MemberDtos.CreateMemberReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        String scene = normalizeScene(req == null ? null : req.getScene());
        return toDetail(doCreate(ctx, ctx.getTenantId(), req, false, scene));
    }

    /** 开卡入口（OPEN_CARD 事件）：新手机号创建会员，已存在会员幂等返回并重发同一 bizKey（营销按 bizKey/每人一次去重）。 */
    @Transactional
    public MemberDtos.MemberDetailVO openCard(UserContext ctx, MemberDtos.CreateMemberReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        return toDetail(doCreate(ctx, ctx.getTenantId(), req, true, "OPEN_CARD"));
    }

    /** 入会入口（JOIN_MEMBER 事件）：新手机号创建会员，已存在会员幂等返回；可带 inviterCode 绑定邀请人并触发 INVITE_REGISTER。 */
    @Transactional
    public MemberDtos.MemberDetailVO join(UserContext ctx, MemberDtos.CreateMemberReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        return toDetail(doCreate(ctx, ctx.getTenantId(), req, true, "JOIN_MEMBER"));
    }

    // ===================== 内部接口 =====================

    /** 运营/营销开卡：同一手机号已存在时直接返回已有会员（幂等）。 */
    @Transactional
    public MemberDtos.MemberBriefVO register(InternalDtos.InternalRegisterReq req) {
        if (req == null || req.getTenantId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 不能为空");
        }
        String scene = normalizeScene(req.getEventType());
        MemberDtos.CreateMemberReq createReq = new MemberDtos.CreateMemberReq();
        createReq.setPhone(req.getPhone());
        createReq.setName(req.getName());
        createReq.setNickname(req.getNickname());
        createReq.setRegisterStoreId(req.getRegisterStoreId());
        MemMember m = doCreate(null, req.getTenantId(), createReq, true, scene);
        return toBrief(m);
    }

    /**
     * C 端扫码点餐手机号入会（JOIN_MEMBER 事件，幂等）：
     * 新手机号落为本店会员（品牌取门店品牌）；已有会员不覆盖已有品牌/门店归属，仅补全空缺；
     * 停用会员不允许登录入会。调用方（trade）已校验 C 会话与门店存在。
     */
    @Transactional
    public MemberDtos.MemberBriefVO customerJoin(Long tenantId, Long storeId, String phone, String name) {
        if (tenantId == null || storeId == null || storeId <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/storeId 必填");
        }
        if (!StringUtils.hasText(phone) || !PHONE.matcher(phone.trim()).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "手机号格式不正确");
        }
        String p = phone.trim();
        List<MemMember> exists = memberMapper.selectList(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId).eq(MemMember::getPhone, p));
        if (!exists.isEmpty() && (exists.get(0).getStatus() == null || exists.get(0).getStatus() != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用，请联系门店工作人员");
        }
        MemberDtos.CreateMemberReq req = new MemberDtos.CreateMemberReq();
        req.setPhone(p);
        String displayName = StringUtils.hasText(name) ? name.trim() : "扫码顾客";
        req.setName(displayName.length() > 32 ? displayName.substring(0, 32) : displayName);
        req.setRegisterStoreId(storeId);
        MemMember m = doCreate(null, tenantId, req, true, "JOIN_MEMBER");
        if (m.getStatus() == null || m.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用，请联系门店工作人员");
        }
        return toBrief(m);
    }

    public InternalDtos.PointsCheckVO pointsCheck(InternalDtos.PointsCheckReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId 不能为空");
        }
        MemMember m = requireMember(req.getTenantId(), req.getMemberId());
        int need = req.getPoints() == null ? 0 : req.getPoints();
        return new InternalDtos.PointsCheckVO(m.getId(), m.getPoints(), m.getPoints() >= need);
    }

    @Transactional
    public InternalDtos.PointsResultVO pointsDeduct(InternalDtos.InternalPointsReq req) {
        int points = requirePositivePoints(req);
        guardDeduction(req,points,false);
        return changePoints(req.getTenantId(), req.getMemberId(), -points, "ORDER_DEDUCT",
                req.getBizNo(), req.getRemark());
    }

    @Transactional
    public InternalDtos.PointsResultVO pointsRelease(InternalDtos.InternalPointsReq req) {
        int points = requirePositivePoints(req);
        guardDeduction(req,points,true);
        MemPointLog debit=findPointLog(req.getTenantId(),req.getBizNo(),"ORDER_DEDUCT");
        if(debit==null)return new InternalDtos.PointsResultVO(req.getMemberId(),
                requireMember(req.getTenantId(),req.getMemberId()).getPoints(),req.getBizNo());
        if(!req.getMemberId().equals(debit.getMemberId()) || debit.getPointsDelta()!=-points)
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"返还积分与原单不符");
        return changePoints(req.getTenantId(), req.getMemberId(), points, "ORDER_DEDUCT_RELEASE",
                req.getBizNo(), req.getRemark());
    }

    @Transactional
    public InternalDtos.PointsResultVO pointsAdd(InternalDtos.InternalPointsReq req) {
        int points = requirePositivePoints(req);
        return changePoints(req.getTenantId(), req.getMemberId(), points, "ACTIVITY_REWARD",
                req.getBizNo(), req.getRemark());
    }

    @Transactional
    public InternalDtos.PointsResultVO pointsRefund(InternalDtos.InternalPointsReq req) {
        int points = requirePositivePoints(req);
        return changePoints(req.getTenantId(), req.getMemberId(), points, "ORDER_REFUND",
                req.getBizNo(), req.getRemark());
    }

    /** 按原始流水计算累计应追回值，兼容多次部分退款、重复和乱序通知。 */
    @Transactional
    public void revokeBaseRewards(MarketingApiDtos.RevokeReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || !StringUtils.hasText(req.getOrderNo()) || !StringUtils.hasText(req.getRefundNo())
                || req.getPaidAmount() == null || req.getPaidAmount().signum() <= 0
                || req.getRefundedTotal() == null || req.getRefundedTotal().signum() <= 0
                || req.getRefundedTotal().compareTo(req.getPaidAmount()) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "退款追回参数不正确");
        }
        Long tenant = req.getTenantId(), member = req.getMemberId();
        MemMember account = memberMapper.selectOne(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenant).eq(MemMember::getId, member).last("FOR UPDATE"));
        if (account == null) throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
        String order = req.getOrderNo();
        String prefix = order + "-BR-";
        String key = prefix + req.getRefundNo();
        MemPointLog earned = findPointLog(tenant, order + "-EARN", "ACTIVITY_REWARD");
        MemPointLog growth = findPointLog(tenant, order + "-GROWTH", "GROWTH_ADD");
        int pointsDue = earned != null && member.equals(earned.getMemberId()) ? target(earned.getPointsDelta(), req) : 0;
        int growthDue = growth != null && member.equals(growth.getMemberId()) ? target(growth.getGrowthDelta(), req) : 0;
        if (pointsDue == 0 && growthDue == 0) return;
        for (MemPointLog row : pointLogMapper.selectList(new LambdaQueryWrapper<MemPointLog>()
                .eq(MemPointLog::getTenantId, tenant).eq(MemPointLog::getMemberId, member)
                .in(MemPointLog::getBizType, "BASE_REVOKE", "GROWTH_CHANGE")
                .likeRight(MemPointLog::getBizNo, prefix))) {
            if (key.equals(row.getBizNo())) return;
            pointsDue += row.getPointsDelta();
            growthDue += row.getGrowthDelta();
        }
        if (pointsDue > 0) changePoints(tenant, member, -pointsDue, "BASE_REVOKE", key, "退款追回基础积分");
        if (growthDue > 0) {
            InternalDtos.GrowthChangeReq change = new InternalDtos.GrowthChangeReq();
            change.setTenantId(tenant);
            change.setMemberId(member);
            change.setDelta(-growthDue);
            change.setBizNo(key);
            change.setRemark("退款追回基础成长值");
            growthChange(change);
        }
    }

    private static int target(int earned, MarketingApiDtos.RevokeReq req) {
        return req.getRefundedTotal().multiply(BigDecimal.valueOf(earned))
                .divide(req.getPaidAmount(), 0, RoundingMode.DOWN).intValueExact();
    }

    /** 通用积分变动：bizType/delta 由调用方指定（如积分商城 EXCHANGE），bizNo 幂等。 */
    @Transactional
    public InternalDtos.PointsResultVO pointsChange(InternalDtos.PointsChangeReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || req.getDelta() == null || req.getDelta() == 0
                || !StringUtils.hasText(req.getBizNo()) || !StringUtils.hasText(req.getBizType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/delta(非0)/bizType/bizNo 不能为空");
        }
        return changePoints(req.getTenantId(), req.getMemberId(), req.getDelta(),
                req.getBizType(), req.getBizNo(), req.getRemark());
    }

    /** 租户下有效会员 ID（发券 all / 精准营销兜底用），按 id 升序。 */
    public List<Long> allMemberIds(Long tenantId, int limit) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 不能为空");
        int lim = Math.min(Math.max(limit, 1), 5000);
        List<MemMember> rows = memberMapper.selectList(new LambdaQueryWrapper<MemMember>()
                .select(MemMember::getId)
                .eq(MemMember::getTenantId, tenantId)
                .eq(MemMember::getStatus, 1)
                .orderByAsc(MemMember::getId)
                .last("LIMIT " + lim));
        List<Long> ids = new ArrayList<>();
        for (MemMember m : rows) ids.add(m.getId());
        return ids;
    }

    public MemberDtos.MemberBriefVO brief(Long tenantId, Long memberId) {
        return toBrief(requireMember(tenantId, memberId));
    }

    public List<MemberDtos.MemberBriefVO> briefBatch(Long tenantId, List<Long> ids) {
        List<MemberDtos.MemberBriefVO> out = new ArrayList<>();
        if (ids == null || ids.isEmpty()) return out;
        List<MemMember> members = memberMapper.selectList(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId)
                .in(MemMember::getId, ids));
        for (MemMember m : members) out.add(toBrief(m));
        return out;
    }

    /** 成长值增加并按等级门槛重算 tier_no，升级发 MEMBER_EVENT(LEVEL_UP)；不自动降级。 */
    @Transactional
    public InternalDtos.GrowthResultVO growthAdd(InternalDtos.GrowthReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/bizNo 不能为空");
        }
        int growth = req.getGrowth() == null ? 0 : req.getGrowth();
        if (growth < 0) throw new BizException(ErrorCode.BAD_REQUEST, "growth 不能为负");
        MemMember before = requireMember(req.getTenantId(), req.getMemberId());
        InternalDtos.GrowthResultVO vo = new InternalDtos.GrowthResultVO();
        vo.setMemberId(before.getId());
        vo.setGrowth(before.getGrowth());
        vo.setTierNo(before.getTierNo());
        vo.setLevelUp(false);
        if (growth == 0) return vo;

        // 幂等：同一 bizNo+GROWTH_ADD 只加一次
        MemPointLog existingLog = findPointLog(req.getTenantId(), req.getBizNo(), "GROWTH_ADD");
        if (existingLog != null) return vo;

        int rows = memberMapper.addGrowth(req.getTenantId(), req.getMemberId(), growth);
        if (rows == 0) throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
        MemMember after = requireMember(req.getTenantId(), req.getMemberId());

        int oldTier = after.getTierNo() == null ? 1 : after.getTierNo();
        int newTier = oldTier;
        List<MemMemberLevel> levels = levelMapper.selectList(new LambdaQueryWrapper<MemMemberLevel>()
                .eq(MemMemberLevel::getTenantId, req.getTenantId())
                .eq(MemMemberLevel::getStatus, 1)
                .orderByAsc(MemMemberLevel::getLevelNo));
        for (MemMemberLevel lv : levels) {
            if (after.getGrowth() >= lv.getGrowthThreshold() && lv.getLevelNo() > newTier) {
                newTier = lv.getLevelNo();
            }
        }
        boolean levelUp = newTier > oldTier;
        if (levelUp) memberMapper.updateTier(req.getTenantId(), req.getMemberId(), newTier);

        MemPointLog log = new MemPointLog();
        log.setTenantId(req.getTenantId());
        log.setMemberId(req.getMemberId());
        log.setBizType("GROWTH_ADD");
        log.setBizNo(req.getBizNo());
        log.setPointsDelta(0);
        log.setGrowthDelta(growth);
        log.setPointsAfter(after.getPoints());
        log.setGrowthAfter(after.getGrowth());
        log.setRemark("成长值增加");
        log.setCreatedAt(LocalDateTime.now());
        pointLogMapper.insert(log);

        vo.setGrowth(after.getGrowth());
        vo.setTierNo(newTier);
        vo.setLevelUp(levelUp);
        if (levelUp) {
            MemberEventMessage event = new MemberEventMessage();
            event.setTenantId(req.getTenantId());
            event.setMemberId(req.getMemberId());
            event.setEventType("LEVEL_UP");
            event.setLevelNo(newTier);
            event.setStoreId(after.getRegisterStoreId());
            event.setTs(System.currentTimeMillis());
            eventPublisher.publish(event);
        }
        return vo;
    }

    /**
     * 成长值变动（退款追回奖励用）：delta 必须为负（扣减），实际扣减不超过当前成长值（最低扣到 0），不重算/不降级等级；
     * 幂等：同一 (tenantId, bizNo, GROWTH_CHANGE) 只生效一次。
     */
    @Transactional
    public InternalDtos.GrowthResultVO growthChange(InternalDtos.GrowthChangeReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || req.getDelta() == null || req.getDelta() >= 0 || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/bizNo 必填且 delta 必须为负数");
        }
        MemMember before = requireMember(req.getTenantId(), req.getMemberId());
        InternalDtos.GrowthResultVO vo = new InternalDtos.GrowthResultVO();
        vo.setMemberId(before.getId());
        vo.setGrowth(before.getGrowth());
        vo.setTierNo(before.getTierNo());
        vo.setLevelUp(false);
        if (findPointLog(req.getTenantId(), req.getBizNo(), "GROWTH_CHANGE") != null) return vo;
        int cur = before.getGrowth() == null ? 0 : before.getGrowth();
        int applied = Math.max(req.getDelta(), -cur);
        if (applied != 0) {
            int rows = memberMapper.addGrowth(req.getTenantId(), req.getMemberId(), applied);
            if (rows == 0) throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
            MemMember after = requireMember(req.getTenantId(), req.getMemberId());
            MemPointLog log = new MemPointLog();
            log.setTenantId(req.getTenantId());
            log.setMemberId(req.getMemberId());
            log.setBizType("GROWTH_CHANGE");
            log.setBizNo(req.getBizNo());
            log.setPointsDelta(0);
            log.setGrowthDelta(applied);
            log.setPointsAfter(after.getPoints());
            log.setGrowthAfter(after.getGrowth());
            log.setRemark(req.getRemark() == null ? "成长值扣减" : req.getRemark());
            log.setCreatedAt(LocalDateTime.now());
            pointLogMapper.insert(log);
            vo.setGrowth(after.getGrowth());
        }
        return vo;
    }

    /**
     * 储值变动（带符号）：正数入账/赠送，负数冲回（如充值退款）。
     * 幂等键 (tenant_id, biz_no, biz_type)：重复调用返回当前余额不重复变更；
     * 扣减后余额不能为负，余额不足抛 40001 且不落流水、不改变余额。
     */
    @Transactional
    public InternalDtos.BalanceResultVO balanceAdd(InternalDtos.BalanceReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || req.getAmount() == null || req.getAmount().signum() == 0
                || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/amount(非0)/bizNo 不能为空");
        }
        BigDecimal delta = req.getAmount().setScale(2, java.math.RoundingMode.HALF_UP);
        if (delta.signum() == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "amount 不能为 0");
        }
        String bizType = StringUtils.hasText(req.getBizType()) ? req.getBizType() : "TOPUP";
        MemMember before = memberMapper.selectOne(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId,req.getTenantId()).eq(MemMember::getId,req.getMemberId()).last("FOR UPDATE"));
        if (before == null) throw new BizException(ErrorCode.NOT_FOUND,"会员不存在");
        List<MemBalanceLog> existing = balanceLogMapper.selectList(new LambdaQueryWrapper<MemBalanceLog>()
                .eq(MemBalanceLog::getTenantId, req.getTenantId())
                .eq(MemBalanceLog::getBizNo, req.getBizNo())
                .eq(MemBalanceLog::getBizType, bizType));
        if (!existing.isEmpty()) {
            MemBalanceLog prior = existing.get(0);
            if (!prior.getMemberId().equals(req.getMemberId()) || prior.getBalanceDelta().compareTo(delta)!=0)
                throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT,"余额流水与原请求不一致");
            InternalDtos.BalanceResultVO vo = new InternalDtos.BalanceResultVO();
            vo.setMemberId(before.getId());
            vo.setBalance(before.getBalance());
            return vo;
        }
        if ("ORDER_PAY".equals(bizType) && !Integer.valueOf(1).equals(before.getStatus()))
            throw new BizException(ErrorCode.BAD_REQUEST,"会员不可用");
        int rows = memberMapper.addBalance(req.getTenantId(), req.getMemberId(), delta);
        if (rows == 0) {
            if (delta.signum() < 0) {
                // 条件更新未命中：会员仍存在即余额不足（不落流水、不改变余额）
                throw new BizException(ErrorCode.BAD_REQUEST, "余额不足，无法扣减");
            }
            throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
        }
        MemMember after = requireMember(req.getTenantId(), req.getMemberId());

        MemBalanceLog log = new MemBalanceLog();
        log.setTenantId(req.getTenantId());
        log.setMemberId(req.getMemberId());
        log.setBizType(bizType);
        log.setBizNo(req.getBizNo());
        log.setBalanceDelta(delta);
        log.setBalanceAfter(after.getBalance());
        log.setRemark(req.getRemark() == null ? "" : req.getRemark());
        log.setCreatedAt(LocalDateTime.now());
        balanceLogMapper.insert(log);

        InternalDtos.BalanceResultVO vo = new InternalDtos.BalanceResultVO();
        vo.setMemberId(after.getId());
        vo.setBalance(after.getBalance());
        return vo;
    }

    /** 充值结算实际到账口径：本金 TOPUP / 赠金 TOPUP_GIFT / 赠积分 ACTIVITY_REWARD 三类流水（无本金流水视为未结算）。 */
    public InternalDtos.TopupSettlementVO topupSettlement(Long tenantId, Long memberId, String payNo) {
        if (tenantId == null || memberId == null || !StringUtils.hasText(payNo)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/payNo 不能为空");
        }
        MemMember m = requireMember(tenantId, memberId);
        String pn = payNo.trim();
        InternalDtos.TopupSettlementVO vo = new InternalDtos.TopupSettlementVO();
        vo.setMemberId(memberId);
        vo.setBalance(m.getBalance());
        vo.setPoints(m.getPoints());
        vo.setPrincipal(BigDecimal.ZERO.setScale(2));
        vo.setGiftAmount(BigDecimal.ZERO.setScale(2));
        vo.setGiftPoints(0);
        MemBalanceLog principalLog = findBalanceLog(tenantId, memberId, "TOPUP", pn);
        if (principalLog == null) {
            vo.setExists(false);
            return vo;
        }
        vo.setExists(true);
        vo.setPrincipal(principalLog.getBalanceDelta() == null
                ? BigDecimal.ZERO.setScale(2) : principalLog.getBalanceDelta().setScale(2, java.math.RoundingMode.HALF_UP));
        MemBalanceLog giftLog = findBalanceLog(tenantId, memberId, "TOPUP_GIFT", pn + "-GIFT");
        if (giftLog != null && giftLog.getBalanceDelta() != null && giftLog.getBalanceDelta().signum() > 0) {
            vo.setGiftAmount(giftLog.getBalanceDelta().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        MemPointLog ptLog = findPointLog(tenantId, pn + "-PT", "ACTIVITY_REWARD");
        if (ptLog != null && memberId.equals(ptLog.getMemberId()) && ptLog.getPointsDelta() != null
                && ptLog.getPointsDelta() > 0) {
            vo.setGiftPoints(ptLog.getPointsDelta());
        }
        return vo;
    }

    private MemBalanceLog findBalanceLog(Long tenantId, Long memberId, String bizType, String bizNo) {
        List<MemBalanceLog> rows = balanceLogMapper.selectList(new LambdaQueryWrapper<MemBalanceLog>()
                .eq(MemBalanceLog::getTenantId, tenantId)
                .eq(MemBalanceLog::getMemberId, memberId)
                .eq(MemBalanceLog::getBizType, bizType)
                .eq(MemBalanceLog::getBizNo, bizNo));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 积分变动统一入口：先查幂等流水，再条件更新账户，最后写流水。
     * 并发下同一 bizNo 由唯一键兜底（后到者事务回滚，调用方按幂等重查）。
     */
    @Transactional
    public InternalDtos.PointsResultVO changePoints(Long tenantId, Long memberId, int signedDelta,
                                                    String bizType, String bizNo, String remark) {
        if (tenantId == null || memberId == null || !StringUtils.hasText(bizNo)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/bizNo 不能为空");
        }
        MemPointLog existing = findPointLog(tenantId, bizNo, bizType);
        if (existing != null) {
            return new InternalDtos.PointsResultVO(memberId, existing.getPointsAfter(), bizNo);
        }
        int rows = memberMapper.addPoints(tenantId, memberId, signedDelta);
        if (rows == 0) {
            MemMember m = memberMapper.selectById(memberId);
            if (m == null || !tenantId.equals(m.getTenantId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
            }
            throw new BizException(ErrorCode.POINTS_NOT_ENOUGH, "积分不足");
        }
        MemMember after = requireMember(tenantId, memberId);
        MemPointLog log = new MemPointLog();
        log.setTenantId(tenantId);
        log.setMemberId(memberId);
        log.setBizType(bizType);
        log.setBizNo(bizNo);
        log.setPointsDelta(signedDelta);
        log.setGrowthDelta(0);
        log.setPointsAfter(after.getPoints());
        log.setGrowthAfter(after.getGrowth());
        log.setRemark(remark == null ? "" : remark);
        log.setCreatedAt(LocalDateTime.now());
        pointLogMapper.insert(log);
        return new InternalDtos.PointsResultVO(memberId, after.getPoints(), bizNo);
    }

    // ===================== 内部工具 =====================

    private MemMember doCreate(UserContext actor, Long tenantId, MemberDtos.CreateMemberReq req,
                               boolean idempotent, String scene) {
        if (req == null || !StringUtils.hasText(req.getPhone()) || !PHONE.matcher(req.getPhone().trim()).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "手机号格式不正确");
        }
        String phone = req.getPhone().trim();
        // 写路径数据范围：门店/品牌账号只能在本范围门店开卡、入会、新建会员
        Long registerStoreId = resolveRegisterStoreId(actor, tenantId, req.getRegisterStoreId());
        List<MemMember> exists = memberMapper.selectList(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId).eq(MemMember::getPhone, phone));
        if (!exists.isEmpty()) {
            MemMember existing = exists.get(0);
            // 归属空缺（brand_id=0）的历史会员允许品牌账号补全归属，但已有登记门店必须属于该品牌；其余场景严格校验数据范围
            boolean brandBackfill = false;
            if (actor != null && "BRAND".equals(actor.getDataScope())
                    && (existing.getBrandId() == null || existing.getBrandId() == 0L)) {
                Long existingStoreId = existing.getRegisterStoreId();
                if (existingStoreId == null || existingStoreId == 0L) {
                    brandBackfill = true;
                } else {
                    OrgStoreDTO existingStore = orgLookup.findStore(existingStoreId);
                    brandBackfill = existingStore != null && tenantId.equals(existingStore.getTenantId())
                            && actor.getBrandId() != null && actor.getBrandId().equals(existingStore.getBrandId());
                }
            }
            if (actor != null && !brandBackfill && !inDataScope(actor, existing)) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            }
            if (!idempotent) throw new BizException(ErrorCode.BAD_REQUEST, "手机号已注册");
            // 重复入会/开卡只补全归属空缺，不覆盖已有品牌，也不改写历史归属
            backfillMemberAttribution(tenantId, existing, registerStoreId,
                    brandBackfill ? actor.getBrandId() : null);
            if ("JOIN_MEMBER".equals(scene)) {
                MemMember inviter = bindExistingInvite(tenantId, existing, req.getInviterCode());
                if (inviter != null) publishInviteEvent(inviter, existing);
            }
            publishMemberEvent(existing, scene);
            return existing;
        }
        Long brandId = 0L;
        if (registerStoreId > 0) {
            OrgStoreDTO store = orgLookup.findStore(registerStoreId);
            if (store == null || !tenantId.equals(store.getTenantId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在");
            }
            if (store.getStatus() != null && store.getStatus() == 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "门店已停用，不能入会");
            }
            brandId = store.getBrandId() == null ? 0L : store.getBrandId();
        } else if (actor != null && "BRAND".equals(actor.getDataScope()) && actor.getBrandId() != null) {
            // 品牌渠道入会未指定门店：会员归品牌级（register_store_id=0），不落成无品牌会员
            brandId = actor.getBrandId();
        }
        // 入会入口可带邀请码：新会员落库前先解析邀请人（无效码 40001，不落库）
        MemMember inviter = null;
        if ("JOIN_MEMBER".equals(scene) && StringUtils.hasText(req.getInviterCode())) {
            inviter = resolveInviter(tenantId, null, null, req.getInviterCode());
        }
        LocalDateTime now = LocalDateTime.now();
        MemMember m = new MemMember();
        m.setTenantId(tenantId);
        m.setBrandId(brandId);
        m.setPhone(phone);
        m.setPhoneMask(MaskUtil.maskPhone(phone));
        m.setName(req.getName() == null ? "" : req.getName().trim());
        m.setNickname(req.getNickname() == null ? "" : req.getNickname().trim());
        m.setGender(req.getGender() == null ? 0 : req.getGender());
        m.setTierNo(1);
        m.setGrowth(0);
        m.setPoints(0);
        m.setBalance(BigDecimal.ZERO);
        m.setRegisterStoreId(registerStoreId);
        m.setInviteCode(generateInviteCode(tenantId));
        m.setInviterId(inviter == null ? 0L : inviter.getId());
        m.setStatus(1);
        m.setCreatedAt(now);
        m.setUpdatedAt(now);
        memberMapper.insert(m);

        if (inviter != null) {
            insertInvite(tenantId, inviter.getId(), m.getId(), now);
            publishInviteEvent(inviter, m);
        }
        publishMemberEvent(m, scene);
        return m;
    }

    /**
     * 重复入会/开卡时的归属补全：只补空缺、不覆盖已有品牌。
     * - register_store_id 为空且目标门店与已有品牌不冲突时补写来源门店；
     * - brand_id 为空时优先按目标门店所属品牌补全，其次按品牌账号上下文（brandHint）补全。
     */
    private void backfillMemberAttribution(Long tenantId, MemMember existing, Long registerStoreId, Long brandHint) {
        boolean changed = false;
        Long existingBrand = existing.getBrandId() == null ? 0L : existing.getBrandId();
        OrgStoreDTO store = null;
        if (registerStoreId != null && registerStoreId > 0) {
            OrgStoreDTO s = orgLookup.findStore(registerStoreId);
            if (s != null && tenantId.equals(s.getTenantId())) store = s;
        }
        Long storeBrand = store == null || store.getBrandId() == null ? 0L : store.getBrandId();
        if (store != null && (existing.getRegisterStoreId() == null || existing.getRegisterStoreId() == 0L)) {
            boolean compatible = existingBrand == 0L || existingBrand.equals(storeBrand);
            if (compatible) {
                existing.setRegisterStoreId(registerStoreId);
                changed = true;
            }
        }
        // 直属门店的品牌 0 是有效归属，跨店消费不得改写首店所属品牌。
        if (existingBrand == 0L) {
            Long originalStore = existing.getRegisterStoreId();
            Long resolvedBrand = null;
            if (originalStore == null || originalStore == 0L) {
                resolvedBrand = brandHint;
            } else if (originalStore.equals(registerStoreId)) {
                resolvedBrand = storeBrand;
            } else if (brandHint != null) {
                // 品牌渠道已在 doCreate 中核实原登记门店确属该品牌。
                resolvedBrand = brandHint;
            }
            if (resolvedBrand != null && resolvedBrand > 0) {
                existing.setBrandId(resolvedBrand);
                changed = true;
            }
        }
        if (changed) {
            existing.setUpdatedAt(LocalDateTime.now());
            memberMapper.updateById(existing);
        }
    }

    /** 解析并校验入会登记门店：ALL 不限；BRAND 限本品牌门店；STORE/CUSTOM 限本店（未传默认本店第一个门店）；越权 40301。 */
    private Long resolveRegisterStoreId(UserContext actor, Long tenantId, Long reqStoreId) {
        long storeId = reqStoreId == null ? 0L : reqStoreId;
        if (actor == null) return storeId;
        String scope = actor.getDataScope();
        if ("ALL".equals(scope)) return storeId;
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (storeId <= 0 && actor.getStoreIds() != null && !actor.getStoreIds().isEmpty()) {
                storeId = actor.getStoreIds().get(0);
            }
            if (storeId > 0 && actor.getStoreIds() != null && actor.getStoreIds().contains(storeId)) return storeId;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if ("BRAND".equals(scope)) {
            if (storeId <= 0) return 0L;
            OrgStoreDTO store = orgLookup.findStore(storeId);
            if (store == null || !tenantId.equals(store.getTenantId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在");
            }
            if (actor.getBrandId() != null && actor.getBrandId().equals(store.getBrandId())) return storeId;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    private static String normalizeScene(String scene) {
        if (!StringUtils.hasText(scene)) return "REGISTER";
        String s = scene.trim().toUpperCase();
        if (!"REGISTER".equals(s) && !"OPEN_CARD".equals(s) && !"JOIN_MEMBER".equals(s)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "scene 仅支持 REGISTER/OPEN_CARD/JOIN_MEMBER");
        }
        return s;
    }

    private MemMember resolveInviter(Long tenantId, Long selfId, String selfInviteCode, String inviterCode) {
        if (!StringUtils.hasText(inviterCode)) return null;
        String code = inviterCode.trim();
        if (StringUtils.hasText(selfInviteCode) && selfInviteCode.equals(code)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能使用自己的邀请码");
        }
        List<MemMember> rows = memberMapper.selectList(new LambdaQueryWrapper<MemMember>()
                .eq(MemMember::getTenantId, tenantId)
                .eq(MemMember::getInviteCode, code)
                .last("LIMIT 1"));
        if (rows.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "邀请码无效");
        MemMember inviter = rows.get(0);
        if (selfId != null && selfId.equals(inviter.getId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能使用自己的邀请码");
        }
        return inviter;
    }

    /** 已存在会员入会补绑邀请人：已绑定过邀请人或邀请关系已存在时幂等跳过（返回 null，不重发 INVITE_REGISTER）。 */
    private MemMember bindExistingInvite(Long tenantId, MemMember member, String inviterCode) {
        if (!StringUtils.hasText(inviterCode)) return null;
        MemMember inviter = resolveInviter(tenantId, member.getId(), member.getInviteCode(), inviterCode);
        if (inviter == null) return null;
        if (member.getInviterId() != null && member.getInviterId() > 0) return null;
        Integer cnt = inviteMapper.selectCount(new LambdaQueryWrapper<MemInvite>()
                .eq(MemInvite::getTenantId, tenantId)
                .eq(MemInvite::getInviteeMemberId, member.getId()));
        if (cnt != null && cnt > 0) return null;
        member.setInviterId(inviter.getId());
        member.setUpdatedAt(LocalDateTime.now());
        memberMapper.updateById(member);
        insertInvite(tenantId, inviter.getId(), member.getId(), LocalDateTime.now());
        return inviter;
    }

    private void insertInvite(Long tenantId, Long inviterId, Long inviteeId, LocalDateTime now) {
        MemInvite inv = new MemInvite();
        inv.setTenantId(tenantId);
        inv.setInviterMemberId(inviterId);
        inv.setInviteeMemberId(inviteeId);
        inv.setStatus("REGISTERED");
        inv.setCreatedAt(now);
        inviteMapper.insert(inv);
    }

    /** 会员事件 bizKey 规则：REGISTER=REG-{id}、OPEN_CARD=CARD-{id}、JOIN_MEMBER=JOIN-{id}。 */
    static String memberBizKey(String scene, Long memberId) {
        switch (scene) {
            case "OPEN_CARD": return "CARD-" + memberId;
            case "JOIN_MEMBER": return "JOIN-" + memberId;
            default: return "REG-" + memberId;
        }
    }

    private void publishMemberEvent(MemMember m, String scene) {
        MemberEventMessage event = new MemberEventMessage();
        event.setTenantId(m.getTenantId());
        event.setMemberId(m.getId());
        event.setEventType(scene);
        event.setLevelNo(m.getTierNo() == null ? 1 : m.getTierNo());
        event.setStoreId(m.getRegisterStoreId());
        event.setTs(System.currentTimeMillis());
        event.setBizKey(memberBizKey(scene, m.getId()));
        eventPublisher.publish(event);
    }

    /** 邀请人奖励事件：奖励发给邀请人，bizKey=INVITE-{被邀会员 id}（同一被邀人只触发一次）。 */
    private void publishInviteEvent(MemMember inviter, MemMember invitee) {
        MemberEventMessage event = new MemberEventMessage();
        event.setTenantId(invitee.getTenantId());
        event.setMemberId(inviter.getId());
        event.setEventType("INVITE_REGISTER");
        event.setLevelNo(inviter.getTierNo() == null ? 1 : inviter.getTierNo());
        event.setStoreId(invitee.getRegisterStoreId());
        event.setTs(System.currentTimeMillis());
        event.setBizKey("INVITE-" + invitee.getId());
        eventPublisher.publish(event);
    }

    private String generateInviteCode(Long tenantId) {
        for (int i = 0; i < 5; i++) {
            String code = "M" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
            Integer count = memberMapper.selectCount(new LambdaQueryWrapper<MemMember>()
                    .eq(MemMember::getTenantId, tenantId).eq(MemMember::getInviteCode, code));
            if (count == null || count == 0) return code;
        }
        return "M" + System.currentTimeMillis() % 1000000;
    }

    private int requirePositivePoints(InternalDtos.InternalPointsReq req) {
        if (req == null || req.getTenantId() == null || req.getMemberId() == null
                || req.getPoints() == null || req.getPoints() <= 0 || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId/points(>0)/bizNo 不能为空");
        }
        return req.getPoints();
    }

    private MemPointLog findPointLog(Long tenantId, String bizNo, String bizType) {
        List<MemPointLog> rows = pointLogMapper.selectList(new LambdaQueryWrapper<MemPointLog>()
                .eq(MemPointLog::getTenantId, tenantId)
                .eq(MemPointLog::getBizNo, bizNo)
                .eq(MemPointLog::getBizType, bizType));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 前台会员访问校验：租户匹配 + 数据范围（ALL 全部 / BRAND 本品牌 / STORE|CUSTOM 本店），越权 40301。 */
    public MemMember requireAccessible(UserContext ctx, Long id) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        MemMember m = requireMember(ctx.getTenantId(), id);
        if (!inDataScope(ctx, m)) throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        return m;
    }

    private boolean inDataScope(UserContext ctx, MemMember m) {
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) return true;
        if ("BRAND".equals(scope)) {
            return ctx.getBrandId() != null && ctx.getBrandId().equals(m.getBrandId());
        }
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            return m.getRegisterStoreId() != null && ctx.getStoreIds() != null
                    && ctx.getStoreIds().contains(m.getRegisterStoreId());
        }
        return false;
    }

    private MemMember requireMember(Long tenantId, Long id) {
        if (tenantId == null || id == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/memberId 不能为空");
        MemMember m = memberMapper.selectById(id);
        if (m == null || !tenantId.equals(m.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
        }
        return m;
    }

    private MemberDtos.MemberVO toVO(MemMember m) {
        MemberDtos.MemberVO vo = new MemberDtos.MemberVO();
        BeanUtils.copyProperties(m, vo);
        return vo;
    }

    private MemberDtos.MemberBriefVO toBrief(MemMember m) {
        MemberDtos.MemberBriefVO vo = new MemberDtos.MemberBriefVO();
        BeanUtils.copyProperties(m, vo);
        return vo;
    }

    private MemberDtos.MemberDetailVO toDetail(MemMember m) {
        MemberDtos.MemberDetailVO vo = new MemberDtos.MemberDetailVO();
        BeanUtils.copyProperties(m, vo);
        List<MemMemberStats> stats = statsMapper.selectList(new LambdaQueryWrapper<MemMemberStats>()
                .eq(MemMemberStats::getTenantId, m.getTenantId())
                .eq(MemMemberStats::getMemberId, m.getId()));
        if (!stats.isEmpty()) vo.setStats(stats.get(0));
        List<MemMemberTag> links = memberTagMapper.selectList(new LambdaQueryWrapper<MemMemberTag>()
                .eq(MemMemberTag::getTenantId, m.getTenantId())
                .eq(MemMemberTag::getMemberId, m.getId()));
        List<MemTag> tags = new ArrayList<>();
        for (MemMemberTag link : links) {
            MemTag tag = tagMapper.selectById(link.getTagId());
            if (tag != null && m.getTenantId().equals(tag.getTenantId())) tags.add(tag);
        }
        vo.setTags(tags);
        // 详情暂未聚合优惠券数量（marketing）与最近订单（trade）
        return vo;
    }
}
