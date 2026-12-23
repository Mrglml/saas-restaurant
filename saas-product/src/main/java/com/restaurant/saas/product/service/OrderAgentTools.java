package com.restaurant.saas.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.service.AiOrderAssistantService.Dish;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客服 Agent 的只读工具集（大模型 Function Calling 与内置规则规划共用同一批执行器）：
 * search_menu（按关键词/品类/价格/是否含辣搜菜单）、recommend_combo（按人数预算口味搭配推荐）、
 * calc_order_price（按菜单生效价试算）、get_store_info（门店信息）、get_member_info（会员等级/积分/余额）、
 * list_member_coupons（会员券查询）、query_order（订单状态查询）。
 * 全部为只读操作，不落库、不改价、不下单；业务异常转为 ok=false 观察结果，便于模型修正或如实说明。
 */
@Component
public class OrderAgentTools {

    private static final Logger log = LoggerFactory.getLogger(OrderAgentTools.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String SEARCH_MENU = "search_menu";
    public static final String RECOMMEND_COMBO = "recommend_combo";
    public static final String CALC_ORDER_PRICE = "calc_order_price";
    public static final String GET_STORE_INFO = "get_store_info";
    public static final String GET_MEMBER_INFO = "get_member_info";
    public static final String LIST_MEMBER_COUPONS = "list_member_coupons";
    public static final String QUERY_ORDER = "query_order";

    private static final List<String> ALL_TOOLS = Arrays.asList(SEARCH_MENU, RECOMMEND_COMBO, CALC_ORDER_PRICE,
            GET_STORE_INFO, GET_MEMBER_INFO, LIST_MEMBER_COUPONS, QUERY_ORDER);

    private final AiOrderAssistantService assistantService;
    private final MemberFeignClient memberFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final TradeFeignClient tradeFeignClient;
    private final OrgStoreLookupService orgLookup;

    public OrderAgentTools(AiOrderAssistantService assistantService, MemberFeignClient memberFeignClient,
                           MarketingFeignClient marketingFeignClient, TradeFeignClient tradeFeignClient,
                           OrgStoreLookupService orgLookup) {
        this.assistantService = assistantService;
        this.memberFeignClient = memberFeignClient;
        this.marketingFeignClient = marketingFeignClient;
        this.tradeFeignClient = tradeFeignClient;
        this.orgLookup = orgLookup;
    }

    /** 工具执行结果：ok + 中文摘要 + 结构化数据（可含 reply 供规则模式直接作最终回复）。 */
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
        tools.add(fn(SEARCH_MENU,
                "按关键词/品类/最高单价/是否排除含辣菜品筛选门店在售菜单，返回商品 ID、名称、分类、规格、生效价、是否参与会员折扣。",
                props()
                        .add("keyword", "string", "商品名称关键词，如 面、牛肉、酸梅汤（可选）")
                        .add("category", "string", "品类关键词，如 主食/面食/饮品/小食/米饭（可选）")
                        .add("maxPrice", "number", "最高单价（元，可选）")
                        .add("avoidSpicy", "boolean", "是否排除含辣菜品（可选）")
                        .add("limit", "integer", "返回数量 1~20，默认 8（可选）")
                        .build()));
        tools.add(fn(RECOMMEND_COMBO,
                "按人数、预算、口味（辣/不辣）与品类偏好，用门店在售菜单搭配推荐主食+饮品+小食并计算合计金额（总价不超过预算）。",
                props()
                        .add("people", "integer", "用餐人数 1~20，默认 1")
                        .add("budget", "number", "总预算（元，可选）")
                        .add("avoidSpicy", "boolean", "是否不吃辣（可选）")
                        .add("prefer", "string", "品类偏好：面 / 饭 / 饮品 / 小食，或 ANY（可选）")
                        .build()));
        ObjectNode calcParams = props()
                .add("items", "array", "商品清单，每项 {\"productId\":商品ID,\"qty\":数量1~20}")
                .build();
        ObjectNode elem = ((ObjectNode) calcParams.path("properties").path("items")).putObject("items");
        elem.put("type", "object");
        ObjectNode elemProps = elem.putObject("properties");
        elemProps.putObject("productId").put("type", "integer").put("description", "商品 ID");
        elemProps.putObject("qty").put("type", "integer").put("description", "数量 1~20");
        elem.putArray("required").add("productId");
        tools.add(fn(CALC_ORDER_PRICE,
                "按门店在售菜单生效价试算指定商品与数量的合计金额（不落单、不核销优惠）。",
                calcParams,
                "items"));
        tools.add(fn(GET_STORE_INFO,
                "查询当前门店基础信息（名称、地址、联系电话、门店编号、在售商品数）。",
                props().build()));
        tools.add(fn(GET_MEMBER_INFO,
                "查询会员档案：等级、成长值、积分、储值余额、状态（只读）。",
                props().add("memberId", "integer", "会员 ID").build(), "memberId"));
        tools.add(fn(LIST_MEMBER_COUPONS,
                "查询会员持有的优惠券（只读）：可用张数、券面类型（满减/无门槛/折扣）、有效期与状态；可按状态过滤（USABLE 可用）。",
                props()
                        .add("memberId", "integer", "会员 ID")
                        .add("status", "string", "状态过滤：USABLE / LOCKED / USED / EXPIRED（可选）")
                        .add("limit", "integer", "返回条数 1~30，默认 10（可选）")
                        .build(),
                "memberId"));
        tools.add(fn(QUERY_ORDER,
                "按订单号查询订单状态、金额（应付/已付/优惠/券抵扣/积分抵扣）与商品明细（只读）。",
                props().add("orderNo", "string", "订单号，如 O20261218...").build(), "orderNo"));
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

    private static class SchemaBuilder {
        private final ObjectNode props = MAPPER.createObjectNode();

        SchemaBuilder add(String name, String type, String desc) {
            ObjectNode p = props.putObject(name);
            p.put("type", type);
            p.put("description", desc);
            return this;
        }

        ObjectNode build() {
            ObjectNode o = MAPPER.createObjectNode();
            o.put("type", "object");
            o.set("properties", props);
            return o;
        }
    }

    // ===================== 工具分发 =====================

    public ToolOutcome invoke(UserContext ctx, OrgStoreDTO store, List<Dish> menu, String tool, JsonNode args) {
        JsonNode a = args == null || args.isNull() ? MAPPER.createObjectNode() : args;
        if (!a.isObject()) a = MAPPER.createObjectNode();
        if (!StringUtils.hasText(tool)) return fail("缺少工具名称", null);
        try {
            switch (tool) {
                case SEARCH_MENU: return searchMenu(menu, a);
                case RECOMMEND_COMBO: return recommendCombo(store, menu, a);
                case CALC_ORDER_PRICE: return calcOrderPrice(menu, a);
                case GET_STORE_INFO: return getStoreInfo(store, menu);
                case GET_MEMBER_INFO: return getMemberInfo(ctx, a);
                case LIST_MEMBER_COUPONS: return listMemberCoupons(ctx, a);
                case QUERY_ORDER: return queryOrder(ctx, a);
                default: return fail("未知工具：" + tool + "（可用：" + String.join("/", ALL_TOOLS) + "）", null);
            }
        } catch (BizException e) {
            return fail(e.getMessage() == null ? "工具处理失败" : e.getMessage(), null);
        } catch (Exception e) {
            log.warn("[客服 Agent] 工具 {} 执行异常: {}", tool, e.getMessage());
            try {
                BizException be = FeignErrorUtil.toBiz(e);
                return fail(be.getMessage() == null ? ("工具执行异常：" + e.getMessage()) : be.getMessage(), null);
            } catch (Exception ignore) {
                return fail("工具执行异常：" + e.getMessage(), null);
            }
        }
    }

    // ===================== 工具实现 =====================

    private ToolOutcome searchMenu(List<Dish> menu, JsonNode args) {
        String keyword = text(args, "keyword");
        String category = text(args, "category");
        BigDecimal maxPrice = decimalOf(args, "maxPrice");
        boolean avoidSpicy = Boolean.TRUE.equals(boolOf(args, "avoidSpicy"));
        int limit = intOf(args, "limit", 8);
        if (limit < 1) limit = 1;
        if (limit > 20) limit = 20;

        List<Dish> hits = new ArrayList<>();
        for (Dish d : menu) {
            if (avoidSpicy && AiOrderAssistantService.isSpicy(d)) continue;
            if (StringUtils.hasText(keyword) && !d.name.contains(keyword.trim())) continue;
            if (StringUtils.hasText(category)) {
                String c = category.trim();
                String cat = d.categoryName == null ? "" : d.categoryName;
                if (!cat.contains(c) && !kindMatches(d.kind, c)) continue;
            }
            if (maxPrice != null && d.price.compareTo(maxPrice) > 0) continue;
            hits.add(d);
        }
        ArrayNode arr = MAPPER.createArrayNode();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Dish d : hits) {
            if (n >= limit) break;
            ObjectNode it = arr.addObject();
            it.put("productId", d.productId);
            it.put("name", d.name);
            it.put("categoryName", d.categoryName);
            it.put("spec", d.spec == null ? "" : d.spec);
            it.put("unit", d.unit == null ? "" : d.unit);
            it.put("price", d.price);
            it.put("joinMemberDiscount", d.joinMemberDiscount);
            it.put("kind", d.kind);
            if (sb.length() > 0) sb.append("、");
            sb.append("「").append(d.name).append("」¥").append(money(d.price));
            n++;
        }
        ObjectNode data = MAPPER.createObjectNode();
        data.put("count", hits.size());
        data.set("items", arr);
        String reply;
        if (hits.isEmpty()) {
            reply = "没有找到符合条件的在售商品，可以放宽关键词、品类或价格再试试。";
            data.put("reply", reply);
            return ok("筛选到 0 款符合条件的在售商品", data);
        }
        reply = "按条件筛选到 " + hits.size() + " 款在售商品" + (hits.size() > n ? "（展示前 " + n + " 款）" : "") + "："
                + sb + "。";
        data.put("reply", reply);
        return ok("筛选到 " + hits.size() + " 款：" + sb, data);
    }

