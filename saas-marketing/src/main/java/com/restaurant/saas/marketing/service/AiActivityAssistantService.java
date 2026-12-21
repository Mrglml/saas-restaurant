package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.AiDtos;
import com.restaurant.saas.marketing.service.ai.ActivityTextRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 营销活动创建智能助手：自然语言（手动输入或语音转写）→ 活动草案（类型/规则/时间窗）→ 规则校验 → 创建活动。
 * 配置 AI_API_KEY 且 AI_ENABLED=true 时优先走 OpenAI 兼容大模型解析，失败/未配置时自动降级为内置规则引擎。
 */
@Service
public class AiActivityAssistantService {

    private static final Logger log = LoggerFactory.getLogger(AiActivityAssistantService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final LlmClient llmClient;
    private final ActivitySchemaValidator validator;
    private final ActivityService activityService;

    public AiActivityAssistantService(LlmClient llmClient, ActivitySchemaValidator validator,
                                      ActivityService activityService) {
        this.llmClient = llmClient;
        this.validator = validator;
        this.activityService = activityService;
    }

    // ===================== 草案 =====================

    public AiDtos.ActivityDraftVO draft(UserContext ctx, AiDtos.ActivityAssistantReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        String text = req == null || req.getText() == null ? "" : req.getText().trim();
        if (!StringUtils.hasText(text)) throw new BizException(ErrorCode.BAD_REQUEST, "活动描述不能为空");
        if (text.length() > 300) throw new BizException(ErrorCode.BAD_REQUEST, "活动描述请控制在 300 字以内");
        LocalDateTime now = LocalDateTime.now();

        ActivityTextRules.Draft d;
        String source;
        String sourceLabel;
        if (llmClient.isLlmAvailable()) {
            ActivityTextRules.Draft byLlm = null;
            try {
                byLlm = parseByLlm(text, now);
            } catch (Exception e) {
                log.warn("[AI] 活动解析大模型失败，降级内置规则: {}", e.getMessage());
            }
            if (byLlm != null) {
                d = byLlm;
                source = "LLM";
                sourceLabel = "大模型 · " + llmClient.modelName();
            } else {
                d = ActivityTextRules.parse(text, now);
                source = "RULE_FALLBACK";
                sourceLabel = "内置规则解析（AI 暂不可用，已降级）";
                d.warnings.add("大模型调用失败，已使用内置规则解析");
            }
        } else {
            d = ActivityTextRules.parse(text, now);
            source = "RULE";
            sourceLabel = "内置规则解析（未配置 AI_API_KEY）";
        }
        return toVO(d, source, sourceLabel, defaultScopeType(ctx));
    }

    /** 草案默认范围按当前用户数据范围收敛（与 ActivityService.checkScopeWritable 一致），避免门店/品牌账号创建被 40301 拒绝。 */
    private String defaultScopeType(UserContext ctx) {
        String ds = ctx == null || ctx.getDataScope() == null ? "STORE" : ctx.getDataScope();
        if ("ALL".equals(ds)) return "TENANT";
        if ("BRAND".equals(ds)) return "BRAND";
        return "STORE";
    }

    private AiDtos.ActivityDraftVO toVO(ActivityTextRules.Draft d, String source, String sourceLabel, String scopeType) {
        AiDtos.ActivityDraftVO vo = new AiDtos.ActivityDraftVO();
        vo.setSource(source);
        vo.setSourceLabel(sourceLabel);
        vo.setActivityType(d.activityType);
        vo.setActivityTypeName(d.activityType == null ? null : ActivityTextRules.typeName(d.activityType));
        vo.setName(d.name);
        vo.setDescription(d.description);
        vo.setScopeType(scopeType);
        vo.setRuleJson(d.ruleJson);
        vo.setStartTime(d.startTime);
        vo.setEndTime(d.endTime);
        vo.getWarnings().addAll(d.warnings);
        vo.getSuggestions().addAll(d.suggestions);
        if (!d.recognized || d.error != null) {
            vo.setValid(false);
            vo.setError(d.error == null ? "未能识别活动规则" : d.error);
            vo.setReply(vo.getError());
            if (vo.getSuggestions().isEmpty()) vo.getSuggestions().addAll(ActivityTextRules.EXAMPLES);
            return vo;
        }
        try {
            validator.validate(d.activityType, d.ruleJson);
            vo.setValid(true);
            vo.setReply("已解析为「" + vo.getActivityTypeName() + "」：" + d.name + "；生效时间 "
                    + fmt(d.startTime) + " ~ " + fmt(d.endTime)
                    + "。确认无误后点击「创建为草稿」或「创建并启用」。");
        } catch (BizException e) {
            vo.setValid(false);
            vo.setError(e.getMessage());
            vo.setReply("解析出「" + vo.getActivityTypeName() + "」（" + d.name + "），但规则校验未通过："
                    + e.getMessage() + "。请调整描述后重试。");
        } catch (Exception e) {
            vo.setValid(false);
            vo.setError("规则校验异常：" + e.getMessage());
            vo.setReply(vo.getError());
        }
        return vo;
    }

    // ===================== 大模型解析 =====================

    private ActivityTextRules.Draft parseByLlm(String text, LocalDateTime now) {
        String raw = llmClient.chat(buildSystemPrompt(now), "用户描述：" + text);
        JsonNode node = readJson(raw);
        if (node == null || !node.isObject()) {
            log.warn("[AI] 大模型返回非 JSON 对象，降级规则解析");
            return null;
        }
        ActivityTextRules.Draft d = new ActivityTextRules.Draft();
        if (node.hasNonNull("error") && StringUtils.hasText(node.get("error").asText())) {
            d.recognized = false;
            d.error = node.get("error").asText();
            d.suggestions = ActivityTextRules.EXAMPLES;
            return d;
        }
        String type = node.path("activityType").asText("").trim().toUpperCase();
        if (!ActivityTextRules.isSupported(type)) {
            d.recognized = false;
            d.error = StringUtils.hasText(type)
                    ? "「" + type + "」不在智能助手支持的范围内（需要商品/SKU 明细等复杂配置），可先在「营销活动」页手动创建。"
                    : "AI 未能判断活动类型，请补充满减/折扣/充值/签到等关键词后重试。";
            d.suggestions = ActivityTextRules.EXAMPLES;
            return d;
        }
        d.activityType = type;
        String name = node.path("name").asText("").trim();
        if (!StringUtils.hasText(name)) name = ActivityTextRules.typeName(type) + "（AI 创建）";
        if (name.length() > 60) name = name.substring(0, 60);
        d.name = name;
        String desc = node.path("description").asText("").trim();
        if (StringUtils.hasText(desc)) {
            d.description = desc.length() > 180 ? desc.substring(0, 180) : desc;
        } else {
            String brief = text.length() > 150 ? text.substring(0, 150) : text;
            d.description = "AI 助手创建：" + brief;
        }
        JsonNode rule = node.get("ruleJson");
        if (rule == null || !rule.isObject()) {
            d.recognized = false;
            d.error = "AI 返回的规则参数格式不正确，请重试。";
            d.suggestions = ActivityTextRules.EXAMPLES;
            return d;
        }
        d.ruleJson = (ObjectNode) rule;
        LocalDateTime[] range = ActivityTextRules.parseTimeRange(text, now);
        LocalDateTime start = parseDt(node.path("startTime").asText(""), false);
        LocalDateTime end = parseDt(node.path("endTime").asText(""), true);
        d.startTime = start == null ? range[0] : start;
        d.endTime = end == null ? range[1] : end;
        if (!d.endTime.isAfter(d.startTime)) {
            d.endTime = d.startTime.toLocalDate().plusDays(7).atTime(23, 59, 59);
        }
        if (!d.endTime.isAfter(d.startTime)) d.endTime = d.startTime.plusDays(1);
        d.recognized = true;
        return d;
    }

    private String buildSystemPrompt(LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是餐饮 SaaS 的营销活动配置助手，把用户的中文描述（可能是语音转写）转换为活动配置 JSON。当前时间：")
                .append(fmt(now)).append("（Asia/Shanghai）。\n")
                .append("只能使用下列 activityType 与 ruleJson 结构（金额最多两位小数；折扣率 discountRate 用 0~1 的小数，如 8.5 折=0.85、半价=0.5）：\n")
                .append("- ORDER_FULL_REDUCE 满额立减：{\"thresholdAmount\":满额>0,\"reduceAmount\":减额>0且<=thresholdAmount}\n")
                .append("- ORDER_FULL_DISCOUNT 满额打折：{\"thresholdAmount\":满额>0,\"discountRate\":折扣率}\n")
                .append("- ITEM_DISCOUNT 商品折扣：{\"discountRate\":折扣率}\n")
                .append("- NTH_DISCOUNT 第 N 份折扣：{\"n\":>=2 的整数,\"discountRate\":折扣率}（第二份半价 = n=2, discountRate=0.5）\n")
                .append("- NTH_REDUCE 第 N 份立减：{\"n\":>=2 的整数,\"reduceAmount\":>0}\n")
                .append("- QTY_BUNDLE_PRICE 满量打包一口价：{\"qty\":>=2 的整数,\"bundlePrice\":>0}\n")
                .append("- QTY_DISCOUNT 满量商品折扣：{\"qty\":>=2 的整数,\"discountRate\":折扣率}\n")
                .append("- QTY_REDUCE 满量商品立减：{\"qty\":>=2 的整数,\"reduceAmount\":>0}\n")
                .append("- ORDER_REWARD 按消费金额送积分/成长：{\"pointsPerYuan\":>=0,\"growthPerYuan\":>=0}（两者不能同时为 0；每消费 1 元送 N 积分）\n")
                .append("- ORDER_FULL_AMOUNT_REWARD 满额送积分/成长：{\"thresholdAmount\":>0,\"rewards\":[奖励...]}\n")
                .append("- ORDER_FULL_TIMES_REWARD 满次送积分/成长：{\"times\":>=1,\"rewards\":[奖励...]}（满 3 单送积分）\n")
                .append("- PAY_IMMEDIATE_REDUCE 支付立减：{\"minAmount\":>=0,\"reduceAmount\":>0}（minAmount>=reduceAmount）\n")
                .append("- TOPUP_FULL_GIFT 充值满赠：{\"thresholdAmount\":>0,\"giftAmount\":>=0,\"giftPoints\":>=0}\n")
                .append("- TOPUP_FIXED_GIFT 充值固定档：{\"tiers\":[{\"payAmount\":>0,\"giftAmount\":>=0,\"giftPoints\":>=0}]}\n")
                .append("- ORDER_FULL_GIFT 满额赠礼：{\"thresholdAmount\":>0,\"rewards\":[奖励...]}\n")
                .append("- 奖励型活动（带 triggerEvent 与 rewards）：SIGN_IN 签到={\"triggerEvent\":\"SIGN_IN\",\"oncePerMember\":false,\"rewards\":[...]}；")
                .append("NEW_MEMBER_GIFT 新人有礼={\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[...]}；")
                .append("OPEN_CARD_GIFT 开卡有礼={\"triggerEvent\":\"OPEN_CARD\",\"oncePerMember\":true,\"rewards\":[...]}；")
                .append("JOIN_MEMBER_GIFT 入会礼={\"triggerEvent\":\"JOIN_MEMBER\",\"oncePerMember\":true,\"rewards\":[...]}；")
                .append("REVIEW_REWARD 评价有礼={\"triggerEvent\":\"REVIEW\",\"oncePerMember\":true,\"rewards\":[...]}；")
                .append("INVITE_TASK 邀请有礼={\"triggerEvent\":\"INVITE_REGISTER\",\"oncePerMember\":true,\"rewards\":[...]}；")
                .append("FESTIVAL_GIFT 节日有礼={\"date\":\"MM-dd\",\"triggerEvent\":\"FESTIVAL\",\"rewards\":[...]}\n")
                .append("rewards 数组元素只能是 {\"type\":\"POINT\",\"points\":正整数} 或 {\"type\":\"GROWTH\",\"growth\":正整数}（不要生成 COUPON 券奖励，券模板活动 id 无法确定）。\n")
                .append("时间规则：startTime/endTime 格式 yyyy-MM-dd HH:mm:ss；未指定开始则立即开始（用当前时间）；未指定结束则 7 天后 23:59:59；")
                .append("“持续 N 天”从开始日起 N 个自然日到 23:59:59；“到/至 X 月 X 日”当天 23:59:59 结束；“长期有效”为 1 年；开始必须早于结束。\n")
                .append("type 的 activityType 必须取自上面列表；name 不超过 30 字；description 不超过 60 字。\n")
                .append("只输出一个 JSON 对象，不要 Markdown 代码块和解释。格式：")
                .append("{\"activityType\":\"...\",\"name\":\"...\",\"description\":\"...\",\"ruleJson\":{...},\"startTime\":\"...\",\"endTime\":\"...\"}。")
                .append("如果无法映射到任何类型，输出 {\"error\":\"原因\"}。");
        return sb.toString();
    }

    private static JsonNode readJson(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            return MAPPER.readTree(s.substring(start, end + 1));
        } catch (Exception e) {
            log.warn("[AI] 解析大模型 JSON 失败: {}", e.getMessage());
            return null;
        }
    }

