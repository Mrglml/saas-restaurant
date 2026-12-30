package com.restaurant.saas.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.annotation.Value;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.pay.dto.PayDtos;
import com.restaurant.saas.pay.entity.PayNotifyLog;
import com.restaurant.saas.pay.entity.PayPayment;
import com.restaurant.saas.pay.entity.PayRefund;
import com.restaurant.saas.pay.mapper.PayNotifyLogMapper;
import com.restaurant.saas.pay.mapper.PayPaymentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 支付单 / 模拟渠道回调 / 退款（模拟）。
 * 回调：验金额 → 条件更新 INIT→SUCCESS（幂等）→ 业务通知（ORDER→trade orderPaid；TOPUP→marketing topup/settle）→ 写回调日志。
 */
@Service
public class PayService {
    private static final Logger log = LoggerFactory.getLogger(PayService.class);
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final AtomicInteger PAY_SEQ = new AtomicInteger(new Random().nextInt(9000) + 1000);
    private static final AtomicInteger REFUND_SEQ = new AtomicInteger(new Random().nextInt(9000) + 1000);

    private final PayPaymentMapper paymentMapper;
    private final RefundLedger ledger;
    @Value("${saas.pay.mock.enabled:${PAY_MOCK_ENABLED:false}}")
    private boolean mockEnabled;
    private final PayNotifyLogMapper notifyLogMapper;
    private final TradeFeignClient tradeFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final OrgFeignClient orgFeignClient;

    public PayService(PayPaymentMapper paymentMapper, RefundLedger ledger, PayNotifyLogMapper notifyLogMapper,
                      TradeFeignClient tradeFeignClient, MarketingFeignClient marketingFeignClient,
                      MemberFeignClient memberFeignClient, OrgFeignClient orgFeignClient) {
        this.paymentMapper = paymentMapper;
        this.ledger = ledger;
        this.notifyLogMapper = notifyLogMapper;
        this.tradeFeignClient = tradeFeignClient;
        this.marketingFeignClient = marketingFeignClient;
        this.memberFeignClient = memberFeignClient;
        this.orgFeignClient = orgFeignClient;
    }

    public static String nextPayNo() {
        int seq = PAY_SEQ.updateAndGet(v -> v >= 9999 ? 1 : v + 1);
        return "PT" + LocalDateTime.now().format(NO_FMT) + String.format("%04d", seq);
    }

    static String nextRefundNo() {
        int seq = REFUND_SEQ.updateAndGet(v -> v >= 9999 ? 1 : v + 1);
        return "R" + LocalDateTime.now().format(NO_FMT) + String.format("%04d", seq);
    }

