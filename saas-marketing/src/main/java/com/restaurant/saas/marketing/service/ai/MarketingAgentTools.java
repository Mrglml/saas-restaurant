package com.restaurant.saas.marketing.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CampaignDtos;
import com.restaurant.saas.marketing.entity.MktActivityJoin;
import com.restaurant.saas.marketing.service.ActivitySchemaValidator;
import com.restaurant.saas.marketing.service.ActivityService;
import com.restaurant.saas.marketing.service.CampaignService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 营销 Agent 的工具集（Function Calling 与内置规则规划共用同一批工具执行器）：
 * 校验/创建/启用/查询活动、创建分群并刷新快照、预览分群、执行精准营销、查询执行明细。
 * 返回结构化结果 + 中文摘要（供模型观察与前端轨迹展示）；业务异常转为 ok=false 观察结果，便于模型自我修正。
 */
@Component
public class MarketingAgentTools {

    private static final Logger log = LoggerFactory.getLogger(MarketingAgentTools.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static final String VALIDATE_ACTIVITY_RULE = "validate_activity_rule";
    public static final String CREATE_ACTIVITY = "create_activity";
    public static final String ENABLE_ACTIVITY = "enable_activity";
    public static final String GET_ACTIVITY = "get_activity";
    public static final String PREVIEW_SEGMENT = "preview_segment";
    public static final String CREATE_SEGMENT = "create_segment";
    public static final String EXECUTE_CAMPAIGN = "execute_campaign";
    public static final String QUERY_CAMPAIGN_RESULT = "query_campaign_result";

    /** 智能体可操作的活动类型：对话助手支持的 22 类 + 券模板 COUPON + 定向发券 COUPON_DIRECTED。 */
    public static final Set<String> ALLOWED_TYPES = new LinkedHashSet<>();

    static {
        ALLOWED_TYPES.addAll(ActivityTextRules.SUPPORTED_TYPES.keySet());
        ALLOWED_TYPES.add("COUPON");
        ALLOWED_TYPES.add("COUPON_DIRECTED");
    }

    private final ActivityService activityService;
    private final CampaignService campaignService;
    private final ActivitySchemaValidator validator;
    private final MemberFeignClient memberFeignClient;

    public MarketingAgentTools(ActivityService activityService, CampaignService campaignService,
                               ActivitySchemaValidator validator, MemberFeignClient memberFeignClient) {
        this.activityService = activityService;
        this.campaignService = campaignService;
        this.validator = validator;
        this.memberFeignClient = memberFeignClient;
    }

    /** 工具执行结果。 */
    public static class ToolOutcome {
        private final boolean ok;
        private final String summary;
        private final ObjectNode data;

        public ToolOutcome(boolean ok, String summary, ObjectNode data) {
            this.ok = ok;
            this.summary = summary;
            this.data = data;
        }

        public boolean isOk() { return ok; }
        public String getSummary() { return summary; }
        public ObjectNode getData() { return data; }
    }

    private static ToolOutcome ok(String summary, ObjectNode data) {
        return new ToolOutcome(true, summary, data == null ? MAPPER.createObjectNode() : data);
    }

    private static ToolOutcome fail(String summary, ObjectNode data) {
        return new ToolOutcome(false, summary, data);
    }

    // ===================== 工具定义（OpenAI tools schema） =====================

    public ArrayNode toolDefinitions() {
        ArrayNode tools = MAPPER.createArrayNode();
        tools.add(fn(VALIDATE_ACTIVITY_RULE,
                "校验活动规则 ruleJson 是否符合 activityType 的约束（不落库）。创建活动前可先调用；失败时返回具体错误，可据此修正后重试。",
                props()
                        .add("activityType", "string", "活动类型编码，如 ORDER_FULL_REDUCE、COUPON、COUPON_DIRECTED")
                        .add("ruleJson", "object", "活动规则参数对象")
                        .build(),
                "activityType", "ruleJson"));
        tools.add(fn(CREATE_ACTIVITY,
                "创建活动（草稿）。activityType 支持满减/满折/折扣/充值满赠/签到/新人礼等 22 类免明细玩法，以及 COUPON（券模板，可作为 couponActivityId）、COUPON_DIRECTED（定向发券，需 ruleJson 里带 segmentId 与 couponActivityId）。enable=true 时创建后立即启用。",
                props()
                        .add("name", "string", "活动名称（≤60 字）")
                        .add("activityType", "string", "活动类型编码")
                        .add("ruleJson", "object", "活动规则参数对象")
                        .add("startTime", "string", "开始时间 yyyy-MM-dd HH:mm:ss")
                        .add("endTime", "string", "结束时间 yyyy-MM-dd HH:mm:ss")
                        .add("description", "string", "活动说明（可选）")
                        .add("enable", "boolean", "创建后是否立即启用（默认 false）")
                        .build(),
                "name", "activityType", "ruleJson", "startTime", "endTime"));
        tools.add(fn(ENABLE_ACTIVITY,
                "启用已创建的活动（DRAFT → ENABLED）。",
                props().add("activityId", "integer", "活动 ID").build(), "activityId"));
        tools.add(fn(GET_ACTIVITY,
                "查询活动详情（名称、类型、状态、时间窗、规则）。",
                props().add("activityId", "integer", "活动 ID").build(), "activityId"));
        tools.add(fn(PREVIEW_SEGMENT,
                "预览分群命中人数：传 segmentId（已有分群）或 ruleJson（条件实时求值），至少一个。",
                props()
                        .add("segmentId", "integer", "分群 ID（可选）")
                        .add("ruleJson", "object", "分群条件 DSL（可选），如 {\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}")
                        .build()));
        tools.add(fn(CREATE_SEGMENT,
                "创建会员分群并立即刷新成员快照（供定向发券执行）。条件字段：level/growth/points/balance/total_amount/order_count/avg_amount/last_order_days/register_days/tag/store。",
                props()
                        .add("name", "string", "分群名称（≤60 字）")
                        .add("ruleJson", "object", "分群条件 DSL，如 {\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}")
                        .build(),
                "name", "ruleJson"));
        tools.add(fn(EXECUTE_CAMPAIGN,
                "执行精准营销活动（activityType=COUPON_DIRECTED）：按分群快照逐个会员发券并写执行明细，返回目标/已发/跳过/失败人数。",
                props().add("activityId", "integer", "精准营销活动 ID").build(), "activityId"));
        tools.add(fn(QUERY_CAMPAIGN_RESULT,
                "查询精准营销活动状态与执行明细汇总（SENT/SKIPPED/FAILED）。",
                props().add("activityId", "integer", "精准营销活动 ID").build(), "activityId"));
        return tools;
    }

    private static ObjectNode fn(String name, String desc, ObjectNode params, String... required) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("type", "function");
        ObjectNode f = n.putObject("function");
        f.put("name", name);
        f.put("description", desc);
        if (required != null && required.length > 0) {
            ArrayNode req = params.putArray("required");
            for (String r : required) req.add(r);
        }
        f.set("parameters", params);
        return n;
    }

