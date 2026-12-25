package com.restaurant.saas.insight.service;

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
import com.restaurant.saas.insight.dto.InsightDtos;
import com.restaurant.saas.insight.service.InsightAgentTools.ToolOutcome;
import com.restaurant.saas.insight.service.InsightAgentTools.ToolSession;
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
 * 经营参谋 Agent（决策型）：一句话经营问题 → 跨服务聚合真实数据 → 规则诊断 → 大模型解读 → 报告 + 可执行行动建议。
 *
 * <p>与执行型 Agent（营销/点餐）的区别与设计要点：</p>
 * <ol>
 *   <li><b>全部工具只读</b>：因此无论大模型在哪个阶段失败，都可以安全降级为内置规则报告（不存在重复副作用问题）；</li>
 *   <li><b>数字不经过模型</b>：所有指标由各服务按统一口径计算，结构化报告由服务端基于同一份快照生成，模型只做自然语言解读；</li>
 *   <li><b>诊断不靠模型</b>：异常由 {@link InsightDiagnosisRules} 按可配置阈值判定，行动建议与可转交营销 Agent 的目标也由规则给出；</li>
 *   <li><b>零工具证据不采信</b>：模型未调用任何工具就给出结论时，视为不可信并走规则报告兜底；</li>
 *   <li><b>复用生产级运行时</b>：线程池隔离 / 租户限流 / 并发幂等 / 超时 / 重试熔断 / Token 预算 / 指标，全部走 {@link AgentRuntime}；</li>
 *   <li><b>分析→执行闭环</b>：报告中的 executable 动作携带营销 Agent 目标（如召回券），由前端人工确认后提交营销 Agent 执行。</li>
 * </ol>
 */
@Service
public class InsightAgentService {

    private static final Logger log = LoggerFactory.getLogger(InsightAgentService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_ROUNDS = 6;

    private static final List<String> EXAMPLES = Arrays.asList(
            "帮我看看上个月整体经营情况，重点看会员复购和券核销，有问题给我建议",
            "最近30天哪家门店营收最高？各店差距大吗？",
            "会员流失严重吗？沉睡会员多不多？",
            "最近的券发出去核销了多少？效果怎么样",
            "帮我分析近7天经营情况并给出改善建议");

    private final LlmClient llmClient;
    private final InsightAgentTools tools;
    private final InsightAgentRunService runLogService;
    private final InsightReportBuilder reportBuilder;
    private final InsightDiagnosisRules rules;

    /** 生产级 Agent 运行时：治理线程池/限流/幂等/超时/重试熔断/预算/指标；未注册或开关关闭时为 null，回退同步直连 */
    @Autowired(required = false)
    private AgentRuntime agentRuntime;

    public InsightAgentService(LlmClient llmClient, InsightAgentTools tools, InsightAgentRunService runLogService,
                               InsightReportBuilder reportBuilder, InsightDiagnosisRules rules) {
        this.llmClient = llmClient;
        this.tools = tools;
        this.runLogService = runLogService;
        this.reportBuilder = reportBuilder;
        this.rules = rules;
    }

    // ===================== 入口 =====================

    public InsightDtos.AgentRunVO run(UserContext ctx, InsightDtos.AgentRunReq req) {
        return runWithTrigger(ctx, req, "MANUAL");
    }

    /**
     * 按触发方式运行（人工提问 MANUAL / 立即巡检 PATROL_MANUAL / 定时巡检 SCHEDULED）。
     * 触发方式只影响执行记录分类与巡检异常标记，不改变分析逻辑。
     */
    public InsightDtos.AgentRunVO runWithTrigger(UserContext ctx, InsightDtos.AgentRunReq req, String triggerType) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        String goal = req == null || req.getGoal() == null ? "" : req.getGoal().trim();
        if (!StringUtils.hasText(goal)) throw new BizException(ErrorCode.BAD_REQUEST, "分析目标不能为空");
        if (goal.length() > 300) throw new BizException(ErrorCode.BAD_REQUEST, "分析目标请控制在 300 字以内");

        // 参数校验在运行时之外；运行时负责治理，未注册/关闭时同线程直连
        String trigger = StringUtils.hasText(triggerType) ? triggerType.trim().toUpperCase() : "MANUAL";
        AgentRuntime runtime = agentRuntime;
        if (runtime == null) return runCore(ctx, goal, req, null, trigger);
        String idemKey = req == null ? null : req.getIdempotencyKey();
        return runtime.execute(ctx.getTenantId(), idemKey, session -> runCore(ctx, goal, req, session, trigger));
    }

