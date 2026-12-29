package com.restaurant.saas.trade.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.service.GroupBuyService;
import com.restaurant.saas.trade.service.OrderService;
import com.restaurant.saas.trade.service.RedeemCodeService;
import com.restaurant.saas.trade.service.SeckillOrderService;
import com.restaurant.saas.trade.service.TradeStatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 交易对外接口（/api/trade/**，经网关鉴权并注入 X-User-* 头）。 */
@RestController
@RequestMapping("/api/trade")
public class TradeController {

    private final OrderService orderService;
    private final SeckillOrderService seckillOrderService;
    private final GroupBuyService groupBuyService;
    private final RedeemCodeService redeemCodeService;
    private final TradeStatsService statsService;

    public TradeController(OrderService orderService, SeckillOrderService seckillOrderService,
                           GroupBuyService groupBuyService, RedeemCodeService redeemCodeService,
                           TradeStatsService statsService) {
        this.orderService = orderService;
        this.seckillOrderService = seckillOrderService;
        this.groupBuyService = groupBuyService;
        this.redeemCodeService = redeemCodeService;
        this.statsService = statsService;
    }

    /** 订单统计（数据报表）：按当前用户数据范围聚合。 */
    @GetMapping("/stats/orders")
@RequiresPermission("trade:stats:read")
    public R<TradeDtos.OrderStatsVO> orderStats() {
        return R.ok(statsService.stats(UserContextHolder.require()));
    }

    @GetMapping("/stats/products")
    @RequiresPermission("trade:stats:read")
    public R<java.util.List<java.util.Map<String,Object>>> productSales(@RequestParam(defaultValue = "7") int days) {
        return R.ok(statsService.productSales(UserContextHolder.require(), days));
    }

    @PostMapping("/calculate")
@RequiresPermission("trade:calculate:use")
    public R<TradeDtos.CalculateVO> calculate(@RequestBody TradeDtos.CalculateReq req) {
        return R.ok(orderService.calculate(UserContextHolder.require(), req));
    }

    @PostMapping("/orders")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.OrderCreateVO> create(@RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                             @RequestBody TradeDtos.OrderCreateReq req) {
        return R.ok(orderService.create(UserContextHolder.require(), idempotencyKey, req));
    }

    @GetMapping("/orders")
@RequiresPermission("trade:order:list")
    public R<PageResult<TradeDtos.OrderSummaryVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                        @RequestParam(defaultValue = "10") long pageSize,
                                                        @RequestParam(required = false) String status,
                                                        @RequestParam(required = false) String orderType,
                                                        @RequestParam(required = false) Long memberId,
                                                        @RequestParam(required = false) Long storeId) {
        return R.ok(orderService.page(UserContextHolder.require(), pageNum, pageSize, status, orderType, memberId, storeId));
    }

    @GetMapping("/orders/{orderNo}")
@RequiresPermission("trade:order:list")
    public R<TradeDtos.OrderVO> get(@PathVariable("orderNo") String orderNo) {
        return R.ok(orderService.get(UserContextHolder.require(), orderNo));
    }

    @PostMapping("/orders/{orderNo}/cancel")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.OrderVO> cancel(@PathVariable("orderNo") String orderNo,
                                       @RequestBody(required = false) TradeDtos.CancelReq req) {
        return R.ok(orderService.cancel(UserContextHolder.require(), orderNo, req == null ? null : req.getReason()));
    }

    /** 完成订单（PAID → COMPLETED，堂食出餐/结单）。 */
    @PostMapping("/orders/{orderNo}/complete")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.OrderVO> complete(@PathVariable("orderNo") String orderNo) {
        return R.ok(orderService.complete(UserContextHolder.require(), orderNo));
    }

    @PostMapping("/orders/{orderNo}/refund")
@RequiresPermission("trade:order:refund")
    public R<TradeDtos.RefundResultVO> refund(@PathVariable("orderNo") String orderNo,
                                              @RequestBody(required = false) TradeDtos.RefundReq req) {
        if (req != null && req.getAmount() != null && !org.springframework.util.StringUtils.hasText(req.getRequestId())) {
            throw new com.restaurant.saas.common.exception.BizException(
                    com.restaurant.saas.common.result.ErrorCode.BAD_REQUEST, "部分退款必须提供唯一请求号 requestId");
        }
        return R.ok(orderService.refund(UserContextHolder.require(), orderNo, req));
    }

    @PostMapping("/orders/{orderNo}/review")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.ReviewVO> review(@PathVariable("orderNo") String orderNo,
                                        @RequestBody TradeDtos.ReviewReq req) {
        return R.ok(orderService.review(UserContextHolder.require(), orderNo, req));
    }

    @PostMapping("/seckill-orders")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.SeckillOrderVO> seckillOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody TradeDtos.SeckillOrderReq req) {
        return R.ok(seckillOrderService.seckillOrder(UserContextHolder.require(), idempotencyKey, req));
    }

    @PostMapping("/group-buy/groups")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.GroupBuyGroupVO> createGroup(@RequestBody TradeDtos.GroupBuyCreateReq req) {
        return R.ok(groupBuyService.createGroup(UserContextHolder.require(), req));
    }

    @PostMapping("/group-buy/groups/{id}/join")
@RequiresPermission("trade:order:write")
    public R<TradeDtos.GroupBuyGroupVO> joinGroup(@PathVariable("id") Long id,
                                                  @RequestBody(required = false) TradeDtos.GroupBuyJoinReq req) {
        return R.ok(groupBuyService.joinGroup(UserContextHolder.require(), id, req));
    }

    @GetMapping("/group-buy/groups/{id}")
@RequiresPermission("trade:order:list")
    public R<TradeDtos.GroupBuyGroupVO> getGroup(@PathVariable("id") Long id) {
        return R.ok(groupBuyService.getGroup(UserContextHolder.require(), id));
    }

    @PostMapping("/redeem-codes/{code}/verify")
@RequiresPermission("trade:order:verify")
    public R<TradeDtos.RedeemCodeVO> verifyRedeemCode(@PathVariable("code") String code,
                                                      @RequestBody(required = false) TradeDtos.RedeemVerifyReq req) {
        return R.ok(redeemCodeService.verify(UserContextHolder.require(), code, req));
    }
}
