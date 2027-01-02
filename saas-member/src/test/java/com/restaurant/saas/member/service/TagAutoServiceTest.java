package com.restaurant.saas.member.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.member.dto.TagDtos;
import com.restaurant.saas.member.entity.MemTag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * AUTO 标签自动打标集成测试：CI 临时 MySQL 实例 + Flyway 落库（不 Mock 任何依赖）。
 * 覆盖：保存即打标、幂等刷新、规则变更清理失效 AUTO 绑定、手工绑定保留、and/or/not 组合规则、
 * 停用/改 MANUAL 清理、非法规则校验、存量空规则标签跳过与失败汇总、多租户隔离与全量任务。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_member?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.member.tag-auto-enabled=false",
        "saas.member.tag-auto-interval-ms=3600000",
        "saas.member.tag-auto-initial-delay-ms=3600000",
        "logging.level.root=WARN"
})
class TagAutoServiceTest {

    private static final Long TENANT = 1L;
    private static final Long TENANT_2 = 2L;
    private static final Long MEMBER_A = 1001L; // points=300, level=2
    private static final Long MEMBER_B = 1002L; // points=0, level=1

    @Autowired
    private TagAutoService tagAutoService;
    @Autowired
    private TagService tagService;
    @Autowired
    private JdbcTemplate jdbc;