    private static BigDecimal scale2(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    // ===================== 支付单 =====================

    /**
     * 对外充值支付单创建（/api/pay/payments）：在幂等返回前完成数据范围与会员校验。
     * - storeId 非 0：ALL 不限；BRAND 校验门店归属本品牌；STORE/CUSTOM 校验 storeIds 包含；越权 40301；
     * - memberId：必须存在且启用（不存在 40401、停用 40001），且在操作人会员范围内（越权 40301）。
     */
    public PayApiDtos.PaymentVO createTopupPayment(UserContext ctx, PayApiDtos.PaymentCreateReq req) {
        if (ctx == null || ctx.getTenantId() == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        req.setTenantId(ctx.getTenantId());
        Long memberId = req.getMemberId();
        if (memberId == null || memberId <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 必填");
        Long storeId = req.getStoreId() == null ? 0L : req.getStoreId();
        if (storeId < 0) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 非法");
        if (storeId > 0) assertStoreScope(ctx, storeId);
        assertTopupMember(ctx, memberId);
        return createPayment(req);
    }

    private void assertStoreScope(UserContext ctx, Long storeId) {
        String scope = ctx.getDataScope();
        if (scope == null) throw new BizException(ErrorCode.FORBIDDEN, "门店超出数据范围");
        if ("ALL".equals(scope)) return;
        if ("BRAND".equals(scope)) {
            OrgStoreDTO store;
            try {
                store = orgFeignClient.getStore(storeId);
            } catch (Exception e) {
                throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
            }
            if (store == null || !ctx.getTenantId().equals(store.getTenantId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在: " + storeId);
            }
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(store.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "门店超出数据范围");
        }
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return;
            throw new BizException(ErrorCode.FORBIDDEN, "门店超出数据范围");
        }
        throw new BizException(ErrorCode.FORBIDDEN, "门店超出数据范围");
    }

    private void assertTopupMember(UserContext ctx, Long memberId) {
        MemberApiDtos.MemberBrief m;
        try {
            m = memberFeignClient.getMember(memberId, ctx.getTenantId());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (m == null || m.getId() == null) throw new BizException(ErrorCode.NOT_FOUND, "会员不存在: " + memberId);
        if (m.getStatus() != null && m.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用: " + memberId);
        }
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) return;
        if (scope == null) throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        List<Long> allowed;
        try {
            if ("BRAND".equals(scope)) {
                if (ctx.getBrandId() == null) throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, 5000);
            } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
                if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) {
                    throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
                }
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), 5000);
            } else {
                throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (allowed == null || !allowed.contains(memberId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        }
    }

    /** 建支付单（幂等：同 tenant + payNo 直接返回已有单）。trade 下单 / 充值共用。 */
    public PayApiDtos.PaymentVO createPayment(PayApiDtos.PaymentCreateReq req) {
        return createPayment(req, "INIT");
    }

    private PayApiDtos.PaymentVO createPayment(PayApiDtos.PaymentCreateReq req, String initialStatus) {
        if (req == null || req.getTenantId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        }
        if (!StringUtils.hasText(req.getBizType())) req.setBizType("ORDER");
        if (!"ORDER".equals(req.getBizType()) && !"TOPUP".equals(req.getBizType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "bizType 仅支持 ORDER/TOPUP");
        }
        if (!StringUtils.hasText(req.getBizNo())) throw new BizException(ErrorCode.BAD_REQUEST, "bizNo 必填");
        if (req.getAmount() == null || req.getAmount().signum() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "amount 不能为负");
        }
        if (!StringUtils.hasText(req.getPayNo())) req.setPayNo(nextPayNo());
        String payNo = req.getPayNo().trim();
        if (payNo.length() > 32) throw new BizException(ErrorCode.BAD_REQUEST, "payNo 长度不能超过 32");
        PayPayment existed = find(req.getTenantId(), payNo);
        if (existed != null) return replayPayment(existed, req);
        LocalDateTime now = LocalDateTime.now();
        PayPayment p = new PayPayment();
        p.setTenantId(req.getTenantId());
        p.setPayNo(payNo);
        p.setBizType(req.getBizType());
        p.setBizNo(truncate(req.getBizNo(), 64));
        p.setStoreId(req.getStoreId() == null ? 0L : req.getStoreId());
        p.setMemberId(req.getMemberId() == null ? 0L : req.getMemberId());
        p.setAmount(scale2(req.getAmount()));
        p.setChannel("MOCK");
        p.setStatus(initialStatus);
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        try {
            paymentMapper.insert(p);
        } catch (DuplicateKeyException e) {
            PayPayment other = find(req.getTenantId(), payNo);
            if (other != null) return replayPayment(other, req);
            throw e;
        }
        return toVO(p);
    }

