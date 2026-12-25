package com.restaurant.saas.insight.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.insight.dto.InsightDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 经营参谋工具集（只读）：大模型 Function Calling 与内置规则报告共用同一批工具与同一份数据快照。
 * <ul>
 *   <li>get_business_overview：营收/订单/客单价/复购/营销让利 + 环比 + 按日趋势；</li>
 *   <li>get_store_ranking：门店营收排行与占比；</li>
 *   <li>get_member_health：会员总数/新增/沉睡/从未消费 + 期内复购；</li>
 *   <li>get_coupon_effect：发券/核销/核销率（含上期对比）；</li>
 *   <li>get_product_insight：在售商品/有销售商品/动销率 + 热销 TOP；</li>
 *   <li>diagnose：按可配置阈值输出异常清单、行动建议（含可转交营销 Agent 的目标）与亮点。</li>
 * </ul>
 * 全部工具只读、无副作用；同一周期在一次 run 内只聚合一次（快照缓存），工具失败返回 ok=false 让模型如实说明。
 */
@Component
public class InsightAgentTools {

    private static final Logger log = LoggerFactory.getLogger(InsightAgentTools.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String GET_BUSINESS_OVERVIEW = "get_business_overview";
    public static final String GET_STORE_RANKING = "get_store_ranking";
    public static final String GET_MEMBER_HEALTH = "get_member_health";
    public static final String GET_COUPON_EFFECT = "get_coupon_effect";
    public static final String GET_PRODUCT_INSIGHT = "get_product_insight";
    public static final String DIAGNOSE = "diagnose";

    public static final List<String> ALL_TOOLS = Arrays.asList(
            GET_BUSINESS_OVERVIEW, GET_STORE_RANKING, GET_MEMBER_HEALTH,
            GET_COUPON_EFFECT, GET_PRODUCT_INSIGHT, DIAGNOSE);

    public static final List<String> PERIOD_KEYS = Arrays.asList(
            InsightPeriod.LAST_7_DAYS, InsightPeriod.LAST_14_DAYS, InsightPeriod.LAST_30_DAYS,
            InsightPeriod.THIS_WEEK, InsightPeriod.LAST_WEEK, InsightPeriod.THIS_MONTH, InsightPeriod.LAST_MONTH);

    private final InsightDataGateway gateway;
    private final InsightDiagnosisRules rules;

    public InsightAgentTools(InsightDataGateway gateway, InsightDiagnosisRules rules) {
        this.gateway = gateway;
        this.rules = rules;
    }

    /** 工具执行结果：ok + 中文摘要（供模型观察与前端轨迹）+ 结构化数据。 */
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

    /** 一次 run 内的工具会话：绑定用户上下文，按周期缓存数据快照，记录最近一次诊断的周期。 */
    public static class ToolSession {
        private final UserContext ctx;
        private final Map<String, InsightSnapshot> snapshots = new LinkedHashMap<>();
        private InsightPeriod diagnosedPeriod;

        ToolSession(UserContext ctx) {
            this.ctx = ctx;
        }

        public InsightPeriod getDiagnosedPeriod() { return diagnosedPeriod; }

        public InsightSnapshot snapshotOf(InsightPeriod p) {
            return p == null ? null : snapshots.get(p.getKey());
        }

        public InsightSnapshot firstSnapshot() {
            for (InsightSnapshot s : snapshots.values()) return s;
            return null;
        }
    }

    public ToolSession newSession(UserContext ctx) {
        return new ToolSession(ctx);
    }

    // ===================== 工具定义（OpenAI tools schema） =====================

    public ArrayNode toolDefinitions() {
        ArrayNode tools = MAPPER.createArrayNode();
        tools.add(fn(GET_BUSINESS_OVERVIEW,
                "获取指定周期的经营总览：净营收、有效订单数、客单价、营销让利、退款额、消费会员数、复购人数/复购率，以及营收/订单/客单价环比变化和按日营收趋势。回答任何经营问题前先调用它。",
                periodParams(false)));
        tools.add(fn(GET_STORE_RANKING,
                "获取指定周期的门店营收排行：门店名称、净营收、订单数、消费会员数、营收占比。适合回答「哪家店最好/最差/各店对比」。",
                periodParams(true)));
        tools.add(fn(GET_MEMBER_HEALTH,
                "获取会员健康度：会员总数、期内新增、沉睡会员数（超过 N 天未到店）、从未消费会员数、沉睡率，以及（有交易数据时）期内消费会员数、复购人数与复购率。",
                periodParams(false)));
        tools.add(fn(GET_COUPON_EFFECT,
                "获取指定周期的券效果：发券数、核销数、核销率、未使用数、过期数，以及上一周期的发放/核销/核销率（用于环比）。",
                periodParams(false)));
        tools.add(fn(GET_PRODUCT_INSIGHT,
                "获取商品洞察：在售商品数、期内有销售的商品数、动销率，以及销售额 TOP 商品。",
                periodParams(false)));
        tools.add(fn(DIAGNOSE,
                "基于真实指标与可配置阈值做经营诊断（不是模型主观判断）：返回命中的异常清单（标题、等级、证据数字、建议）、行动建议（executable=true 表示可一键转交营销 Agent 执行，附 marketingGoal）与经营亮点。给出结论或建议前必须调用。",
                periodParams(false)));
        return tools;
    }

    private ObjectNode periodParams(boolean withTopN) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("type", "object");
        ObjectNode props = params.putObject("properties");
        ObjectNode p = props.putObject("period");
        p.put("type", "string");
        p.put("description", "统计周期：last_7_days 近7天 / last_14_days 近14天 / last_30_days 近30天 / this_week 本周 / last_week 上周 / this_month 本月 / last_month 上月（用户未说明时用 last_30_days）");
        ArrayNode en = p.putArray("enum");
        for (String k : PERIOD_KEYS) en.add(k);
        if (withTopN) {
            ObjectNode t = props.putObject("topN");
            t.put("type", "integer");
            t.put("description", "返回前 N 家门店（默认 5，最多 10）");
        }
        return params;
    }