    private boolean kindMatches(String kind, String category) {
        if ("drink".equals(kind)) return category.contains("饮") || category.contains("喝");
        if ("side".equals(kind)) return category.contains("小食") || category.contains("小吃") || category.contains("配菜");
        if ("main".equals(kind)) return category.contains("主食") || category.contains("面") || category.contains("饭");
        return false;
    }

    private ToolOutcome recommendCombo(OrgStoreDTO store, List<Dish> menu, JsonNode args) {
        int people = intOf(args, "people", 1);
        if (people < 1) people = 1;
        if (people > 20) people = 20;
        BigDecimal budget = decimalOf(args, "budget");
        if (budget != null && budget.compareTo(BigDecimal.ZERO) <= 0) budget = null;
        boolean avoidSpicy = Boolean.TRUE.equals(boolOf(args, "avoidSpicy"));
        String prefer = text(args, "prefer");

        StringBuilder hint = new StringBuilder();
        hint.append(people).append("个人吃");
        if (budget != null) hint.append("，预算").append(plain(budget)).append("元以内");
        if (avoidSpicy) hint.append("，不辣");
        if (StringUtils.hasText(prefer)) {
            String p = prefer.trim();
            if (p.contains("面")) hint.append("，想吃面");
            else if (p.contains("饭")) hint.append("，想吃米饭");
            else if (p.contains("饮") || p.contains("喝")) hint.append("，来点喝的");
            else if (p.contains("小食") || p.contains("小吃") || p.contains("凉菜")) hint.append("，来点小吃");
        }
        AiDtos.OrderAssistantVO ans = assistantService.ruleAnswer(store, menu, hint.toString());

        ObjectNode data = MAPPER.createObjectNode();
        data.set("recommendations", MAPPER.valueToTree(ans.getRecommendations()));
        data.put("totalAmount", ans.getTotalAmount());
        data.put("reply", ans.getReply());
        if (ans.getRecommendations().isEmpty()) {
            return ok(ans.getReply(), data);
        }
        StringBuilder sb = new StringBuilder("推荐 ").append(ans.getRecommendations().size()).append(" 项：");
        for (int i = 0; i < ans.getRecommendations().size(); i++) {
            AiDtos.Recommendation r = ans.getRecommendations().get(i);
            if (i > 0) sb.append("、");
            sb.append("「").append(r.getName()).append("」×").append(r.getQty());
        }
        sb.append("，合计 ¥").append(money(ans.getTotalAmount()));
        return ok(sb.toString(), data);
    }

