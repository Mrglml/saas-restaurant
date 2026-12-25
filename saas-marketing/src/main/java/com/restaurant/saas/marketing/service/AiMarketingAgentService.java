package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import com.restaurant.saas.framework.ai.runtime.AgentBudgetExceededException;
import com.restaurant.saas.framework.ai.runtime.AgentCircuitOpenException;
import com.restaurant.saas.framework.ai.runtime.AgentRuntime;
import com.restaurant.saas.marketing.dto.AiDtos;
import com.restaurant.saas.marketing.service.ai.ActivityTextRules;
import com.restaurant.saas.marketing.service.ai.MarketingAgentTools;
import com.restaurant.saas.marketing.service.ai.MarketingAgentTools.ToolOutcome;
import com.restaurant.saas.marketing.service.ai.MarketingGoalRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 营销 Agent（多步自主执行）：
 * - 大模型可用时：OpenAI 兼容 Function Calling 循环（最多 8 轮），模型自主选择工具、观察结果、按需重试修正，最终汇总；
 * - 未配置/调用失败且尚未产生副作用时：降级为内置多步规则规划（{@link MarketingGoalRules}），走同一批工具与执行轨迹；
 * - 每步记录 thought / tool / args / result / ok / elapsedMs，前端可展开查看执行轨迹。
 * 典型目标：「给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果」
 * → validate → create_segment → preview_segment → create COUPON(enable) → create COUPON_DIRECTED → enable → execute → query。
 */
@Service
public class AiMarketingAgentService {

