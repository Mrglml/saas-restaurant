package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeRedeemCode;
import com.restaurant.saas.trade.mapper.TradeRedeemCodeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;

/** 兑换码/核销码：积分商城兑换生成（bizNo 幂等），门店核销一码一次（UNUSED→USED 条件更新）。 */
@Service
public class RedeemCodeService {
    private static final Logger log = LoggerFactory.getLogger(RedeemCodeService.class);
    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TradeRedeemCodeMapper redeemCodeMapper;
    private final OrgLookupService orgLookup;

    public RedeemCodeService(TradeRedeemCodeMapper redeemCodeMapper, OrgLookupService orgLookup) {
        this.redeemCodeMapper = redeemCodeMapper;
        this.orgLookup = orgLookup;
    }

    /** 内部接口：积分商城兑换后生成核销码（按 tenant + bizType + bizNo 幂等）。 */
    public TradeApiDtos.RedeemCodeVO create(TradeApiDtos.RedeemCodeCreateReq req) {
        if (req == null || req.getTenantId() == null || !StringUtils.hasText(req.getBizType())
                || !StringUtils.hasText(req.getBizNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/bizType/bizNo 必填");
        }
        TradeRedeemCode existed = findByBiz(req.getTenantId(), req.getBizType(), req.getBizNo());
        if (existed != null) return toApiVO(existed);
        LocalDateTime now = LocalDateTime.now();
        for (int attempt = 0; attempt < 5; attempt++) {
            TradeRedeemCode rc = new TradeRedeemCode();
            rc.setTenantId(req.getTenantId());
            rc.setCode(randomCode());
            rc.setBizType(TradeSupport.truncate(req.getBizType(), 16));
            rc.setBizNo(TradeSupport.truncate(req.getBizNo(), 64));
            rc.setStoreId(req.getStoreId() == null ? 0L : req.getStoreId());
            rc.setMemberId(req.getMemberId() == null ? 0L : req.getMemberId());
            rc.setStatus("UNUSED");
            rc.setVerifyStoreId(0L);
            rc.setVerifyBy(0L);
            rc.setExpireTime(req.getExpireTime());
            rc.setCreatedAt(now);
            try {
                redeemCodeMapper.insert(rc);
                return toApiVO(rc);
            } catch (DuplicateKeyException dup) {
                TradeRedeemCode again = findByBiz(req.getTenantId(), req.getBizType(), req.getBizNo());
                if (again != null) return toApiVO(again);
                log.warn("核销码冲突，重试 attempt={}", attempt);
            }
        }
        throw new BizException(ErrorCode.INTERNAL_ERROR, "生成核销码失败，请重试");
    }

    /** 门店核销：{verifyStoreId}；条件更新 UNUSED→USED 且未过期。 */
    public TradeDtos.RedeemCodeVO verify(UserContext ctx, String code, TradeDtos.RedeemVerifyReq req) {
        if (!StringUtils.hasText(code)) throw new BizException(ErrorCode.BAD_REQUEST, "核销码必填");
        String c = code.trim();
        Long tenantId = ctx.getTenantId();
        long verifyStoreId = req == null || req.getVerifyStoreId() == null ? 0L : req.getVerifyStoreId();
        if (verifyStoreId > 0) {
            orgLookup.checkStoreAccess(ctx, verifyStoreId);
        }
        long verifyBy = ctx.getUserId() == null ? 0L : ctx.getUserId();
        int rows = redeemCodeMapper.verify(tenantId, c, verifyStoreId, verifyBy);
        if (rows == 0) {
            TradeRedeemCode rc = find(tenantId, c);
            if (rc == null) throw new BizException(ErrorCode.NOT_FOUND, "核销码不存在: " + c);
            if ("USED".equals(rc.getStatus())) {
                throw new BizException(ErrorCode.STATE_CHANGED, "核销码已使用（核销时间 "
                        + (rc.getVerifyTime() == null ? "-"
                        : rc.getVerifyTime().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))) + "）");
            }
            redeemCodeMapper.expireOne(tenantId, c);
            TradeRedeemCode latest = find(tenantId, c);
            if (latest != null && "EXPIRED".equals(latest.getStatus())) {
                throw new BizException(ErrorCode.STATE_CHANGED, "核销码已过期");
            }
            throw new BizException(ErrorCode.STATE_CHANGED, "核销码当前状态不可核销: "
                    + (latest == null ? rc.getStatus() : latest.getStatus()));
        }
        return toVO(find(tenantId, c));
    }

    private TradeRedeemCode find(Long tenantId, String code) {
        return redeemCodeMapper.selectList(new LambdaQueryWrapper<TradeRedeemCode>()
                        .eq(TradeRedeemCode::getTenantId, tenantId).eq(TradeRedeemCode::getCode, code)
                        .orderByDesc(TradeRedeemCode::getId).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    private TradeRedeemCode findByBiz(Long tenantId, String bizType, String bizNo) {
        List<TradeRedeemCode> list = redeemCodeMapper.selectList(new LambdaQueryWrapper<TradeRedeemCode>()
                .eq(TradeRedeemCode::getTenantId, tenantId)
                .eq(TradeRedeemCode::getBizType, bizType)
                .eq(TradeRedeemCode::getBizNo, bizNo)
                .orderByAsc(TradeRedeemCode::getId).last("LIMIT 1"));
        return list.isEmpty() ? null : list.get(0);
    }

    private String randomCode() {
        StringBuilder sb = new StringBuilder("RC");
        for (int i = 0; i < 10; i++) {
            sb.append(CHARS.charAt(RANDOM.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    private TradeApiDtos.RedeemCodeVO toApiVO(TradeRedeemCode rc) {
        TradeApiDtos.RedeemCodeVO vo = new TradeApiDtos.RedeemCodeVO();
        vo.setId(rc.getId());
        vo.setCode(rc.getCode());
        vo.setExpireTime(rc.getExpireTime());
        return vo;
    }

    private TradeDtos.RedeemCodeVO toVO(TradeRedeemCode rc) {
        TradeDtos.RedeemCodeVO vo = new TradeDtos.RedeemCodeVO();
        if (rc == null) return vo;
        vo.setId(rc.getId());
        vo.setCode(rc.getCode());
        vo.setBizType(rc.getBizType());
        vo.setBizNo(rc.getBizNo());
        vo.setStoreId(rc.getStoreId());
        vo.setMemberId(rc.getMemberId());
        vo.setStatus(rc.getStatus());
        vo.setVerifyStoreId(rc.getVerifyStoreId());
        vo.setVerifyBy(rc.getVerifyBy());
        vo.setVerifyTime(rc.getVerifyTime());
        vo.setExpireTime(rc.getExpireTime());
        vo.setCreatedAt(rc.getCreatedAt());
        return vo;
    }
}