    private static SchemaBuilder props() {
        return new SchemaBuilder();
    }

    /** 简单 JSON Schema 构造器（type=object + properties + required）。 */
    private static class SchemaBuilder {
        private final ObjectNode props = MAPPER.createObjectNode();
        private final ArrayNode required = MAPPER.createArrayNode();

        SchemaBuilder add(String name, String type, String desc) {
            ObjectNode p = props.putObject(name);
            p.put("type", type);
            p.put("description", desc);
            return this;
        }

        SchemaBuilder add(String name, String type, String desc, boolean req) {
            add(name, type, desc);
            if (req) required.add(name);
            return this;
        }

        ObjectNode build() {
            ObjectNode o = MAPPER.createObjectNode();
            o.put("type", "object");
            o.set("properties", props);
            if (required.size() > 0) o.set("required", required);
            return o;
        }
    }

    // ===================== 工具分发 =====================

    public ToolOutcome invoke(UserContext ctx, String tool, JsonNode args) {
        JsonNode a = args == null || args.isNull() ? MAPPER.createObjectNode() : args;
        if (!a.isObject()) a = MAPPER.createObjectNode();
        if (!StringUtils.hasText(tool)) return fail("缺少工具名称", null);
        try {
            switch (tool) {
                case VALIDATE_ACTIVITY_RULE: return validateRule(a);
                case CREATE_ACTIVITY: return createActivity(ctx, a);
                case ENABLE_ACTIVITY: return enableActivity(ctx, a);
                case GET_ACTIVITY: return getActivity(ctx, a);
                case PREVIEW_SEGMENT: return previewSegment(ctx, a);
                case CREATE_SEGMENT: return createSegment(ctx, a);
                case EXECUTE_CAMPAIGN: return executeCampaign(ctx, a);
                case QUERY_CAMPAIGN_RESULT: return queryCampaignResult(ctx, a);
                default: return fail("未知工具：" + tool + "（可用：" + String.join("/", Arrays.asList(
                        VALIDATE_ACTIVITY_RULE, CREATE_ACTIVITY, ENABLE_ACTIVITY, GET_ACTIVITY,
                        PREVIEW_SEGMENT, CREATE_SEGMENT, EXECUTE_CAMPAIGN, QUERY_CAMPAIGN_RESULT)) + "）", null);
            }
        } catch (BizException e) {
            return fail(e.getMessage() == null ? "业务处理失败" : e.getMessage(), null);
        } catch (Exception e) {
            log.warn("[AI Agent] 工具 {} 执行异常: {}", tool, e.getMessage());
            try {
                BizException be = FeignErrorUtil.toBiz(e);
                return fail(be.getMessage() == null ? ("工具执行异常：" + e.getMessage()) : be.getMessage(), null);
            } catch (Exception ignore) {
                return fail("工具执行异常：" + e.getMessage(), null);
            }
        }
    }