    private InsightDtos.AgentRunVO runCore(UserContext ctx, String goal, InsightDtos.AgentRunReq req,
                                          AgentRuntime.Session session, String triggerType) {
        long t0 = System.currentTimeMillis();
        InsightDtos.AgentRunVO vo = new InsightDtos.AgentRunVO();
        vo.setGoal(goal);
        vo.getSuggestions().addAll(EXAMPLES);
        if (session != null) vo.setRuntimeRunId(session.context().getRunId());
        ToolSession ts = tools.newSession(ctx);
        String reqPeriod = req == null ? null : req.getPeriod();

        if (llmClient.isLlmAvailable()) {
            boolean done = runByLlm(ctx, goal, reqPeriod, vo, ts, session);
            if (done) {
                attachReport(ctx, ts, vo);
                if (vo.getReport() != null) {
                    vo.setSource("INSIGHT_LLM");
                    vo.setSourceLabel("经营参谋 · 大模型工具调用（" + llmClient.modelName() + "）");
                    finish(ctx, vo, t0, session, triggerType);
                    return vo;
                }
                // 模型没有产出任何可用数据快照（例如只调用了不存在的工具）→ 不采信，走规则兜底
                if (!StringUtils.hasText(vo.getFallbackReason())) vo.setFallbackReason("NO_DATA_EVIDENCE");
            }
            // 大模型不可用 / 失败 / 无数据证据：工具全部只读、无副作用，可安全降级为内置规则诊断报告
            resetResult(vo);
            runByRules(ctx, goal, reqPeriod, vo, ts);
            vo.setSource("INSIGHT_RULE_FALLBACK");
            vo.setSourceLabel("经营参谋 · 内置规则诊断（AI 暂不可用，已降级）");
            finish(ctx, vo, t0, session, triggerType);
            return vo;
        }

        runByRules(ctx, goal, reqPeriod, vo, ts);
        vo.setSource("INSIGHT_RULE");
        vo.setSourceLabel("经营参谋 · 内置规则诊断（未配置 AI_API_KEY）");
        finish(ctx, vo, t0, session, triggerType);
        return vo;
    }

    private void finish(UserContext ctx, InsightDtos.AgentRunVO vo, long t0, AgentRuntime.Session session, String triggerType) {
        if (vo.getReport() != null) {
            vo.setPeriodKey(vo.getReport().getPeriodKey());
            vo.setPeriodLabel(vo.getReport().getPeriodLabel());
        }
        vo.setStepCount(vo.getSteps().size());
        vo.setTotalElapsedMs(System.currentTimeMillis() - t0);
        if (session != null) {
            vo.setRuntimeRunId(session.context().getRunId());
            vo.setTokensUsed(session.context().getTokensUsed());
        }
        if (vo.getTokensUsed() == null) vo.setTokensUsed(0);
        vo.setRunId(runLogService.save(ctx, vo, triggerType));
    }

    /** 重置结果（用于降级重跑）；保留 fallbackReason / goal / runtimeRunId。 */
    private void resetResult(InsightDtos.AgentRunVO vo) {
        vo.getSteps().clear();
        vo.setReply(null);
        vo.setReport(null);
        vo.setPeriodKey(null);
        vo.setPeriodLabel(null);
        vo.setSource(null);
        vo.setSourceLabel(null);
        vo.setSuccess(false);
    }

    // ===================== 大模型 Function Calling 循环 =====================