    private PayApiDtos.PaymentVO replayPayment(PayPayment p, PayApiDtos.PaymentCreateReq req) {
        if (!p.getBizType().equals(req.getBizType()) || !p.getBizNo().equals(truncate(req.getBizNo(), 64))
                || p.getAmount().compareTo(scale2(req.getAmount())) != 0
                || !p.getStoreId().equals(req.getStoreId() == null ? 0L : req.getStoreId())
                || !p.getMemberId().equals(req.getMemberId() == null ? 0L : req.getMemberId())) {
            throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "支付单号与原业务不一致");
        }
        return toVO(p);
    }

    public PayApiDtos.PaymentVO getPayment(UserContext ctx, String payNo) {
        if (!StringUtils.hasText(payNo)) throw new BizException(ErrorCode.BAD_REQUEST, "payNo 必填");
        PayPayment p = find(ctx.getTenantId(), payNo.trim());
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + payNo);
        checkAccess(ctx, p);
        return toVO(p);
    }

    private void checkAccess(UserContext ctx, PayPayment p) {
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) return;
        if ("STORE".equals(scope) || "CUSTOM".equals(scope) || "BRAND".equals(scope)) {
            if (p.getStoreId() != null && p.getStoreId() > 0) {
                assertStoreScope(ctx, p.getStoreId());
            } else if ("TOPUP".equals(p.getBizType()) && p.getMemberId() != null && p.getMemberId() > 0) {
                assertTopupMember(ctx, p.getMemberId());
            } else {
                throw new BizException(ErrorCode.FORBIDDEN, "无法确认支付单归属");
            }
            return;
        }
        if ("MEMBER".equals(scope) && ctx.getUserId() != null && ctx.getUserId().equals(p.getMemberId())) {
            return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    // ===================== 模拟渠道回调（白名单） =====================

    /** 模拟回调前的支付单归属校验：未登录 40101；不存在/跨租户 40401；超出数据范围 40301。 */
    public void assertNotifyAccess(UserContext ctx, String payNo) {
        if (!StringUtils.hasText(payNo)) return;
        PayPayment p = find(ctx.getTenantId(), payNo.trim());
        if (p == null) return; // 由 mockNotify 统一返回 40401
        checkAccess(ctx, p);
    }

    private void moveBalance(PayPayment p, String type, String number, BigDecimal delta) {
        MemberApiDtos.BalanceReq r = new MemberApiDtos.BalanceReq();
        r.setTenantId(p.getTenantId());
        r.setMemberId(p.getMemberId());
        r.setBizType(type);
        r.setBizNo(number);
        r.setAmount(delta);
        r.setRemark("门店 "+p.getStoreId()+" · 订单 "+p.getBizNo());
        MemberApiDtos.BalanceResult result;
        try { result = memberFeignClient.balanceAdd(r); }
        catch (Exception e) { throw FeignErrorUtil.toBiz(e); }
        if (result == null || !p.getMemberId().equals(result.getMemberId()))
            throw new BizException(ErrorCode.SERVICE_BUSY,"余额变动待确认，请用原单重试");
    }

    public PayDtos.NotifyVO balancePay(UserContext ctx, PayDtos.NotifyReq req) {
        if (req == null || !StringUtils.hasText(req.getPayNo()) || req.getAmount()==null)
            throw new BizException(ErrorCode.BAD_REQUEST,"请确认支付单与金额");
        PayPayment p = find(ctx.getTenantId(),req.getPayNo().trim());
        if (p==null) throw new BizException(ErrorCode.NOT_FOUND,"支付单不存在");
        checkAccess(ctx,p);
        if (!"ORDER".equals(p.getBizType()) || p.getMemberId()==null || p.getMemberId()<=0
                || p.getAmount().signum()<=0 || p.getAmount().compareTo(req.getAmount())!=0)
            throw new BizException(ErrorCode.BAD_REQUEST,"仅支持已绑定会员且金额一致的消费订单");
        if ("MOCK".equals(p.getChannel()) && "INIT".equals(p.getStatus())) {
            // 门店已按订单校验；会员按租户共享，不扩大会员通讯录读取范围。
            MemberApiDtos.MemberBrief member = memberFeignClient.getMember(p.getMemberId(),p.getTenantId());
            if (member==null || !p.getMemberId().equals(member.getId()) || !Integer.valueOf(1).equals(member.getStatus())
                    || member.getPhoneMask()==null || req.getPhoneTail()==null || !req.getPhoneTail().matches("[0-9]{4}")
                    || !member.getPhoneMask().endsWith(req.getPhoneTail()))
                throw new BizException(ErrorCode.BAD_REQUEST,"会员不可用或手机号后四位不符");
            paymentMapper.claimBalance(p.getId());
        }
        boolean changed = ledger.debit(p, x -> moveBalance(x,"ORDER_PAY",x.getPayNo(),x.getAmount().negate()));
        p = find(ctx.getTenantId(),p.getPayNo());
        if (!"SUCCESS".equals(p.getStatus()) || !"BALANCE".equals(p.getChannel()))
            throw new BizException(ErrorCode.BAD_REQUEST,"扣款未成功，请核对会员状态及可用余额");
        req.setSuccess(true);
        PayDtos.NotifyVO vo = doNotify(ctx.getTenantId(),req,true);
        vo.setChanged(changed);
        return vo;
    }

    private void reverseClosed(PayPayment p) {
        if ("BALANCE".equals(p.getChannel())) {
            PayApiDtos.RefundReq req = new PayApiDtos.RefundReq();
            req.setTenantId(p.getTenantId());
            req.setPayNo(p.getPayNo());
            req.setAmount(p.getAmount());
            req.setRequestId("closed-"+p.getPayNo());
            req.setReason("关单退回");
            refund(req);
        }
        ledger.reverseClosed(p);
    }

    public PayDtos.NotifyVO mockNotify(PayDtos.NotifyReq req) {
        UserContext ctx = UserContextHolder.require();
        if (req == null || !StringUtils.hasText(req.getPayNo()) || req.getAmount() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "payNo/amount 必填");
        }
        PayPayment p = find(ctx.getTenantId(), req.getPayNo().trim());
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + req.getPayNo());
        checkAccess(ctx, p);
        return doNotify(ctx.getTenantId(), req);
    }

    /**
     * C 端扫码点餐内部模拟支付（渠道直接成功）：仅由 trade 内部接口调用。
     * 按租户 + 支付单号定位，金额必须与支付单一致；支付成功通知 trade orderPaid 与后台 mockNotify 同一链路。
     */
    public PayApiDtos.PaymentVO mockPay(Long tenantId, String payNo, BigDecimal amount) {
        if (tenantId == null || !StringUtils.hasText(payNo) || amount == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/payNo/amount 必填");
        }
        PayDtos.NotifyReq req = new PayDtos.NotifyReq();
        req.setPayNo(payNo.trim());
        req.setAmount(amount);
        req.setSuccess(true);
        doNotify(tenantId, req);
        PayPayment latest = find(tenantId, payNo.trim());
        if (latest == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + payNo);
        return toVO(latest);
    }

    /** 回调核心（渠道无关）：验金额 → 条件更新状态 → 业务通知 → 写回调日志。 */
    private PayDtos.NotifyVO doNotify(Long tenantId, PayDtos.NotifyReq req) {
        return doNotify(tenantId,req,false);
    }

    private PayDtos.NotifyVO doNotify(Long tenantId, PayDtos.NotifyReq req, boolean balance) {
        if (!balance && !mockEnabled) throw new BizException(ErrorCode.FORBIDDEN,"模拟支付已关闭");
        if (req == null || !StringUtils.hasText(req.getPayNo()) || req.getAmount() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "payNo/amount 必填");
        }
        PayPayment p = find(tenantId, req.getPayNo().trim());
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + req.getPayNo());
        if (balance != "BALANCE".equals(p.getChannel()))
            throw new BizException(ErrorCode.STATE_CHANGED,"请沿用原支付渠道");
        boolean success = req.getSuccess() == null || req.getSuccess();
        boolean revertableTopup = false;
        try {
            if (scale2(req.getAmount()).compareTo(scale2(p.getAmount())) != 0) {
                throw new BizException(ErrorCode.PAY_AMOUNT_MISMATCH, "回调金额 " + scale2(req.getAmount()).toPlainString()
                        + " 与支付单金额 " + scale2(p.getAmount()).toPlainString() + " 不一致");
            }
            if (!success) {
                boolean changed = false;
                if ("INIT".equals(p.getStatus())) {
                    int rows = paymentMapper.markFailed(p.getTenantId(), p.getPayNo());
                    changed = rows > 0;
                    p = find(p.getTenantId(), p.getPayNo());
                } else if (!"FAILED".equals(p.getStatus())) {
                    throw new BizException(ErrorCode.STATE_CHANGED, "支付单当前状态不可置为失败: " + p.getStatus());
                }
                String result = changed ? "FAILED" : "FAILED_IDEMPOTENT";
                writeLog(p, req, result);
                PayDtos.NotifyVO vo = baseVO(p);
                vo.setChanged(changed);
                vo.setBizResult(result);
                return vo;
            }

            boolean changed = false;
            if ("SUCCESS".equals(p.getStatus())) {
                changed = false;
            } else if ("INIT".equals(p.getStatus())) {
                int rows = paymentMapper.markSuccess(p.getTenantId(), p.getPayNo(), scale2(req.getAmount()), LocalDateTime.now());
                p = find(p.getTenantId(), p.getPayNo());
                if (rows == 0 && !"SUCCESS".equals(p.getStatus())) {
                    throw new BizException(ErrorCode.STATE_CHANGED, "支付单状态已变化: " + p.getStatus());
                }
                changed = rows > 0;
                // 充值结算与「支付成功」解耦：本次刚置 SUCCESS 且结算失败时回置 INIT，避免悬挂
                revertableTopup = changed && "TOPUP".equals(p.getBizType());
            } else {
                throw new BizException(ErrorCode.STATE_CHANGED, "支付单当前状态不可支付: " + p.getStatus());
            }

            // 业务通知（幂等：重复回调也重推；trade orderPaid 条件更新、marketing topup settle 按 bizNo 幂等）
            PayDtos.NotifyVO vo = baseVO(p);
            vo.setChanged(changed);
            if ("ORDER".equals(p.getBizType())) {
                TradeApiDtos.PaidReq preq = new TradeApiDtos.PaidReq();
                preq.setTenantId(p.getTenantId());
                preq.setPayNo(p.getPayNo());
                preq.setAmount(scale2(req.getAmount()));
                TradeApiDtos.PaidResp pr;
                try {
                    pr = tradeFeignClient.orderPaid(p.getBizNo(), preq);
                } catch (Exception e) {
                    throw FeignErrorUtil.toBiz(e);
                }
                if (pr != null && "CLOSED".equals(pr.getStatus())) {
                    reverseClosed(p);
                    throw new BizException(ErrorCode.STATE_CHANGED, "订单已关闭，收款已退回");
                }
                if (pr == null || !("PAID".equals(pr.getStatus()) || "COMPLETED".equals(pr.getStatus())
                        || "REFUNDING".equals(pr.getStatus()) || "REFUNDED".equals(pr.getStatus()))) {
                    throw new BizException(ErrorCode.SERVICE_BUSY, "订单付款状态尚未确认");
                }
                vo.setOrderPaidChanged(pr.getChanged());
                vo.setBizResult("ORDER:" + pr.getStatus());
            } else if ("TOPUP".equals(p.getBizType())) {
                MarketingApiDtos.TopupSettleReq sreq = new MarketingApiDtos.TopupSettleReq();
                sreq.setTenantId(p.getTenantId());
                sreq.setMemberId(p.getMemberId());
                sreq.setPayNo(p.getPayNo());
                sreq.setAmount(scale2(req.getAmount()));
                sreq.setStoreId(p.getStoreId());
                sreq.setBrandId(0L);
                MarketingApiDtos.TopupSettleResp sr;
                try {
                    sr = marketingFeignClient.settleTopup(sreq);
                } catch (Exception e) {
                    throw FeignErrorUtil.toBiz(e);
                }
                if (sr != null) {
                    vo.setGiftAmount(sr.getGiftAmount());
                    vo.setGiftPoints(sr.getGiftPoints());
                    vo.setBalance(sr.getBalance());
                    vo.setCouponInstanceIds(sr.getCouponInstanceIds());
                    vo.setBizResult("TOPUP:gift=" + (sr.getGiftAmount() == null ? "0.00" : sr.getGiftAmount().toPlainString())
                            + ",points=" + (sr.getGiftPoints() == null ? 0 : sr.getGiftPoints()));
                } else {
                    vo.setBizResult("TOPUP:NULL");
                }
            } else {
                vo.setBizResult("NO_BIZ:" + p.getBizType());
            }
            writeLog(p, req, vo.getBizResult());
            return vo;
        } catch (RuntimeException e) {
            if (revertableTopup) {
                try {
                    paymentMapper.revertSuccess(p.getTenantId(), p.getPayNo());
                    p = find(p.getTenantId(), p.getPayNo());
                } catch (Exception re) {
                    log.error("充值结算失败回滚支付单状态失败 payNo={}", p.getPayNo(), re);
                }
            }
            writeLog(p, req, "ERROR:" + e.getMessage());
            throw e;
        }
    }

    // ===================== 关闭 / 退款 =====================

    /** 普通关单仅关闭 INIT。订单已关闭时还需阻止迟到的建单请求，并冲正竞态中的成功支付。 */
    public PayApiDtos.PaymentVO closePayment(String payNo, PayApiDtos.PaymentCreateReq req) {
        if (!StringUtils.hasText(payNo)) throw new BizException(ErrorCode.BAD_REQUEST, "payNo 必填");
        Long tenantId = req == null ? null : req.getTenantId();
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        PayPayment p = find(tenantId, payNo.trim());
        if (p == null && Boolean.TRUE.equals(req.getOrderClosed()) && "ORDER".equals(req.getBizType())) {
            // 直接插入 CLOSED，与并发建单共用唯一键。若建单先写入，继续按实际状态关单。
            req.setPayNo(payNo.trim());
            createPayment(req, "CLOSED");
            p = find(tenantId, payNo.trim());
        }
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + payNo);
        if (Boolean.TRUE.equals(req.getOrderClosed()) && (!"ORDER".equals(p.getBizType())
                || !p.getBizNo().equals(req.getBizNo()))) {
            throw new BizException(ErrorCode.STATE_CHANGED, "关单业务号不匹配");
        }
        if ("INIT".equals(p.getStatus())) {
            paymentMapper.markClosed(tenantId, p.getPayNo());
            p = find(tenantId, p.getPayNo());
        }
        if (Boolean.TRUE.equals(req.getOrderClosed()) && "SUCCESS".equals(p.getStatus())) {
            reverseClosed(p);
            p = find(tenantId, payNo.trim());
        }
        return toVO(p);
    }

    /**
     * 对外退款入口（/api/pay/refunds）：需登录并按支付单归属校验数据范围。
     * 订单类支付单（bizType=ORDER）不允许绕过订单状态机直接退款，须走 /api/trade/orders/{orderNo}/refund。
     */
    public PayApiDtos.RefundVO refund(UserContext ctx, PayApiDtos.RefundReq req) {
        if (ctx == null || ctx.getTenantId() == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        if (req == null || !StringUtils.hasText(req.getPayNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "payNo 必填");
        }
        PayPayment p = find(ctx.getTenantId(), req.getPayNo().trim());
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + req.getPayNo());
        checkAccess(ctx, p);
        if ("ORDER".equalsIgnoreCase(p.getBizType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "订单退款请调用 /api/trade/orders/{orderNo}/refund");
        }
        req.setTenantId(ctx.getTenantId());
        req.setPayNo(p.getPayNo());
        return refund(req);
    }

    /** 内部接口（供 trade 订单退款编排通过 Feign 调用）：模拟退款，校验已支付且累计退款不超支付金额；TOPUP 先完成会员侧冲正再置退款单 SUCCESS。 */
    public PayApiDtos.RefundVO refund(PayApiDtos.RefundReq req) {
        if (req == null || req.getTenantId() == null || !StringUtils.hasText(req.getPayNo())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/payNo 必填");
        }
        PayPayment p = find(req.getTenantId(), req.getPayNo().trim());
        if (p == null) throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在: " + req.getPayNo());
        if (!"SUCCESS".equals(p.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "支付单未支付成功，无法退款: " + p.getStatus());
        }
        BigDecimal payAmount = scale2(p.getAmount());
        BigDecimal amount = req.getAmount() == null ? payAmount : scale2(req.getAmount());
        if (amount.signum() <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "退款金额必须大于 0");
        String key = StringUtils.hasText(req.getRequestId()) ? req.getRequestId().trim() : java.util.UUID.randomUUID().toString();
        if (!key.matches("[a-zA-Z0-9._:-]{1,64}")) throw new BizException(ErrorCode.BAD_REQUEST, "退款请求号格式错误");
        LocalDateTime now = LocalDateTime.now();
        PayRefund r = new PayRefund();
        r.setTenantId(p.getTenantId());
        r.setRefundNo(nextRefundNo());
        r.setPayNo(p.getPayNo());
        r.setBizNo(StringUtils.hasText(req.getBizNo()) ? truncate(req.getBizNo(), 64) : p.getBizNo());
        r.setAmount(amount);
        r.setStatus("INIT");
        r.setReason(truncate(req.getReason() == null ? "" : req.getReason().trim(), 128));
        r.setCreatedAt(now);
        r.setRequestId(key);
        BigDecimal total = ledger.reserve(r);
        if (!"SUCCESS".equals(r.getStatus()) && "BALANCE".equals(p.getChannel())) {
            try {
                moveBalance(p,"ORDER_REFUND",r.getRefundNo(),amount);
            } catch (BizException e) {
                ledger.finish(r,"INIT");
                throw new BizException(ErrorCode.SERVICE_BUSY,"余额退款待确认，请使用原请求号重试");
            }
            ledger.finish(r,"SUCCESS");
        } else if (!"SUCCESS".equals(r.getStatus())) {
            MarketingApiDtos.TopupRevokeReq vr = new MarketingApiDtos.TopupRevokeReq();
            vr.setTenantId(p.getTenantId());
            vr.setMemberId(p.getMemberId());
            vr.setPayNo(p.getPayNo());
            vr.setRefundNo(r.getRefundNo());
            vr.setRefundAmount(amount);
            vr.setPayAmount(payAmount);
            vr.setFullRefund(total.compareTo(payAmount) == 0);
            try {
                MarketingApiDtos.TopupRevokeResp resp = marketingFeignClient.revokeTopup(vr);
                if (resp == null) throw new BizException(ErrorCode.SERVICE_BUSY, "充值冲正未返回结果");
            } catch (Exception e) {
                BizException failure = FeignErrorUtil.toBiz(e);
                // 明确拒绝才释放额度。未知结果保留原退款号，营销侧按退款号去重。
                ledger.finish(r, failure.getCode() == ErrorCode.BAD_REQUEST.getCode() ? "FAILED" : "INIT");
                throw failure;
            }
            ledger.finish(r, "SUCCESS");
        }
        PayApiDtos.RefundVO vo = new PayApiDtos.RefundVO();
        vo.setRefundNo(r.getRefundNo());
        vo.setStatus("SUCCESS");
        vo.setAmount(amount);
        return vo;
    }

    // ===================== 内部工具 =====================

    private PayPayment find(Long tenantId, String payNo) {
        return paymentMapper.selectList(new LambdaQueryWrapper<PayPayment>()
                        .eq(PayPayment::getTenantId, tenantId).eq(PayPayment::getPayNo, payNo)
                        .orderByDesc(PayPayment::getId).last("LIMIT 1"))
                .stream().findFirst().orElse(null);
    }

    private PayDtos.NotifyVO baseVO(PayPayment p) {
        PayDtos.NotifyVO vo = new PayDtos.NotifyVO();
        vo.setPayNo(p.getPayNo());
        vo.setStatus(p.getStatus());
        vo.setBizType(p.getBizType());
        vo.setBizNo(p.getBizNo());
        vo.setAmount(p.getAmount());
        vo.setTenantId(p.getTenantId());
        vo.setStoreId(p.getStoreId());
        vo.setMemberId(p.getMemberId());
        vo.setNotifyTime(p.getNotifyTime());
        return vo;
    }

    private void writeLog(PayPayment p, PayDtos.NotifyReq req, String result) {
        try {
            PayNotifyLog l = new PayNotifyLog();
            l.setTenantId(p.getTenantId());
            l.setPayNo(p.getPayNo());
            l.setChannel(p.getChannel());
            l.setRawBody(truncate(JsonUtil.toJson(req), 1024));
            l.setVerified(1);
            l.setProcessResult(truncate(result == null ? "" : result, 128));
            l.setCreatedAt(LocalDateTime.now());
            notifyLogMapper.insert(l);
        } catch (Exception e) {
            log.warn("写回调日志失败 payNo={} err={}", p.getPayNo(), e.getMessage());
        }
    }

    private PayApiDtos.PaymentVO toVO(PayPayment p) {
        PayApiDtos.PaymentVO vo = new PayApiDtos.PaymentVO();
        vo.setId(p.getId());
        vo.setPayNo(p.getPayNo());
        vo.setBizType(p.getBizType());
        vo.setBizNo(p.getBizNo());
        vo.setAmount(p.getAmount());
        vo.setStatus(p.getStatus());
        vo.setTenantId(p.getTenantId());
        vo.setStoreId(p.getStoreId());
        vo.setMemberId(p.getMemberId());
        vo.setChannel(p.getChannel());
        vo.setNotifyTime(p.getNotifyTime());
        vo.setCreatedAt(p.getCreatedAt());
        return vo;
    }
}
