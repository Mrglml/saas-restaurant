package com.restaurant.saas.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.framework.ai.LlmException;
import com.restaurant.saas.framework.ai.runtime.AgentBudgetExceededException;
import com.restaurant.saas.framework.ai.runtime.AgentCircuitOpenException;
import com.restaurant.saas.framework.ai.runtime.AgentRuntime;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.service.AiOrderAssistantService.Dish;
import com.restaurant.saas.product.service.OrderAgentTools.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 智能客服 Agent（只读工具多步执行）：
 * - 大模型可用时：OpenAI 兼容 Function Calling 循环（最多 8 轮），模型自主选择只读工具（查菜单/搭配推荐/价格试算/门店信息/会员信息/会员券/订单查询）并汇报；
 * - 未配置或调用失败且尚未调用工具时：降级为内置规则规划，走同一批工具并生成执行轨迹；
 * - 每次运行记录 thought / tool / args / result / ok / elapsedMs 并落库 ai_agent_run，前端可展开轨迹查看。
 * 全部工具只读：不落单、不发券、不修改任何数据。
 */
@Service
public class AiOrderAgentService {

    private static final Logger log = LoggerFactory.getLogger(AiOrderAgentService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_ROUNDS = 8;

    private static final Pattern ORDER_NO_1 = Pattern.compile("\\bO\\d{10,}\\b");
    private static final Pattern ORDER_NO_2 = Pattern.compile("(?:订单(?:号)?|orderNo|order)\\s*[:：#]?\\s*([A-Za-z0-9-]{6,40})");
    private static final Pattern MEMBER_ID = Pattern.compile("(?:会员|member(?:Id)?)\\s*[:：#号]?\\s*(\\d+)");
    private static final String[] DISH_PREFIXES = {"本店限定", "招牌", "特色", "鲜榨", "老坛", "红烧", "香辣"};

    private final LlmClient llmClient;
    private final OrderAgentTools tools;
    private final AiOrderAssistantService assistantService;
    private final OrgStoreLookupService orgLookup;
    private final AiOrderAgentRunService runLogService;

    /** 生产级 Agent 运行时：线程池隔离/租户限流/并发幂等/超时/重试熔断/指标；未注册或开关关闭时为 null，回退同步直连 */
    @Autowired(required = false)
    private AgentRuntime agentRuntime;

    public AiOrderAgentService(LlmClient llmClient, OrderAgentTools tools, AiOrderAssistantService assistantService,
                               OrgStoreLookupService orgLookup, AiOrderAgentRunService runLogService) {
        this.llmClient = llmClient;
        this.tools = tools;
        this.assistantService = assistantService;
        this.orgLookup = orgLookup;
        this.runLogService = runLogService;
    }

    // ===================== 入口 =====================

    public AiDtos.OrderAgentVO run(UserContext ctx, AiDtos.OrderAgentReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        if (req == null || req.getStoreId() == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        String message = req.getMessage() == null ? "" : req.getMessage().trim();
        if (!StringUtils.hasText(message)) throw new BizException(ErrorCode.BAD_REQUEST, "请输入您想咨询的内容");
        if (message.length() > 300) throw new BizException(ErrorCode.BAD_REQUEST, "咨询内容请控制在 300 字以内");
        if (req.getMemberId() != null && req.getMemberId() <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 非法");

        // 参数校验留在运行时之外；运行时负责治理，关闭/未注册时同线程直连
        AgentRuntime runtime = agentRuntime;
        if (runtime == null) return runCore(ctx, req, message, null);
        return runtime.execute(ctx.getTenantId(), req.getIdempotencyKey(), session -> runCore(ctx, req, message, session));
    }

    private AiDtos.OrderAgentVO runCore(UserContext ctx, AiDtos.OrderAgentReq req, String message,
                                        AgentRuntime.Session session) {
        Long storeId = req.getStoreId();
        orgLookup.checkStoreAccess(ctx, storeId);
        OrgStoreDTO store = orgLookup.requireStore(ctx.getTenantId(), storeId);
        List<Dish> menu = assistantService.loadMenu(ctx, storeId);

        long t0 = System.currentTimeMillis();
        AiDtos.OrderAgentVO vo = new AiDtos.OrderAgentVO();
        vo.setStoreId(storeId);
        vo.setStoreName(store.getName());
        vo.setTotalAmount(BigDecimal.ZERO);
        vo.getSuggestions().addAll(AiOrderAssistantService.DEFAULT_SUGGESTIONS);
        if (session != null) vo.setRuntimeRunId(session.context().getRunId());
        String goal = message;

        if (llmClient.isLlmAvailable()) {
            boolean done = runByLlm(ctx, store, menu, req, message, vo, session);
            if (done) {
                vo.setSource("AGENT_LLM");
                vo.setSourceLabel("Agent · 大模型工具调用（" + llmClient.modelName() + "）");
                return finish(ctx, goal, vo, t0, session);
            }
            boolean hasTool = false;
            for (AiDtos.OrderAgentStepVO s : vo.getSteps()) {
                if (s.getTool() != null) {
                    hasTool = true;
                    break;
                }
            }
            if (hasTool) {
                // 已产生只读工具调用 → 不重跑，保留轨迹与已有结果
                vo.setSuccess(false);
                if (!StringUtils.hasText(vo.getReply())) {
                    vo.setReply("AI 服务中断，已执行 " + vo.getSteps().size() + " 步只读查询（未修改任何数据），请查看执行轨迹后重试。");
                }
                vo.setSource("AGENT_LLM");
                vo.setSourceLabel("Agent · 大模型工具调用（中断）");
                return finish(ctx, goal, vo, t0, session);
            }
            resetResult(vo);
            runByRules(ctx, store, menu, req, message, vo);
            vo.setReply("（大模型调用失败，已降级为内置工具规划）" + (vo.getReply() == null ? "" : vo.getReply()));
            vo.setSource("AGENT_RULE_FALLBACK");
            vo.setSourceLabel("Agent · 内置规则工具规划（AI 暂不可用，已降级）");
            return finish(ctx, goal, vo, t0, session);
        }

        runByRules(ctx, store, menu, req, message, vo);
        vo.setSource("AGENT_RULE");
        vo.setSourceLabel("Agent · 内置规则工具规划（未配置 AI_API_KEY）");
        return finish(ctx, goal, vo, t0, session);
    }

    private AiDtos.OrderAgentVO finish(UserContext ctx, String goal, AiDtos.OrderAgentVO vo, long t0,
                                       AgentRuntime.Session session) {
        vo.setStepCount(vo.getSteps().size());
        vo.setTotalElapsedMs(System.currentTimeMillis() - t0);
        if (session != null) {
            vo.setRuntimeRunId(session.context().getRunId());
            vo.setTokensUsed(session.context().getTokensUsed());
        }
        vo.setRunId(runLogService.saveOrderRun(ctx, goal, vo));
        return vo;
    }

    private void resetResult(AiDtos.OrderAgentVO vo) {
        vo.getSteps().clear();
        vo.getRecommendations().clear();
        vo.setTotalAmount(BigDecimal.ZERO);
        vo.setReply(null);
        vo.setSuccess(false);
    }

    // ===================== 大模型 Function Calling 循环 =====================

    private boolean runByLlm(UserContext ctx, OrgStoreDTO store, List<Dish> menu, AiDtos.OrderAgentReq req,
                             String message, AiDtos.OrderAgentVO vo, AgentRuntime.Session session) {
        try {
            ArrayNode messages = MAPPER.createArrayNode();
            if (req.getHistory() != null && !req.getHistory().isEmpty()) {
                int from = Math.max(0, req.getHistory().size() - 6);
                for (int i = from; i < req.getHistory().size(); i++) {
                    AiDtos.ChatTurn t = req.getHistory().get(i);
                    if (t == null || !StringUtils.hasText(t.getContent())) continue;
                    ObjectNode m = messages.addObject();
                    m.put("role", "assistant".equalsIgnoreCase(t.getRole()) ? "assistant" : "user");
                    String c = t.getContent().trim();
                    m.put("content", c.length() > 300 ? c.substring(0, 300) : c);
                }
            }
            ObjectNode user = messages.addObject();
            user.put("role", "user");
            String userContent = message;
            if (req.getMemberId() != null) {
                userContent = message + "\n\n[会话上下文] 当前会员ID=" + req.getMemberId()
                        + "（用户未另说其他会员ID时，查询会员资料/会员优惠券请直接使用此会员ID）";
            }
            user.put("content", userContent);

            ArrayNode toolDefs = tools.toolDefinitions();
            String systemPrompt = buildAgentPrompt(store, menu);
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
                    String reply = StringUtils.hasText(content) ? content : "已为您查询完成。";
                    if (reply.length() > 1200) reply = reply.substring(0, 1200);
                    vo.setReply(reply);
                    vo.setSuccess(true);
                    return true;
                }
                if (StringUtils.hasText(content)) addThought(vo, content);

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
                for (LlmClient.ToolCall tc : calls) {
                    JsonNode args = parseArgs(tc.getArguments());
                    long ts = System.currentTimeMillis();
                    ToolOutcome out = tools.invoke(ctx, store, menu, tc.getName(), args);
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
            vo.setReply("已达到最大执行步数（" + MAX_ROUNDS + " 轮），请查看执行轨迹或把问题拆开再问。");
            return true;
        } catch (Exception e) {
            vo.setFallbackReason(reasonOf(e));
            log.warn("[客服 Agent] 大模型工具调用失败: {}", e.getMessage());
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

    private String buildAgentPrompt(OrgStoreDTO store, List<Dish> menu) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是「食刻云」餐饮门店「").append(store.getName()).append("」的 AI 智能客服 Agent，语气亲切、简洁。\n")
                .append("【门店信息】地址：").append(StringUtils.hasText(store.getAddress()) ? store.getAddress() : "未维护")
                .append("；联系电话：").append(StringUtils.hasText(store.getContactPhone()) ? store.getContactPhone() : "未维护")
                .append("；门店编号：").append(StringUtils.hasText(store.getCode()) ? store.getCode() : "-")
                .append("；营业时间未维护时回答“请以门店公示为准”。\n")
                .append("【在售菜单】（productId | 名称 | 分类 | 规格 | 生效价元 | 会员折扣 | 类型）\n");
        for (Dish d : menu) {
            sb.append("- ").append(d.productId).append(" | ").append(d.name).append(" | ").append(d.categoryName)
                    .append(" | ").append(d.spec == null ? "-" : d.spec).append(" | ").append(d.price.toPlainString())
                    .append(" | ").append(d.joinMemberDiscount ? "是" : "否").append(" | ").append(d.kind).append("\n");
        }
        sb.append("【可用只读工具】search_menu（筛选菜单）、recommend_combo（按人数预算口味搭配推荐）、calc_order_price（指定商品试算）、")
                .append("get_store_info（门店信息）、get_member_info（会员等级/积分/余额，需会员ID）、list_member_coupons（会员优惠券，需会员ID）、query_order（按订单号查订单）。\n")
                .append("【工作规则】\n")
                .append("1. 所有工具均只读：不能下单、不能发券、不能改价，只能基于工具结果回答，禁止编造商品ID、价格、库存、会员资料、券或订单状态。\n")
                .append("2. 点餐/求推荐：按人数、预算、口味（辣/不辣）、品类（面/饭/饮品/小食）调用 recommend_combo；提到具体商品和数量要试算时调用 calc_order_price。\n")
                .append("3. 问会员资料/券需要会员ID：若用户消息/会话上下文中已给出会员ID（如「[会话上下文] 当前会员ID=1001」或消息中的「会员1001」）就直接使用；没有才询问，不要猜测；查订单需要订单号，没有就向用户索要。\n")
                .append("4. 工具失败时如实说明原因并给出下一步建议，不要假装成功。\n")
                .append("5. 最后用中文简洁回复（不超过 200 字），不要输出 JSON，最多调用 8 轮工具。");
        return sb.toString();
    }

    // ===================== 内置规则工具规划 =====================

    private void runByRules(UserContext ctx, OrgStoreDTO store, List<Dish> menu, AiDtos.OrderAgentReq req,
                            String message, AiDtos.OrderAgentVO vo) {
        // 1) 订单查询
        String orderNo = extractOrderNo(message);
        if (orderNo != null) {
            addThought(vo, "识别为订单查询：按订单号 " + orderNo + " 调用 query_order");
            ObjectNode args = MAPPER.createObjectNode();
            args.put("orderNo", orderNo);
            ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.QUERY_ORDER, args);
            vo.setSuccess(out.isOk());
            vo.setReply(out.isOk() ? dataText(out, "reply", out.getSummary()) : out.getSummary());
            return;
        }

        // 2) 价格试算（消息里提到具体商品 + 数量，且有试算意图）
        boolean trialIntent = containsAny(message, "试算", "算一下", "计算", "多少钱", "总价", "合计", "一共", "总价多少");
        if (trialIntent) {
            ArrayNode items = extractItems(message, menu);
            if (items.size() > 0) {
                addThought(vo, "识别为价格试算：按门店生效价试算 " + items.size() + " 种商品，调用 calc_order_price");
                ObjectNode args = MAPPER.createObjectNode();
                args.set("items", items);
                ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.CALC_ORDER_PRICE, args);
                vo.setSuccess(out.isOk());
                vo.setReply(out.isOk() ? dataText(out, "reply", out.getSummary()) : out.getSummary());
                return;
            }
        }

        Long memberId = req.getMemberId() != null ? req.getMemberId() : extractMemberId(message);

        // 3) 会员优惠券查询
        if (containsAny(message, "券", "优惠券", "领券", "卡券")) {
            if (memberId == null) {
                addThought(vo, "识别为优惠券查询，但未提供会员ID：需要先向用户确认会员ID，未调用工具");
                vo.setSuccess(false);
                vo.setReply("查询会员优惠券需要会员 ID：请在顶部填写会员ID，或在消息里说明（例如「会员1001有哪些可用的券」）。");
                return;
            }
            addThought(vo, "识别为优惠券查询：查询会员 #" + memberId + " 的优惠券，调用 list_member_coupons");
            ObjectNode args = MAPPER.createObjectNode();
            args.put("memberId", memberId);
            if (containsAny(message, "可用", "能用的", "有效的")) args.put("status", "USABLE");
            args.put("limit", 10);
            ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.LIST_MEMBER_COUPONS, args);
            vo.setSuccess(out.isOk());
            vo.setReply(out.isOk() ? dataText(out, "reply", out.getSummary()) : out.getSummary());
            return;
        }

        // 4) 会员资料查询
        if (memberId != null && containsAny(message, "会员", "积分", "等级", "余额", "成长值", "资料")) {
            addThought(vo, "识别为会员资料查询：查询会员 #" + memberId + " 的等级/积分/余额，调用 get_member_info");
            ObjectNode args = MAPPER.createObjectNode();
            args.put("memberId", memberId);
            ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.GET_MEMBER_INFO, args);
            vo.setSuccess(out.isOk());
            vo.setReply(out.isOk() ? dataText(out, "reply", out.getSummary()) : out.getSummary());
            return;
        }

        // 5) 门店信息 / FAQ / 问候
        boolean storeFaq = containsAny(message, "地址", "在哪", "哪里", "位置", "怎么走", "电话", "手机号", "联系", "营业", "几点", "开门", "关门", "打烊", "门店");
        boolean greeting = message.matches("(?s)^(你好|您好|hi|hello|嗨|哈喽|在吗|老板)[!！。.？?~～\\s]*$");
        if (storeFaq || greeting || menu.isEmpty()) {
            addThought(vo, storeFaq ? "识别为门店信息咨询：调用 get_store_info 并结合门店规则回答" : "识别为问候/菜单咨询：基于门店在售菜单回答");
            AiDtos.OrderAssistantVO ans = assistantService.ruleAnswer(store, menu, message);
            if (storeFaq) {
                ObjectNode args = MAPPER.createObjectNode();
                ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.GET_STORE_INFO, args);
                vo.setSuccess(out.isOk());
            } else {
                vo.setSuccess(true);
            }
            vo.setReply(ans.getReply());
            vo.getRecommendations().clear();
            vo.getRecommendations().addAll(ans.getRecommendations());
            vo.setTotalAmount(ans.getTotalAmount() == null ? BigDecimal.ZERO : ans.getTotalAmount());
            return;
        }