    private boolean runByLlm(UserContext ctx, String goal, String reqPeriod,
                             InsightDtos.AgentRunVO vo, ToolSession ts, AgentRuntime.Session session) {
        try {
            ArrayNode messages = MAPPER.createArrayNode();
            ObjectNode user = messages.addObject();
            user.put("role", "user");
            user.put("content", userMessage(goal, reqPeriod));
            ArrayNode toolDefs = tools.toolDefinitions();
            String systemPrompt = buildAgentPrompt(ctx, LocalDateTime.now());

            for (int round = 1; round <= MAX_ROUNDS; round++) {
                if (session != null && !session.context().nextRound()) break;
                LlmClient.ChatResult res = session == null
                        ? llmClient.chatWithTools(systemPrompt, messages, toolDefs)
                        : session.chat(systemPrompt, messages, toolDefs);
                if (res == null) return false;
                String content = res.getContent() == null ? "" : res.getContent().trim();
                List<LlmClient.ToolCall> calls = res.getToolCalls();
                if (calls == null || calls.isEmpty()) {
                    // 证据护栏：没有调用过任何数据工具就给出的结论不可信，直接判失败走规则报告
                    if (!hasToolStep(vo)) {
                        log.info("[经营参谋] 大模型未调用任何工具即输出结论，不采信，转规则诊断");
                        return false;
                    }
                    String reply = StringUtils.hasText(content) ? content : "分析已完成，详见结构化经营诊断报告。";
                    if (reply.length() > 1500) reply = reply.substring(0, 1500);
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
                // 逐个执行只读工具并回填 tool 观察结果（ok/summary/data，失败也回填让模型如实说明）
                for (LlmClient.ToolCall tc : calls) {
                    JsonNode args = parseArgs(tc.getArguments());
                    long stepStart = System.currentTimeMillis();
                    ToolOutcome out = tools.invoke(ts, tc.getName(), args);
                    addAction(vo, tc.getName(), args, out, System.currentTimeMillis() - stepStart);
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
            if (!hasToolStep(vo)) {
                vo.setSuccess(false);
                vo.setReply("已达到最大分析步数（" + MAX_ROUNDS + " 轮），未能形成结论，请缩小问题范围后重试。");
                return false;
            }
            vo.setSuccess(false);
            vo.setReply("已达到最大分析步数（" + MAX_ROUNDS + " 轮），已根据当前拿到的数据生成诊断报告，结论可能不完整，建议缩小问题范围后重试。");
            return true;
        } catch (Exception e) {
            vo.setFallbackReason(reasonOf(e));
            log.warn("[经营参谋] 大模型工具调用失败: {}", e.getMessage());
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

    private String userMessage(String goal, String reqPeriod) {
        if (!StringUtils.hasText(reqPeriod)) return goal;
        InsightPeriod p = InsightPeriod.resolve(reqPeriod);
        return goal + "\n（本次指定统计周期：" + p.getKey() + " " + p.getLabel() + "）";
    }

    private String buildAgentPrompt(UserContext ctx, LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是「食刻云」餐饮 SaaS 的经营参谋（经营分析 Agent），用真实经营数据帮老板做诊断并给出可执行的行动建议。")
                .append("当前时间：").append(now.format(DT)).append("（Asia/Shanghai）。当前账号数据范围：").append(scopeDesc(ctx))
                .append("（所有工具已按该范围自动收敛，不要声称能看到范围外数据）。\n")
                .append("【指标口径】\n")
                .append("- 净营收 = 有效订单（已支付且未全额退款）实付 - 已退款；客单价 = 净营收 / 有效订单数；营销让利 = 促销 + 券 + 积分抵扣。\n")
                .append("- 复购率 = 期内有效订单 ≥ 2 笔的会员数 / 期内有有效订单的会员数；沉睡会员 = 最近一次消费距今超过 N 天（工具会返回 N）；\n")
                .append("- 券核销率 = 核销张数 / 发放张数；动销率 = 期内有销售的商品数 / 在售商品数；环比 = 与等长上一周期对比。\n")
                .append("【工作规则】\n")
                .append("1. 所有数字必须来自工具返回，禁止编造、禁止脑补、禁止自行改写或四舍五入；工具没返回的指标就回答「暂无该数据」。\n")
                .append("2. 标准流程：先调用 get_business_overview 看营收/订单/客单价/复购；再按用户关注点调用 get_member_health、get_coupon_effect、get_product_insight、get_store_ranking；形成任何结论前必须调用 diagnose。\n")
                .append("3. 结论只能基于 diagnose 返回的 anomalies 与 highlights；行动建议只能来自 diagnose 返回的 actions。executable=true 的动作要注明「可一键转交营销 Agent 执行」，并原样引用其 marketingGoal。\n")
                .append("4. 统计周期在工具参数 period 里选择：用户说「上个月/本月/近7天/近30天/本周/上周」时选对应枚举；没说默认 last_30_days。\n")
                .append("5. 若工具返回 ok=false，如实说明哪类数据暂不可用，并用其余数据给出尽可能完整的结论，绝不能假装拿到数据。\n")
                .append("6. 最终回复用中文、结论先行，按「一句话结论 → 关键指标（带数字与环比）→ 主要问题（引用异常标题与证据）→ 建议动作（编号，标注可一键转交营销 Agent 的动作）」组织；不超过 450 字；不要输出 JSON 或代码块；最多调用 6 轮工具。");
        return sb.toString();
    }

    private String scopeDesc(UserContext ctx) {
        String scope = ctx.getDataScope() == null ? "ALL" : ctx.getDataScope();
        if ("ALL".equals(scope)) return "全部门店";
        if ("BRAND".equals(scope)) return "品牌#" + (ctx.getBrandId() == null ? "-" : ctx.getBrandId());
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            List<Long> ids = ctx.getStoreIds();
            return ids == null || ids.isEmpty() ? "未绑定门店" : "门店 " + ids;
        }
        return "账号可见范围";
    }

    // ===================== 内置规则诊断（无 LLM / 降级） =====================

    private void runByRules(UserContext ctx, String goal, String reqPeriod, InsightDtos.AgentRunVO vo, ToolSession ts) {
        InsightPeriod period = StringUtils.hasText(reqPeriod)
                ? InsightPeriod.resolve(reqPeriod)
                : InsightPeriod.detectFromGoal(goal, LocalDate.now());
        addThought(vo, "内置规则诊断：识别统计周期为「" + period.getLabel() + "」（" + period.getFrom() + " ~ " + period.getTo()
                + "），聚合交易/会员/营销/商品数据并按阈值诊断。");

        ObjectNode pArgs = MAPPER.createObjectNode();
        pArgs.put("period", period.getKey());
        call(ts, vo, InsightAgentTools.GET_BUSINESS_OVERVIEW, pArgs);
        call(ts, vo, InsightAgentTools.GET_MEMBER_HEALTH, pArgs);
        call(ts, vo, InsightAgentTools.GET_COUPON_EFFECT, pArgs);
        call(ts, vo, InsightAgentTools.GET_PRODUCT_INSIGHT, pArgs);
        ObjectNode rArgs = MAPPER.createObjectNode();
        rArgs.put("period", period.getKey());
        rArgs.put("topN", 5);
        call(ts, vo, InsightAgentTools.GET_STORE_RANKING, rArgs);
        call(ts, vo, InsightAgentTools.DIAGNOSE, pArgs);

        attachReport(ctx, ts, vo, period);
        if (vo.getReport() != null && StringUtils.hasText(vo.getReport().getScopeLabel())) {
            // 规则路径的文案完全由服务端根据报告生成（数字、异常、建议均来自真实数据与规则）
            vo.setReply(reportBuilder.narrative(vo.getReport()));
        }
        vo.setSuccess(vo.getReport() != null && vo.getReport().getOverview() != null);
        if (!vo.isSuccess()) {
            if (!StringUtils.hasText(vo.getReply())) {
                vo.setReply("交易数据暂不可用，暂时无法生成经营诊断，请稍后重试。");
            }
        }
    }

    /** 依据本次 run 的工具快照组装结构化报告（LLM 路径取最近一次诊断的周期或首个快照周期）。 */
    private void attachReport(UserContext ctx, ToolSession ts, InsightDtos.AgentRunVO vo) {
        attachReport(ctx, ts, vo, null);
    }

    private void attachReport(UserContext ctx, ToolSession ts, InsightDtos.AgentRunVO vo, InsightPeriod preferred) {
        InsightSnapshot snap = null;
        if (preferred != null) snap = ts.snapshotOf(preferred);
        if (snap == null && ts.getDiagnosedPeriod() != null) snap = ts.snapshotOf(ts.getDiagnosedPeriod());
        if (snap == null) snap = ts.firstSnapshot();
        if (snap == null) return;
        InsightDiagnosis dg = rules.diagnose(snap);
        InsightDtos.ReportVO report = reportBuilder.build(ctx, snap, dg);
        vo.setReport(report);
        vo.setPeriodKey(report.getPeriodKey());
        vo.setPeriodLabel(report.getPeriodLabel());
    }

    // ===================== 轨迹记录 =====================

    private void addThought(InsightDtos.AgentRunVO vo, String thought) {
        InsightDtos.AgentStepVO s = new InsightDtos.AgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setThought(thought.length() > 500 ? thought.substring(0, 500) + "…" : thought);
        vo.getSteps().add(s);
    }

    private ToolOutcome call(ToolSession ts, InsightDtos.AgentRunVO vo, String tool, ObjectNode args) {
        long t = System.currentTimeMillis();
        ToolOutcome out = tools.invoke(ts, tool, args);
        addAction(vo, tool, args, out, System.currentTimeMillis() - t);
        return out;
    }

    private void addAction(InsightDtos.AgentRunVO vo, String tool, JsonNode args, ToolOutcome out, long elapsedMs) {
        InsightDtos.AgentStepVO s = new InsightDtos.AgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setTool(tool);
        s.setArgs(args);
        s.setResult(out.getSummary());
        s.setOk(out.isOk());
        s.setElapsedMs(elapsedMs);
        vo.getSteps().add(s);
    }

    private static boolean hasToolStep(InsightDtos.AgentRunVO vo) {
        for (InsightDtos.AgentStepVO s : vo.getSteps()) {
            if (s.getTool() != null) return true;
        }
        return false;
    }

    /** 供前端展示的示例问题。 */
    public static List<String> examples() {
        return new ArrayList<>(EXAMPLES);
    }
}