    private static ObjectNode fn(String name, String desc, ObjectNode params) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("type", "function");
        ObjectNode f = n.putObject("function");
        f.put("name", name);
        f.put("description", desc);
        f.set("parameters", params);
        return n;
    }

    // ===================== 工具分发 =====================

    public ToolOutcome invoke(ToolSession session, String tool, JsonNode args) {
        JsonNode a = args == null || args.isNull() || !args.isObject() ? MAPPER.createObjectNode() : args;
        if (!StringUtils.hasText(tool)) return fail("缺少工具名称");
        if (session == null) return fail("缺少工具会话");
        try {
            switch (tool) {
                case GET_BUSINESS_OVERVIEW: return businessOverview(session, a);
                case GET_STORE_RANKING: return storeRanking(session, a);
                case GET_MEMBER_HEALTH: return memberHealth(session, a);
                case GET_COUPON_EFFECT: return couponEffect(session, a);
                case GET_PRODUCT_INSIGHT: return productInsight(session, a);
                case DIAGNOSE: return diagnose(session, a);
                default: return fail("未知工具：" + tool + "（可用：" + String.join("/", ALL_TOOLS) + "）");
            }
        } catch (BizException e) {
            return fail(e.getMessage() == null ? "业务处理失败" : e.getMessage());
        } catch (Exception e) {
            log.warn("[经营参谋] 工具 {} 执行异常: {}", tool, e.getMessage());
            return fail("工具执行异常：" + e.getMessage());
        }
    }

    // ===================== 工具实现 =====================

    private ToolOutcome businessOverview(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        if (!snap.hasTrade()) return tradeUnavailable(snap);
        InsightPeriod p = snap.getPeriod();
        InsightApiDtos.TradeReport t = snap.getTrade();
        InsightApiDtos.PeriodOverview cur = t.getCurrent();
        InsightApiDtos.PeriodOverview prev = t.getPrevious();

        double revChange = InsightFmt.changePct(cur.getPaidAmount(), prev.getPaidAmount());
        double orderChange = InsightFmt.changePct(BigDecimal.valueOf(cur.getOrderCount()), BigDecimal.valueOf(prev.getOrderCount()));
        double aovChange = InsightFmt.changePct(cur.getAvgTicket(), prev.getAvgTicket());
        double repeatPct = InsightFmt.round1(cur.getRepeatRate() * 100);
        double prevRepeatPct = InsightFmt.round1(prev.getRepeatRate() * 100);
        double repeatChangePt = InsightFmt.round1(repeatPct - prevRepeatPct);

        ObjectNode d = periodNode(p);
        d.put("paidAmount", cur.getPaidAmount());
        d.put("orderCount", cur.getOrderCount());
        d.put("avgTicket", cur.getAvgTicket());
        d.put("promoAmount", cur.getPromoAmount());
        d.put("refundAmount", cur.getRefundAmount());
        d.put("payingMembers", cur.getPayingMembers());
        d.put("repeatBuyers", cur.getRepeatBuyers());
        d.put("repeatRatePct", repeatPct);
        d.put("revenueChangePct", revChange);
        d.put("orderChangePct", orderChange);
        d.put("avgTicketChangePct", aovChange);
        d.put("repeatRateChangePct", repeatChangePt);
        ArrayNode daily = d.putArray("daily");
        for (InsightApiDtos.DailyPoint dp : t.getDaily()) {
            ObjectNode n = daily.addObject();
            n.put("date", dp.getDate());
            n.put("paidAmount", dp.getPaidAmount());
            n.put("orderCount", dp.getOrderCount());
        }
        if (!snap.getWarnings().isEmpty()) d.put("dataWarnings", String.join("；", snap.getWarnings()));

        String summary = p.getLabel() + "（" + p.getFrom() + " ~ " + p.getTo() + "）：净营收 " + InsightFmt.money(cur.getPaidAmount())
                + "（环比 " + InsightFmt.signedPct(revChange) + "），有效订单 " + cur.getOrderCount() + " 笔（环比 "
                + InsightFmt.signedPct(orderChange) + "），客单价 " + InsightFmt.money(cur.getAvgTicket()) + "（环比 "
                + InsightFmt.signedPct(aovChange) + "），会员复购率 " + InsightFmt.pctValue(repeatPct) + "（" + cur.getRepeatBuyers()
                + "/" + cur.getPayingMembers() + "，环比 " + InsightFmt.signedPt(repeatChangePt) + "），营销让利 "
                + InsightFmt.money(cur.getPromoAmount()) + "，退款 " + InsightFmt.money(cur.getRefundAmount());
        return ok(summary, d);
    }

    private ToolOutcome storeRanking(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        if (!snap.hasTrade()) return tradeUnavailable(snap);
        InsightPeriod p = snap.getPeriod();
        InsightApiDtos.TradeReport t = snap.getTrade();
        int topN = intOf(a, "topN", 5);
        if (topN <= 0) topN = 5;
        if (topN > 10) topN = 10;
        List<InsightApiDtos.StoreSales> rows = t.getStoreRanking();
        double total = t.getCurrent().getPaidAmount() == null ? 0.0 : t.getCurrent().getPaidAmount().doubleValue();

        ObjectNode d = periodNode(p);
        d.put("totalStores", rows.size());
        ArrayNode arr = d.putArray("ranking");
        StringBuilder sb = new StringBuilder(p.getLabel()).append("门店营收排行（共 ").append(rows.size()).append(" 家）：");
        int limit = Math.min(topN, rows.size());
        for (int i = 0; i < limit; i++) {
            InsightApiDtos.StoreSales row = rows.get(i);
            double amt = row.getPaidAmount() == null ? 0.0 : row.getPaidAmount().doubleValue();
            double share = total > 0 ? InsightFmt.round1(amt * 100.0 / total) : 0.0;
            ObjectNode n = arr.addObject();
            n.put("rank", i + 1);
            n.put("storeId", row.getStoreId());
            n.put("storeName", snap.storeName(row.getStoreId()));
            n.put("paidAmount", row.getPaidAmount());
            n.put("orderCount", row.getOrderCount());
            n.put("payingMembers", row.getPayingMembers());
            n.put("sharePct", share);
            if (i > 0) sb.append("；");
            sb.append(i + 1).append(") ").append(snap.storeName(row.getStoreId())).append(" ").append(InsightFmt.money(row.getPaidAmount()))
                    .append("（占 ").append(InsightFmt.pctValue(share)).append("，").append(row.getOrderCount()).append(" 笔）");
        }
        if (rows.isEmpty()) sb.append("暂无门店成交数据");
        return ok(sb.toString(), d);
    }

    private ToolOutcome memberHealth(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        InsightPeriod p = snap.getPeriod();
        InsightApiDtos.MemberHealth m = snap.getMemberHealth();
        if (m == null) return fail("会员数据暂不可用，无法获取会员健康度");

        double dormantPct = InsightFmt.round1(m.getDormantRate() * 100);
        ObjectNode d = periodNode(p);
        d.put("totalMembers", m.getTotalMembers());
        d.put("newMembers", m.getNewMembers());
        d.put("dormantMembers", m.getDormantMembers());
        d.put("neverPurchasedMembers", m.getNeverPurchasedMembers());
        d.put("dormantRatePct", dormantPct);
        d.put("dormantDays", m.getDormantDays());
        StringBuilder sb = new StringBuilder(p.getLabel()).append("会员健康：会员总数 ").append(m.getTotalMembers()).append(" 人，期内新增 ")
                .append(m.getNewMembers()).append(" 人，沉睡会员 ").append(m.getDormantMembers()).append(" 人（超过 ")
                .append(m.getDormantDays()).append(" 天未到店，沉睡率 ").append(InsightFmt.pctValue(dormantPct)).append("），从未消费 ")
                .append(m.getNeverPurchasedMembers()).append(" 人");
        if (snap.hasTrade()) {
            InsightApiDtos.PeriodOverview cur = snap.getTrade().getCurrent();
            double repeatPct = InsightFmt.round1(cur.getRepeatRate() * 100);
            d.put("payingMembers", cur.getPayingMembers());
            d.put("repeatBuyers", cur.getRepeatBuyers());
            d.put("repeatRatePct", repeatPct);
            sb.append("；期内消费会员 ").append(cur.getPayingMembers()).append(" 人，复购（≥2 笔）").append(cur.getRepeatBuyers())
                    .append(" 人，复购率 ").append(InsightFmt.pctValue(repeatPct));
        }
        return ok(sb.toString(), d);
    }

    private ToolOutcome couponEffect(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        InsightPeriod p = snap.getPeriod();
        InsightApiDtos.CouponEffect c = snap.getCouponEffect();
        if (c == null) return fail("营销数据暂不可用，无法获取券效果");
        double usedPct = InsightFmt.round1(c.getUsedRate() * 100);
        ObjectNode d = periodNode(p);
        d.put("granted", c.getGranted());
        d.put("used", c.getUsed());
        d.put("unused", c.getUnused());
        d.put("expired", c.getExpired());
        d.put("usedRatePct", usedPct);
        StringBuilder sb = new StringBuilder(p.getLabel()).append("券效果：发放 ").append(c.getGranted()).append(" 张，核销 ")
                .append(c.getUsed()).append(" 张，核销率 ").append(InsightFmt.pctValue(usedPct)).append("，未使用 ")
                .append(c.getUnused()).append(" 张，已过期 ").append(c.getExpired()).append(" 张");
        InsightApiDtos.CouponEffect prev = c.getPrevious();
        if (prev != null) {
            double prevPct = InsightFmt.round1(prev.getUsedRate() * 100);
            double changePt = InsightFmt.round1(usedPct - prevPct);
            d.put("prevGranted", prev.getGranted());
            d.put("prevUsed", prev.getUsed());
            d.put("prevUsedRatePct", prevPct);
            d.put("usedRateChangePct", changePt);
            sb.append("；上期发放 ").append(prev.getGranted()).append(" 张、核销 ").append(prev.getUsed()).append(" 张、核销率 ")
                    .append(InsightFmt.pctValue(prevPct)).append("（环比 ").append(InsightFmt.signedPt(changePt)).append("）");
        }
        return ok(sb.toString(), d);
    }

    private ToolOutcome productInsight(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        if (!snap.hasTrade()) return tradeUnavailable(snap);
        InsightApiDtos.ProductCatalog cat = snap.getCatalog();
        if (cat == null) return fail("商品数据暂不可用，无法获取商品洞察");
        InsightPeriod p = snap.getPeriod();
        InsightApiDtos.TradeReport t = snap.getTrade();
        long onSale = cat.getOnSaleProductCount();
        long sold = t.getSoldProductCount();
        double sellThrough = onSale <= 0 ? 0.0 : InsightFmt.round1(sold * 100.0 / onSale);

        ObjectNode d = periodNode(p);
        d.put("onSaleProductCount", onSale);
        d.put("soldProductCount", sold);
        if (onSale > 0) d.put("sellThroughRatePct", sellThrough);
        ArrayNode top = d.putArray("topProducts");
        StringBuilder sb = new StringBuilder(p.getLabel()).append("商品洞察：在售商品 ").append(onSale).append(" 个，期内有销售 ")
                .append(sold).append(" 个");
        if (onSale > 0) sb.append("，动销率 ").append(InsightFmt.pctValue(sellThrough));
        else sb.append("（在售商品为 0，无法计算动销率）");
        sb.append("；热销 TOP：");
        if (t.getTopProducts().isEmpty()) {
            sb.append("暂无销售商品");
        } else {
            int i = 1;
            for (InsightApiDtos.ProductSales ps : t.getTopProducts()) {
                if (i > 3) break;
                ObjectNode n = top.addObject();
                n.put("productId", ps.getProductId());
                n.put("productName", ps.getProductName());
                n.put("qty", ps.getQty());
                n.put("amount", ps.getAmount());
                if (i > 1) sb.append("；");
                sb.append(i).append(") ").append(ps.getProductName()).append(" 销量 ").append(ps.getQty()).append(" 销售额 ")
                        .append(InsightFmt.money(ps.getAmount()));
                i++;
            }
            // 完整 TOP 列表也写入 data（summary 只展示前 3）
            for (int j = 3; j < t.getTopProducts().size(); j++) {
                InsightApiDtos.ProductSales ps = t.getTopProducts().get(j);
                ObjectNode n = top.addObject();
                n.put("productId", ps.getProductId());
                n.put("productName", ps.getProductName());
                n.put("qty", ps.getQty());
                n.put("amount", ps.getAmount());
            }
        }
        return ok(sb.toString(), d);
    }

    private ToolOutcome diagnose(ToolSession s, JsonNode a) {
        InsightSnapshot snap = snapshot(s, a);
        InsightPeriod p = snap.getPeriod();
        s.diagnosedPeriod = p;
        InsightDiagnosis dg = rules.diagnose(snap);

        ObjectNode d = periodNode(p);
        ArrayNode anomalies = d.putArray("anomalies");
        StringBuilder titles = new StringBuilder();
        for (InsightDtos.AnomalyVO an : dg.getAnomalies()) {
            ObjectNode n = anomalies.addObject();
            n.put("code", an.getCode());
            n.put("level", an.getLevel());
            n.put("title", an.getTitle());
            n.put("evidence", an.getEvidence());
            n.put("advice", an.getAdvice());
            if (titles.length() > 0) titles.append("、");
            titles.append(an.getTitle());
        }
        ArrayNode actions = d.putArray("actions");
        int executableCount = 0;
        for (InsightDtos.ActionVO ac : dg.getActions()) {
            ObjectNode n = actions.addObject();
            n.put("code", ac.getCode());
            n.put("title", ac.getTitle());
            n.put("detail", ac.getDetail());
            n.put("executable", ac.isExecutable());
            if (ac.isExecutable()) {
                n.put("marketingGoal", ac.getMarketingGoal());
                executableCount++;
            }
        }
        ArrayNode highlights = d.putArray("highlights");
        for (String h : dg.getHighlights()) highlights.add(h);
        if (!snap.getWarnings().isEmpty()) d.put("dataWarnings", String.join("；", snap.getWarnings()));

        StringBuilder summary = new StringBuilder("诊断完成（").append(p.getLabel()).append("）：");
        if (dg.getAnomalies().isEmpty()) summary.append("未触发异常阈值");
        else summary.append("命中 ").append(dg.getAnomalies().size()).append(" 项异常：").append(titles);
        summary.append("；给出 ").append(dg.getActions().size()).append(" 条行动建议");
        if (executableCount > 0) summary.append("，其中 ").append(executableCount).append(" 条可一键转交营销 Agent 执行");
        if (!snap.getWarnings().isEmpty()) summary.append("；数据源告警：").append(String.join("；", snap.getWarnings()));
        return ok(summary.toString(), d);
    }

    // ===================== 辅助 =====================

    private InsightSnapshot snapshot(ToolSession s, JsonNode args) {
        InsightPeriod p = InsightPeriod.resolve(text(args, "period"));
        InsightSnapshot snap = s.snapshots.get(p.getKey());
        if (snap == null) {
            snap = gateway.load(s.ctx, p);
            s.snapshots.put(p.getKey(), snap);
        }
        return snap;
    }

    private ToolOutcome tradeUnavailable(InsightSnapshot snap) {
        String w = snap.getWarnings().isEmpty() ? "交易数据暂不可用" : String.join("；", snap.getWarnings());
        return fail("无法获取交易指标（" + w + "），请如实告知用户稍后重试");
    }

    private ObjectNode periodNode(InsightPeriod p) {
        ObjectNode d = MAPPER.createObjectNode();
        d.put("period", p.getKey());
        d.put("periodLabel", p.getLabel());
        d.put("from", p.getFrom().toString());
        d.put("to", p.getTo().toString());
        d.put("previousFrom", p.getPrevFrom().toString());
        d.put("previousTo", p.getPrevTo().toString());
        return d;
    }

    private static ToolOutcome ok(String summary, ObjectNode data) {
        return new ToolOutcome(true, summary, data == null ? MAPPER.createObjectNode() : data);
    }

    private static ToolOutcome fail(String summary) {
        return new ToolOutcome(false, summary, null);
    }

    private static String text(JsonNode args, String field) {
        if (args == null) return null;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return null;
        return v.isTextual() ? v.asText() : v.toString();
    }

    private static int intOf(JsonNode args, String field, int def) {
        if (args == null) return def;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return def;
        if (v.isNumber()) return v.asInt();
        try {
            return Integer.parseInt(v.asText().trim());
        } catch (Exception e) {
            return def;
        }
    }
}
