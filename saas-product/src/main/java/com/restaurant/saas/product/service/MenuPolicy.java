package com.restaurant.saas.product.service;

import com.restaurant.saas.api.product.ProductApiDtos.*;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdProduct;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Predicate;
import org.springframework.util.StringUtils;

/** 同一份配置供菜单、报价和预扣使用。客户端只提交选项名，价格和组成一律从商品读取。 */
final class MenuPolicy {
    private MenuPolicy() {}

    static void check(boolean valid, String message) {
        if (!valid) throw new BizException(ErrorCode.BAD_REQUEST, message);
    }

    private static boolean label(String s) {
        return StringUtils.hasText(s) && s.length() <= 16 && !s.contains(":") && s.equals(s.trim());
    }

    static void apply(ProdProduct p, ProductDtos.ProductReq req, Predicate<Long> allowedChild) {
        if (req.getItemCode() != null) {
            check(req.getItemCode().length() <= 48, "商品编码最多 48 字");
            p.setItemCode(req.getItemCode().trim());
        }
        if (req.getCostPrice() != null) {
            check(amount(req.getCostPrice()), "成本价无效");
            p.setCostPrice(req.getCostPrice());
        }
        String photo = req.getImage();
        if (photo != null && !photo.isEmpty() && !photo.equals(p.getImage())) {
            check(photo.length() <= 68000, "封面过大，请压缩后上传");
            if (photo.startsWith("data:")) {
                check(photo.startsWith("data:image/webp;base64,") &&
                        photo.substring(23).matches("[a-zA-Z0-9+/]+=*"), "仅支持 WebP 缩略图");
            } else {
                check(photo.length() <= 1024 && (photo.startsWith("https://") ||
                        (photo.startsWith("/") && !photo.startsWith("//"))), "图片请使用 HTTPS 或站内地址");
            }
        }
        MenuRules rules = req.getMenuRules();
        if (rules == null) return;
        check(rules.getDescription() == null || rules.getDescription().length() <= 300, "介绍最多 300 字");
        check(rules.getTags() != null && rules.getTags().size() <= 6 && rules.getTags().stream().allMatch(MenuPolicy::label),
                "最多 6 个标签，每个 1 至 16 字");
        if (StringUtils.hasText(rules.getStart()) || StringUtils.hasText(rules.getEnd())) {
            String format = "([01][0-9]|2[0-3]):[0-5][0-9]";
            check(rules.getStart() != null && rules.getEnd() != null && rules.getStart().matches(format)
                    && rules.getEnd().matches(format) && !rules.getStart().equals(rules.getEnd()), "请填写有效且不同的开始和结束时间");
        }
        check(rules.getGroups() != null && rules.getGroups().size() <= 8, "最多配置 8 个选项组");
        Set<String> groups = new HashSet<>();
        for (ChoiceGroup g : rules.getGroups()) {
            check(g != null && label(g.getName()) && groups.add(g.getName()), "选项组名称为空、重复或含冒号");
            check(Arrays.asList("TASTE", "ADDON", "SET").contains(g.getKind()), "未知选项类型");
            check(g.getChoices() != null && !g.getChoices().isEmpty() && g.getChoices().size() <= 12, "每组需要 1 至 12 个选项");
            Set<String> names = new HashSet<>();
            for (Choice c : g.getChoices()) {
                check(c != null && label(c.getName()) && names.add(c.getName()), "选项名称为空、重复或含冒号");
                check(amount(c.getExtra()) && c.getQty() != null && c.getQty() >= 1 && c.getQty() <= 20, "加价或份数无效");
                if ("SET".equals(g.getKind())) check(c.getProductId() != null, "套餐选项需关联子商品");
                if (c.getProductId() != null) {
                    check(!c.getProductId().equals(p.getId()) && allowedChild.test(c.getProductId()), "请关联其他不含选项的连锁商品");
                }
                c.setUnavailable(false);
            }
        }
        p.setMenuRules(rules);
    }

    static boolean amount(BigDecimal n) {
        return n != null && n.signum() >= 0 && n.scale() <= 2 && n.compareTo(new BigDecimal("999999.99")) <= 0;
    }

    static boolean open(MenuRules rules, LocalTime now) {
        if (rules == null || !StringUtils.hasText(rules.getStart())) return true;
        LocalTime start = LocalTime.parse(rules.getStart()), end = LocalTime.parse(rules.getEnd());
        return start.isBefore(end) ? !now.isBefore(start) && now.isBefore(end) : !now.isBefore(start) || now.isBefore(end);
    }

    static class Selection {
        BigDecimal extra = BigDecimal.ZERO;
        List<String> labels = new ArrayList<>();
        Map<Long,Integer> children = new TreeMap<>();
    }

    static Selection select(MenuRules rules, List<String> requested) {
        Selection result = new Selection();
        Set<String> left = new HashSet<>();
        if (requested != null) {
            check(requested.size() <= 96, "选项过多");
            left.addAll(requested);
            check(left.size() == requested.size(), "不能重复选择");
        }
        if (rules != null) for (ChoiceGroup group : rules.getGroups()) {
            int count = 0;
            for (Choice choice : group.getChoices()) {
                String key = group.getName() + ":" + choice.getName();
                if (!left.remove(key)) continue;
                count++;
                result.labels.add(key + (choice.getQty() > 1 ? "×" + choice.getQty() : ""));
                result.extra = result.extra.add(choice.getExtra());
                if (choice.getProductId() != null) result.children.merge(choice.getProductId(), choice.getQty(), Integer::sum);
            }
            check(!group.isRequired() || count > 0, "请选择" + group.getName());
            check(group.isMultiple() || count <= 1, group.getName() + "只能单选");
        }
        check(left.isEmpty(), "选项已变化，请刷新菜单");
        return result;
    }

    static MenuRules forStore(MenuRules source, Map<Long,ProductDtos.StoreProductVO> offered) {
        MenuRules copy = new MenuRules();
        copy.setTags(source.getTags());
        copy.setDescription(source.getDescription());
        copy.setStart(source.getStart());
        copy.setEnd(source.getEnd());
        for (ChoiceGroup g : source.getGroups()) {
            ChoiceGroup group = new ChoiceGroup();
            group.setName(g.getName());
            group.setKind(g.getKind());
            group.setRequired(g.isRequired());
            group.setMultiple(g.isMultiple());
            for (Choice c : g.getChoices()) {
                Choice choice = new Choice();
                choice.setName(c.getName());
                choice.setQty(c.getQty());
                choice.setExtra(c.getExtra());
                if (c.getProductId() != null) {
                    ProductDtos.StoreProductVO child = offered.get(c.getProductId());
                    choice.setUnavailable(child == null || child.getStock() < c.getQty()
                            || (child.getMenuRules() != null && !child.getMenuRules().getGroups().isEmpty())
                            || child.getVariants().stream().anyMatch(v -> v.getStock() != null || v.getPrice() != null));
                }
                group.getChoices().add(choice);
            }
            copy.getGroups().add(group);
        }
        return copy;
    }

    static MenuRules withHours(MenuRules source, String hours) {
        if (!StringUtils.hasText(hours)) return source;
        MenuRules result = new MenuRules();
        if (source != null) {
            result.setDescription(source.getDescription());
            result.setTags(source.getTags());
            result.setGroups(source.getGroups());
        }
        if (!"ALL".equals(hours)) {
            result.setStart(hours.substring(0,5));
            result.setEnd(hours.substring(6));
        }
        return result;
    }
}
