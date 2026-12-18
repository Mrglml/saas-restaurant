package com.restaurant.saas.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdCategory;
import com.restaurant.saas.product.mapper.ProdCategoryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 智能客服 / 推荐点餐：以门店在售菜单（真实售价/会员折扣/库存）为唯一上下文，
 * 回答门店咨询并按人数、预算、口味（辣/不辣）、品类（面/饭/饮品/小食）推荐搭配。
 * 配置 AI_API_KEY 且 AI_ENABLED=true 时走 OpenAI 兼容大模型（推荐商品 ID 由服务端回填真实价格），
 * 未配置或调用失败时自动降级为内置规则推荐（离线可演示）。
 */
@Service
public class AiOrderAssistantService {

    private static final Logger log = LoggerFactory.getLogger(AiOrderAssistantService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<String> DEFAULT_SUGGESTIONS = Arrays.asList(
            "两个人吃，预算100以内推荐一下",
            "有哪些不辣的菜？",
            "来点喝的",
            "门店地址在哪里？");

    private final StoreProductService storeProductService;
    private final OrgStoreLookupService orgLookup;
    private final ProdCategoryMapper categoryMapper;
    private final LlmClient llmClient;

    public AiOrderAssistantService(StoreProductService storeProductService, OrgStoreLookupService orgLookup,
                                   ProdCategoryMapper categoryMapper, LlmClient llmClient) {
        this.storeProductService = storeProductService;
        this.orgLookup = orgLookup;
        this.categoryMapper = categoryMapper;
        this.llmClient = llmClient;
    }

    // ===================== 入口 =====================

    public AiDtos.OrderAssistantVO assistant(UserContext ctx, AiDtos.OrderAssistantReq req) {
        if (ctx == null) throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        if (req == null || req.getStoreId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        }
        String message = req.getMessage() == null ? "" : req.getMessage().trim();
        if (!StringUtils.hasText(message)) throw new BizException(ErrorCode.BAD_REQUEST, "请输入您想咨询的内容");
        if (message.length() > 300) throw new BizException(ErrorCode.BAD_REQUEST, "咨询内容请控制在 300 字以内");

        Long storeId = req.getStoreId();
        orgLookup.checkStoreAccess(ctx, storeId);
        OrgStoreDTO store = orgLookup.requireStore(ctx.getTenantId(), storeId);

        List<Dish> menu = loadMenu(ctx, storeId);
        AiDtos.OrderAssistantVO vo;
        if (llmClient.isLlmAvailable()) {
            AiDtos.OrderAssistantVO byLlm = tryLlm(store, menu, message, req.getHistory());
            if (byLlm != null) {
                vo = byLlm;
                vo.setSource("LLM");
                vo.setSourceLabel("大模型 · " + llmClient.modelName());
            } else {
                vo = ruleAnswer(store, menu, message);
                vo.setSource("RULE_FALLBACK");
                vo.setSourceLabel("内置规则推荐（AI 暂不可用，已降级）");
            }
        } else {
            vo = ruleAnswer(store, menu, message);
            vo.setSource("RULE");
            vo.setSourceLabel("内置规则推荐（未配置 AI_API_KEY）");
        }
        vo.setStoreId(storeId);
        vo.setStoreName(store.getName());
        return vo;
    }

    /** 菜单快照：门店在售 + 商品启用 + 有库存；价格取生效价（门店覆盖价/最低 SKU 价/建议价）。 */
    private List<Dish> loadMenu(UserContext ctx, Long storeId) {
        Map<Long, String> catNames = new HashMap<>();
        for (ProdCategory c : categoryMapper.selectList(new LambdaQueryWrapper<ProdCategory>()
                .eq(ProdCategory::getTenantId, ctx.getTenantId()))) {
            catNames.put(c.getId(), c.getName());
        }
        List<ProductDtos.StoreProductVO> list = storeProductService.list(ctx, storeId, null, null, null);
        List<Dish> menu = new ArrayList<>();
        for (ProductDtos.StoreProductVO vo : list) {
            if (vo.getStoreStatus() == null || vo.getStoreStatus() != 1) continue;
            if (vo.getProductStatus() == null || vo.getProductStatus() != 1) continue;
            if (vo.getStock() != null && vo.getStock() <= 0) continue;
            Dish d = new Dish();
            d.productId = vo.getProductId();
            d.name = vo.getProductName() == null ? "" : vo.getProductName();
            d.spec = vo.getSpec();
            d.unit = vo.getUnit();
            d.categoryId = vo.getCategoryId();
            d.categoryName = catNames.getOrDefault(vo.getCategoryId(), "其他");
            d.price = vo.getEffectivePrice() == null ? BigDecimal.ZERO : vo.getEffectivePrice().setScale(2, RoundingMode.HALF_UP);
            d.joinMemberDiscount = Boolean.TRUE.equals(vo.getJoinMemberDiscount());
            d.kind = kindOf(d);
            menu.add(d);
        }
        menu.sort(Comparator.comparing((Dish d) -> d.categoryId == null ? 0L : d.categoryId)
                .thenComparing(d -> d.productId == null ? 0L : d.productId));
        return menu;
    }

    // ===================== 内置规则推荐 =====================

    private AiDtos.OrderAssistantVO ruleAnswer(OrgStoreDTO store, List<Dish> menu, String message) {
        AiDtos.OrderAssistantVO vo = new AiDtos.OrderAssistantVO();
        vo.getSuggestions().addAll(DEFAULT_SUGGESTIONS);
        vo.setTotalAmount(BigDecimal.ZERO);

        if (menu.isEmpty()) {
            vo.setReply("【" + store.getName() + "】当前暂无在售商品，请稍后再来看看或联系门店咨询。");
            return vo;
        }
        // 门店信息 FAQ
        if (containsAny(message, "地址", "在哪", "哪里", "位置", "怎么走", "哪个路", "门店号")) {
            StringBuilder sb = new StringBuilder("【").append(store.getName()).append("】");
            if (StringUtils.hasText(store.getAddress())) sb.append("地址：").append(store.getAddress()).append("。");
            else sb.append("暂未维护详细地址，请以门店公示为准。");
            if (StringUtils.hasText(store.getContactPhone())) sb.append("联系电话：").append(store.getContactPhone()).append("。");
            if (StringUtils.hasText(store.getCode())) sb.append("门店编号：").append(store.getCode()).append("。");
            vo.setReply(sb.toString());
            return vo;
        }
        if (containsAny(message, "电话", "手机号", "联系方式", "联系")) {
            vo.setReply(StringUtils.hasText(store.getContactPhone())
                    ? "【" + store.getName() + "】联系电话：" + store.getContactPhone() + "。"
                    : "【" + store.getName() + "】暂未维护联系电话，请以门店公示为准。");
            return vo;
        }
        if (containsAny(message, "营业", "几点", "开门", "关门", "打烊")) {
            vo.setReply("【" + store.getName() + "】营业时间请以门店公示为准"
                    + (StringUtils.hasText(store.getContactPhone())
                    ? "，也可致电 " + store.getContactPhone() + " 咨询。" : "。"));
            return vo;
        }
        if (message.matches("(?s)^(你好|您好|hi|hello|嗨|哈喽|在吗|老板)[!！。.？?~～\\s]*$")) {
            vo.setReply("您好！我是「" + store.getName() + "」的 AI 点餐助手，当前在售 " + menu.size()
                    + " 款商品。您可以告诉我人数和预算，例如「两个人吃，预算100以内推荐一下」，"
                    + "也可以问「有哪些不辣的菜？」或「门店地址在哪里？」");
            return vo;
        }

        // 条件解析
        boolean avoidSpicy = message.matches(".*(不辣|不要辣|不吃辣|不能吃辣|清淡|免辣).*");
        boolean wantSpicy = !avoidSpicy && message.matches(".*(辣|香辣|麻辣|酸辣).*");
        boolean wantDrink = containsAny(message, "喝", "饮", "饮料", "果汁", "解渴", "酸梅汤", "奶茶", "咖啡", "雪梨");
        boolean wantSide = containsAny(message, "小吃", "小食", "小菜", "配菜", "点心", "零嘴", "凉菜");
        boolean wantNoodle = message.contains("面");
        boolean wantRice = message.contains("饭");
        int people = peopleOf(message);
        BigDecimal budget = budgetOf(message);
        Matcher perM = Pattern.compile("人均\\s*(\\d+(?:\\.\\d+)?)").matcher(message);
        if (perM.find()) {
            budget = new BigDecimal(perM.group(1)).multiply(BigDecimal.valueOf(people)).setScale(2, RoundingMode.HALF_UP);
        }

        List<Dish> pool = new ArrayList<>();
        for (Dish d : menu) {
            if (avoidSpicy && isSpicy(d)) continue;
            pool.add(d);
        }
        List<Dish> mains = new ArrayList<>();
        List<Dish> drinks = new ArrayList<>();
        List<Dish> sides = new ArrayList<>();
        for (Dish d : pool) {
            if ("drink".equals(d.kind)) drinks.add(d);
            else if ("side".equals(d.kind)) sides.add(d);
            else mains.add(d);
        }

        // 纯饮品 / 纯小食意图
        if (wantDrink && !wantNoodle && !wantRice && !wantSide) {
            if (drinks.isEmpty()) {
                vo.setReply("本店当前在售暂无可推荐的饮品，可以看看主食或小食。");
                return vo;
            }
            return simplePick(vo, store, drinks, people, budget, "解渴饮品");
        }
        if (wantSide && !wantNoodle && !wantRice && !wantDrink) {
            if (sides.isEmpty()) {
                vo.setReply("本店当前在售暂无可推荐的小食，可以试试主食或饮品。");
                return vo;
            }
            return simplePick(vo, store, sides, Math.min(people, 2), budget, "休闲小食");
        }

        // 主食筛选
        List<Dish> candidates = new ArrayList<>(mains);
        if (wantNoodle) {
            List<Dish> f = filterByName(candidates, "面");
            if (!f.isEmpty()) candidates = f;
        } else if (wantRice) {
            List<Dish> f = filterByName(candidates, "饭");
            if (!f.isEmpty()) candidates = f;
        }
        if (candidates.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (Dish d : pool) {
                if (names.length() > 0) names.append("、");
                names.append(d.name);
                if (names.length() > 80) break;
            }
            vo.setReply("没有找到完全符合要求的菜品" + (avoidSpicy ? "（已排除含辣菜品）" : "") + "。本店当前在售："
                    + names + "。可以换个口味或放宽预算再试试。");
            return vo;
        }

        BigDecimal perCap = budget == null ? null
                : budget.divide(BigDecimal.valueOf(people), 2, RoundingMode.HALF_UP);
        candidates.sort(mainComparator(wantSpicy));
        Dish main = null;
        if (perCap != null) {
            for (Dish d : candidates) {
                if (d.price.compareTo(perCap) <= 0) {
                    main = d;
                    break;
                }
            }
        } else {
            main = candidates.get(0);
        }
        if (main == null) {
            Dish cheapest = Collections.min(candidates, Comparator.comparing((Dish d) -> d.price));
            BigDecimal suggest = cheapest.price.multiply(BigDecimal.valueOf(people)).setScale(2, RoundingMode.HALF_UP);
            vo.setReply("按 " + people + " 人、预算 " + plain(budget) + " 元（人均约 " + plain(perCap) + " 元）来看，本店最便宜的主食是「"
                    + cheapest.name + "」" + cheapest.price.toPlainString() + " 元/份，预算略显紧张。建议把预算提高到约 "
                    + suggest.toPlainString() + " 元，或者告诉我只看看饮品/小食。");
            return vo;
        }

        List<AiDtos.Recommendation> recs = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        AiDtos.Recommendation mainRec = toRec(main, people, mainReason(main, wantSpicy, avoidSpicy));
        recs.add(mainRec);
        total = total.add(mainRec.getSubtotal());
        BigDecimal remaining = budget == null ? null : budget.subtract(total);

        // 饮品（按人数 1 杯；预算不足则尝试 1 杯，仍不足则跳过）
        if (!drinks.isEmpty()) {
            int qty = people;
            Dish drink = pickFit(drinks, remaining, qty, drinkComparator());
            if (drink == null && people > 1) {
                qty = 1;
                drink = pickFit(drinks, remaining, qty, drinkComparator());
            }
            if (drink != null) {
                AiDtos.Recommendation r = toRec(drink, qty, "搭配饮品" + (drink.joinMemberDiscount ? "、参与会员折扣" : ""));
                recs.add(r);
                total = total.add(r.getSubtotal());
                remaining = budget == null ? null : budget.subtract(total);
            }
        }
        // 小食（多人或明确要小食时加 1 份；有预算余量时也尝试搭配）
        if (!sides.isEmpty() && (wantSide || people >= 2 || (budget != null && remaining != null))) {
            int qty = people >= 4 ? 2 : 1;
            Dish side = pickFit(sides, remaining, qty, sideComparator());
            if (side != null) {
                AiDtos.Recommendation r = toRec(side, qty, "搭配小食" + (side.joinMemberDiscount ? "、参与会员折扣" : ""));
                recs.add(r);
                total = total.add(r.getSubtotal());
            }
        }

        vo.setRecommendations(recs);
        vo.setTotalAmount(total.setScale(2, RoundingMode.HALF_UP));

        StringBuilder sb = new StringBuilder();
        sb.append("根据「").append(store.getName()).append("」在售菜单");
        if (people > 1) sb.append("，为 ").append(people).append(" 位推荐");
        if (budget != null) sb.append("（预算 ").append(plain(budget)).append(" 元以内）");
        sb.append("：");
        for (int i = 0; i < recs.size(); i++) {
            AiDtos.Recommendation r = recs.get(i);
            if (i > 0) sb.append("、");
            sb.append("「").append(r.getName()).append("」×").append(r.getQty());
        }
        sb.append("，合计约 ¥").append(vo.getTotalAmount().toPlainString()).append("。");
        for (AiDtos.Recommendation r : recs) {
            if (Boolean.TRUE.equals(r.getJoinMemberDiscount()) && r == mainRec) {
                sb.append("其中「").append(r.getName()).append("」参与会员折扣，会员下单更划算。");
                break;
            }
        }
        if (avoidSpicy) sb.append("已为您避开含辣菜品。");
        if (wantDrink && !drinks.isEmpty()) sb.append("饮品已按人数搭配。");
        sb.append("需要换口味或调整预算，直接告诉我。");
        String prefix = "";
        if (avoidSpicy && (message.contains("哪些") || message.contains("有什么") || message.contains("什么菜"))) {
            StringBuilder nb = new StringBuilder("本店当前在售的不辣菜品有：");
            int cnt = 0;
            for (Dish d : pool) {
                if (cnt >= 8) break;
                if (cnt > 0) nb.append("、");
                nb.append("「").append(d.name).append("」");
                cnt++;
            }
            nb.append("。");
            prefix = nb.toString();
        }
        vo.setReply(prefix + sb.toString());
        return vo;
    }

    private AiDtos.OrderAssistantVO simplePick(AiDtos.OrderAssistantVO vo, OrgStoreDTO store, List<Dish> candidates,
                                              int qty, BigDecimal budget, String reason) {
        List<Dish> sorted = new ArrayList<>(candidates);
        sorted.sort(drinkComparator());
        Dish pick = pickFit(sorted, budget, Math.max(1, qty), drinkComparator());
        if (pick == null) {
            pick = sorted.get(0);
            qty = 1;
            if (budget != null && pick.price.multiply(BigDecimal.valueOf(qty)).compareTo(budget) > 0) {
                vo.setReply("按预算 " + plain(budget) + " 元来看，「" + store.getName() + "」最便宜的选项是「" + pick.name
                        + "」" + pick.price.toPlainString() + " 元，预算略显紧张，可以适当提高预算再试试。");
                return vo;
            }
        }
        AiDtos.Recommendation r = toRec(pick, qty, reason);
        vo.getRecommendations().add(r);
        vo.setTotalAmount(r.getSubtotal());
        vo.setReply("根据「" + store.getName() + "」在售菜单为您推荐：" + "「" + pick.name + "」×" + qty
                + "，合计约 ¥" + r.getSubtotal().toPlainString() + "。"
                + (pick.joinMemberDiscount ? "该商品参与会员折扣。" : "")
                + "想换别的口味可以继续告诉我。");
        return vo;
    }

    private List<Dish> filterByName(List<Dish> list, String kw) {
        List<Dish> out = new ArrayList<>();
        for (Dish d : list) if (d.name.contains(kw)) out.add(d);
        return out;
    }

    private Comparator<Dish> mainComparator(boolean wantSpicy) {
        return (a, b) -> {
            int sa = mainScore(a, wantSpicy);
            int sb = mainScore(b, wantSpicy);
            if (sa != sb) return Integer.compare(sb, sa);
            int pc = a.price.compareTo(b.price);
            if (pc != 0) return pc;
            return Long.compare(a.productId == null ? 0 : a.productId, b.productId == null ? 0 : b.productId);
        };
    }

    private int mainScore(Dish d, boolean wantSpicy) {
        int s = 0;
        if (d.name.contains("招牌")) s += 30;
        if (wantSpicy && isSpicy(d)) s += 45;
        if (d.joinMemberDiscount) s += 10;
        return s;
    }

    private Comparator<Dish> drinkComparator() {
        return (a, b) -> {
            int pc = a.price.compareTo(b.price);
            if (pc != 0) return pc;
            int mc = Boolean.compare(b.joinMemberDiscount, a.joinMemberDiscount);
            if (mc != 0) return mc;
            return Long.compare(a.productId == null ? 0 : a.productId, b.productId == null ? 0 : b.productId);
        };
    }

    private Comparator<Dish> sideComparator() {
        return (a, b) -> {
            int pc = b.price.compareTo(a.price);
            if (pc != 0) return pc;
            return Long.compare(a.productId == null ? 0 : a.productId, b.productId == null ? 0 : b.productId);
        };
    }

    /** 在剩余预算内挑选（remaining=null 表示无预算上限）。 */
    private Dish pickFit(List<Dish> candidates, BigDecimal remaining, int qty, Comparator<Dish> cmp) {
        List<Dish> sorted = new ArrayList<>(candidates);
        sorted.sort(cmp);
        for (Dish d : sorted) {
            BigDecimal need = d.price.multiply(BigDecimal.valueOf(qty));
            if (remaining == null || need.compareTo(remaining) <= 0) return d;
        }
        return null;
    }

    private String mainReason(Dish d, boolean wantSpicy, boolean avoidSpicy) {
        List<String> bits = new ArrayList<>();
        if (d.name.contains("招牌")) bits.add("招牌");
        if (wantSpicy && isSpicy(d)) bits.add("香辣过瘾");
        if (avoidSpicy) bits.add("不辣");
        if (d.joinMemberDiscount) bits.add("参与会员折扣");
        StringBuilder sb = new StringBuilder();
        for (String b : bits) {
            if (sb.length() > 0) sb.append("、");
            sb.append(b);
        }
        if (sb.length() == 0) sb.append("主食推荐");
        return sb.toString();
    }

    private static boolean isSpicy(Dish d) {
        return d.name.matches(".*(辣|麻辣|酸辣|藤椒).*");
    }

    private AiDtos.Recommendation toRec(Dish d, int qty, String reason) {
        AiDtos.Recommendation r = new AiDtos.Recommendation();
        r.setProductId(d.productId);
        r.setName(d.name);
        r.setSpec(d.spec);
        r.setUnit(d.unit);
        r.setCategoryName(d.categoryName);
        r.setUnitPrice(d.price);
        r.setQty(qty);
        r.setSubtotal(d.price.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP));
        r.setJoinMemberDiscount(d.joinMemberDiscount);
        r.setReason(reason);
        return r;
    }

