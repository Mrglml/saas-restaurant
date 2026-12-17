package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.MemberDtos;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMember;
import com.restaurant.saas.member.entity.MemSignIn;
import com.restaurant.saas.member.mapper.MemMemberMapper;
import com.restaurant.saas.member.mapper.MemSignInMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** 每日签到：按会员注册门店的生效规则 SIGN_IN.POINTS 发积分，连续签到天数递增，同日幂等。 */
@Service
public class SignInService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final MemSignInMapper signInMapper;
    private final MemMemberMapper memberMapper;
    private final MemberRuleService memberRuleService;
    private final MemberService memberService;
    private final MemberEventPublisher eventPublisher;

    public SignInService(MemSignInMapper signInMapper, MemMemberMapper memberMapper,
                         MemberRuleService memberRuleService, MemberService memberService,
                         MemberEventPublisher eventPublisher) {
        this.signInMapper = signInMapper;
        this.memberMapper = memberMapper;
        this.memberRuleService = memberRuleService;
        this.memberService = memberService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public MemberDtos.SignInVO signIn(UserContext ctx, Long memberId) {
        if (memberId == null) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 不能为空");
        MemMember member = memberMapper.selectById(memberId);
        if (member == null || !ctx.getTenantId().equals(member.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "会员不存在");
        }
        if (member.getStatus() == null || member.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用");
        }
        LocalDate today = LocalDate.now(ZONE);
        List<MemSignIn> todayRows = signInMapper.selectList(new LambdaQueryWrapper<MemSignIn>()
                .eq(MemSignIn::getMemberId, memberId).eq(MemSignIn::getSignDate, today));
        if (!todayRows.isEmpty()) return toVO(todayRows.get(0));

        int continuousDays = 1;
        List<MemSignIn> yesterday = signInMapper.selectList(new LambdaQueryWrapper<MemSignIn>()
                .eq(MemSignIn::getMemberId, memberId).eq(MemSignIn::getSignDate, today.minusDays(1)));
        if (!yesterday.isEmpty()) {
            continuousDays = (yesterday.get(0).getContinuousDays() == null ? 0 : yesterday.get(0).getContinuousDays()) + 1;
        }
        int points = 5;
        Long storeId = member.getRegisterStoreId() != null && member.getRegisterStoreId() > 0
                ? member.getRegisterStoreId() : null;
        Map<String, RuleDtos.RuleItemVO> rules = memberRuleService.effectiveForTenant(ctx.getTenantId(), storeId);
        RuleDtos.RuleItemVO item = rules.get(RuleValueValidator.SIGN_IN_POINTS);
        if (item != null && item.getValue() != null) {
            try {
                points = Integer.parseInt(item.getValue());
            } catch (NumberFormatException ignored) {
                points = 5;
            }
        }

        MemSignIn row = new MemSignIn();
        row.setTenantId(ctx.getTenantId());
        row.setMemberId(memberId);
        row.setSignDate(today);
        row.setContinuousDays(continuousDays);
        row.setPoints(points);
        row.setCreatedAt(LocalDateTime.now());
        signInMapper.insert(row);

        if (points > 0) {
            memberService.changePoints(ctx.getTenantId(), memberId, points, "SIGN_IN",
                    "SIGN-" + memberId + "-" + today.format(DAY), "每日签到");
        }
        // 触发 SIGN_IN 事件型发奖（事务提交后中继到营销，失败不影响签到）
        MemberEventMessage event = new MemberEventMessage();
        event.setTenantId(ctx.getTenantId());
        event.setMemberId(memberId);
        event.setEventType("SIGN_IN");
        event.setStoreId(storeId);
        event.setTs(System.currentTimeMillis());
        event.setBizKey("SIGNIN-" + memberId + "-" + today.format(DAY));
        eventPublisher.publish(event);
        return toVO(row);
    }

    private MemberDtos.SignInVO toVO(MemSignIn row) {
        MemberDtos.SignInVO vo = new MemberDtos.SignInVO();
        vo.setMemberId(row.getMemberId());
        vo.setSignDate(row.getSignDate());
        vo.setPoints(row.getPoints());
        vo.setContinuousDays(row.getContinuousDays());
        return vo;
    }
}