        // 6) 默认识别为点餐推荐/菜品咨询
        int people = AiOrderAssistantService.peopleOf(message);
        BigDecimal budget = AiOrderAssistantService.budgetOf(message);
        boolean avoidSpicy = containsAny(message, "不辣", "不要辣", "不吃辣", "不能吃辣", "清淡", "免辣");
        String prefer = "ANY";
        if (message.contains("面")) prefer = "面";
        else if (message.contains("饭")) prefer = "饭";
        else if (containsAny(message, "喝", "饮", "饮料", "果汁", "奶茶", "咖啡")) prefer = "饮品";
        else if (containsAny(message, "小吃", "小食", "小菜", "配菜", "点心", "凉菜")) prefer = "小食";
        ObjectNode args = MAPPER.createObjectNode();
        args.put("people", people);
        if (budget != null) args.put("budget", budget);
        args.put("avoidSpicy", avoidSpicy);
        args.put("prefer", prefer);
        addThought(vo, "识别为点餐推荐/菜品咨询：按 " + people + " 人"
                + (budget != null ? "、预算 " + plain(budget) + " 元" : "") + (avoidSpicy ? "、不吃辣" : "")
                + ("ANY".equals(prefer) ? "" : "、偏好" + prefer) + " 调用 recommend_combo");
        ToolOutcome out = call(ctx, store, menu, vo, OrderAgentTools.RECOMMEND_COMBO, args);
        vo.setSuccess(out.isOk());
        vo.setReply(out.isOk() ? dataText(out, "reply", out.getSummary()) : out.getSummary());
    }

    // ===================== 规则解析辅助 =====================

    private static String extractOrderNo(String message) {
        Matcher m = ORDER_NO_1.matcher(message);
        if (m.find()) return m.group(0);
        m = ORDER_NO_2.matcher(message);
        if (m.find()) return m.group(1);
        return null;
    }

    private static Long extractMemberId(String message) {
        Matcher m = MEMBER_ID.matcher(message);
        if (m.find()) {
            try {
                long v = Long.parseLong(m.group(1));
                return v > 0 ? v : null;
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }

    /** 从自然语言中识别「商品 + 数量」：支持「2份招牌牛肉面」「招牌牛肉面x2」「招牌牛肉面2份」及去前缀简称（如 酸梅汤）。 */
    private static ArrayNode extractItems(String message, List<Dish> menu) {
        ArrayNode items = MAPPER.createArrayNode();
        List<Dish> sorted = new ArrayList<>(menu);
        sorted.sort((a, b) -> Integer.compare(b.name == null ? 0 : b.name.length(), a.name == null ? 0 : a.name.length()));
        boolean[] used = new boolean[message.length()];
        List<int[]> positions = new ArrayList<>(); // [productIndex, start, end]
        List<Dish> hitDishes = new ArrayList<>();
        for (Dish d : sorted) {
            List<String> variants = new ArrayList<>();
            if (StringUtils.hasText(d.name)) variants.add(d.name);
            String core = coreName(d);
            if (core != null && !variants.contains(core)) variants.add(core);
            for (String v : variants) {
                int from = 0;
                while (from < message.length()) {
                    int idx = message.indexOf(v, from);
                    if (idx < 0) break;
                    from = idx + v.length();
                    if (overlaps(used, idx, idx + v.length())) continue;
                    for (int i = idx; i < idx + v.length(); i++) used[i] = true;
                    hitDishes.add(d);
                    positions.add(new int[]{hitDishes.size() - 1, idx, idx + v.length()});
                }
            }
        }
        positions.sort((a, b) -> Integer.compare(a[1], b[1]));
        Map<Long, Integer> qtyById = new LinkedHashMap<>();
        for (int[] pos : positions) {
            Dish d = hitDishes.get(pos[0]);
            int qty = qtyNear(message, pos[1], pos[2], menu);
            if (qty < 1) qty = 1;
            if (qty > 20) qty = 20;
            qtyById.put(d.productId, qtyById.containsKey(d.productId) ? Math.min(20, qtyById.get(d.productId) + qty) : qty);
        }
        for (Map.Entry<Long, Integer> e : qtyById.entrySet()) {
            ObjectNode n = items.addObject();
            n.put("productId", e.getKey());
            n.put("qty", e.getValue());
        }
        return items;
    }

    private static String coreName(Dish d) {
        if (!StringUtils.hasText(d.name)) return null;
        for (String p : DISH_PREFIXES) {
            if (d.name.startsWith(p) && d.name.length() - p.length() >= 2) return d.name.substring(p.length());
        }
        return null;
    }

    private static boolean overlaps(boolean[] used, int start, int end) {
        for (int i = start; i < end && i < used.length; i++) if (used[i]) return true;
        return false;
    }

    /** 数量识别：优先看商品名前的「2份」，再看紧邻商品名后的「×2 / 2份」；若后面紧跟另一个菜名则视为下一道菜的数量。 */
    private static int qtyNear(String message, int nameStart, int nameEnd, List<Dish> menu) {
        String before = message.substring(Math.max(0, nameStart - 8), nameStart);
        Matcher m = Pattern.compile("(\\d+|[一二两三四五六七八九十]+)\\s*(份|杯|个|碗|笼|只|瓶|盘)\\s*$").matcher(before);
        if (m.find()) {
            Integer v = smallInt(m.group(1));
            if (v != null && v > 0) return v;
        }
        String after = message.substring(nameEnd, Math.min(message.length(), nameEnd + 10));
        m = Pattern.compile("^\\s*(?:[×xX*]\\s*(\\d+|[一二两三四五六七八九十]+)|(\\d+|[一二两三四五六七八九十]+)\\s*(份|杯|个|碗|笼|只|瓶|盘))").matcher(after);
        if (m.find()) {
            String g = m.group(1) != null ? m.group(1) : m.group(2);
            String rest = after.substring(m.end()).trim();
            boolean nextDish = false;
            for (Dish d : menu) {
                if (rest.isEmpty()) break;
                if (StringUtils.hasText(d.name) && rest.startsWith(d.name)) {
                    nextDish = true;
                    break;
                }
                String core = coreName(d);
                if (core != null && rest.startsWith(core)) {
                    nextDish = true;
                    break;
                }
            }
            if (!nextDish) {
                Integer v = smallInt(g);
                if (v != null && v > 0) return v;
            }
        }
        return 1;
    }

    private static Integer smallInt(String s) {
        if (s == null || s.isEmpty()) return null;
        if (s.matches("\\d+")) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        int num = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int idx = "零一二三四五六七八九".indexOf(c);
            if (c == '两') idx = 2;
            if (idx >= 0) {
                num = idx;
                any = true;
            } else if (c == '十') {
                num = (num == 0 ? 1 : num) * 10;
                any = true;
            } else {
                return null;
            }
        }
        return any ? num : null;
    }

    private static boolean containsAny(String text, String... words) {
        for (String w : words) if (text.contains(w)) return true;
        return false;
    }

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    private static String dataText(ToolOutcome out, String field, String fallback) {
        if (out.getData() != null && out.getData().hasNonNull(field)) {
            String s = out.getData().get(field).asText("");
            if (StringUtils.hasText(s)) return s;
        }
        return fallback;
    }

    // ===================== 轨迹记录 =====================

    private void addThought(AiDtos.OrderAgentVO vo, String thought) {
        AiDtos.OrderAgentStepVO s = new AiDtos.OrderAgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setThought(thought.length() > 500 ? thought.substring(0, 500) + "…" : thought);
        vo.getSteps().add(s);
    }

    private ToolOutcome call(UserContext ctx, OrgStoreDTO store, List<Dish> menu, AiDtos.OrderAgentVO vo,
                              String tool, ObjectNode args) {
        long t = System.currentTimeMillis();
        ToolOutcome out = tools.invoke(ctx, store, menu, tool, args);
        addAction(vo, tool, args, out, System.currentTimeMillis() - t);
        return out;
    }

    private void addAction(AiDtos.OrderAgentVO vo, String tool, JsonNode args, ToolOutcome out, long elapsedMs) {
        AiDtos.OrderAgentStepVO s = new AiDtos.OrderAgentStepVO();
        s.setIndex(vo.getSteps().size() + 1);
        s.setTool(tool);
        s.setArgs(args);
        s.setResult(out.getSummary());
        s.setOk(out.isOk());
        s.setElapsedMs(elapsedMs);
        vo.getSteps().add(s);
        collect(vo, out);
    }

    private void collect(AiDtos.OrderAgentVO vo, ToolOutcome out) {
        ObjectNode d = out.getData();
        if (d == null) return;
        if (d.has("recommendations") && d.get("recommendations").isArray() && d.get("recommendations").size() > 0) {
            try {
                List<AiDtos.Recommendation> recs = MAPPER.readValue(d.get("recommendations").toString(),
                        MAPPER.getTypeFactory().constructCollectionType(List.class, AiDtos.Recommendation.class));
                vo.getRecommendations().clear();
                vo.getRecommendations().addAll(recs);
            } catch (Exception e) {
                log.warn("[客服 Agent] 解析推荐结果失败: {}", e.getMessage());
            }
        }
        if (d.has("totalAmount") && d.get("totalAmount").isNumber()) {
            vo.setTotalAmount(d.get("totalAmount").decimalValue().setScale(2, RoundingMode.HALF_UP));
        }
    }
}