    // ===================== 大模型模式 =====================

    private AiDtos.OrderAssistantVO tryLlm(OrgStoreDTO store, List<Dish> menu, String message,
                                           List<AiDtos.ChatTurn> history) {
        try {
            String raw = llmClient.chat(buildSystemPrompt(store, menu), buildUserPrompt(message, history));
            JsonNode node = readJson(raw);
            if (node == null || !node.isObject()) return null;
            String reply = node.path("reply").asText("").trim();
            if (!StringUtils.hasText(reply)) return null;
            if (reply.length() > 300) reply = reply.substring(0, 300);

            AiDtos.OrderAssistantVO vo = new AiDtos.OrderAssistantVO();
            vo.setReply(reply);
            vo.getSuggestions().addAll(DEFAULT_SUGGESTIONS);
            Map<Long, Dish> byId = new HashMap<>();
            for (Dish d : menu) byId.put(d.productId, d);
            Map<Long, AiDtos.Recommendation> recs = new LinkedHashMap<>();
            JsonNode arr = node.get("recommendations");
            if (arr != null && arr.isArray()) {
                for (JsonNode n : arr) {
                    long pid = n.path("productId").asLong(-1L);
                    Dish d = byId.get(pid);
                    if (d == null) continue;
                    int qty = n.path("qty").asInt(1);
                    if (qty < 1) qty = 1;
                    if (qty > 10) qty = 10;
                    String reason = n.path("reason").asText("").trim();
                    if (!StringUtils.hasText(reason)) reason = "AI 推荐";
                    if (reason.length() > 40) reason = reason.substring(0, 40);
                    AiDtos.Recommendation r = recs.get(pid);
                    if (r == null) {
                        r = toRec(d, 0, reason);
                        recs.put(pid, r);
                    }
                    r.setQty(r.getQty() + qty);
                    r.setSubtotal(d.price.multiply(BigDecimal.valueOf(r.getQty())).setScale(2, RoundingMode.HALF_UP));
                }
            }
            BigDecimal total = BigDecimal.ZERO;
            for (AiDtos.Recommendation r : recs.values()) {
                vo.getRecommendations().add(r);
                total = total.add(r.getSubtotal());
            }
            vo.setTotalAmount(total.setScale(2, RoundingMode.HALF_UP));
            return vo;
        } catch (Exception e) {
            log.warn("[AI] 点餐助手大模型调用失败，降级规则推荐: {}", e.getMessage());
            return null;
        }
    }

