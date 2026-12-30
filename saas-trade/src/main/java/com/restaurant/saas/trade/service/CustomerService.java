package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.CustomerDtos;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeDiningTable;
import com.restaurant.saas.trade.entity.TradeOrder;
import io.jsonwebtoken.ExpiredJwtException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * C 端扫码点餐编排：
 * 扫桌贴二维码 → 建立 C 会话（与后台 JWT 隔离的独立签名令牌）→ 看菜单 → （可选）手机号入会
 * → 试算 → 堂食下单（order_type=DINE_IN，快照桌台/人数/备注）→ 模拟支付 → 查单 / 取消。
 * 所有会话请求都会重新校验桌台存在、启用、二维码版本一致（重置二维码或停用桌台后旧会话立即失效）。
 */
@Service
public class CustomerService {
    private static final Logger log = LoggerFactory.getLogger(CustomerService.class);
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");

    private final DiningTableService tableService;
    private final OrgLookupService orgLookup;
    private final ProductFeignClient productFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final PayFeignClient payFeignClient;
    private final OrderService orderService;
    private final TradeCalcService calcService;
    private final TradeSupport support;
    private final String jwtSecret;
    private final long sessionTtlSeconds;
    private final CustomerLoginCodes loginCodes;
    private final boolean mockEnabled;

    public CustomerService(DiningTableService tableService, OrgLookupService orgLookup,
                           ProductFeignClient productFeignClient, MemberFeignClient memberFeignClient,
                           PayFeignClient payFeignClient, OrderService orderService,
                           TradeCalcService calcService, TradeSupport support,
                           @Value("${saas.jwt.secret}") String jwtSecret,
                           @Value("${saas.c.session-hours:12}") long sessionHours,
                           CustomerLoginCodes loginCodes,
                           @Value("${saas.pay.mock.enabled:${PAY_MOCK_ENABLED:false}}") boolean mockEnabled) {
        this.tableService = tableService;
        this.orgLookup = orgLookup;
        this.productFeignClient = productFeignClient;
        this.memberFeignClient = memberFeignClient;
        this.payFeignClient = payFeignClient;
        this.orderService = orderService;
        this.calcService = calcService;
        this.support = support;
        this.jwtSecret = jwtSecret;
        this.sessionTtlSeconds = Math.max(sessionHours, 1L) * 3600L;
        this.loginCodes = loginCodes;
        this.mockEnabled = mockEnabled;
    }

    // ===================== 扫码 / 会话 =====================

    /** 扫码：解析桌贴二维码 token → 签发 C 会话令牌；携带同桌旧令牌时沿用已入会会员身份。 */
    public CustomerDtos.SessionVO scan(String qrToken, String authHeader) {
        if (!StringUtils.hasText(qrToken)) throw new BizException(ErrorCode.BAD_REQUEST, "二维码无效");
        TradeDiningTable table = tableService.findByQrToken(qrToken);
        if (table == null) throw new BizException(ErrorCode.NOT_FOUND, "二维码无效，请重新扫描桌贴");
        assertTableEnabled(table);
        OrgStoreDTO store = orgLookup.requireStore(table.getTenantId(), table.getStoreId());
        if (store.getStatus() != null && store.getStatus() == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店已停用，暂不接待点餐");
        }
        long memberId = 0L;
        CustomerSession old = tryParseSession(authHeader);
        if (loginCodes.enabled() && old != null && table.getTenantId().equals(old.getTenantId())
                && table.getStoreId().equals(old.getStoreId())
                && table.getId().equals(old.getTableId())
                && table.getQrToken().equals(old.getQrToken())
                && old.getMemberId() != null && old.getMemberId() > 0) {
            MemberApiDtos.MemberBrief brief = fetchMember(table.getTenantId(), old.getMemberId());
            if (brief != null && brief.getStatus() != null && brief.getStatus() == 1) {
                memberId = brief.getId();
            }
        }
        CustomerSession session = new CustomerSession();
        session.setTenantId(table.getTenantId());
        session.setStoreId(table.getStoreId());
        session.setTableId(table.getId());
        session.setTableNo(table.getTableNo());
        session.setQrToken(table.getQrToken());
        session.setMemberId(memberId);
        session.setGid(UUID.randomUUID().toString().replace("-", ""));
        String token = CustomerTokenUtil.create(jwtSecret, sessionTtlSeconds, session);
        return buildSessionVO(session, store, token);
    }