    private static LocalDateTime parseDt(String raw, boolean endOfDay) {
        if (!StringUtils.hasText(raw)) return null;
        String s = raw.trim();
        try {
            if (s.length() == 10) {
                LocalDate d = LocalDate.parse(s);
                return endOfDay ? d.atTime(23, 59, 59) : d.atStartOfDay();
            }
            String norm = s.replace('T', ' ');
            if (norm.length() == 16) norm = norm + ":00";
            return LocalDateTime.parse(norm, DT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String fmt(LocalDateTime dt) {
        return dt == null ? "-" : dt.format(DT);
    }

    // ===================== 确认创建 =====================

    public AiDtos.ActivityCreateResultVO create(UserContext ctx, AiDtos.ActivityConfirmReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        if (req == null || !StringUtils.hasText(req.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "activityType 必填");
        }
        String type = req.getActivityType().trim().toUpperCase();
        if (!ActivityTextRules.isSupported(type)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "智能助手暂不支持创建类型: " + type + "，请到活动页手动创建");
        }
        if (!StringUtils.hasText(req.getName())) throw new BizException(ErrorCode.BAD_REQUEST, "活动名称不能为空");
        String name = req.getName().trim();
        if (name.length() > 60) throw new BizException(ErrorCode.BAD_REQUEST, "活动名称不能超过 60 字");
        if (req.getRuleJson() == null || !req.getRuleJson().isObject()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "ruleJson 必须为 JSON 对象");
        }
        if (req.getStartTime() == null || req.getEndTime() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "startTime 与 endTime 必填");
        }
        if (!req.getEndTime().isAfter(req.getStartTime())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "startTime 必须早于 endTime");
        }
        String desc = req.getDescription() == null ? "" : req.getDescription().trim();
        if (desc.length() > 200) desc = desc.substring(0, 200);