    private String buildSystemPrompt(OrgStoreDTO store, List<Dish> menu) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是「食刻云」餐饮门店的 AI 智能客服兼点餐推荐助手，语气亲切、简洁。\n")
                .append("只能基于下方【门店信息】【在售菜单】回答，不能推荐菜单之外的商品，不能编造价格、库存或联系电话；菜单价格以菜单为准。\n")
                .append("【门店信息】名称：").append(store.getName())
                .append("；地址：").append(StringUtils.hasText(store.getAddress()) ? store.getAddress() : "未维护")
                .append("；联系电话：").append(StringUtils.hasText(store.getContactPhone()) ? store.getContactPhone() : "未维护")
                .append("；门店编号：").append(store.getCode() == null ? "-" : store.getCode())
                .append("（营业时间未维护时回答“请以门店公示为准”）。\n")
                .append("【在售菜单】（productId | 名称 | 分类 | 规格 | 单价元 | 会员折扣 | 库存）\n");
        for (Dish d : menu) {
            sb.append("- ").append(d.productId).append(" | ").append(d.name).append(" | ").append(d.categoryName)
                    .append(" | ").append(d.spec == null ? "-" : d.spec).append(" | ").append(d.price.toPlainString())
                    .append(" | ").append(d.joinMemberDiscount ? "是" : "否").append(" | 有货\n");
        }
        sb.append("根据顾客消息回复：问地址/电话/营业时间等直接回答；要点餐或求推荐时，按人数、预算、口味（辣/不辣）、品类做搭配，")
                .append("并在 recommendations 中给出 productId、qty（1~10 的整数）和 reason（简短，如“招牌主食”“搭配饮品”），总价由系统计算。")
                .append("若只是问候/闲聊，recommendations 为空数组。\n")
                .append("只输出一个 JSON 对象（不要 Markdown 代码块和解释）：")
                .append("{\"reply\":\"给顾客的中文回复，不超过150字\",\"recommendations\":[{\"productId\":501,\"qty\":1,\"reason\":\"招牌主食\"}]}。");
        return sb.toString();
    }

    private String buildUserPrompt(String message, List<AiDtos.ChatTurn> history) {
        StringBuilder sb = new StringBuilder();
        if (history != null && !history.isEmpty()) {
            sb.append("对话历史：\n");
            int from = Math.max(0, history.size() - 6);
            for (int i = from; i < history.size(); i++) {
                AiDtos.ChatTurn t = history.get(i);
                if (t == null || !StringUtils.hasText(t.getContent())) continue;
                String role = "assistant".equalsIgnoreCase(t.getRole()) ? "助手" : "顾客";
                String content = t.getContent().trim();
                if (content.length() > 200) content = content.substring(0, 200);
                sb.append(role).append("：").append(content).append("\n");
            }
        }
        sb.append("顾客：").append(message);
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
            log.warn("[AI] 解析点餐助手 JSON 失败: {}", e.getMessage());
            return null;
        }
    }

    // ===================== 文本解析工具 =====================

    private static boolean containsAny(String text, String... words) {
        for (String w : words) if (text.contains(w)) return true;
        return false;
    }

    private static String kindOf(Dish d) {
        String c = d.categoryName == null ? "" : d.categoryName;
        if (c.contains("饮") || c.contains("酒水") || c.contains("咖啡")) return "drink";
        if (containsAny(c, "小食", "小吃", "凉菜", "配菜", "甜点", "点心")) return "side";
        if (containsAny(c, "主食", "面", "饭", "粉")) return "main";
        if (containsAny(d.name, "面", "饭", "粉")) return "main";
        if (containsAny(d.name, "茶", "汁", "咖啡", "奶茶", "雪梨", "酸梅汤")) return "drink";
        return "side";
    }

    private static int peopleOf(String msg) {
        Matcher m = Pattern.compile("(\\d+|[一二两三四五六七八九十]+)\\s*(?:个?人|位)").matcher(msg);
        if (m.find()) {
            Integer v = parseSmallInt(m.group(1));
            if (v != null && v > 0) return Math.min(v, 20);
        }
        if (msg.contains("双人") || msg.contains("两位") || msg.contains("俩人")) return 2;
        return 1;
    }

    private static BigDecimal budgetOf(String msg) {
        Matcher m = Pattern.compile("(?:(?:预算|最高|不超过|控制在|封顶|大概|大约)\\s*)?(\\d+(?:\\.\\d+)?)\\s*(?:元|块)(?:以内|以下|左右|之内)?|预算\\s*(?:是|为|在)?\\s*(\\d+(?:\\.\\d+)?)").matcher(msg);
        if (m.find()) {
            String g = m.group(1) != null ? m.group(1) : m.group(2);
            try {
                BigDecimal b = new BigDecimal(g);
                if (b.compareTo(BigDecimal.ZERO) > 0) return b;
            } catch (Exception ignore) {
                // 忽略非法金额
            }
        }
        return null;
    }

    private static Integer parseSmallInt(String s) {
        if (s == null || s.isEmpty()) return null;
        if (s.matches("\\d+")) return Integer.parseInt(s);
        int num = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = "零一二三四五六七八九".indexOf(c);
            if (c == '两') d = 2;
            if (d >= 0) {
                num = d;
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

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    /** 菜单项内部结构（非实体，避免与 DTO 耦合）。 */
    static class Dish {
        Long productId;
        String name;
        String spec;
        String unit;
        Long categoryId;
        String categoryName;
        BigDecimal price;
        boolean joinMemberDiscount;
        String kind;
    }
}