    // ===================== 工具实现 =====================

    private ToolOutcome validateRule(JsonNode args) {
        String type = upper(text(args, "activityType"));
        JsonNode rule = ruleOf(args);
        if (!StringUtils.hasText(type)) return fail("activityType 必填", null);
        if (!ALLOWED_TYPES.contains(type)) {
            return fail("不支持的活动类型：" + type + "（智能体支持：" + String.join("/", ALLOWED_TYPES) + "）", null);
        }
        if (rule == null || !rule.isObject()) return fail("ruleJson 必须为 JSON 对象", null);
        try {
            validator.validate(type, rule);
            ObjectNode d = MAPPER.createObjectNode();
            d.put("valid", true);
            d.put("activityType", type);
            return ok("规则校验通过（" + type + "）", d);
        } catch (BizException e) {
            ObjectNode d = MAPPER.createObjectNode();
            d.put("valid", false);
            d.put("error", e.getMessage());
            return fail("规则校验未通过：" + e.getMessage(), d);
        }
    }

    private ToolOutcome createActivity(UserContext ctx, JsonNode args) {
        String type = upper(text(args, "activityType"));
        String name = text(args, "name");
        if (!StringUtils.hasText(name)) return fail("name 必填", null);
        name = name.trim();
        if (name.length() > 60) name = name.substring(0, 60);
        if (!StringUtils.hasText(type)) return fail("activityType 必填", null);
        if (!ALLOWED_TYPES.contains(type)) {
            return fail("不支持的活动类型：" + type + "（智能体支持：" + String.join("/", ALLOWED_TYPES) + "）", null);
        }
        JsonNode rule = ruleOf(args);
        if (rule == null || !rule.isObject()) return fail("ruleJson 必须为 JSON 对象", null);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime start = parseTime(text(args, "startTime"), now.withNano(0));
        // 券模板必须处于发放时间窗内才能发券：模型/调用方把开始时间取整到未来分钟时自动收敛为当前时间
        if ("COUPON".equals(type) && start.isAfter(now)) start = now.minusSeconds(5).withNano(0);
        LocalDateTime defEnd = start.toLocalDate().plusDays(7).atTime(23, 59, 59);
        LocalDateTime end = parseTime(text(args, "endTime"), defEnd);
        if (!end.isAfter(start)) return fail("startTime 必须早于 endTime", null);
        String desc = text(args, "description");
        if (!StringUtils.hasText(desc)) desc = "AI Agent 创建";
        desc = desc.trim();
        if (desc.length() > 200) desc = desc.substring(0, 200);

        ActivityDtos.ActivityReq req = new ActivityDtos.ActivityReq();
        req.setName(name);
        req.setActivityType(type);
        String ds = ctx.getDataScope() == null ? "STORE" : ctx.getDataScope();
        if ("ALL".equals(ds)) {
            req.setScopeType("TENANT");
        } else if ("BRAND".equals(ds)) {
            req.setScopeType("BRAND");
            if (ctx.getBrandId() != null && ctx.getBrandId() > 0) req.setScopeId(ctx.getBrandId());
        } else {
            req.setScopeType("STORE");
            if (ctx.getStoreIds() != null && !ctx.getStoreIds().isEmpty()) {
                req.setScopeId(ctx.getStoreIds().get(0));
            }
        }
        req.setRuleJson(rule);
        req.setStartTime(start);
        req.setEndTime(end);
        req.setDescription(desc);
        try {
            ActivityDtos.ActivityVO vo = activityService.create(ctx, req, type);
            boolean enabled = false;
            String enableError = null;
            String status = vo.getStatus();
            if (Boolean.TRUE.equals(boolOf(args, "enable"))) {
                try {
                    ActivityDtos.ActivityVO ev = activityService.updateStatus(ctx, vo.getId(), "ENABLED");
                    status = ev.getStatus();
                    enabled = true;
                } catch (BizException e) {
                    enableError = e.getMessage();
                }
            }
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", vo.getId());
            d.put("name", vo.getName());
            d.put("activityType", type);
            d.put("status", status);
            d.put("enabled", enabled);
            if (enableError != null) d.put("enableError", enableError);
            String sum = "已创建活动 #" + vo.getId() + "「" + vo.getName() + "」（" + type + "，" + status + "）"
                    + (enableError != null ? "；启用失败：" + enableError : (enabled ? "，已启用" : "，草稿"));
            return ok(sum, d);
        } catch (BizException e) {
            return fail("创建活动失败：" + e.getMessage(), null);
        }
    }

