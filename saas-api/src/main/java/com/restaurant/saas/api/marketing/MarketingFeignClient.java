package com.restaurant.saas.api.marketing;

import com.restaurant.saas.api.insight.InsightApiDtos;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** trade / pay 调用 saas-marketing 的内部接口。 */
@FeignClient(name = "saas-marketing", url = "${saas.marketing.url:http://localhost:8107}", path = "/internal/marketing")
public interface MarketingFeignClient {

    @PostMapping("/calculate")
    MarketingApiDtos.CalculateResp calculate(@RequestBody MarketingApiDtos.CalculateReq req);

    @PostMapping("/coupons/lock")
    MarketingApiDtos.CouponOpResp lockCoupon(@RequestBody MarketingApiDtos.CouponOpReq req);

    @PostMapping("/coupons/release")
    MarketingApiDtos.CouponOpResp releaseCoupon(@RequestBody MarketingApiDtos.CouponOpReq req);

    @PostMapping("/coupons/use")
    MarketingApiDtos.CouponOpResp useCoupon(@RequestBody MarketingApiDtos.CouponOpReq req);

    @PostMapping("/coupons/grant")
    MarketingApiDtos.GrantResp grantCoupon(@RequestBody MarketingApiDtos.GrantReq req);

    @PostMapping("/rewards/dispatch")
    MarketingApiDtos.DispatchResp dispatchRewards(@RequestBody MarketingApiDtos.DispatchReq req);

    @PostMapping("/topup/settle")
    MarketingApiDtos.TopupSettleResp settleTopup(@RequestBody MarketingApiDtos.TopupSettleReq req);

    /** 充值退款冲正（本金/赠金/赠积分/未使用赠券；refundNo 幂等）。 */
    @PostMapping("/topup/revoke")
    MarketingApiDtos.TopupRevokeResp revokeTopup(@RequestBody MarketingApiDtos.TopupRevokeReq req);

    @PostMapping("/seckill/reserve")
    MarketingApiDtos.SeckillResp reserveSeckill(@RequestBody MarketingApiDtos.SeckillReq req);

    @PostMapping("/seckill/release")
    void releaseSeckill(@RequestBody MarketingApiDtos.SeckillReleaseReq req);

    @GetMapping("/activities/{id}/snapshot")
    MarketingApiDtos.ActivitySnapshot activitySnapshot(@PathVariable("id") Long id,
                                                        @RequestParam("tenantId") Long tenantId);

    @GetMapping("/members/{memberId}/coupons")
    MarketingApiDtos.MemberCouponsResp memberCoupons(@PathVariable("memberId") Long memberId,
                                                    @RequestParam("tenantId") Long tenantId,
                                                    @RequestParam(value = "status", required = false) String status,
                                                    @RequestParam(value = "limit", defaultValue = "20") Integer limit);

    /** 退款追回活动奖励（积分/成长值按累计退款比例追回，幂等：orderNo+refundNo）。 */
    @PostMapping("/rewards/revoke")
    MarketingApiDtos.RevokeResp revokeRewards(@RequestBody MarketingApiDtos.RevokeReq req);

    /** 经营洞察：券效果（发放/核销/核销率，含等长上一周期环比基线），按数据范围收敛。 */
    @GetMapping("/insight/coupon-effect")
    InsightApiDtos.CouponEffect insightCouponEffect(@RequestParam("tenantId") Long tenantId,
                                                    @RequestParam("from") String from,
                                                    @RequestParam("to") String to,
                                                    @RequestParam("dataScope") String dataScope,
                                                    @RequestParam(value = "brandId", required = false) Long brandId,
                                                    @RequestParam(value = "storeIds", required = false) List<Long> storeIds);

    /** 经营参谋 → 营销 Agent 执行闭环（内部接口 /internal/marketing/ai/agent/run）。 */
    @PostMapping("/ai/agent/run")
    MarketingApiDtos.AgentRunInternalResp insightAgentRun(@RequestBody MarketingApiDtos.AgentRunInternalReq req);
}