    /** 当前会话信息（H5 刷新后恢复门店/桌台/会员展示）。 */
    public CustomerDtos.SessionVO me(String authHeader) {
        CustomerSession session = requireSession(authHeader);
        return buildSessionVO(session, null, null);
    }

    public void sendCode(String authHeader, CustomerDtos.MemberLoginReq req) {
        CustomerSession session = requireSession(authHeader);
        if (req == null || !StringUtils.hasText(req.getPhone()) || !PHONE.matcher(req.getPhone().trim()).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "手机号格式不正确");
        }
        loginCodes.send(session, req.getPhone().trim());
    }

    /** 手机号 + 验证码入会/登录（同一手机号幂等，已有会员只补全归属不覆盖已有品牌/门店），签发携带会员身份的会话令牌。 */
    public CustomerDtos.SessionVO memberLogin(String authHeader, CustomerDtos.MemberLoginReq req) {
        CustomerSession session = requireSession(authHeader);
        if (req == null || !StringUtils.hasText(req.getPhone()) || !PHONE.matcher(req.getPhone().trim()).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "手机号格式不正确");
        }
        loginCodes.verify(session, req.getPhone().trim(), req.getCode());
        MemberApiDtos.CustomerJoinReq jreq = new MemberApiDtos.CustomerJoinReq();
        jreq.setTenantId(session.getTenantId());
        jreq.setStoreId(session.getStoreId());
        jreq.setPhone(req.getPhone().trim());
        jreq.setName(req.getName());
        MemberApiDtos.MemberBrief brief;
        try {
            brief = memberFeignClient.customerJoin(jreq);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (brief == null || brief.getId() == null) {
            throw new BizException(ErrorCode.SERVICE_BUSY, "会员服务无响应，请稍后重试");
        }
        session.setMemberId(brief.getId());
        String token = CustomerTokenUtil.create(jwtSecret, sessionTtlSeconds, session);
        CustomerDtos.SessionVO vo = buildSessionVO(session, null, token);
        vo.setMember(toMemberInfo(brief));
        return vo;
    }

    // ===================== 菜单 / 试算 =====================

    public ProductApiDtos.MenuVO menu(String authHeader) {
        CustomerSession session = requireSession(authHeader);
        try {
            return productFeignClient.menu(session.getTenantId(), session.getStoreId());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
    }

    public TradeDtos.CalculateVO calculate(String authHeader, CustomerDtos.CalculateReq req) {
        CustomerSession session = requireSession(authHeader);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        TradeCalcService.validateItems(req.getItems());
        if (req.getUsePoints() != null && req.getUsePoints() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "usePoints 不能为负");
        }
        long memberId = session.getMemberId() == null ? 0L : session.getMemberId();
        boolean hasMember = memberId > 0;
        if (!hasMember) {
            if (req.getCouponInstanceId() != null && req.getCouponInstanceId() > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "游客不能使用优惠券，请先手机号入会");
            }
            if (req.getUsePoints() != null && req.getUsePoints() > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "游客不能使用积分，请先手机号入会");
            }
        }
        TradeDtos.CalculateReq creq = new TradeDtos.CalculateReq();
        creq.setDineIn(true);
        creq.setStoreId(session.getStoreId());
        creq.setMemberId(memberId);
        creq.setItems(req.getItems());
        creq.setCouponInstanceId(hasMember ? req.getCouponInstanceId() : null);
        creq.setUsePoints(hasMember && req.getUsePoints() != null ? req.getUsePoints() : 0);
        return calcService.calc(session.getTenantId(), creq, null).getVo();
    }

    // ===================== 下单 / 支付 / 查单 =====================

    public TradeDtos.OrderCreateVO createOrder(String authHeader, String idempotencyKey, CustomerDtos.OrderCreateReq req) {
        CustomerSession session = requireSession(authHeader);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        TradeDtos.OrderCreateReq creq = new TradeDtos.OrderCreateReq();
        creq.setStoreId(session.getStoreId());
        creq.setItems(req.getItems());
        creq.setCouponInstanceId(req.getCouponInstanceId());
        creq.setUsePoints(req.getUsePoints());
        creq.setCalcHash(req.getCalcHash());
        creq.setRemark(req.getRemark());
        OrderService.DineInMeta meta = new OrderService.DineInMeta(
                session.getTableId(), session.getTableNo(), req.getGuestCount(), req.getRemark());
        return orderService.createDineIn(session.getTenantId(), session.getStoreId(), session.getMemberId(),
                idempotencyKey, meta, creq);
    }

    /** C 端模拟支付：订单须为本会话桌台且未支付；已支付幂等返回当前订单。 */
    public TradeDtos.OrderVO payOrder(String authHeader, String orderNo) {
        CustomerSession session = requireSession(authHeader);
        TradeOrder o = requireOwnOrder(session, orderNo);
        if ("PAID".equals(o.getStatus()) || "COMPLETED".equals(o.getStatus())) {
            return orderService.detail(session.getTenantId(), o.getOrderNo());
        }
        if (!"CREATED".equals(o.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "订单当前状态不可支付: " + o.getStatus());
        }
        if (o.getExpireTime() != null && o.getExpireTime().isBefore(LocalDateTime.now())) {
            try {
                orderService.cancelDineIn(session.getTenantId(), o.getOrderNo(), "TIMEOUT");
            } catch (Exception e) {
                log.warn("C端支付前关闭超时订单失败 orderNo={} err={}", o.getOrderNo(), e.getMessage());
            }
            throw new BizException(ErrorCode.STATE_CHANGED, "订单已超时关闭，请重新下单");
        }
        if (!mockEnabled) throw new BizException(ErrorCode.FORBIDDEN, "模拟支付已关闭");
        PayApiDtos.MockPayReq preq = new PayApiDtos.MockPayReq();
        preq.setTenantId(session.getTenantId());
        preq.setAmount(TradeSupport.scale2(o.getPayableAmount()));
        try {
            payFeignClient.mockPay(support.payNoOf(o.getOrderNo()), preq);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        TradeDtos.OrderVO result = orderService.detail(session.getTenantId(), o.getOrderNo());
        if (!"PAID".equals(result.getStatus()) && !"COMPLETED".equals(result.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "未确认订单支付成功，请刷新订单");
        }
        return result;
    }

    public TradeDtos.OrderVO getOrder(String authHeader, String orderNo) {
        CustomerSession session = requireSession(authHeader);
        TradeOrder o = requireOwnOrder(session, orderNo);
        return orderService.detail(session.getTenantId(), o.getOrderNo());
    }

    public TradeDtos.OrderVO cancelOrder(String authHeader, String orderNo) {
        CustomerSession session = requireSession(authHeader);
        TradeOrder o = requireOwnOrder(session, orderNo);
        return orderService.cancelDineIn(session.getTenantId(), o.getOrderNo(), "CUSTOMER_CANCEL");
    }

    // ===================== 内部工具 =====================

    private CustomerDtos.SessionVO buildSessionVO(CustomerSession s, OrgStoreDTO knownStore, String token) {
        OrgStoreDTO store = knownStore == null
                ? orgLookup.requireStore(s.getTenantId(), s.getStoreId()) : knownStore;
        CustomerDtos.SessionVO vo = new CustomerDtos.SessionVO();
        vo.setTenantId(s.getTenantId());
        vo.setMockPayEnabled(mockEnabled);
        vo.setMemberLoginEnabled(loginCodes.enabled());
        vo.setDemoLogin(loginCodes.demo());
        vo.setStoreId(s.getStoreId());
        vo.setStoreName(store.getName());
        vo.setStoreAddress(store.getAddress());
        vo.setTableId(s.getTableId());
        vo.setTableNo(s.getTableNo());
        vo.setTableName(s.getTableNo());
        vo.setMemberId(s.getMemberId() == null ? 0L : s.getMemberId());
        TradeDiningTable table = tableService.requireTable(s.getTenantId(), s.getTableId());
        vo.setTableName(table.getName());
        vo.setCapacity(table.getCapacity());
        if (s.getMemberId() != null && s.getMemberId() > 0) {
            MemberApiDtos.MemberBrief brief = fetchMember(s.getTenantId(), s.getMemberId());
            if (brief != null) vo.setMember(toMemberInfo(brief));
        }
        vo.setSessionToken(token);
        vo.setExpiresIn(token == null ? null : sessionTtlSeconds);
        return vo;
    }

    private CustomerDtos.MemberInfo toMemberInfo(MemberApiDtos.MemberBrief b) {
        if (b == null) return null;
        CustomerDtos.MemberInfo info = new CustomerDtos.MemberInfo();
        info.setId(b.getId());
        info.setPhoneMask(b.getPhoneMask());
        info.setName(b.getName());
        info.setTierNo(b.getTierNo());
        info.setGrowth(b.getGrowth());
        info.setPoints(b.getPoints());
        info.setBalance(b.getBalance());
        return info;
    }

    private MemberApiDtos.MemberBrief fetchMember(Long tenantId, Long memberId) {
        try {
            MemberApiDtos.MemberBrief b = memberFeignClient.getMember(memberId, tenantId);
            if (b == null || b.getId() == null || b.getStatus() == null || b.getStatus() != 1) return null;
            return b;
        } catch (Exception e) {
            log.warn("查询会员失败 memberId={} err={}", memberId, e.getMessage());
            return null;
        }
    }

    private void assertTableEnabled(TradeDiningTable table) {
        if (table.getStatus() == null || table.getStatus() != 1) {
            throw new BizException(ErrorCode.FORBIDDEN, "该桌台已停用，请联系服务员");
        }
    }

    private CustomerSession tryParseSession(String authHeader) {
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) return null;
        try {
            return CustomerTokenUtil.parse(jwtSecret, authHeader.substring(7).trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** 校验 C 会话令牌 + 桌台仍然启用 + 二维码版本一致（重置二维码/停用/删除桌台后旧令牌失效）。 */
    private CustomerSession requireSession(String authHeader) {
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请重新扫码进入点餐");
        }
        String token = authHeader.substring(7).trim();
        if (token.isEmpty()) throw new BizException(ErrorCode.UNAUTHORIZED, "请重新扫码进入点餐");
        CustomerSession s;
        try {
            s = CustomerTokenUtil.parse(jwtSecret, token);
        } catch (ExpiredJwtException e) {
            throw new BizException(ErrorCode.TOKEN_EXPIRED, "点餐会话已过期，请重新扫码");
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "点餐会话无效，请重新扫码");
        }
        TradeDiningTable table;
        try {
            table = tableService.requireTable(s.getTenantId(), s.getTableId());
        } catch (BizException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "桌台已变更，请重新扫码");
        }
        if (!s.getStoreId().equals(table.getStoreId()) || !s.getQrToken().equals(table.getQrToken())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "二维码已失效，请重新扫码");
        }
        assertTableEnabled(table);
        if (!loginCodes.enabled() && s.getMemberId() != null && s.getMemberId() > 0) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "会员登录已关闭，请重新扫码");
        }
        s.setTableNo(table.getTableNo());
        return s;
    }

    private TradeOrder requireOwnOrder(CustomerSession session, String orderNo) {
        if (!StringUtils.hasText(orderNo)) throw new BizException(ErrorCode.BAD_REQUEST, "orderNo 必填");
        TradeOrder o = support.requireOrderByNo(session.getTenantId(), orderNo.trim());
        if (!session.getStoreId().equals(o.getStoreId())
                || !"DINE_IN".equals(o.getOrderType())
                || o.getTableId() == null || !o.getTableId().equals(session.getTableId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "订单不属于当前桌台");
        }
        long orderMember = o.getMemberId() == null ? 0L : o.getMemberId();
        long sessionMember = session.getMemberId() == null ? 0L : session.getMemberId();
        if (orderMember > 0 && orderMember != sessionMember) {
            throw new BizException(ErrorCode.FORBIDDEN, "订单不属于当前会员");
        }
        return o;
    }
}