    private static UserContext ctx(Long tenantId) {
        UserContext c = new UserContext();
        c.setTenantId(tenantId);
        c.setUserId(1L);
        c.setUsername("chain_admin");
        c.setDataScope("ALL");
        return c;
    }

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM mem_member_tag");
        jdbc.update("DELETE FROM mem_tag WHERE id >= 100");
        jdbc.update("DELETE FROM mem_member WHERE tenant_id = ?", TENANT_2);
        jdbc.update("DELETE FROM mem_tag WHERE tenant_id = ?", TENANT_2);
        jdbc.update("UPDATE mem_member SET points = 300, growth = 800, tier_no = 2, status = 1 WHERE id = ?", MEMBER_A);
        jdbc.update("UPDATE mem_member SET points = 0, growth = 0, tier_no = 1, status = 1 WHERE id = ?", MEMBER_B);
    }

    private TagDtos.TagReq tagReq(String name, String ruleJson) {
        TagDtos.TagReq r = new TagDtos.TagReq();
        r.setName(name);
        r.setRuleType("AUTO");
        r.setRuleJson(ruleJson);
        return r;
    }

    private List<String> linksOf(Long tagId) {
        return jdbc.queryForList(
                "SELECT CONCAT(member_id, ':', source) FROM mem_member_tag WHERE tag_id = ? ORDER BY member_id",
                String.class, tagId);
    }

    private Long insertTag(Long tenantId, String name, String ruleType, String ruleJson, int status) {
        jdbc.update("INSERT INTO mem_tag (tenant_id, name, rule_type, rule_json, status) VALUES (?,?,?,?,?)",
                tenantId, name, ruleType, ruleJson, status);
        return jdbc.queryForObject("SELECT id FROM mem_tag WHERE tenant_id = ? AND name = ?", Long.class, tenantId, name);
    }

    @Test
    @DisplayName("新建 AUTO 标签即按规则打标，重复执行幂等不重复绑定")
    void createAutoTag_appliesImmediately_andIsIdempotent() {
        MemTag tag = tagService.create(ctx(TENANT), tagReq("积分达标", "{\"field\":\"points\",\"op\":\">=\",\"value\":300}"));
        // 保存后同步打标：仅 1001（points=300，边界命中）
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO");

        TagDtos.TagApplyVO again = tagAutoService.applyTag(tag);
        assertThat(again.getMatched()).isEqualTo(1);
        assertThat(again.getAdded()).isZero();
        assertThat(again.getRemoved()).isZero();
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO");
    }

    @Test
    @DisplayName("规则变严格后移除不再命中的 AUTO 绑定，改回后重新打上")
    void ruleChange_removesStaleAutoBindings_andReadds() {
        MemTag tag = tagService.create(ctx(TENANT), tagReq("高积分", "{\"field\":\"points\",\"op\":\">=\",\"value\":300}"));
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO");

        TagDtos.TagReq stricter = new TagDtos.TagReq();
        stricter.setRuleJson("{\"field\":\"points\",\"op\":\">=\",\"value\":1000}");
        tagService.update(ctx(TENANT), tag.getId(), stricter);
        assertThat(linksOf(tag.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT rule_json FROM mem_tag WHERE id = ?", String.class, tag.getId()))
                .contains("1000");

        TagDtos.TagReq back = new TagDtos.TagReq();
        back.setRuleJson("{\"field\":\"points\",\"op\":\">=\",\"value\":300}");
        tagService.update(ctx(TENANT), tag.getId(), back);
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO");
    }

    @Test
    @DisplayName("手工 MANUAL 绑定不被自动打标移除，也不重复插入")
    void manualBinding_isPreserved() {
        MemTag tag = tagService.create(ctx(TENANT), tagReq("手工优先", "{\"field\":\"points\",\"op\":\">=\",\"value\":1000}"));
        assertThat(linksOf(tag.getId())).isEmpty();
        tagService.bind(ctx(TENANT), MEMBER_A, bindReq(tag.getId()));
        assertThat(linksOf(tag.getId())).containsExactly("1001:MANUAL");

        // 规则仍不命中 1001：手工绑定保留
        TagDtos.TagApplyVO r1 = tagAutoService.applyTag(tag);
        assertThat(r1.getRemoved()).isZero();
        assertThat(linksOf(tag.getId())).containsExactly("1001:MANUAL");

        // 规则放宽到命中 1001：已有 MANUAL 绑定不重复插入、不改成 AUTO
        TagDtos.TagReq relaxed = new TagDtos.TagReq();
        relaxed.setRuleJson("{\"field\":\"points\",\"op\":\">=\",\"value\":300}");
        tagService.update(ctx(TENANT), tag.getId(), relaxed);
        assertThat(linksOf(tag.getId())).containsExactly("1001:MANUAL");
    }

    @Test
    @DisplayName("支持 and/or/not 组合条件规则")
    void compositeRule_andOrNot() {
        MemTag tag = tagService.create(ctx(TENANT), tagReq("组合条件",
                "{\"and\":[{\"field\":\"points\",\"op\":\">=\",\"value\":100},{\"field\":\"level\",\"op\":\"=\",\"value\":2}]}"));
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO");

        TagDtos.TagReq notRule = new TagDtos.TagReq();
        notRule.setRuleJson("{\"not\":{\"field\":\"points\",\"op\":\">=\",\"value\":1}}");
        tagService.update(ctx(TENANT), tag.getId(), notRule);
        assertThat(linksOf(tag.getId())).containsExactly("1002:AUTO");

        TagDtos.TagReq orRule = new TagDtos.TagReq();
        orRule.setRuleJson("{\"or\":[{\"field\":\"points\",\"op\":\">=\",\"value\":300},{\"field\":\"level\",\"op\":\"=\",\"value\":1}]}");
        tagService.update(ctx(TENANT), tag.getId(), orRule);
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO", "1002:AUTO");
    }

    @Test
    @DisplayName("停用标签或改为 MANUAL 时清理 AUTO 绑定，保留手工绑定；重新启用后恢复")
    void disabledOrManual_clearsAutoBindingsOnly() {
        MemTag tag = tagService.create(ctx(TENANT), tagReq("全部会员", "{\"field\":\"points\",\"op\":\">=\",\"value\":0}"));
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO", "1002:AUTO");

        // 1002 改为手工绑定，随后停用标签：1001 自动绑定清理，1002 手工绑定保留
        jdbc.update("DELETE FROM mem_member_tag WHERE tag_id = ? AND member_id = ?", tag.getId(), MEMBER_B);
        tagService.bind(ctx(TENANT), MEMBER_B, bindReq(tag.getId()));
        TagDtos.TagReq disable = new TagDtos.TagReq();
        disable.setStatus(0);
        tagService.update(ctx(TENANT), tag.getId(), disable);
        assertThat(linksOf(tag.getId())).containsExactly("1002:MANUAL");

        // 重新启用：1001 自动补回，1002 仍保留手工绑定
        TagDtos.TagReq enable = new TagDtos.TagReq();
        enable.setStatus(1);
        tagService.update(ctx(TENANT), tag.getId(), enable);
        assertThat(linksOf(tag.getId())).containsExactly("1001:AUTO", "1002:MANUAL");

        // 改为 MANUAL：清理 AUTO 绑定，手工绑定保留
        TagDtos.TagReq toManual = new TagDtos.TagReq();
        toManual.setRuleType("MANUAL");
        tagService.update(ctx(TENANT), tag.getId(), toManual);
        assertThat(linksOf(tag.getId())).containsExactly("1002:MANUAL");
        assertThat(jdbc.queryForObject("SELECT rule_json FROM mem_tag WHERE id = ?", String.class, tag.getId())).isEmpty();
    }

    @Test
    @DisplayName("AUTO 标签规则校验：空、非法 JSON、非对象、非法字段/操作符、tag 字段非法操作符均 40001")
    void autoRuleValidation_rejectsInvalidRules() {
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("空规则", "")), "不能为空");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("坏 JSON", "{bad")), "不是合法 JSON");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("数组", "[1,2]")), "JSON 对象");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("缺操作符", "{\"field\":\"points\",\"value\":1}")), "field/op/value");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("未知字段", "{\"field\":\"foo\",\"op\":\"=\",\"value\":1}")), "不支持的字段");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("非法操作符", "{\"field\":\"points\",\"op\":\"like\",\"value\":1}")), "不支持的操作符");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("tag操作符", "{\"field\":\"tag\",\"op\":\">\",\"value\":[1]}")), "tag 字段仅支持");
        assertBadRequest(() -> tagService.create(ctx(TENANT), tagReq("in非数组", "{\"field\":\"points\",\"op\":\"in\",\"value\":1}")), "必须为数组");

        // 旧标签改为 AUTO 且规则非法同样拦截
        assertBadRequest(() -> {
            TagDtos.TagReq req = new TagDtos.TagReq();
            req.setRuleType("AUTO");
            req.setRuleJson("");
            tagService.update(ctx(TENANT), 3L, req);
        }, "不能为空");
    }

    @Test
    @DisplayName("租户刷新：跳过存量空规则标签，非法规则计 failed 不阻断其它标签")
    void refreshTenant_skipsBlankLegacy_andCollectsFailures() {
        Long badId = insertTag(TENANT, "坏规则存量", "AUTO", "{\"and\":[]}", 1);
        MemTag good = tagService.create(ctx(TENANT), tagReq("合法规则", "{\"field\":\"points\",\"op\":\">=\",\"value\":300}"));
        // 清掉创建时已打的标，改由 refreshTenant 统一打标
        jdbc.update("DELETE FROM mem_member_tag WHERE tag_id = ?", good.getId());

        TagDtos.AutoRefreshVO vo = tagAutoService.refreshTenant(TENANT);
        // 种子标签 1/2 为 AUTO 且 ruleJson 为空 → 跳过；坏规则 1 个 → failed；合法 1 个 → tags=1
        assertThat(vo.getTags()).isEqualTo(1);
        assertThat(vo.getMatched()).isEqualTo(1);
        assertThat(vo.getAdded()).isEqualTo(1);
        assertThat(vo.getRemoved()).isZero();
        assertThat(vo.getFailed()).isEqualTo(1);
        assertThat(vo.getFailedTagIds()).containsExactly(badId);
        assertThat(linksOf(good.getId())).containsExactly("1001:AUTO");
    }

    @Test
    @DisplayName("多租户隔离与全量任务：各租户仅匹配本租户会员和标签")
    void applyAllTenants_isolatesTenants() {
        jdbc.update("INSERT INTO mem_member (id, tenant_id, brand_id, phone, phone_mask, name, tier_no, points, register_store_id, invite_code) " +
                "VALUES (3001, ?, 0, '13900000001', '139****0001', '租户二会员', 1, 500, 0, 'T2M1')", TENANT_2);
        Long t2Tag = insertTag(TENANT_2, "租户二高积分", "AUTO", "{\"field\":\"points\",\"op\":\">=\",\"value\":300}", 1);
        MemTag t1Tag = tagService.create(ctx(TENANT), tagReq("租户一积分", "{\"field\":\"points\",\"op\":\">=\",\"value\":300}"));
        jdbc.update("DELETE FROM mem_member_tag WHERE tag_id = ?", t1Tag.getId());

        TagDtos.AutoRefreshVO vo = tagAutoService.applyAllTenants();
        assertThat(vo.getTags()).isEqualTo(2);
        assertThat(vo.getAdded()).isEqualTo(2);
        assertThat(vo.getFailed()).isZero();
        // 租户 1 标签只绑定 1001，租户 2 标签只绑定 3001
        assertThat(linksOf(t1Tag.getId())).containsExactly("1001:AUTO");
        assertThat(linksOf(t2Tag)).containsExactly("3001:AUTO");

        // 单独刷新租户 2 不影响租户 1
        jdbc.update("DELETE FROM mem_member_tag WHERE tag_id = ?", t1Tag.getId());
        TagDtos.AutoRefreshVO t2 = tagAutoService.refreshTenant(TENANT_2);
        assertThat(t2.getTags()).isEqualTo(1);
        assertThat(t2.getAdded()).isZero();
        assertThat(linksOf(t1Tag.getId())).isEmpty();
    }

    private static TagDtos.BindTagsReq bindReq(Long tagId) {
        TagDtos.BindTagsReq r = new TagDtos.BindTagsReq();
        r.setTagIds(Collections.singletonList(tagId));
        return r;
    }

    private static void assertBadRequest(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String msgPart) {
        BizException ex = catchThrowableOfType(call, BizException.class);
        assertThat(ex).as("应抛出 BizException").isNotNull();
        assertThat(ex.getCode()).isEqualTo(40001);
        assertThat(ex.getMessage()).contains(msgPart);
    }
}