    private ToolOutcome enableActivity(UserContext ctx, JsonNode args) {
        Long id = longOf(args, "activityId");
        if (id == null) return fail("activityId 必填", null);
        try {
            ActivityDtos.ActivityVO vo = activityService.updateStatus(ctx, id, "ENABLED");
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            d.put("name", vo.getName());
            d.put("status", vo.getStatus());
            return ok("活动 #" + id + "「" + vo.getName() + "」已启用（" + vo.getStatus() + "）", d);
        } catch (BizException e) {
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            return fail("启用活动 #" + id + " 失败：" + e.getMessage(), d);
        }
    }

    private ToolOutcome getActivity(UserContext ctx, JsonNode args) {
        Long id = longOf(args, "activityId");
        if (id == null) return fail("activityId 必填", null);
        try {
            ActivityDtos.ActivityVO vo = activityService.get(ctx, id);
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", vo.getId());
            d.put("name", vo.getName());
            d.put("activityType", vo.getActivityType());
            d.put("status", vo.getStatus());
            d.put("startTime", vo.getStartTime() == null ? null : vo.getStartTime().format(DT));
            d.put("endTime", vo.getEndTime() == null ? null : vo.getEndTime().format(DT));
            if (vo.getRuleJson() != null) d.set("ruleJson", MAPPER.valueToTree(vo.getRuleJson()));
            return ok("活动 #" + vo.getId() + "「" + vo.getName() + "」（" + vo.getActivityType() + "，" + vo.getStatus() + "）", d);
        } catch (BizException e) {
            return fail("查询活动 #" + id + " 失败：" + e.getMessage(), null);
        }
    }