    private ToolOutcome calcOrderPrice(List<Dish> menu, JsonNode args) {
        JsonNode items = args.get("items");
        if (items == null || !items.isArray() || items.size() == 0) return fail("items 必填且不能为空数组", null);
        if (items.size() > 20) return fail("items 最多 20 项", null);
        Map<Long, Dish> byId = new LinkedHashMap<>();
        for (Dish d : menu) byId.put(d.productId, d);

        List<AiDtos.Recommendation> recs = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int totalQty = 0;
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : items) {
            Long pid = longOf(n, "productId");
            if (pid == null) return fail("items 中每项必须提供 productId", null);
            Dish d = byId.get(pid);
            if (d == null) return fail("商品 #" + pid + " 不在本店在售菜单中（可能已下架或无库存），请先用 search_menu 确认商品 ID", null);
            int qty = intOf(n, "qty", 1);
            if (qty < 1 || qty > 20) return fail("商品「" + d.name + "」的 qty 需在 1~20 之间", null);
            AiDtos.Recommendation r = assistantService.toRec(d, qty, "价格试算");
            recs.add(r);
            total = total.add(r.getSubtotal());
            totalQty += qty;
            if (sb.length() > 0) sb.append("、");
            sb.append("「").append(d.name).append("」¥").append(money(d.price)).append("×").append(qty)
                    .append("=¥").append(money(r.getSubtotal()));
        }
        total = total.setScale(2, RoundingMode.HALF_UP);
        StringBuilder memberHint = new StringBuilder();
        for (AiDtos.Recommendation r : recs) {
            if (Boolean.TRUE.equals(r.getJoinMemberDiscount())) {
                if (memberHint.length() > 0) memberHint.append("、");
                memberHint.append("「").append(r.getName()).append("」");
            }
        }
        String reply = "价格试算（" + recs.size() + " 项共 " + totalQty + " 件）：" + sb + "；合计 ¥" + money(total) + "。"
                + (memberHint.length() > 0 ? memberHint + "参与会员折扣（具体折扣以会员等级规则与结算页为准）。" : "")
                + "实际优惠以结算页为准。";
        ObjectNode data = MAPPER.createObjectNode();
        data.set("recommendations", MAPPER.valueToTree(recs));
        data.put("totalAmount", total);
        data.put("reply", reply);
        return ok("试算 " + recs.size() + " 项共 " + totalQty + " 件，合计 ¥" + money(total), data);
    }

    private ToolOutcome getStoreInfo(OrgStoreDTO store, List<Dish> menu) {
        String reply = "【" + store.getName() + "】地址："
                + (StringUtils.hasText(store.getAddress()) ? store.getAddress() : "暂未维护详细地址")
                + "；联系电话：" + (StringUtils.hasText(store.getContactPhone()) ? store.getContactPhone() : "暂未维护")
                + "；门店编号：" + (StringUtils.hasText(store.getCode()) ? store.getCode() : "-")
                + "；当前在售 " + menu.size() + " 款商品。营业时间请以门店公示为准。";
        ObjectNode data = MAPPER.createObjectNode();
        data.put("name", store.getName());
        data.put("address", store.getAddress() == null ? "" : store.getAddress());
        data.put("contactPhone", store.getContactPhone() == null ? "" : store.getContactPhone());
        data.put("code", store.getCode() == null ? "" : store.getCode());
        data.put("onSaleCount", menu.size());
        data.put("reply", reply);
        return ok(reply, data);
    }

    private ToolOutcome getMemberInfo(UserContext ctx, JsonNode args) {
        Long memberId = longOf(args, "memberId");
        if (memberId == null || memberId <= 0) return fail("memberId 必填（正整数）", null);
        ToolOutcome denied = checkMemberScope(ctx, memberId);
        if (denied != null) return denied;
        MemberApiDtos.MemberBrief m;
        try {
            m = memberFeignClient.getMember(memberId, ctx.getTenantId());
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            return fail("查询会员 #" + memberId + " 失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), null);
        }
        if (m == null) return fail("会员 #" + memberId + " 不存在", null);
        String reply = "会员 #" + m.getId() + "（" + (StringUtils.hasText(m.getName()) ? m.getName() : "未命名")
                + (StringUtils.hasText(m.getPhoneMask()) ? "，" + m.getPhoneMask() : "") + "）：等级 " + m.getTierNo()
                + "，积分 " + m.getPoints() + "，储值余额 ¥" + money(m.getBalance() == null ? BigDecimal.ZERO : m.getBalance())
                + "，成长值 " + m.getGrowth() + "。";
        ObjectNode data = MAPPER.createObjectNode();
        data.put("memberId", m.getId());
        data.put("name", m.getName());
        data.put("phoneMask", m.getPhoneMask());
        data.put("tierNo", m.getTierNo());
        data.put("growth", m.getGrowth());
        data.put("points", m.getPoints());
        data.put("balance", m.getBalance());
        data.put("status", m.getStatus());
        data.put("reply", reply);
        return ok(reply, data);
    }

    private ToolOutcome listMemberCoupons(UserContext ctx, JsonNode args) {
        Long memberId = longOf(args, "memberId");
        if (memberId == null || memberId <= 0) return fail("memberId 必填（正整数）", null);
        ToolOutcome denied = checkMemberScope(ctx, memberId);
        if (denied != null) return denied;
        String status = text(args, "status");
        if (StringUtils.hasText(status)) status = status.trim().toUpperCase();
        int limit = intOf(args, "limit", 10);
        if (limit < 1) limit = 1;
        if (limit > 30) limit = 30;
        MarketingApiDtos.MemberCouponsResp resp;
        try {
            resp = marketingFeignClient.memberCoupons(memberId, ctx.getTenantId(), status, limit);
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            return fail("查询会员 #" + memberId + " 优惠券失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), null);
        }
        if (resp == null) return fail("查询会员 #" + memberId + " 优惠券失败：营销服务无返回", null);

        ArrayNode arr = MAPPER.createArrayNode();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        if (resp.getCoupons() != null) {
            for (MarketingApiDtos.MemberCouponBrief c : resp.getCoupons()) {
                ObjectNode it = arr.addObject();
                it.put("instanceId", c.getInstanceId());
                it.put("activityId", c.getActivityId());
                it.put("name", c.getName());
                it.put("couponType", c.getCouponType());
                it.put("thresholdAmount", c.getThresholdAmount());
                it.put("discountAmount", c.getDiscountAmount());
                it.put("discountRate", c.getDiscountRate());
                it.put("status", c.getStatus());
                it.put("validFrom", c.getValidFrom() == null ? "" : c.getValidFrom().toString());
                it.put("validTo", c.getValidTo() == null ? "" : c.getValidTo().toString());
                if (n < 5) {
                    if (sb.length() > 0) sb.append("；");
                    sb.append("「").append(c.getName()).append("」").append(couponFace(c))
                            .append("（").append(c.getStatus()).append("）");
                }
                n++;
            }
        }
        String reply;
        if (resp.getTotal() <= 0) {
            String st = !StringUtils.hasText(status) ? "" : ("USABLE".equals(status) ? "可用的" : "状态为 " + status + " 的");
            reply = "会员 #" + memberId + " 当前没有" + st + "优惠券。";
        } else {
            reply = "会员 #" + memberId + " 共有 " + resp.getTotal() + " 张"
                    + (StringUtils.hasText(status) ? "状态为 " + status + " 的" : "") + "优惠券，其中当前可用 " + resp.getUsable() + " 张"
                    + (sb.length() > 0 ? "：" + sb + (resp.getTotal() > 5 ? " 等" : "") : "") + "。";
        }
        ObjectNode data = MAPPER.createObjectNode();
        data.put("memberId", memberId);
        data.put("total", resp.getTotal());
        data.put("usable", resp.getUsable());
        data.set("coupons", arr);
        data.put("reply", reply);
        return ok("会员 #" + memberId + " 优惠券：共 " + resp.getTotal() + " 张，可用 " + resp.getUsable() + " 张", data);
    }

    private String couponFace(MarketingApiDtos.MemberCouponBrief c) {
        String type = c.getCouponType() == null ? "" : c.getCouponType();
        if ("PERCENT".equals(type)) {
            BigDecimal rate = c.getDiscountRate();
            String txt = rate == null ? "-" : plain(rate.multiply(BigDecimal.TEN));
            return "满" + plain(c.getThresholdAmount()) + "打" + txt + "折";
        }
        if ("NO_THRESHOLD".equals(type)) return "无门槛减" + money(c.getDiscountAmount());
        return "满" + plain(c.getThresholdAmount()) + "减" + money(c.getDiscountAmount());
    }

    private ToolOutcome queryOrder(UserContext ctx, JsonNode args) {
        String orderNo = text(args, "orderNo");
        if (!StringUtils.hasText(orderNo)) return fail("orderNo 必填", null);
        orderNo = orderNo.trim();
        if (orderNo.length() > 40) return fail("orderNo 过长", null);
        TradeApiDtos.OrderBrief o;
        try {
            o = tradeFeignClient.orderBrief(orderNo, ctx.getTenantId());
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            return fail("查询订单 " + orderNo + " 失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), null);
        }
        if (o == null) return fail("订单 " + orderNo + " 不存在", null);
        // 订单归属门店需在当前操作人数据范围内（DEF-017）：范围外不返回任何订单金额/商品明细
        try {
            if (!orderStoreInScope(ctx, o.getStoreId())) return fail("该订单不在您的数据范围内", null);
        } catch (BizException e) {
            return fail("查询订单 " + orderNo + " 失败：" + e.getMessage(), null);
        }
        StringBuilder items = new StringBuilder();
        if (o.getItems() != null) {
            for (TradeApiDtos.OrderItemBrief it : o.getItems()) {
                if (items.length() > 0) items.append("、");
                items.append("「").append(it.getProductName()).append("」×").append(it.getQty());
            }
        }
        String reply = "订单 " + o.getOrderNo() + "（" + o.getOrderType() + "）：状态 " + o.getStatus()
                + "，应付 ¥" + money(o.getPayableAmount()) + (o.getPaidAmount() != null && o.getPaidAmount().compareTo(BigDecimal.ZERO) > 0
                ? "，已付 ¥" + money(o.getPaidAmount()) : "")
                + "（优惠 ¥" + money(o.getPromoAmount()) + "，券抵扣 ¥" + money(o.getCouponAmount())
                + "，积分抵扣 ¥" + money(o.getPointsAmount()) + "）"
                + (items.length() > 0 ? "；商品：" + items : "") + "。"
                + (o.getPaidTime() != null ? "支付时间 " + o.getPaidTime().toString().replace('T', ' ') + "。" : "")
                + (o.getClosedTime() != null ? "关闭时间 " + o.getClosedTime().toString().replace('T', ' ') + "。" : "");
        ObjectNode data = MAPPER.createObjectNode();
        data.put("orderNo", o.getOrderNo());
        data.put("orderType", o.getOrderType());
        data.put("status", o.getStatus());
        data.put("storeId", o.getStoreId());
        data.put("memberId", o.getMemberId());
        data.put("totalAmount", o.getTotalAmount());
        data.put("promoAmount", o.getPromoAmount());
        data.put("couponAmount", o.getCouponAmount());
        data.put("pointsAmount", o.getPointsAmount());
        data.put("payableAmount", o.getPayableAmount());
        data.put("paidAmount", o.getPaidAmount());
        data.set("items", MAPPER.valueToTree(o.getItems() == null ? new ArrayList<>() : o.getItems()));
        data.put("reply", reply);
        return ok("订单 " + o.getOrderNo() + " 状态 " + o.getStatus() + "，应付 ¥" + money(o.getPayableAmount()), data);
    }

    // ===================== 数据范围校验（DEF-017） =====================

    /**
     * 内部只读接口按租户放行，工具层必须先按操作人数据范围收敛：
     * ALL 不限；BRAND 本品牌会员；STORE/CUSTOM 本店会员；其他/缺范围一律拒绝。
     */
    private boolean memberInScope(UserContext ctx, Long memberId) {
        String scope = ctx.getDataScope();
        if (scope == null) return false;
        if ("ALL".equals(scope)) return true;
        List<Long> allowed;
        if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) return false;
            allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, 5000);
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return false;
            allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), 5000);
        } else {
            return false;
        }
        return allowed != null && allowed.contains(memberId);
    }

    /** 会员范围校验：返回 null 表示放行，否则返回失败结果（不返回任何会员/券明细）。 */
    private ToolOutcome checkMemberScope(UserContext ctx, Long memberId) {
        try {
            if (memberInScope(ctx, memberId)) return null;
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            return fail("查询会员 #" + memberId + " 失败：" + (be.getMessage() == null ? e.getMessage() : be.getMessage()), null);
        }
        return fail("该会员不在您的数据范围内", null);
    }

    /** 订单归属门店范围：ALL 不限；BRAND 本品牌门店；STORE/CUSTOM 本店；门店不存在/越权均视为范围外。 */
    private boolean orderStoreInScope(UserContext ctx, Long storeId) {
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) return true;
        if (storeId == null || storeId <= 0) return false;
        try {
            orgLookup.checkStoreAccess(ctx, storeId);
            return true;
        } catch (BizException e) {
            if (e.getCode() == ErrorCode.FORBIDDEN.getCode() || e.getCode() == ErrorCode.NOT_FOUND.getCode()) return false;
            throw e;
        }
    }

    // ===================== 参数解析工具 =====================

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

    static int intOf(JsonNode args, String field, int def) {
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

    static BigDecimal decimalOf(JsonNode args, String field) {
        if (args == null) return null;
        JsonNode v = args.get(field);
        if (v == null || v.isNull()) return null;
        try {
            String s = v.isNumber() ? v.decimalValue().toPlainString() : v.asText().trim();
            if (s.isEmpty()) return null;
            return new BigDecimal(s);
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

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    private static String money(BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