    private static final Logger log = LoggerFactory.getLogger(AiMarketingAgentService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /**
     * 本地保护性上限（防止死循环）；实际轮数还受 Agent 运行时 saas.ai.runtime.max-rounds 约束。
     * 真实大模型完成「建分群→建券模板→建定向发券活动→执行→启用→汇报」通常需 6~10 轮，故放宽到 12。
     */
    private static final int MAX_ROUNDS = 12;

    private static final List<String> EXAMPLES = Arrays.asList(
            "给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果",
            "创建一个满100减20的活动并启用，明天开始，持续7天",
            "创建一个充值满200送30的活动并启用",
            "给等级2以上会员发满200打8.5折的券并执行");

    private final LlmClient llmClient;
    private final MarketingAgentTools tools;
    private final AiAgentRunService runLogService;

    /** 生产级 Agent 运行时：负责线程池隔离/租户限流/并发幂等/超时/重试熔断/指标；未注册或开关关闭时为 null，回退同步直连 */
    @Autowired(required = false)
    private AgentRuntime agentRuntime;

    public AiMarketingAgentService(LlmClient llmClient, MarketingAgentTools tools, AiAgentRunService runLogService) {
        this.llmClient = llmClient;
        this.tools = tools;
        this.runLogService = runLogService;
    }

    // ===================== 入口 =====================

    public AiDtos.AgentRunVO run(UserContext ctx, AiDtos.AgentRunReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        String goal = req == null || req.getGoal() == null ? "" : req.getGoal().trim();
        if (!StringUtils.hasText(goal)) throw new BizException(ErrorCode.BAD_REQUEST, "执行目标不能为空");
        if (goal.length() > 300) throw new BizException(ErrorCode.BAD_REQUEST, "执行目标请控制在 300 字以内");

        // 参数校验留在运行时之外（不占用运行时资源）；运行时负责治理，关闭/未注册时同线程直连
        AgentRuntime runtime = agentRuntime;
        if (runtime == null) return runCore(ctx, goal, null);
        String idemKey = req == null ? null : req.getIdempotencyKey();
        return runtime.execute(ctx.getTenantId(), idemKey, session -> runCore(ctx, goal, session));
    }

    private AiDtos.AgentRunVO runCore(UserContext ctx, String goal, AgentRuntime.Session session) {
        long t0 = System.currentTimeMillis();
        AiDtos.AgentRunVO vo = new AiDtos.AgentRunVO();
        vo.setGoal(goal);
        vo.getSuggestions().addAll(EXAMPLES);
        if (session != null) vo.setRuntimeRunId(session.context().getRunId());

        if (llmClient.isLlmAvailable()) {
            boolean done = runByLlm(ctx, goal, vo, session);
            if (done) {
                vo.setSource("AGENT_LLM");
                vo.setSourceLabel("Agent · 大模型工具调用（" + llmClient.modelName() + "）");
                finish(ctx, vo, t0, session);
                return vo;
            }
            boolean hasAction = false;
            for (AiDtos.AgentStepVO s : vo.getSteps()) {
                if (s.getTool() != null) {
                    hasAction = true;
                    break;
                }
            }
            if (hasAction) {
                // 已产生副作用（可能已创建活动）→ 不再降级重跑，避免重复创建；交给用户查看轨迹
                vo.setSuccess(false);
                if (!StringUtils.hasText(vo.getReply())) {
                    vo.setReply("AI 服务中断，已执行 " + vo.getSteps().size() + " 步（部分操作可能已生效），请先查看执行轨迹，确认后再决定是否重试。");
                }
                vo.setSource("AGENT_LLM");
                vo.setSourceLabel("Agent · 大模型工具调用（中断）");
                finish(ctx, vo, t0, session);
                return vo;
            }
            // 尚未产生副作用 → 整体降级为内置规则规划
            resetResult(vo);
            runByRules(ctx, goal, vo);
            vo.setReply("（大模型调用失败，已降级为内置多步规划）" + (vo.getReply() == null ? "" : vo.getReply()));
            vo.setSource("AGENT_RULE_FALLBACK");
            vo.setSourceLabel("Agent · 内置规则多步规划（AI 暂不可用，已降级）");
            finish(ctx, vo, t0, session);
            return vo;
        }

        runByRules(ctx, goal, vo);
        vo.setSource("AGENT_RULE");
        vo.setSourceLabel("Agent · 内置规则多步规划（未配置 AI_API_KEY）");
        finish(ctx, vo, t0, session);
        return vo;
    }

    private void finish(UserContext ctx, AiDtos.AgentRunVO vo, long t0, AgentRuntime.Session session) {
        vo.setStepCount(vo.getSteps().size());
        vo.setTotalElapsedMs(System.currentTimeMillis() - t0);
        if (session != null) {
            vo.setRuntimeRunId(session.context().getRunId());
            vo.setTokensUsed(session.context().getTokensUsed());
        }
        vo.setRunId(runLogService.saveMarketingRun(ctx, vo));
    }

    private void resetResult(AiDtos.AgentRunVO vo) {
        vo.getSteps().clear();
        vo.getActivityIds().clear();
        vo.setSegmentId(null);
        vo.setSegmentCount(null);
        vo.setCampaignTotal(null);
        vo.setCampaignSent(null);
        vo.setCampaignSkipped(null);
        vo.setCampaignFailed(null);
        vo.setReply(null);
        vo.setSuccess(false);
    }

    // ===================== 大模型 Function Calling 循环 =====================

    private boolean runByLlm(UserContext ctx, String goal, AiDtos.AgentRunVO vo, AgentRuntime.Session session) {
        try {
            ArrayNode messages = MAPPER.createArrayNode();
            ObjectNode user = messages.addObject();
            user.put("role", "user");
            user.put("content", goal);
            ArrayNode toolDefs = tools.toolDefinitions();
            String systemPrompt = buildAgentPrompt(LocalDateTime.now());

            for (int round = 1; round <= MAX_ROUNDS; round++) {
                if (session != null && !session.context().nextRound()) break;
                // 接入运行时后模型调用走 session.chat（熔断/预算/超时/重试治理）；未接入时直连
                LlmClient.ChatResult res = session == null
                        ? llmClient.chatWithTools(systemPrompt, messages, toolDefs)
                        : session.chat(systemPrompt, messages, toolDefs);
                if (res == null) return false;
                String content = res.getContent() == null ? "" : res.getContent().trim();
                List<LlmClient.ToolCall> calls = res.getToolCalls();
                if (calls == null || calls.isEmpty()) {
                    String reply = StringUtils.hasText(content) ? content : "任务已结束（模型未生成文字总结）。";
                    if (reply.length() > 1200) reply = reply.substring(0, 1200);
                    vo.setReply(reply);
                    vo.setSuccess(true);
                    return true;
                }
                if (StringUtils.hasText(content)) addThought(vo, content);

                // 回放 assistant 消息（含 tool_calls）
                ObjectNode am = messages.addObject();
                am.put("role", "assistant");
                if (StringUtils.hasText(content)) am.put("content", content);
                else am.putNull("content");
                ArrayNode tcs = am.putArray("tool_calls");
                for (LlmClient.ToolCall tc : calls) {
                    ObjectNode n = tcs.addObject();
                    n.put("id", tc.getId());
                    n.put("type", "function");
                    ObjectNode fn = n.putObject("function");
                    fn.put("name", tc.getName());
                    fn.put("arguments", tc.getArguments() == null ? "{}" : tc.getArguments());
                }
                // 逐个执行工具并回填 tool 消息
                for (LlmClient.ToolCall tc : calls) {
                    JsonNode args = parseArgs(tc.getArguments());
                    long ts = System.currentTimeMillis();
                    ToolOutcome out = tools.invoke(ctx, tc.getName(), args);
                    addAction(vo, tc.getName(), args, out, System.currentTimeMillis() - ts);
                    ObjectNode obs = MAPPER.createObjectNode();
                    obs.put("ok", out.isOk());
                    obs.put("summary", out.getSummary());
                    if (out.getData() != null) obs.set("data", out.getData());
                    ObjectNode tm = messages.addObject();
                    tm.put("role", "tool");
                    tm.put("tool_call_id", tc.getId());
                    tm.put("content", MAPPER.writeValueAsString(obs));
                }
            }
            vo.setSuccess(false);
            vo.setReply("已达到最大执行步数（" + MAX_ROUNDS + " 轮），任务可能尚未完成，请查看执行轨迹后拆分目标再试。");
            return true;
        } catch (Exception e) {
            vo.setFallbackReason(reasonOf(e));
            log.warn("[AI Agent] 大模型工具调用失败: {}", e.getMessage());
            return false;
        }
    }

    /** 归类大模型失败/中断原因（写入执行记录，便于回溯是熔断、预算还是模型调用本身失败）。 */
    private static String reasonOf(Throwable e) {
        if (e instanceof AgentCircuitOpenException) return "CIRCUIT_OPEN";
        if (e instanceof AgentBudgetExceededException) return "BUDGET_EXCEEDED";
        if (e instanceof LlmException) return "LLM_FAILED";
        return "LLM_ERROR";
    }

    private JsonNode parseArgs(String raw) {
        if (!StringUtils.hasText(raw)) return MAPPER.createObjectNode();
        try {
            JsonNode n = MAPPER.readTree(raw);
            return n != null && n.isObject() ? n : MAPPER.createObjectNode();
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private String buildAgentPrompt(LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是「食刻云」餐饮 SaaS 的营销活动 Agent，可以自主调用工具完成多步营销任务（创建活动、创建会员分群、定向发券、执行并回报结果）。当前时间：")
                .append(now.format(DT)).append("（Asia/Shanghai）。\n")
                .append("【可用活动类型与 ruleJson】金额最多两位小数；折扣率用 0~1 小数（8.5折=0.85、半价=0.5）：\n")
                .append("- ORDER_FULL_REDUCE 满额立减 {\"thresholdAmount\":满额>0,\"reduceAmount\":>0且<=thresholdAmount}\n")
                .append("- ORDER_FULL_DISCOUNT 满额打折 {\"thresholdAmount\":>0,\"discountRate\":0~1}\n")
                .append("- ITEM_DISCOUNT 商品折扣 {\"discountRate\":0~1}；NTH_DISCOUNT 第N份折扣 {\"n\":>=2,\"discountRate\":0~1}；NTH_REDUCE 第N份立减 {\"n\":>=2,\"reduceAmount\":>0}\n")
                .append("- QTY_BUNDLE_PRICE {\"qty\":>=2,\"bundlePrice\":>0}；QTY_DISCOUNT {\"qty\":>=2,\"discountRate\":0~1}；QTY_REDUCE {\"qty\":>=2,\"reduceAmount\":>0}\n")
                .append("- ORDER_REWARD {\"pointsPerYuan\":>=0,\"growthPerYuan\":>=0}（不同时为0）；ORDER_FULL_AMOUNT_REWARD {\"thresholdAmount\":>0,\"rewards\":[...]}；ORDER_FULL_TIMES_REWARD {\"times\":>=1,\"rewards\":[...]}\n")
                .append("- PAY_IMMEDIATE_REDUCE {\"minAmount\":>=0,\"reduceAmount\":>0}（minAmount>=reduceAmount）；TOPUP_FULL_GIFT {\"thresholdAmount\":>0,\"giftAmount\":>=0,\"giftPoints\":>=0}；TOPUP_FIXED_GIFT {\"tiers\":[{\"payAmount\":>0,\"giftAmount\":>=0,\"giftPoints\":>=0}]}\n")
                .append("- 奖励型（带 triggerEvent 与 rewards，rewards 仅 POINT{points>0}/GROWTH{growth>0}，不要生成券奖励）：SIGN_IN(triggerEvent SIGN_IN)、NEW_MEMBER_GIFT(REGISTER)、OPEN_CARD_GIFT(OPEN_CARD)、JOIN_MEMBER_GIFT(JOIN_MEMBER)、REVIEW_REWARD(REVIEW)、INVITE_TASK(INVITE_REGISTER)、FESTIVAL_GIFT(date MM-dd, triggerEvent FESTIVAL)\n")
                .append("- COUPON 券模板 {\"couponType\":\"FIXED\"|\"PERCENT\"|\"NO_THRESHOLD\",\"thresholdAmount\":数值,\"discountAmount\":数值,\"discountRate\":数值,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":>=1,\"perMemberLimit\":>=1}（FIXED 需 thresholdAmount>0 且 discountAmount>0；PERCENT 需 discountRate 0~1）\n")
                .append("- COUPON_DIRECTED 定向发券 {\"segmentId\":分群ID,\"couponActivityId\":券模板活动ID,\"qty\":每人张数>=1,\"skipGranted\":true,\"channel\":\"SITE\"}\n")
                .append("【分群条件 DSL】{\"and\":[{\"field\":\"level|points|growth|balance|total_amount|order_count|avg_amount|last_order_days|register_days|tag|store\",\"op\":\"= != >= <= > < in not_in\",\"value\":数值}]}；全部会员用 {\"and\":[{\"field\":\"level\",\"op\":\">=\",\"value\":1}]}。\n")
                .append("【工作规则】\n")
                .append("1. 先想清楚再调用工具；工具参数必须符合 schema；时间格式 yyyy-MM-dd HH:mm:ss 且开始早于结束；未指定时间则立即开始、7 天后 23:59:59 结束。\n")
                .append("2. 创建活动前可先 validate_activity_rule；若校验失败，根据错误修改后再试（最多 2 次）。\n")
                .append("3. 定向发券标准流程：create_segment（建分群并刷新快照）→ 若命中 0 人则直接向用户说明并停止 → create_activity 创建 COUPON 券模板且 enable=true（券模板必须启用且当前处于发放时间窗内：startTime 直接填当前时间，绝不可晚于当前时间；endTime 至少覆盖活动结束）→ create_activity 创建 COUPON_DIRECTED（segmentId、couponActivityId、qty、skipGranted:true）→ enable_activity → execute_campaign → query_campaign_result。\n")
                .append("4. 用户要求「只创建/草稿/不要执行」时不要启用或执行；否则发券目标默认启用并执行。\n")
                .append("5. 所有 id、人数、发券数、状态必须来自工具返回，禁止编造；工具失败时如实说明原因，不要假装成功。\n")
                .append("6. 全部完成后用中文简洁汇报：做了什么、创建的分群/券模板/活动 ID、执行结果（目标/已发/跳过/失败人数），可附 1 条后续建议；不要输出 JSON，最多调用 8 轮工具。");
        return sb.toString();
    }

    // ===================== 内置规则多步规划 =====================

    private void runByRules(UserContext ctx, String goal, AiDtos.AgentRunVO vo) {
        LocalDateTime now = LocalDateTime.now();
        MarketingGoalRules.Plan plan = MarketingGoalRules.parse(goal, now);
        addThought(vo, plan.planText == null ? "解析目标" : plan.planText);
        if ("INVALID".equals(plan.mode)) {
            vo.setReply(plan.error == null ? "没有理解这个目标，请换个说法。" : plan.error);
            vo.setSuccess(false);
            return;
        }
        if ("ACTIVITY".equals(plan.mode)) {
            runSimplePlan(ctx, vo, plan);
        } else {
            runCampaignPlan(ctx, vo, plan, now);
        }
    }

    private void runSimplePlan(UserContext ctx, AiDtos.AgentRunVO vo, MarketingGoalRules.Plan plan) {
        ObjectNode vArgs = MAPPER.createObjectNode();
        vArgs.put("activityType", plan.activityType);
        vArgs.set("ruleJson", plan.ruleJson);
        ToolOutcome val = call(ctx, vo, MarketingAgentTools.VALIDATE_ACTIVITY_RULE, vArgs);
        if (!val.isOk()) {
            vo.setSuccess(false);
            vo.setReply("活动规则校验未通过：" + stripPrefix(val.getSummary()));
            return;
        }
        ObjectNode cArgs = MAPPER.createObjectNode();
        cArgs.put("name", plan.activityName);
        cArgs.put("activityType", plan.activityType);
        cArgs.set("ruleJson", plan.ruleJson);
        cArgs.put("startTime", fmt(plan.startTime));
        cArgs.put("endTime", fmt(plan.endTime));
        cArgs.put("description", plan.activityDescription);
        cArgs.put("enable", false);
        ToolOutcome cr = call(ctx, vo, MarketingAgentTools.CREATE_ACTIVITY, cArgs);
        if (!cr.isOk()) {
            vo.setSuccess(false);
            vo.setReply("创建活动失败：" + stripPrefix(cr.getSummary()));
            return;
        }
        long id = cr.getData().path("activityId").asLong();
        if (plan.autoEnable) {
            ObjectNode eArgs = MAPPER.createObjectNode();
            eArgs.put("activityId", id);
            ToolOutcome en = call(ctx, vo, MarketingAgentTools.ENABLE_ACTIVITY, eArgs);
            if (!en.isOk()) {
                vo.setSuccess(false);
                vo.setReply("活动 #" + id + " 已创建为草稿，但启用失败：" + stripPrefix(en.getSummary()));
                return;
            }
        }
        ObjectNode gArgs = MAPPER.createObjectNode();
        gArgs.put("activityId", id);
        ToolOutcome g = call(ctx, vo, MarketingAgentTools.GET_ACTIVITY, gArgs);
        String status = g.getData() != null && g.getData().has("status")
                ? g.getData().get("status").asText() : (plan.autoEnable ? "ENABLED" : "DRAFT");
        vo.setSuccess(true);
        String typeName = ActivityTextRules.typeName(plan.activityType);
        String timeRange = fmt(plan.startTime) + " ~ " + fmt(plan.endTime);
        if (plan.autoEnable) {
            vo.setReply("已完成：创建并启用活动 #" + id + "「" + plan.activityName + "」（" + typeName + "，" + status
                    + "），生效时间 " + timeRange + "。");
        } else {
            vo.setReply("已完成：创建活动草稿 #" + id + "「" + plan.activityName + "」（" + typeName + "，" + status
                    + "），生效时间 " + timeRange + "。如需上线，可到营销活动页启用。");
        }
    }

    private void runCampaignPlan(UserContext ctx, AiDtos.AgentRunVO vo, MarketingGoalRules.Plan plan, LocalDateTime now) {
        // 0. 券模板规则预校验（无副作用）
        ObjectNode vArgs = MAPPER.createObjectNode();
        vArgs.put("activityType", "COUPON");
        vArgs.set("ruleJson", plan.couponRule);
        ToolOutcome val = call(ctx, vo, MarketingAgentTools.VALIDATE_ACTIVITY_RULE, vArgs);
        if (!val.isOk()) {
            vo.setSuccess(false);
            vo.setReply("券模板规则校验未通过：" + stripPrefix(val.getSummary()));
            return;
        }

        // 1. 创建分群并刷新快速快照
        ObjectNode sArgs = MAPPER.createObjectNode();
        sArgs.put("name", plan.segmentName);
        sArgs.set("ruleJson", plan.segmentRule);
        ToolOutcome seg = call(ctx, vo, MarketingAgentTools.CREATE_SEGMENT, sArgs);
        if (!seg.isOk()) {
            vo.setSuccess(false);
            vo.setReply("创建分群失败：" + stripPrefix(seg.getSummary()));
            return;
        }
        long segmentId = seg.getData().path("segmentId").asLong();
        int segCount = seg.getData().path("count").asInt(0);
        if (segCount <= 0) {
            vo.setSuccess(true);
            vo.setReply("已创建分群「" + plan.segmentName + "」#" + segmentId + "，但当前命中 0 人，未继续创建券模板与发券活动。"
                    + "可以换一个分群条件（如「全部会员」或「等级2以上会员」）再试。");
            return;
        }

        // 2. 预览确认
        ObjectNode pArgs = MAPPER.createObjectNode();
        pArgs.put("segmentId", segmentId);
        call(ctx, vo, MarketingAgentTools.PREVIEW_SEGMENT, pArgs);

        // 3. 创建并启用券模板（时间窗需覆盖当前时间）
        LocalDateTime tplStart = now.minusSeconds(5);
        LocalDateTime yearLater = now.toLocalDate().plusYears(1).atTime(23, 59, 59);
        LocalDateTime tplEnd = plan.endTime != null && plan.endTime.isAfter(yearLater) ? plan.endTime : yearLater;
        ObjectNode tArgs = MAPPER.createObjectNode();
        tArgs.put("name", plan.couponName);
        tArgs.put("activityType", "COUPON");
        tArgs.set("ruleJson", plan.couponRule);
        tArgs.put("startTime", fmt(tplStart));
        tArgs.put("endTime", fmt(tplEnd));
        tArgs.put("description", "AI Agent 自动创建券模板");
        tArgs.put("enable", true);
        ToolOutcome tpl = call(ctx, vo, MarketingAgentTools.CREATE_ACTIVITY, tArgs);
        if (!tpl.isOk()) {
            vo.setSuccess(false);
            vo.setReply("创建券模板失败：" + stripPrefix(tpl.getSummary()));
            return;
        }
        long templateId = tpl.getData().path("activityId").asLong();
        if (!tpl.getData().path("enabled").asBoolean(false)) {
            vo.setSuccess(false);
            vo.setReply("券模板 #" + templateId + " 已创建但启用失败："
                    + tpl.getData().path("enableError").asText("未知原因") + "，已停止后续发券。");
            return;
        }

        // 4. 创建定向发券活动（草稿）
        ObjectNode cRule = MAPPER.createObjectNode();
        cRule.put("segmentId", segmentId);
        cRule.put("couponActivityId", templateId);
        cRule.put("qty", plan.couponQty);
        cRule.put("skipGranted", true);
        cRule.put("channel", "SITE");
        ObjectNode cArgs = MAPPER.createObjectNode();
        cArgs.put("name", plan.campaignName);
        cArgs.put("activityType", "COUPON_DIRECTED");
        cArgs.set("ruleJson", cRule);
        cArgs.put("startTime", fmt(plan.startTime));
        cArgs.put("endTime", fmt(plan.endTime));
        cArgs.put("description", "AI Agent 自动创建定向发券活动");
        ToolOutcome camp = call(ctx, vo, MarketingAgentTools.CREATE_ACTIVITY, cArgs);
        if (!camp.isOk()) {
            vo.setSuccess(false);
            vo.setReply("创建定向发券活动失败：" + stripPrefix(camp.getSummary()));
            return;
        }
        long campaignId = camp.getData().path("activityId").asLong();

        // 5. 启用
        boolean enabled = false;
        if (plan.enableCampaign) {
            ObjectNode eArgs = MAPPER.createObjectNode();
            eArgs.put("activityId", campaignId);
            ToolOutcome en = call(ctx, vo, MarketingAgentTools.ENABLE_ACTIVITY, eArgs);
            if (!en.isOk()) {
                vo.setSuccess(false);
                vo.setReply("定向发券活动 #" + campaignId + " 已创建为草稿，但启用失败：" + stripPrefix(en.getSummary()));
                return;
            }
            enabled = true;
        }

        // 6. 执行 + 7. 查询结果
        Integer total = null, sent = null, skipped = null, failed = null;
        if (plan.executeCampaign) {
            ObjectNode xArgs = MAPPER.createObjectNode();
            xArgs.put("activityId", campaignId);
            ToolOutcome ex = call(ctx, vo, MarketingAgentTools.EXECUTE_CAMPAIGN, xArgs);
            if (!ex.isOk()) {
                vo.setSuccess(false);
                vo.setReply("活动 #" + campaignId + " 已创建" + (enabled ? "并启用" : "") + "，但执行失败："
                        + stripPrefix(ex.getSummary()));
                return;
            }
            JsonNode d = ex.getData();
            total = d.path("total").asInt();
            sent = d.path("sent").asInt();
            skipped = d.path("skipped").asInt();
            failed = d.path("failed").asInt();
            call(ctx, vo, MarketingAgentTools.QUERY_CAMPAIGN_RESULT, xArgs);
        }

        vo.setSuccess(true);
        StringBuilder sb = new StringBuilder("已完成：");
        sb.append("创建分群「").append(plan.segmentName).append("」#").append(segmentId)
                .append("（命中 ").append(segCount).append(" 人）→ ");
        sb.append("创建并启用券模板「").append(plan.couponName).append("」#").append(templateId).append(" → ");
        sb.append("创建定向发券活动「").append(plan.campaignName).append("」#").append(campaignId)
                .append(enabled ? " 并启用" : "（草稿）");
        if (plan.executeCampaign) {
            sb.append(" → 执行结果：目标 ").append(total).append(" 人，已发券 ").append(sent)
                    .append(" 人，跳过 ").append(skipped).append(" 人，失败 ").append(failed).append(" 人");
        }
        sb.append("。生效时间 ").append(fmt(plan.startTime)).append(" ~ ").append(fmt(plan.endTime)).append("。");
        if (plan.executeCampaign && skipped != null && skipped > 0) {
            sb.append("跳过原因：已持有同模板券（skipGranted=true）。");
        }
        vo.setReply(sb.toString());
    }

    // ===================== 轨迹记录 =====================

    private void addThought(AiDtos.AgentRunVO vo, String thought) {
        AiDtos.AgentStepVO s = new AiDtos.AgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setThought(thought.length() > 500 ? thought.substring(0, 500) + "…" : thought);
        vo.getSteps().add(s);
    }

    private ToolOutcome call(UserContext ctx, AiDtos.AgentRunVO vo, String tool, ObjectNode args) {
        long t = System.currentTimeMillis();
        ToolOutcome out = tools.invoke(ctx, tool, args);
        addAction(vo, tool, args, out, System.currentTimeMillis() - t);
        return out;
    }

    private void addAction(AiDtos.AgentRunVO vo, String tool, JsonNode args, ToolOutcome out, long elapsedMs) {
        AiDtos.AgentStepVO s = new AiDtos.AgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setTool(tool);
        s.setArgs(args);
        s.setResult(out.getSummary());
        s.setOk(out.isOk());
        s.setElapsedMs(elapsedMs);
        vo.getSteps().add(s);
        collect(vo, out);
    }

    private void collect(AiDtos.AgentRunVO vo, ToolOutcome out) {
        ObjectNode d = out.getData();
        if (d == null) return;
        if (d.has("activityId")) {
            long id = d.get("activityId").asLong();
            if (id > 0 && !vo.getActivityIds().contains(id)) vo.getActivityIds().add(id);
        }
        if (d.has("segmentId")) {
            vo.setSegmentId(d.get("segmentId").asLong());
            if (d.has("count")) vo.setSegmentCount(d.get("count").asInt());
        }
        if (d.has("total") && d.has("sent") && d.has("skipped") && d.has("failed")) {
            vo.setCampaignTotal(d.get("total").asInt());
            vo.setCampaignSent(d.get("sent").asInt());
            vo.setCampaignSkipped(d.get("skipped").asInt());
            vo.setCampaignFailed(d.get("failed").asInt());
        }
    }

    private static String stripPrefix(String summary) {
        if (summary == null) return "";
        int i = summary.indexOf('：');
        return i > 0 && i < summary.length() - 1 ? summary.substring(i + 1) : summary;
    }

    private static String fmt(LocalDateTime dt) {
        return dt == null ? "" : dt.format(DT);
    }

    /** 供测试与前端展示的示例目标。 */
    public static List<String> examples() {
        return new ArrayList<>(EXAMPLES);
    }
}