        ActivityDtos.ActivityReq ar = new ActivityDtos.ActivityReq();
        ar.setName(name);
        ar.setActivityType(type);
        ar.setScopeType(StringUtils.hasText(req.getScopeType()) ? req.getScopeType().trim() : defaultScopeType(ctx));
        if ("STORE".equalsIgnoreCase(ar.getScopeType()) && ctx.getStoreIds() != null && !ctx.getStoreIds().isEmpty()) {
            ar.setScopeId(ctx.getStoreIds().get(0));
        }
        if ("BRAND".equalsIgnoreCase(ar.getScopeType()) && ctx.getBrandId() != null && ctx.getBrandId() > 0) {
            ar.setScopeId(ctx.getBrandId());
        }
        ar.setRuleJson(req.getRuleJson());
        ar.setStartTime(req.getStartTime());
        ar.setEndTime(req.getEndTime());
        ar.setDescription(desc);
        // create 内部会再次走 ActivitySchemaValidator 校验并写 DRAFT；失败抛 40001
        ActivityDtos.ActivityVO vo = activityService.create(ctx, ar, type);

        AiDtos.ActivityCreateResultVO out = new AiDtos.ActivityCreateResultVO();
        out.setActivity(vo);
        if (Boolean.TRUE.equals(req.getEnable())) {
            try {
                ActivityDtos.ActivityVO enabled = activityService.updateStatus(ctx, vo.getId(), "ENABLED");
                out.setActivity(enabled);
                out.setEnabled(true);
                out.setReply("活动「" + enabled.getName() + "」已创建并启用（#" + enabled.getId() + "，"
                        + ActivityTextRules.typeName(type) + "）。");
            } catch (BizException e) {
                out.setEnabled(false);
                out.setEnableError(e.getMessage());
                out.setReply("活动「" + vo.getName() + "」已创建为草稿（#" + vo.getId() + "），但启用失败："
                        + e.getMessage() + "。可到活动列表补充配置后再启用。");
            }
        } else {
            out.setEnabled(false);
            out.setReply("活动「" + vo.getName() + "」已创建为草稿（#" + vo.getId() + "，"
                    + ActivityTextRules.typeName(type) + "），可到营销活动页继续编辑或启用。");
        }
        return out;
    }
}
