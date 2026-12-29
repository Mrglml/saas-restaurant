package com.restaurant.saas.api.member;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.insight.InsightApiDtos;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** marketing / trade / pay 调用 saas-member 的内部接口。 */
@FeignClient(name = "saas-member", url = "${saas.member.url:http://localhost:8105}", path = "/internal/member")
public interface MemberFeignClient {

    @GetMapping("/rules/effective")
    MemberApiDtos.EffectiveRules effectiveRules(@RequestParam("tenantId") Long tenantId,
                                                @RequestParam(value = "storeId", required = false) Long storeId);

    @GetMapping("/members/{id}")
    MemberApiDtos.MemberBrief getMember(@PathVariable("id") Long id,
                                        @RequestParam("tenantId") Long tenantId);

    /** C 端扫码点餐手机号入会（JOIN_MEMBER 幂等，归属门店=当前扫码门店）。 */
    @PostMapping("/c/join")
    MemberApiDtos.MemberBrief customerJoin(@RequestBody MemberApiDtos.CustomerJoinReq req);

    /** ids 用英文逗号分隔。 */
    @GetMapping("/members/batch")
    List<MemberApiDtos.MemberBrief> batchMembers(@RequestParam("tenantId") Long tenantId,
                                                 @RequestParam("ids") String ids);

    @GetMapping("/members/ids")
    List<Long> allMemberIds(@RequestParam("tenantId") Long tenantId,
                            @RequestParam(value = "limit", defaultValue = "1000") Integer limit);

    /** 按数据范围取会员 ID（storeIds 非空按注册门店；brandId 非空按品牌；均可选，供营销收敛券实例/发券对象）。 */
    @GetMapping("/members/scope-ids")
    List<Long> memberIdsByScope(@RequestParam("tenantId") Long tenantId,
                                @RequestParam(value = "brandId", required = false) Long brandId,
                                @RequestParam(value = "storeIds", required = false) List<Long> storeIds,
                                @RequestParam(value = "limit", defaultValue = "5000") Integer limit);

    @PostMapping("/rewards/base/revoke")
    void revokeBaseRewards(@RequestBody MarketingApiDtos.RevokeReq req);

    @PostMapping("/points/check")
    MemberApiDtos.PointsCheckResult pointsCheck(@RequestBody MemberApiDtos.PointsReq req);

    @PostMapping("/points/deduct")
    MemberApiDtos.PointsResult pointsDeduct(@RequestBody MemberApiDtos.PointsReq req);

    @PostMapping("/points/release")
    MemberApiDtos.PointsResult pointsRelease(@RequestBody MemberApiDtos.PointsReq req);

    @PostMapping("/points/add")
    MemberApiDtos.PointsResult pointsAdd(@RequestBody MemberApiDtos.PointsReq req);

    @PostMapping("/points/refund")
    MemberApiDtos.PointsResult pointsRefund(@RequestBody MemberApiDtos.PointsReq req);

    @PostMapping("/points/change")
    MemberApiDtos.PointsResult pointsChange(@RequestBody MemberApiDtos.PointsChangeReq req);

    @PostMapping("/growth/add")
    MemberApiDtos.GrowthResult growthAdd(@RequestBody MemberApiDtos.GrowthReq req);

    /** 成长值变动（退款追回奖励：delta 负值扣减，幂等 bizNo）。 */
    @PostMapping("/growth/change")
    MemberApiDtos.GrowthResult growthChange(@RequestBody MemberApiDtos.GrowthChangeReq req);

    @PostMapping("/balance/add")
    MemberApiDtos.BalanceResult balanceAdd(@RequestBody MemberApiDtos.BalanceReq req);

    /** 充值结算实际到账口径（本金/赠金/赠积分），充值退款冲正前查询。 */
    @GetMapping("/topup/settlement")
    MemberApiDtos.TopupSettlement topupSettlement(@RequestParam("tenantId") Long tenantId,
                                                  @RequestParam("memberId") Long memberId,
                                                  @RequestParam("payNo") String payNo);

    @PostMapping("/segments/preview")
    MemberApiDtos.SegmentPreviewResult segmentPreview(@RequestBody MemberApiDtos.SegmentPreviewReq req);

    @GetMapping("/segments/{id}/members")
    MemberApiDtos.SegmentMembers segmentMembers(@PathVariable("id") Long id,
                                                @RequestParam("tenantId") Long tenantId,
                                                @RequestParam(value = "page", defaultValue = "1") int page,
                                                @RequestParam(value = "size", defaultValue = "100") int size);

    /** 内部创建分群并刷新成员快照（refresh 默认 true）。 */
    @PostMapping("/segments")
    MemberApiDtos.SegmentCreateResult createSegment(@RequestBody MemberApiDtos.SegmentCreateReq req);

    @PostMapping("/segments/{id}/refresh")
    Integer refreshSegment(@PathVariable("id") Long id, @RequestParam("tenantId") Long tenantId);

    /** 经营洞察：会员健康度（总量/新增/沉睡/从未消费），按数据范围收敛。 */
    @GetMapping("/insight/health")
    InsightApiDtos.MemberHealth insightHealth(@RequestParam("tenantId") Long tenantId,
                                              @RequestParam("from") String from,
                                              @RequestParam("to") String to,
                                              @RequestParam("dataScope") String dataScope,
                                              @RequestParam(value = "brandId", required = false) Long brandId,
                                              @RequestParam(value = "storeIds", required = false) List<Long> storeIds,
                                              @RequestParam(value = "dormantDays", defaultValue = "30") Integer dormantDays);
}