    private ToolOutcome previewSegment(UserContext ctx, JsonNode args) {
        Long segmentId = longOf(args, "segmentId");
        JsonNode rule = ruleOf(args);
        if (segmentId == null && (rule == null || rule.isNull())) {
            return fail("segmentId 与 ruleJson 至少传一个", null);
        }
        try {
            CampaignDtos.PreviewReq pr = new CampaignDtos.PreviewReq();
            pr.setSegmentId(segmentId);
            pr.setRuleJson(rule);
            CampaignDtos.PreviewVO pv = campaignService.preview(ctx, pr);
            ObjectNode d = MAPPER.createObjectNode();
            d.put("count", pv.getCount());
            d.put("exists", pv.getExists() == null ? Boolean.TRUE : pv.getExists());
            String sum = "分群预览：命中 " + pv.getCount() + " 人" + (Boolean.FALSE.equals(pv.getExists()) ? "（分群不存在）" : "");
            return ok(sum, d);
        } catch (BizException e) {
            return fail("分群预览失败：" + e.getMessage(), null);
        }
    }

    private ToolOutcome createSegment(UserContext ctx, JsonNode args) {
        String name = text(args, "name");
        if (!StringUtils.hasText(name)) return fail("name 必填", null);
        name = name.trim();
        if (name.length() > 60) name = name.substring(0, 60);
        JsonNode rule = ruleOf(args);
        if (rule == null || !rule.isObject()) return fail("ruleJson 必须为 JSON 对象", null);
        try {
            MemberApiDtos.SegmentCreateReq req = new MemberApiDtos.SegmentCreateReq();
            req.setTenantId(ctx.getTenantId());
            req.setOperatorId(ctx.getUserId() == null ? 0L : ctx.getUserId());
            // 透传操作人数据范围（DEF-004）：门店/自定义账号不可借内部接口创建租户级分群
            req.setDataScope(ctx.getDataScope() == null ? "STORE" : ctx.getDataScope());
            req.setBrandId(ctx.getBrandId());
            req.setStoreIds(ctx.getStoreIds());
            req.setName(name);
            req.setRuleJson(rule);
            req.setRefresh(true);
            MemberApiDtos.SegmentCreateResult r = memberFeignClient.createSegment(req);
            if (r == null || r.getSegmentId() == null) return fail("创建分群失败：会员服务无返回", null);
            int count = r.getCount() == null ? 0 : r.getCount();
            ObjectNode d = MAPPER.createObjectNode();
            d.put("segmentId", r.getSegmentId());
            d.put("count", count);
            d.put("name", name);
            return ok("已创建分群「" + name + "」#" + r.getSegmentId() + "，刷新成员快照命中 " + count + " 人", d);
        } catch (BizException e) {
            return fail("创建分群失败：" + e.getMessage(), null);
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            return fail("创建分群失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), null);
        }
    }

    private ToolOutcome executeCampaign(UserContext ctx, JsonNode args) {
        Long id = longOf(args, "activityId");
        if (id == null) return fail("activityId 必填", null);
        try {
            CampaignDtos.ExecuteVO ev = campaignService.execute(ctx, id);
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            d.put("total", ev.getTotal());
            d.put("sent", ev.getSent());
            d.put("skipped", ev.getSkipped());
            d.put("failed", ev.getFailed());
            return ok("执行精准营销 #" + id + "：目标 " + ev.getTotal() + " 人，已发券 " + ev.getSent()
                    + " 人，跳过 " + ev.getSkipped() + " 人，失败 " + ev.getFailed() + " 人", d);
        } catch (BizException e) {
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            return fail("执行精准营销 #" + id + " 失败：" + e.getMessage(), d);
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            return fail("执行精准营销 #" + id + " 失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), d);
        }
    }

    private ToolOutcome queryCampaignResult(UserContext ctx, JsonNode args) {
        Long id = longOf(args, "activityId");
        if (id == null) return fail("activityId 必填", null);
        try {
            ActivityDtos.ActivityVO vo = campaignService.get(ctx, id);
            long total = countJoin(ctx, id, null);
            long sent = countJoin(ctx, id, "SENT");
            long skipped = countJoin(ctx, id, "SKIPPED");
            long failed = countJoin(ctx, id, "FAILED");
            ObjectNode d = MAPPER.createObjectNode();
            d.put("activityId", id);
            d.put("name", vo.getName());
            d.put("status", vo.getStatus());
            d.put("total", total);
            d.put("sent", sent);
            d.put("skipped", skipped);
            d.put("failed", failed);
            return ok("活动 #" + id + "「" + vo.getName() + "」状态 " + vo.getStatus() + "：执行明细 " + total
                    + " 条（SENT " + sent + " / SKIPPED " + skipped + " / FAILED " + failed + "）", d);
        } catch (BizException e) {
            return fail("查询精准营销 #" + id + " 结果失败：" + e.getMessage(), null);
        }
    }

    private long countJoin(UserContext ctx, Long activityId, String status) {
        PageResult<MktActivityJoin> r = campaignService.members(ctx, activityId, 1, 1, status);
        return r == null ? 0L : r.getTotal();
    }

    // ===================== 参数解析工具 =====================

    private static String upper(String s) {
        return s == null ? null : s.trim().toUpperCase();
    }

    static String text(JsonNode args, String field) {
        if (args == null) return null;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return null;
        return v.isTextual() ? v.asText() : v.toString();
    }

    static Long longOf(JsonNode args, String field) {
        if (args == null) return null;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return null;
        if (v.isNumber()) return v.asLong();
        try {
            String s = v.asText().trim();
            return s.isEmpty() ? null : Long.parseLong(s);
        } catch (Exception e) {
            return null;
        }
    }

    static Boolean boolOf(JsonNode args, String field) {
        if (args == null) return null;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return null;
        if (v.isBoolean()) return v.asBoolean();
        String s = v.asText().trim();
        if ("true".equalsIgnoreCase(s) || "1".equals(s)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(s) || "0".equals(s)) return Boolean.FALSE;
        return null;
    }

    /** ruleJson 通常是 JSON 对象；部分模型可能返回字符串，统一解析为对象。 */
    static JsonNode ruleOf(JsonNode args) {
        if (args == null) return null;
        JsonNode r = args.get("ruleJson");
        if (r == null || r.isNull()) return null;
        if (r.isObject()) return r;
        if (r.isTextual()) {
            try {
                JsonNode parsed = MAPPER.readTree(r.asText());
                return parsed != null && parsed.isObject() ? parsed : null;
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    static LocalDateTime parseTime(String raw, LocalDateTime fallback) {
        if (!StringUtils.hasText(raw)) return fallback;
        String s = raw.trim().replace('T', ' ');
        try {
            if (s.length() == 10) {
                LocalDate d = LocalDate.parse(s);
                return d.atStartOfDay();
            }
            if (s.length() == 16) s = s + ":00";
            if (s.length() > 19) s = s.substring(0, 19);
            return LocalDateTime.parse(s, DT);
        } catch (DateTimeParseException e) {
            return fallback;
        }
    }

    static String fmt(LocalDateTime dt) {
        return dt == null ? "" : dt.format(DT);
    }

    static List<String> allowedTypeList() {
        return new ArrayList<>(ALLOWED_TYPES);
    }
}
