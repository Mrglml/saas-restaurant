package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CampaignDtos;
import com.restaurant.saas.marketing.dto.CouponDtos;
import com.restaurant.saas.marketing.entity.MktActivityJoin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 精准营销 Campaign 执行集成测试（CI 临时 MySQL 实例 + Flyway + MyBatis-Plus，Mock 会员分群 Feign）：
 * 活动创建/更新/分页、圈人预览（segmentId / ruleJson）、分批发券（发券/跳过已持券/配额与限领失败/多张）、
 * ruleJson 校验、停用过期拦截、分群分页拉取与异常归一、执行明细分页与状态筛选。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "logging.level.root=WARN"
})
@MockitoSettings(strictness = Strictness.LENIENT)
class CampaignServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Long TENANT = 1L;
    private static final String FIXED_RULE = "{\"couponType\":\"FIXED\",\"thresholdAmount\":50.00,\"discountAmount\":10.00,"
            + "\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":30,\"perMemberLimit\":%d}";

    @Autowired
    private CampaignService campaignService;
    @Autowired
    private CouponService couponService;
    @Autowired
    private ActivityService activityService;
    @Autowired
    private MarketingCache cache;
    @Autowired
    private JdbcTemplate jdbc;
    @MockBean
    private MemberFeignClient memberFeignClient;
    @MockBean
    private com.restaurant.saas.api.org.OrgFeignClient orgFeignClient;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM mkt_points_exchange");
        jdbc.update("DELETE FROM mkt_reward_record");
        jdbc.update("DELETE FROM mkt_coupon_transfer_log");
        jdbc.update("DELETE FROM mkt_coupon_grant_log");
        jdbc.update("DELETE FROM mkt_coupon_instance");
        jdbc.update("DELETE FROM mkt_activity_join");
        jdbc.update("DELETE FROM mkt_activity_sku");
        jdbc.update("DELETE FROM mkt_activity_item");
        jdbc.update("DELETE FROM mkt_activity");
        cache.evictTenant(1L);
        cache.evictTenant(2L);
    }

    // ===================== 工具 =====================

    private UserContext ctx(Long tenantId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(9001L);
        c.setDataScope("ALL");
        return c;
    }

    private JsonNode json(String s) {
        try {
            return MAPPER.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String couponRule(int perMemberLimit) {
        return String.format(FIXED_RULE, perMemberLimit);
    }

    /** 创建并启用券模板（perMemberLimit / quotaTotal）。 */
    private Long enabledTemplate(int perMemberLimit, int quotaTotal) {
        CouponDtos.CouponTemplateReq r = new CouponDtos.CouponTemplateReq();
        r.setName("满50减10券");
        r.setRuleJson(json(couponRule(perMemberLimit)));
        r.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        r.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        r.setQuotaTotal(quotaTotal);
        ActivityDtos.ActivityVO vo = couponService.createTemplate(ctx(TENANT), r);
        couponService.updateTemplateStatus(ctx(TENANT), vo.getId(), "ENABLED");
        return vo.getId();
    }

    private ActivityDtos.ActivityVO createCampaign(String name, String ruleJson) {
        ActivityDtos.ActivityReq req = new ActivityDtos.ActivityReq();
        req.setName(name);
        req.setRuleJson(json(ruleJson));
        req.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        req.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        return campaignService.create(ctx(TENANT), req);
    }

    private Long createEnabledCampaign(String name, String ruleJson) {
        Long id = createCampaign(name, ruleJson).getId();
        activityService.updateStatus(ctx(TENANT), id, "ENABLED");
        return id;
    }

    private String rule(Long segmentId, Long couponActivityId, Integer qty, Boolean skipGranted) {
        StringBuilder sb = new StringBuilder("{");
        if (segmentId != null) sb.append("\"segmentId\":").append(segmentId).append(',');
        if (couponActivityId != null) sb.append("\"couponActivityId\":").append(couponActivityId).append(',');
        if (qty != null) sb.append("\"qty\":").append(qty).append(',');
        if (skipGranted != null) sb.append("\"skipGranted\":").append(skipGranted).append(',');
        if (sb.charAt(sb.length() - 1) == ',') sb.deleteCharAt(sb.length() - 1);
        sb.append('}');
        return sb.toString();
    }

    private MemberApiDtos.SegmentMembers seg(Long... ids) {
        MemberApiDtos.SegmentMembers m = new MemberApiDtos.SegmentMembers();
        m.setTotal(ids.length);
        m.setMemberIds(new ArrayList<>(Arrays.asList(ids)));
        return m;
    }

    private void mockSegment(Long segmentId, Long... ids) {
        when(memberFeignClient.segmentMembers(eq(segmentId), eq(TENANT), anyInt(), anyInt()))
                .thenAnswer(inv -> {
                    int page = inv.getArgument(2);
                    return page == 1 ? seg(ids) : seg();
                });
    }

    private List<Map<String, Object>> joins(Long campaignId) {
        return jdbc.queryForList("SELECT * FROM mkt_activity_join WHERE activity_id = ? ORDER BY id", campaignId);
    }

    private Map<String, Object> joinOf(Long campaignId, Long memberId) {
        return jdbc.queryForMap("SELECT * FROM mkt_activity_join WHERE activity_id = ? AND member_id = ? ORDER BY id DESC LIMIT 1",
                campaignId, memberId);
    }

    private int instanceCount() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance", Integer.class);
        return c == null ? 0 : c;
    }

    private int instanceCountOf(Long memberId) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM mkt_coupon_instance WHERE member_id = ?", Integer.class, memberId);
        return c == null ? 0 : c;
    }

    private int quotaUsed(Long templateId) {
        Integer c = jdbc.queryForObject("SELECT quota_used FROM mkt_activity WHERE id = ?", Integer.class, templateId);
        return c == null ? 0 : c;
    }

    private static String str(Map<String, Object> row, String col) {
        Object v = row.get(col);
        return v == null ? "" : v.toString();
    }

    private static long num(Map<String, Object> row, String col) {
        Object v = row.get(col);
        return v == null ? 0L : ((Number) v).longValue();
    }

    // ===================== 活动 CRUD / 分页 =====================

    @Test
    @DisplayName("创建/查询/更新/分页只认 COUPON_DIRECTED：强制类型、DRAFT 落库、非精准营销 40001、跨租户 40401")
    void createGetUpdatePageAndGuards() {
        Long tplId = enabledTemplate(5, 10);
        ActivityDtos.ActivityVO vo = createCampaign("双十二定向发券", rule(11L, tplId, 1, true));
        assertThat(vo.getActivityType()).isEqualTo("COUPON_DIRECTED");
        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(String.valueOf(vo.getRuleJson())).contains("\"segmentId\":11").contains("\"couponActivityId\":" + tplId);
        Long cid = vo.getId();

        // get
        ActivityDtos.ActivityVO got = campaignService.get(ctx(TENANT), cid);
        assertThat(got.getName()).isEqualTo("双十二定向发券");

        // page 只返回精准营销（已有一个 COUPON 模板活动，不应出现）
        PageResult<ActivityDtos.ActivityVO> page = campaignService.page(ctx(TENANT), 1, 10, null);
        assertThat(page.getTotal()).isEqualTo(1);
        assertThat(page.getList()).extracting(ActivityDtos.ActivityVO::getId).containsExactly(cid);
        assertThat(campaignService.page(ctx(TENANT), 1, 10, "DRAFT").getTotal()).isEqualTo(1);
        assertThat(campaignService.page(ctx(TENANT), 1, 10, "ENABLED").getTotal()).isZero();

        // 非精准营销活动走 campaign 接口 → 40001
        BizException e1 = catchThrowableOfType(() -> campaignService.get(ctx(TENANT), tplId), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("不是精准营销活动");
        ActivityDtos.ActivityReq upd = new ActivityDtos.ActivityReq();
        upd.setName("改名");
        BizException e2 = catchThrowableOfType(() -> campaignService.update(ctx(TENANT), tplId, upd), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 更新名称
        ActivityDtos.ActivityVO renamed = campaignService.update(ctx(TENANT), cid, upd);
        assertThat(renamed.getName()).isEqualTo("改名");
        assertThat(campaignService.get(ctx(TENANT), cid).getName()).isEqualTo("改名");

        // 跨租户不可见
        BizException e3 = catchThrowableOfType(() -> campaignService.get(ctx(2L), cid), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        BizException e4 = catchThrowableOfType(() -> campaignService.execute(ctx(2L), cid), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("创建校验：缺 segmentId/condition、缺 couponActivityId、券模板必填且须为本租户 COUPON；只给 condition 可创建")
    void createValidation() {
        Long tplId = enabledTemplate(5, 10);

        // 同时缺 segmentId 与 condition
        BizException e1 = catchThrowableOfType(() -> createCampaign("缺圈人", "{\"couponActivityId\":" + tplId + "}"), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("segmentId 与 condition 至少填一个");

        // 缺 couponActivityId
        BizException e2 = catchThrowableOfType(() -> createCampaign("缺券模板", "{\"segmentId\":11}"), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e2.getMessage()).contains("couponActivityId 必填");

        // couponActivityId 不存在 / 非 COUPON（指向另一场精准营销）
        BizException e3 = catchThrowableOfType(() -> createCampaign("坏券模板", rule(11L, 99999L, 1, true)), BizException.class);
        assertThat(e3.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e3.getMessage()).contains("定向券模板 必须是本租户 type=COUPON 的活动");

        Long otherCampaign = createCampaign("另一场", rule(11L, tplId, 1, true)).getId();
        BizException e4 = catchThrowableOfType(() -> createCampaign("引用非券活动", rule(11L, otherCampaign, 1, true)), BizException.class);
        assertThat(e4.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 只给 condition（不填 segmentId）允许创建（执行时再拦截 segmentId）
        ActivityDtos.ActivityVO condOnly = createCampaign("仅条件",
                "{\"couponActivityId\":" + tplId + ",\"condition\":{\"op\":\"and\",\"rules\":[]}}");
        assertThat(String.valueOf(condOnly.getRuleJson())).contains("\"condition\"");
    }

    // ===================== 圈人预览 =====================

    @Test
    @DisplayName("圈人预览：segmentId 与 ruleJson 都转发会员分群预览，透传租户并回填人数")
    void previewBySegmentAndRuleJson() {
        when(memberFeignClient.segmentPreview(any())).thenAnswer(inv -> {
            MemberApiDtos.SegmentPreviewReq r = inv.getArgument(0);
            MemberApiDtos.SegmentPreviewResult res = new MemberApiDtos.SegmentPreviewResult();
            res.setCount(r.getSegmentId() != null ? 7 : 3);
            return res;
        });

        CampaignDtos.PreviewReq bySeg = new CampaignDtos.PreviewReq();
        bySeg.setSegmentId(11L);
        CampaignDtos.PreviewVO vo1 = campaignService.preview(ctx(TENANT), bySeg);
        assertThat(vo1.getCount()).isEqualTo(7L);
        assertThat(vo1.getExists()).isTrue();

        CampaignDtos.PreviewReq byRule = new CampaignDtos.PreviewReq();
        byRule.setRuleJson(json("{\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":2}]}"));
        CampaignDtos.PreviewVO vo2 = campaignService.preview(ctx(TENANT), byRule);
        assertThat(vo2.getCount()).isEqualTo(3L);
        assertThat(vo2.getExists()).isTrue();

        ArgumentCaptor<MemberApiDtos.SegmentPreviewReq> captor = ArgumentCaptor.forClass(MemberApiDtos.SegmentPreviewReq.class);
        verify(memberFeignClient, times(2)).segmentPreview(captor.capture());
        assertThat(captor.getAllValues().get(0).getTenantId()).isEqualTo(TENANT);
        assertThat(captor.getAllValues().get(0).getSegmentId()).isEqualTo(11L);
        assertThat(captor.getAllValues().get(1).getTenantId()).isEqualTo(TENANT);
        assertThat(captor.getAllValues().get(1).getRuleJson()).isNotNull();
        assertThat(captor.getAllValues().get(1).getRuleJson().toString()).contains("\"field\":\"level\"");
    }

    @Test
    @DisplayName("圈人预览异常：分群不存在 40401 归为 0/不存在；空结果归 0；参数缺失 40001 透传；会员异常 50301；BAD_REQUEST 透传")
    void previewEdgeCases() {
        // 参数缺失
        BizException e0 = catchThrowableOfType(() -> campaignService.preview(ctx(TENANT), null), BizException.class);
        assertThat(e0.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e0.getMessage()).contains("segmentId 与 ruleJson 至少传一个");
        BizException e0b = catchThrowableOfType(() -> campaignService.preview(ctx(TENANT), new CampaignDtos.PreviewReq()), BizException.class);
        assertThat(e0b.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // 返回 null / count 为 null → 0 人、存在
        CampaignDtos.PreviewReq req = new CampaignDtos.PreviewReq();
        req.setSegmentId(11L);
        when(memberFeignClient.segmentPreview(any())).thenReturn(null);
        CampaignDtos.PreviewVO voNull = campaignService.preview(ctx(TENANT), req);
        assertThat(voNull.getCount()).isZero();
        assertThat(voNull.getExists()).isTrue();

        MemberApiDtos.SegmentPreviewResult empty = new MemberApiDtos.SegmentPreviewResult();
        doReturn(empty).when(memberFeignClient).segmentPreview(any());
        CampaignDtos.PreviewVO voEmpty = campaignService.preview(ctx(TENANT), req);
        assertThat(voEmpty.getCount()).isZero();
        assertThat(voEmpty.getExists()).isTrue();

        // 分群不存在（BizException 40401）→ count=0, exists=false
        doThrow(new BizException(ErrorCode.NOT_FOUND, "分群不存在")).when(memberFeignClient).segmentPreview(any());
        CampaignDtos.PreviewVO voNotFound = campaignService.preview(ctx(TENANT), req);
        assertThat(voNotFound.getCount()).isZero();
        assertThat(voNotFound.getExists()).isFalse();

        // 参数非法（BizException 40001）透传
        doThrow(new BizException(ErrorCode.BAD_REQUEST, "规则非法")).when(memberFeignClient).segmentPreview(any());
        BizException eBad = catchThrowableOfType(() -> campaignService.preview(ctx(TENANT), req), BizException.class);
        assertThat(eBad.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eBad.getMessage()).isEqualTo("规则非法");

        // 非 BizException（会员服务异常）→ 50301
        doThrow(new RuntimeException("member down")).when(memberFeignClient).segmentPreview(any());
        BizException eDown = catchThrowableOfType(() -> campaignService.preview(ctx(TENANT), req), BizException.class);
        assertThat(eDown.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(eDown.getMessage()).isEqualTo("依赖服务不可用，请稍后重试");
    }

    // ===================== 执行发券 =====================

    @Test
    @DisplayName("执行精准营销：逐会员发券并写 SENT 明细，共用批次号 CMP{活动id}-时间戳，券为 CAMPAIGN 发放且配额累加")
    void executeSendsCouponsAndWritesJoinDetails() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("定向发券", rule(11L, tplId, 1, true));
        mockSegment(11L, 501L, 502L);

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);

        assertThat(vo.getActivityId()).isEqualTo(cid);
        assertThat(vo.getTotal()).isEqualTo(2);
        assertThat(vo.getSent()).isEqualTo(2);
        assertThat(vo.getSkipped()).isZero();
        assertThat(vo.getFailed()).isZero();

        List<Map<String, Object>> joins = joins(cid);
        assertThat(joins).hasSize(2);
        String batchNo = str(joins.get(0), "BIZ_NO");
        // 批次号 CMP{id}-{yyyyMMddHHmmssSSS}-{4位随机}，同秒重复执行也不冲突
        assertThat(batchNo).startsWith("CMP" + cid + "-").hasSize(("CMP" + cid + "-").length() + 22)
                .matches("CMP" + cid + "-\\d{17}-[0-9a-f]{4}");
        assertThat(str(joins.get(1), "BIZ_NO")).isEqualTo(batchNo);
        for (Map<String, Object> j : joins) {
            assertThat(str(j, "STATUS")).isEqualTo("SENT");
            assertThat(str(j, "REASON")).isEmpty();
            assertThat(num(j, "COUPON_INSTANCE_ID")).isPositive();
        }
        assertThat(num(joins.get(0), "MEMBER_ID")).isEqualTo(501L);
        assertThat(num(joins.get(1), "MEMBER_ID")).isEqualTo(502L);

        List<Map<String, Object>> inst = jdbc.queryForList("SELECT * FROM mkt_coupon_instance ORDER BY id");
        assertThat(inst).hasSize(2);
        assertThat(num(inst.get(0), "MEMBER_ID")).isEqualTo(501L);
        assertThat(num(inst.get(1), "MEMBER_ID")).isEqualTo(502L);
        for (Map<String, Object> row : inst) {
            assertThat(num(row, "ACTIVITY_ID")).isEqualTo(tplId);
            assertThat(str(row, "GRANT_TYPE")).isEqualTo("CAMPAIGN");
            assertThat(str(row, "STATUS")).isEqualTo("UNUSED");
            assertThat(num(row, "GRANTED_BY")).isEqualTo(9001L);
            assertThat(str(row, "CODE")).startsWith("CP");
        }
        assertThat(quotaUsed(tplId)).isEqualTo(2);
        // 批次号与券发放日志一致，且明细 coupon_instance_id 指向对应券
        assertThat(num(joins.get(0), "COUPON_INSTANCE_ID")).isEqualTo(num(inst.get(0), "ID"));
        List<Map<String, Object>> logs = jdbc.queryForList("SELECT * FROM mkt_coupon_grant_log ORDER BY id");
        assertThat(logs).hasSize(2);
        assertThat(str(logs.get(0), "BIZ_NO")).isEqualTo(batchNo);
        assertThat(str(logs.get(0), "GRANT_TYPE")).isEqualTo("CAMPAIGN");
        assertThat(num(logs.get(0), "OPERATOR_ID")).isEqualTo(9001L);
        verify(memberFeignClient, times(1)).segmentMembers(eq(11L), eq(TENANT), eq(1), eq(100));
    }

    @Test
    @DisplayName("默认 skipGranted=true：已持有该券模板的会员记 SKIPPED「已持有该券模板的券」不重复发；再次执行全部跳过")
    void executeSkipsMembersAlreadyHoldingCoupon() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("定向发券-去重", rule(11L, tplId, 1, null));
        // 501 预先通过人工发券持有一张
        couponService.grantOne(TENANT, tplId, 501L, "MANUAL", "PRE-1", 9001L, 1);
        mockSegment(11L, 501L, 502L);

        CampaignDtos.ExecuteVO first = campaignService.execute(ctx(TENANT), cid);
        assertThat(first.getTotal()).isEqualTo(2);
        assertThat(first.getSent()).isEqualTo(1);
        assertThat(first.getSkipped()).isEqualTo(1);
        assertThat(first.getFailed()).isZero();

        Map<String, Object> j501 = joinOf(cid, 501L);
        assertThat(str(j501, "STATUS")).isEqualTo("SKIPPED");
        assertThat(str(j501, "REASON")).isEqualTo("已持有该券模板的券");
        assertThat(num(j501, "COUPON_INSTANCE_ID")).isZero();
        Map<String, Object> j502 = joinOf(cid, 502L);
        assertThat(str(j502, "STATUS")).isEqualTo("SENT");
        assertThat(num(j502, "COUPON_INSTANCE_ID")).isPositive();
        assertThat(instanceCount()).isEqualTo(2);
        assertThat(quotaUsed(tplId)).isEqualTo(2);

        // 再执行一次（可能同一秒内）：批次号唯一 + 幂等跳过，不新增券、不增配额
        CampaignDtos.ExecuteVO second = campaignService.execute(ctx(TENANT), cid);
        assertThat(second.getTotal()).isEqualTo(2);
        assertThat(second.getSent()).isZero();
        assertThat(second.getSkipped()).isEqualTo(2);
        assertThat(second.getFailed()).isZero();
        assertThat(instanceCount()).isEqualTo(2);
        assertThat(quotaUsed(tplId)).isEqualTo(2);
        assertThat(joins(cid)).hasSize(4);
    }

    @Test
    @DisplayName("skipGranted=false：已持券会员仍可再发（同模板多张），配额与实例累加")
    void executeWithSkipGrantedFalseAllowsSecondCoupon() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("定向发券-可重复", rule(11L, tplId, 1, false));
        couponService.grantOne(TENANT, tplId, 501L, "MANUAL", "PRE-1", 9001L, 1);
        mockSegment(11L, 501L);

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);

        assertThat(vo.getTotal()).isEqualTo(1);
        assertThat(vo.getSent()).isEqualTo(1);
        assertThat(vo.getSkipped()).isZero();
        assertThat(vo.getFailed()).isZero();
        assertThat(str(joinOf(cid, 501L), "STATUS")).isEqualTo("SENT");
        assertThat(instanceCountOf(501L)).isEqualTo(2);
        assertThat(quotaUsed(tplId)).isEqualTo(2);
    }

    @Test
    @DisplayName("qty=2：一次给每名会员发 2 张（bizNo 追号 #1/#2），明细记录首张实例，配额 +2")
    void executeGrantsMultipleCouponsPerMember() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("定向发两张", rule(11L, tplId, 2, true));
        mockSegment(11L, 501L);

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);

        assertThat(vo.getTotal()).isEqualTo(1);
        assertThat(vo.getSent()).isEqualTo(1);
        assertThat(vo.getFailed()).isZero();
        assertThat(instanceCountOf(501L)).isEqualTo(2);
        assertThat(quotaUsed(tplId)).isEqualTo(2);
        Map<String, Object> j = joinOf(cid, 501L);
        assertThat(str(j, "STATUS")).isEqualTo("SENT");
        Map<String, Object> firstInst = jdbc.queryForMap(
                "SELECT * FROM mkt_coupon_instance WHERE member_id = ? ORDER BY id LIMIT 1", 501L);
        assertThat(num(j, "COUPON_INSTANCE_ID")).isEqualTo(num(firstInst, "ID"));
        List<String> bizNos = jdbc.queryForList("SELECT biz_no FROM mkt_coupon_grant_log ORDER BY id", String.class);
        assertThat(bizNos).hasSize(2);
        assertThat(bizNos.get(0)).startsWith("CMP" + cid + "-").endsWith("#1");
        assertThat(bizNos.get(1)).startsWith("CMP" + cid + "-").endsWith("#2");
    }

    @Test
    @DisplayName("失败明细：配额耗尽记 FAILED「券已发完」；超每人限领记 FAILED；券模板未启用记 FAILED，均不阻断其他会员")
    void executeReportsFailuresWithoutAbortingBatch() {
        // 1) 配额 1 张、2 个会员：第一个成功，第二个失败
        Long quotaTpl = enabledTemplate(5, 1);
        Long quotaCampaign = createEnabledCampaign("配额不足", rule(11L, quotaTpl, 1, true));
        mockSegment(11L, 501L, 502L);
        CampaignDtos.ExecuteVO r1 = campaignService.execute(ctx(TENANT), quotaCampaign);
        assertThat(r1.getTotal()).isEqualTo(2);
        assertThat(r1.getSent()).isEqualTo(1);
        assertThat(r1.getSkipped()).isZero();
        assertThat(r1.getFailed()).isEqualTo(1);
        assertThat(str(joinOf(quotaCampaign, 501L), "STATUS")).isEqualTo("SENT");
        Map<String, Object> failQuota = joinOf(quotaCampaign, 502L);
        assertThat(str(failQuota, "STATUS")).isEqualTo("FAILED");
        assertThat(str(failQuota, "REASON")).contains("券已发完");
        assertThat(num(failQuota, "COUPON_INSTANCE_ID")).isZero();
        assertThat(instanceCount()).isEqualTo(1);

        // 2) 每人限领 1 张、skipGranted=false、501 已持有 → FAILED
        Long limitTpl = enabledTemplate(1, 10);
        couponService.grantOne(TENANT, limitTpl, 501L, "MANUAL", "PRE-L", 9001L, 1);
        Long limitCampaign = createEnabledCampaign("限领拦截", rule(12L, limitTpl, 1, false));
        mockSegment(12L, 501L);
        CampaignDtos.ExecuteVO r2 = campaignService.execute(ctx(TENANT), limitCampaign);
        assertThat(r2.getSent()).isZero();
        assertThat(r2.getFailed()).isEqualTo(1);
        Map<String, Object> failLimit = joinOf(limitCampaign, 501L);
        assertThat(str(failLimit, "STATUS")).isEqualTo("FAILED");
        assertThat(str(failLimit, "REASON")).contains("超过每人限领 1 张");
        // 501 在场景 1 已得 1 张 + 本场景预发的 1 张，被限领拦截后不再新增
        assertThat(instanceCountOf(501L)).isEqualTo(2);

        // 3) 券模板未启用（DRAFT）→ FAILED「券模板未启用」
        CouponDtos.CouponTemplateReq draftReq = new CouponDtos.CouponTemplateReq();
        draftReq.setName("未启用券");
        draftReq.setRuleJson(json(couponRule(5)));
        draftReq.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        draftReq.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        draftReq.setQuotaTotal(10);
        Long draftTpl = couponService.createTemplate(ctx(TENANT), draftReq).getId();
        // 启用阶段即校验券模板须为 ENABLED
        Long draftCampaign = createCampaign("模板未启用", rule(13L, draftTpl, 1, true)).getId();
        BizException enableDraft = catchThrowableOfType(
                () -> activityService.updateStatus(ctx(TENANT), draftCampaign, "ENABLED"), BizException.class);
        assertThat(enableDraft.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(enableDraft.getMessage()).contains("券模板未启用");
        // 强制置 ENABLED 验证执行侧兜底仍逐成员 FAILED（不绕过 grantOne 校验）
        jdbc.update("UPDATE mkt_activity SET status = 'ENABLED' WHERE id = ?", draftCampaign);
        mockSegment(13L, 601L);
        CampaignDtos.ExecuteVO r3 = campaignService.execute(ctx(TENANT), draftCampaign);
        assertThat(r3.getSent()).isZero();
        assertThat(r3.getFailed()).isEqualTo(1);
        Map<String, Object> failDraft = joinOf(draftCampaign, 601L);
        assertThat(str(failDraft, "STATUS")).isEqualTo("FAILED");
        assertThat(str(failDraft, "REASON")).contains("券模板未启用");
    }

    // ===================== 执行拦截与异常 =====================

    @Test
    @DisplayName("停用/过期活动不可执行（40908）；缺 segmentId/缺 couponActivityId/券模板类型错误（40001）；活动不存在（40401）")
    void executeValidationAndStatusGuards() {
        Long tplId = enabledTemplate(5, 10);

        // 停用
        Long cid = createEnabledCampaign("将被停用", rule(11L, tplId, 1, true));
        activityService.updateStatus(ctx(TENANT), cid, "DISABLED");
        BizException eDisabled = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), cid), BizException.class);
        assertThat(eDisabled.getCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());
        assertThat(eDisabled.getMessage()).contains("活动已停用/过期，无法执行");

        // 过期（状态置 EXPIRED）
        Long expiredId = createEnabledCampaign("将过期", rule(11L, tplId, 1, true));
        jdbc.update("UPDATE mkt_activity SET status = 'EXPIRED' WHERE id = ?", expiredId);
        cache.evictTenant(TENANT);
        BizException eExpired = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), expiredId), BizException.class);
        assertThat(eExpired.getCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_IN_TIME.getCode());

        // 仅 condition，无 segmentId
        Long condId = createCampaign("仅条件", "{\"couponActivityId\":" + tplId + ",\"condition\":{\"op\":\"and\",\"rules\":[]}}").getId();
        BizException eSeg = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), condId), BizException.class);
        assertThat(eSeg.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eSeg.getMessage()).contains("精准营销执行需在 ruleJson 配置 segmentId");

        // ruleJson 缺 couponActivityId（绕过创建校验直接改库）
        Long noCouponId = createCampaign("缺券模板", rule(11L, tplId, 1, true)).getId();
        jdbc.update("UPDATE mkt_activity SET rule_json = '{\"segmentId\":11}' WHERE id = ?", noCouponId);
        cache.evictTenant(TENANT);
        BizException eNoCoupon = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), noCouponId), BizException.class);
        assertThat(eNoCoupon.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eNoCoupon.getMessage()).contains("缺少 couponActivityId");

        // couponActivityId 指向非 COUPON 活动
        Long badTplId = enabledTemplate(5, 10);
        Long badCampaign = createEnabledCampaign("券模板类型变了", rule(11L, badTplId, 1, true));
        jdbc.update("UPDATE mkt_activity SET activity_type = 'GROUP_BUY' WHERE id = ?", badTplId);
        cache.evictTenant(TENANT);
        BizException eType = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), badCampaign), BizException.class);
        assertThat(eType.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(eType.getMessage()).contains("couponActivityId 必须指向 COUPON 券模板");

        // 活动不存在
        BizException eMissing = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), 99999L), BizException.class);
        assertThat(eMissing.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("分群拉取异常归一：会员服务不可用 50301 且不落任何券/明细；分群不存在 40401 透传")
    void executePropagatesSegmentFailure() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("分群异常", rule(11L, tplId, 1, true));

        doThrow(new RuntimeException("member down"))
                .when(memberFeignClient).segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt());
        BizException e1 = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), cid), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.SERVICE_BUSY.getCode());
        assertThat(e1.getMessage()).isEqualTo("依赖服务不可用，请稍后重试");
        assertThat(instanceCount()).isZero();
        assertThat(joins(cid)).isEmpty();

        doThrow(new BizException(ErrorCode.NOT_FOUND, "分群不存在"))
                .when(memberFeignClient).segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt());
        BizException e2 = catchThrowableOfType(() -> campaignService.execute(ctx(TENANT), cid), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(e2.getMessage()).isEqualTo("分群不存在");
        assertThat(joins(cid)).isEmpty();
    }

    @Test
    @DisplayName("分群成员为空或返回 null：执行返回全 0，不落明细与券")
    void executeWithEmptySegment() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("空分群", rule(11L, tplId, 1, true));
        when(memberFeignClient.segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt())).thenReturn(seg());

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo.getActivityId()).isEqualTo(cid);
        assertThat(vo.getTotal()).isZero();
        assertThat(vo.getSent()).isZero();
        assertThat(vo.getSkipped()).isZero();
        assertThat(vo.getFailed()).isZero();
        assertThat(joins(cid)).isEmpty();
        assertThat(instanceCount()).isZero();

        doReturn(null).when(memberFeignClient).segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt());
        CampaignDtos.ExecuteVO vo2 = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo2.getTotal()).isZero();
        assertThat(joins(cid)).isEmpty();
    }

    @Test
    @DisplayName("分群成员分页拉取：满 100 人翻页，不足 100 人停止，共 103 人全部发券")
    void executePaginatesSegmentMembers() {
        Long tplId = enabledTemplate(5, 300);
        Long cid = createEnabledCampaign("分页拉人", rule(11L, tplId, 1, true));
        when(memberFeignClient.segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt())).thenAnswer(inv -> {
            int page = inv.getArgument(2);
            MemberApiDtos.SegmentMembers m = new MemberApiDtos.SegmentMembers();
            List<Long> ids = new ArrayList<>();
            if (page == 1) {
                for (long i = 0; i < 100; i++) ids.add(1000 + i);
            } else if (page == 2) {
                for (long i = 0; i < 3; i++) ids.add(1100 + i);
            }
            m.setTotal(103);
            m.setMemberIds(ids);
            return m;
        });

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);

        assertThat(vo.getTotal()).isEqualTo(103);
        assertThat(vo.getSent()).isEqualTo(103);
        assertThat(vo.getFailed()).isZero();
        assertThat(instanceCount()).isEqualTo(103);
        assertThat(quotaUsed(tplId)).isEqualTo(103);
        assertThat(joins(cid)).hasSize(103);
        verify(memberFeignClient, times(1)).segmentMembers(eq(11L), eq(TENANT), eq(1), eq(100));
        verify(memberFeignClient, times(1)).segmentMembers(eq(11L), eq(TENANT), eq(2), eq(100));
        verify(memberFeignClient, times(2)).segmentMembers(eq(11L), eq(TENANT), anyInt(), anyInt());
    }

    // ===================== 执行明细分页 =====================

    @Test
    @DisplayName("执行明细分页：按 id 倒序、状态筛选、size/pageNum 边界收敛、租户隔离与非精准营销 40001")
    void membersPagingAndFilter() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("明细分页", rule(11L, tplId, 1, true));
        couponService.grantOne(TENANT, tplId, 502L, "MANUAL", "PRE-1", 9001L, 1);
        mockSegment(11L, 501L, 502L, 503L);
        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo.getSent()).isEqualTo(2);
        assertThat(vo.getSkipped()).isEqualTo(1);

        // 第 1 页 2 条：id 倒序 → 503(SENT), 502(SKIPPED)
        PageResult<MktActivityJoin> p1 = campaignService.members(ctx(TENANT), cid, 1, 2, null);
        assertThat(p1.getTotal()).isEqualTo(3);
        assertThat(p1.getList()).hasSize(2);
        assertThat(p1.getList().get(0).getMemberId()).isEqualTo(503L);
        assertThat(p1.getList().get(0).getStatus()).isEqualTo("SENT");
        assertThat(p1.getList().get(1).getMemberId()).isEqualTo(502L);
        assertThat(p1.getList().get(1).getStatus()).isEqualTo("SKIPPED");
        assertThat(p1.getList().get(1).getReason()).isEqualTo("已持有该券模板的券");

        // 第 2 页 1 条：501(SENT)
        PageResult<MktActivityJoin> p2 = campaignService.members(ctx(TENANT), cid, 2, 2, null);
        assertThat(p2.getList()).hasSize(1);
        assertThat(p2.getList().get(0).getMemberId()).isEqualTo(501L);

        // 状态筛选
        PageResult<MktActivityJoin> skipped = campaignService.members(ctx(TENANT), cid, 1, 10, "SKIPPED");
        assertThat(skipped.getTotal()).isEqualTo(1);
        assertThat(skipped.getList().get(0).getMemberId()).isEqualTo(502L);
        assertThat(campaignService.members(ctx(TENANT), cid, 1, 10, "SENT").getTotal()).isEqualTo(2);
        assertThat(campaignService.members(ctx(TENANT), cid, 1, 10, "FAILED").getTotal()).isZero();

        // pageNum=0 / pageSize=0 收敛为第 1 页 1 条；pageSize 超额不报错
        PageResult<MktActivityJoin> clamp = campaignService.members(ctx(TENANT), cid, 0, 0, null);
        assertThat(clamp.getList()).hasSize(1);
        assertThat(campaignService.members(ctx(TENANT), cid, 1, 1000, null).getList()).hasSize(3);

        // 非精准营销 / 跨租户
        BizException e1 = catchThrowableOfType(() -> campaignService.members(ctx(TENANT), tplId, 1, 10, null), BizException.class);
        assertThat(e1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e1.getMessage()).contains("不是精准营销活动");
        BizException e2 = catchThrowableOfType(() -> campaignService.members(ctx(2L), cid, 1, 10, null), BizException.class);
        assertThat(e2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("同一秒连续执行 skipGranted=false 的活动，第二次幂等跳过记 SKIPPED，无 DuplicateKeyException/失败")
    void repeatExecuteSameSecondIsIdempotentSkip() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createEnabledCampaign("同秒重复执行", rule(11L, tplId, 1, false));
        mockSegment(11L, 501L, 502L);

        CampaignDtos.ExecuteVO first = campaignService.execute(ctx(TENANT), cid);
        assertThat(first.getSent()).isEqualTo(2);
        assertThat(first.getFailed()).isZero();

        CampaignDtos.ExecuteVO second = campaignService.execute(ctx(TENANT), cid);
        assertThat(second.getTotal()).isEqualTo(2);
        assertThat(second.getSent()).isZero();
        assertThat(second.getSkipped()).isEqualTo(2);
        assertThat(second.getFailed()).isZero();

        assertThat(instanceCount()).isEqualTo(2);
        assertThat(joins(cid)).hasSize(4);
        List<Map<String, Object>> skipped = jdbc.queryForList(
                "SELECT * FROM mkt_activity_join WHERE activity_id = ? AND status = 'SKIPPED'", cid);
        assertThat(skipped).hasSize(2);
        assertThat(str(skipped.get(0), "REASON")).contains("已执行过该成员");
    }

    @Test
    @DisplayName("门店账号执行精准营销仅向本店会员发券，分群内跨店会员记 SKIPPED 超出数据范围且不产生券实例")
    void storeExecuteSkipsOutOfScopeMembers() {
        UserContext store = new UserContext();
        store.setTenantId(TENANT);
        store.setUserId(9002L);
        store.setDataScope("STORE");
        store.setStoreIds(new ArrayList<>(Arrays.asList(101L)));

        com.restaurant.saas.api.org.OrgStoreDTO storeDto = new com.restaurant.saas.api.org.OrgStoreDTO();
        storeDto.setId(101L);
        storeDto.setTenantId(TENANT);
        storeDto.setBrandId(1L);
        when(orgFeignClient.getStore(101L)).thenReturn(storeDto);

        // 门店 101 建券模板与活动（STORE/101 范围）
        CouponDtos.CouponTemplateReq tr = new CouponDtos.CouponTemplateReq();
        tr.setName("门店满50减10券");
        tr.setScopeType("STORE");
        tr.setScopeId(101L);
        tr.setRuleJson(json(couponRule(5)));
        tr.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        tr.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        tr.setQuotaTotal(10);
        Long tplId = couponService.createTemplate(store, tr).getId();
        couponService.updateTemplateStatus(store, tplId, "ENABLED");

        ActivityDtos.ActivityReq cr = new ActivityDtos.ActivityReq();
        cr.setName("门店定向发券");
        cr.setScopeType("STORE");
        cr.setScopeId(101L);
        cr.setRuleJson(json(rule(11L, tplId, 1, true)));
        cr.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        cr.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        Long cid = campaignService.create(store, cr).getId();
        activityService.updateStatus(store, cid, "ENABLED");

        // 分群快照含 101 店会员 501 与 102 店会员 502；操作人门店 101 范围内仅 501
        mockSegment(11L, 501L, 502L);
        when(memberFeignClient.memberIdsByScope(eq(TENANT), any(), any(), eq(5000)))
                .thenReturn(new ArrayList<>(Arrays.asList(501L)));

        CampaignDtos.ExecuteVO vo = campaignService.execute(store, cid);
        assertThat(vo.getTotal()).isEqualTo(2);
        assertThat(vo.getSent()).isEqualTo(1);
        assertThat(vo.getSkipped()).isEqualTo(1);
        assertThat(vo.getFailed()).isZero();

        assertThat(str(joinOf(cid, 501L), "STATUS")).isEqualTo("SENT");
        Map<String, Object> j502 = joinOf(cid, 502L);
        assertThat(str(j502, "STATUS")).isEqualTo("SKIPPED");
        assertThat(str(j502, "REASON")).isEqualTo("超出数据范围");
        assertThat(num(j502, "COUPON_INSTANCE_ID")).isZero();
        assertThat(instanceCount()).isEqualTo(1);
        assertThat(instanceCountOf(502L)).isZero();
        assertThat(instanceCountOf(501L)).isEqualTo(1);
    }

    @Test
    @DisplayName("门店引用租户级券模板建 campaign → 创建即 40301 不落库；本店券模板正常创建/启用")
    void campaignCreationValidatesCouponTemplateScope() {
        com.restaurant.saas.api.org.OrgStoreDTO storeDto = new com.restaurant.saas.api.org.OrgStoreDTO();
        storeDto.setId(101L);
        storeDto.setTenantId(TENANT);
        storeDto.setBrandId(1L);
        when(orgFeignClient.getStore(101L)).thenReturn(storeDto);

        UserContext store = new UserContext();
        store.setTenantId(TENANT);
        store.setUserId(9002L);
        store.setDataScope("STORE");
        store.setStoreIds(new ArrayList<>(Arrays.asList(101L)));

        // 租户级券模板（连锁管理员创建并启用）
        Long tenantTpl = enabledTemplate(5, 10);
        ActivityDtos.ActivityReq bad = new ActivityDtos.ActivityReq();
        bad.setName("门店引用租户模板");
        bad.setScopeType("STORE");
        bad.setScopeId(101L);
        bad.setRuleJson(json(rule(11L, tenantTpl, 1, true)));
        bad.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        bad.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        BizException e = catchThrowableOfType(() -> campaignService.create(store, bad), BizException.class);
        assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        assertThat(e.getMessage()).contains("券模板不在当前数据范围");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mkt_activity WHERE name = '门店引用租户模板'", Integer.class)).isZero();

        // 本店券模板：门店可创建、campaign 可创建并启用
        CouponDtos.CouponTemplateReq tr = new CouponDtos.CouponTemplateReq();
        tr.setName("门店自有券模板");
        tr.setScopeType("STORE");
        tr.setScopeId(101L);
        tr.setRuleJson(json(couponRule(5)));
        tr.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        tr.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        tr.setQuotaTotal(10);
        Long ownTpl = couponService.createTemplate(store, tr).getId();
        couponService.updateTemplateStatus(store, ownTpl, "ENABLED");

        ActivityDtos.ActivityReq good = new ActivityDtos.ActivityReq();
        good.setName("门店引用本店模板");
        good.setScopeType("STORE");
        good.setScopeId(101L);
        good.setRuleJson(json(rule(11L, ownTpl, 1, true)));
        good.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        good.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        Long cid = campaignService.create(store, good).getId();
        ActivityDtos.ActivityVO enabled = activityService.updateStatus(store, cid, "ENABLED");
        assertThat(enabled.getStatus()).isEqualTo("ENABLED");
    }

    @Test
    @DisplayName("启用 campaign 时引用券模板未启用 → 40001 明确提示（创建可草稿，启用前模板须已启用）")
    void campaignEnableRequiresTemplateEnabled() {
        CouponDtos.CouponTemplateReq tr = new CouponDtos.CouponTemplateReq();
        tr.setName("草稿券模板");
        tr.setRuleJson(json(couponRule(5)));
        tr.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        tr.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        tr.setQuotaTotal(10);
        Long draftTpl = couponService.createTemplate(ctx(TENANT), tr).getId();

        Long cid = createCampaign("引用草稿模板的campaign", rule(11L, draftTpl, 1, true)).getId();
        BizException e = catchThrowableOfType(
                () -> activityService.updateStatus(ctx(TENANT), cid, "ENABLED"), BizException.class);
        assertThat(e.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(e.getMessage()).contains("券模板未启用");
        assertThat(jdbc.queryForObject("SELECT status FROM mkt_activity WHERE id = ?", String.class, cid)).isEqualTo("DRAFT");
    }

    private com.restaurant.saas.api.org.OrgStoreDTO store101Dto() {
        com.restaurant.saas.api.org.OrgStoreDTO dto = new com.restaurant.saas.api.org.OrgStoreDTO();
        dto.setId(101L);
        dto.setTenantId(TENANT);
        dto.setBrandId(1L);
        dto.setStatus(1);
        return dto;
    }

    private Long createScopedCampaign(String scopeType, Long scopeId, Long couponTplId, Long segmentId) {
        ActivityDtos.ActivityReq cr = new ActivityDtos.ActivityReq();
        cr.setName("范围定向-" + scopeType + "-" + scopeId);
        cr.setScopeType(scopeType);
        cr.setScopeId(scopeId);
        cr.setRuleJson(json(rule(segmentId, couponTplId, 1, true)));
        cr.setStartTime(LocalDateTime.now().minusDays(1).withNano(0));
        cr.setEndTime(LocalDateTime.now().plusDays(30).withNano(0));
        Long cid = campaignService.create(ctx(TENANT), cr).getId();
        activityService.updateStatus(ctx(TENANT), cid, "ENABLED");
        return cid;
    }

    @Test
    @DisplayName("活动范围 STORE：分群快照 ∩ 操作人范围 ∩ 活动适用门店，跨店会员记 SKIPPED「超出活动范围」且不发券")
    void executeFiltersByStoreActivityScope() {
        when(orgFeignClient.getStore(101L)).thenReturn(store101Dto());
        Long tplId = enabledTemplate(5, 10);
        Long cid = createScopedCampaign("STORE", 101L, tplId, 21L);

        mockSegment(21L, 1001L, 1002L, 1003L);
        when(memberFeignClient.memberIdsByScope(eq(TENANT), isNull(), eq(Arrays.asList(101L)), eq(5000)))
                .thenReturn(new ArrayList<>(Arrays.asList(1001L, 1003L)));

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo.getTotal()).isEqualTo(3);
        assertThat(vo.getSent()).isEqualTo(2);
        assertThat(vo.getSkipped()).isEqualTo(1);
        assertThat(vo.getFailed()).isZero();

        assertThat(str(joinOf(cid, 1001L), "STATUS")).isEqualTo("SENT");
        assertThat(str(joinOf(cid, 1003L), "STATUS")).isEqualTo("SENT");
        Map<String, Object> skipped = joinOf(cid, 1002L);
        assertThat(str(skipped, "STATUS")).isEqualTo("SKIPPED");
        assertThat(str(skipped, "REASON")).isEqualTo("超出活动范围");
        assertThat(num(skipped, "COUPON_INSTANCE_ID")).isZero();
        assertThat(instanceCount()).isEqualTo(2);
        assertThat(instanceCountOf(1002L)).isZero();
    }

    @Test
    @DisplayName("活动范围 BRAND：仅本品牌会员发送，其他品牌会员 SKIPPED「超出活动范围」")
    void executeFiltersByBrandActivityScope() {
        Long tplId = enabledTemplate(5, 10);
        Long cid = createScopedCampaign("BRAND", 1L, tplId, 22L);

        mockSegment(22L, 2001L, 2002L);
        when(memberFeignClient.memberIdsByScope(eq(TENANT), eq(1L), isNull(), eq(5000)))
                .thenReturn(new ArrayList<>(Arrays.asList(2001L)));

        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo.getTotal()).isEqualTo(2);
        assertThat(vo.getSent()).isEqualTo(1);
        assertThat(vo.getSkipped()).isEqualTo(1);
        assertThat(vo.getFailed()).isZero();
        assertThat(str(joinOf(cid, 2001L), "STATUS")).isEqualTo("SENT");
        Map<String, Object> skipped = joinOf(cid, 2002L);
        assertThat(str(skipped, "STATUS")).isEqualTo("SKIPPED");
        assertThat(str(skipped, "REASON")).isEqualTo("超出活动范围");
        assertThat(instanceCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("执行明细按操作人数据范围收敛：STORE 仅授权门店会员、BRAND 仅本品牌、越权门店读活动/明细 40301")
    void membersScopedByOperatorRange() {
        when(orgFeignClient.getStore(101L)).thenReturn(store101Dto());
        Long tplId = enabledTemplate(5, 10);
        Long cid = createScopedCampaign("STORE", 101L, tplId, 23L);
        mockSegment(23L, 1001L, 1002L, 1003L);
        when(memberFeignClient.memberIdsByScope(eq(TENANT), isNull(), eq(Arrays.asList(101L)), eq(5000)))
                .thenReturn(new ArrayList<>(Arrays.asList(1001L, 1003L)));
        CampaignDtos.ExecuteVO vo = campaignService.execute(ctx(TENANT), cid);
        assertThat(vo.getSent()).isEqualTo(2);
        assertThat(vo.getSkipped()).isEqualTo(1);

        UserContext store101 = new UserContext();
        store101.setTenantId(TENANT);
        store101.setUserId(9002L);
        store101.setDataScope("STORE");
        store101.setStoreIds(new ArrayList<>(Arrays.asList(101L)));
        PageResult<MktActivityJoin> page = campaignService.members(store101, cid, 1, 10, null);
        assertThat(page.getTotal()).isEqualTo(2);
        assertThat(page.getList()).extracting(MktActivityJoin::getMemberId).containsExactlyInAnyOrder(1001L, 1003L);

        // 跨店门店账号读活动/明细 40301
        UserContext store102 = new UserContext();
        store102.setTenantId(TENANT);
        store102.setUserId(9003L);
        store102.setDataScope("STORE");
        store102.setStoreIds(new ArrayList<>(Arrays.asList(102L)));
        BizException eDetail = catchThrowableOfType(
                () -> campaignService.members(store102, cid, 1, 10, null), BizException.class);
        assertThat(eDetail.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        BizException eActivity = catchThrowableOfType(
                () -> activityService.requireAccessible(store102, cid), BizException.class);
        assertThat(eActivity.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // BRAND 操作人仅看本品牌会员（模拟品牌会员只含 1002 → 仅返回 1002 的明细，不含 1001/1003）
        UserContext brand1 = new UserContext();
        brand1.setTenantId(TENANT);
        brand1.setUserId(9004L);
        brand1.setDataScope("BRAND");
        brand1.setBrandId(1L);
        when(memberFeignClient.memberIdsByScope(eq(TENANT), eq(1L), isNull(), eq(5000)))
                .thenReturn(new ArrayList<>(Arrays.asList(1002L)));
        PageResult<MktActivityJoin> brandPage = campaignService.members(brand1, cid, 1, 10, null);
        assertThat(brandPage.getTotal()).isEqualTo(1);
        assertThat(brandPage.getList()).extracting(MktActivityJoin::getMemberId).containsExactly(1002L);
    }
}
