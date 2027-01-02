package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.InternalDtos;
import com.restaurant.saas.member.dto.MemberDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会员事件业务入口集成测试：CI 临时 MySQL 实例 + Flyway，仅 Org / Marketing Feign 被 Mock。
 * 覆盖：注册(REGISTER)/开卡(OPEN_CARD)/入会(JOIN_MEMBER) 三个入口与 bizKey 规则、开卡/入会幂等返回、
 * 邀请码校验与邀请关系绑定（mem_invite + inviter_id）、INVITE_REGISTER 奖励事件仅触发一次、
 * 内部 register 的 eventType 支持、营销中继失败不影响主流程、场景/门店越权校验。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_member?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.member.outbox-initial-ms=3600000",
        "saas.member.tag-auto-enabled=false",
        "saas.member.tag-auto-interval-ms=3600000",
        "saas.member.tag-auto-initial-delay-ms=3600000",
        "logging.level.root=WARN"
})
class MemberEventEntryTest {
    @Autowired private MemberOutbox outbox;

    private static final Long TENANT = 1L;

    @Autowired
    private MemberService memberService;
    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private OrgFeignClient orgFeignClient;
    @MockBean
    private MarketingFeignClient marketingFeignClient;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mem_event_outbox");
        when(marketingFeignClient.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        jdbc.update("DELETE FROM mem_invite");
        jdbc.update("DELETE FROM mem_member WHERE id >= 2000");
        jdbc.update("UPDATE mem_member SET inviter_id = 0 WHERE id IN (1001, 1002)");
        when(orgFeignClient.getStore(101L)).thenReturn(store(101L, TENANT, 11L));
        when(orgFeignClient.getStore(102L)).thenReturn(store(102L, TENANT, 11L));
        when(orgFeignClient.getStore(201L)).thenReturn(store(201L, 2L, 21L));
    }

    // ===================== 工具 =====================

    private static UserContext ctx() {
        UserContext c = new UserContext();
        c.setTenantId(TENANT);
        c.setUserId(1L);
        c.setUsername("chain_admin");
        c.setDataScope("ALL");
        return c;
    }

    private static OrgStoreDTO store(Long id, Long tenantId, Long brandId) {
        OrgStoreDTO s = new OrgStoreDTO();
        s.setId(id);
        s.setTenantId(tenantId);
        s.setBrandId(brandId);
        return s;
    }

    private static MemberDtos.CreateMemberReq req(String phone, String name, Long storeId) {
        MemberDtos.CreateMemberReq r = new MemberDtos.CreateMemberReq();
        r.setPhone(phone);
        r.setName(name);
        r.setRegisterStoreId(storeId);
        return r;
    }

    private List<MarketingApiDtos.DispatchReq> dispatches(int expectedTimes) {
        ArgumentCaptor<MarketingApiDtos.DispatchReq> cap =
                ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
        outbox.drain();
        verify(marketingFeignClient, times(expectedTimes)).dispatchRewards(cap.capture());
        return cap.getAllValues();
    }

    private static MarketingApiDtos.DispatchReq only(List<MarketingApiDtos.DispatchReq> list, String eventType) {
        List<MarketingApiDtos.DispatchReq> hit = list.stream()
                .filter(d -> eventType.equals(d.getEventType())).collect(Collectors.toList());
        assertThat(hit).hasSize(1);
        return hit.get(0);
    }

    private Integer countMembers(String phone) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mem_member WHERE tenant_id = ? AND phone = ?",
                Integer.class, TENANT, phone);
    }

    // ===================== 开卡 OPEN_CARD =====================

    @Test
    @DisplayName("开卡入口：新手机号建会员并派发 OPEN_CARD 事件（CARD-{id}），含门店品牌归属")
    void openCardCreatesMemberAndDispatchesOpenCardEvent() {
        MemberDtos.MemberDetailVO vo = memberService.openCard(ctx(), req("13900000101", "王开卡", 101L));

        assertThat(vo.getId()).isGreaterThanOrEqualTo(2000L);
        assertThat(vo.getTierNo()).isEqualTo(1);
        assertThat(vo.getRegisterStoreId()).isEqualTo(101L);
        assertThat(vo.getInviterId()).isZero();
        assertThat(countMembers("13900000101")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE id = ?", Long.class, vo.getId()))
                .isEqualTo(11L);

        MarketingApiDtos.DispatchReq d = only(dispatches(1), "OPEN_CARD");
        assertThat(d.getTenantId()).isEqualTo(TENANT);
        assertThat(d.getMemberId()).isEqualTo(vo.getId());
        assertThat(d.getBizKey()).isEqualTo("CARD-" + vo.getId());
        assertThat(d.getStoreId()).isEqualTo(101L);
        assertThat(d.getLevelNo()).isEqualTo(1);
    }

    @Test
    @DisplayName("开卡入口幂等：已存在会员不重复建号，同一 bizKey 仅入队一次，等级取会员当前等级")
    void openCardExistingMemberIsIdempotentWithSameBizKey() {
        MemberDtos.MemberDetailVO first = memberService.openCard(ctx(), req("13800000001", "张伟", 101L));
        MemberDtos.MemberDetailVO second = memberService.openCard(ctx(), req("13800000001", "张伟", 101L));

        assertThat(first.getId()).isEqualTo(1001L);
        assertThat(second.getId()).isEqualTo(1001L);
        assertThat(countMembers("13800000001")).isEqualTo(1);

        List<MarketingApiDtos.DispatchReq> list = dispatches(1);
        assertThat(list).allSatisfy(d -> {
            assertThat(d.getEventType()).isEqualTo("OPEN_CARD");
            assertThat(d.getMemberId()).isEqualTo(1001L);
            assertThat(d.getBizKey()).isEqualTo("CARD-1001");
            assertThat(d.getLevelNo()).isEqualTo(2);
        });
    }

    @Test
    @DisplayName("营销中继失败（dispatch 抛异常）不影响开卡主流程与会员落库")
    void marketingFailureDoesNotBreakOpenCard() {
        doThrow(new RuntimeException("marketing down")).when(marketingFeignClient).dispatchRewards(any());

        MemberDtos.MemberDetailVO vo = memberService.openCard(ctx(), req("13900000109", "容错", 101L));

        assertThat(vo.getId()).isGreaterThanOrEqualTo(2000L);
        assertThat(countMembers("13900000109")).isEqualTo(1);
        outbox.drain();
        verify(marketingFeignClient, times(1)).dispatchRewards(any());
        assertThat(jdbc.update("UPDATE mem_event_outbox SET due_at=NOW() WHERE sent_at IS NULL")).isOne();
        org.mockito.Mockito.doReturn(new MarketingApiDtos.DispatchResp()).when(marketingFeignClient).dispatchRewards(any());
        outbox.drain();
        outbox.drain();
        verify(marketingFeignClient,times(2)).dispatchRewards(any());
        assertThat(jdbc.queryForObject("SELECT attempts FROM mem_event_outbox WHERE sent_at IS NOT NULL",Integer.class)).isEqualTo(2);
    }

    // ===================== 入会 JOIN_MEMBER =====================

    @Test
    @DisplayName("入会入口带邀请码：新会员绑定 inviter_id + 写 mem_invite，派发 JOIN_MEMBER 与被邀人 INVITE_REGISTER（给邀请人）")
    void joinWithInviterCodeBindsInviteAndDispatchesJoinAndInviteEvents() {
        MemberDtos.CreateMemberReq r = req("13900000102", "赵入会", 101L);
        r.setInviterCode("  WD1001  ");
        MemberDtos.MemberDetailVO vo = memberService.join(ctx(), r);

        assertThat(vo.getId()).isGreaterThanOrEqualTo(2000L);
        assertThat(vo.getInviterId()).isEqualTo(1001L);
        assertThat(jdbc.queryForObject("SELECT inviter_id FROM mem_member WHERE id = ?", Long.class, vo.getId()))
                .isEqualTo(1001L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mem_invite WHERE tenant_id = ? AND inviter_member_id = ? AND invitee_member_id = ? AND status = 'REGISTERED'",
                Integer.class, TENANT, 1001L, vo.getId())).isEqualTo(1);

        List<MarketingApiDtos.DispatchReq> list = dispatches(2);
        MarketingApiDtos.DispatchReq join = only(list, "JOIN_MEMBER");
        assertThat(join.getMemberId()).isEqualTo(vo.getId());
        assertThat(join.getBizKey()).isEqualTo("JOIN-" + vo.getId());
        assertThat(join.getStoreId()).isEqualTo(101L);
        assertThat(join.getLevelNo()).isEqualTo(1);

        MarketingApiDtos.DispatchReq invite = only(list, "INVITE_REGISTER");
        assertThat(invite.getTenantId()).isEqualTo(TENANT);
        assertThat(invite.getMemberId()).isEqualTo(1001L);
        assertThat(invite.getBizKey()).isEqualTo("INVITE-" + vo.getId());
        assertThat(invite.getStoreId()).isEqualTo(101L);
        assertThat(invite.getLevelNo()).isEqualTo(2);
    }

    @Test
    @DisplayName("入会入口不带邀请码：仅派发 JOIN_MEMBER 事件，不写邀请关系")
    void joinWithoutInviterCodeOnlyDispatchesJoinEvent() {
        MemberDtos.MemberDetailVO vo = memberService.join(ctx(), req("13900000103", "无邀请码", 101L));

        assertThat(vo.getInviterId()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_invite WHERE invitee_member_id = ?",
                Integer.class, vo.getId())).isZero();
        MarketingApiDtos.DispatchReq join = only(dispatches(1), "JOIN_MEMBER");
        assertThat(join.getBizKey()).isEqualTo("JOIN-" + vo.getId());
    }

    @Test
    @DisplayName("入会入口非法邀请码 40001「邀请码无效」：不落会员、不写邀请关系、不发事件")
    void joinWithInvalidInviterCodeRejectedAndNoSideEffects() {
        MemberDtos.CreateMemberReq r = req("13900000104", "错码", 101L);
        r.setInviterCode("NOPE999");

        BizException ex = catchThrowableOfType(() -> memberService.join(ctx(), r), BizException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("邀请码无效");
        assertThat(countMembers("13900000104")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_invite", Integer.class)).isZero();
        outbox.drain();
        verify(marketingFeignClient, never()).dispatchRewards(any());
    }

    @Test
    @DisplayName("入会用自己邀请码 40001「不能使用自己的邀请码」，不绑定不派发")
    void joinOwnInviteCodeOnExistingMemberRejected() {
        MemberDtos.CreateMemberReq r = req("13800000001", "张伟", 101L);
        r.setInviterCode("WD1001");

        BizException ex = catchThrowableOfType(() -> memberService.join(ctx(), r), BizException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("不能使用自己的邀请码");
        assertThat(jdbc.queryForObject("SELECT inviter_id FROM mem_member WHERE id = 1001", Long.class)).isZero();
        outbox.drain();
        verify(marketingFeignClient, never()).dispatchRewards(any());
    }

    @Test
    @DisplayName("已注册会员补入会：绑定邀请人一次并仅发一次 INVITE_REGISTER；重复入会不再改绑/不再重发邀请奖励")
    void joinExistingMemberBindsInviteOnceAndSkipsDuplicateInviteEvent() {
        // 先注册（REGISTER）
        MemberDtos.MemberDetailVO registered = memberService.create(ctx(), req("13900000105", "先注册", 101L));
        Long id = registered.getId();

        // 首次入会：绑定 1001
        MemberDtos.CreateMemberReq join1 = req("13900000105", "先注册", 101L);
        join1.setInviterCode("WD1001");
        MemberDtos.MemberDetailVO afterJoin1 = memberService.join(ctx(), join1);
        assertThat(afterJoin1.getId()).isEqualTo(id);
        assertThat(afterJoin1.getInviterId()).isEqualTo(1001L);

        // 再次入会（换另一个邀请码 WD1002）：幂等返回，不改绑，不重发 INVITE_REGISTER
        MemberDtos.CreateMemberReq join2 = req("13900000105", "先注册", 101L);
        join2.setInviterCode("WD1002");
        MemberDtos.MemberDetailVO afterJoin2 = memberService.join(ctx(), join2);
        assertThat(afterJoin2.getInviterId()).isEqualTo(1001L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_invite WHERE invitee_member_id = ?",
                Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT inviter_member_id FROM mem_invite WHERE invitee_member_id = ?",
                Long.class, id)).isEqualTo(1001L);

        List<MarketingApiDtos.DispatchReq> list = dispatches(3);
        assertThat(only(list, "REGISTER").getBizKey()).isEqualTo("REG-" + id);
        assertThat(only(list, "INVITE_REGISTER").getMemberId()).isEqualTo(1001L);
        assertThat(only(list, "INVITE_REGISTER").getBizKey()).isEqualTo("INVITE-" + id);
        List<MarketingApiDtos.DispatchReq> joins = list.stream()
                .filter(d -> "JOIN_MEMBER".equals(d.getEventType())).collect(Collectors.toList());
        assertThat(joins).hasSize(1);
        assertThat(joins).allSatisfy(d -> assertThat(d.getBizKey()).isEqualTo("JOIN-" + id));
    }

    // ===================== 注册/通用创建 =====================

    @Test
    @DisplayName("默认创建（REGISTER）：落库并派发 REG-{id}，重复手机号 40001「手机号已注册」")
    void createWithDefaultScenePublishesRegisterAndDuplicatePhoneRejected() {
        MemberDtos.MemberDetailVO vo = memberService.create(ctx(), req("13900000106", "新注册", 101L));

        assertThat(vo.getId()).isGreaterThanOrEqualTo(2000L);
        assertThat(vo.getInviterId()).isZero();
        assertThat(jdbc.queryForObject("SELECT brand_id FROM mem_member WHERE id = ?", Long.class, vo.getId()))
                .isEqualTo(11L);
        MarketingApiDtos.DispatchReq reg = only(dispatches(1), "REGISTER");
        assertThat(reg.getMemberId()).isEqualTo(vo.getId());
        assertThat(reg.getBizKey()).isEqualTo("REG-" + vo.getId());
        assertThat(reg.getLevelNo()).isEqualTo(1);
        assertThat(reg.getStoreId()).isEqualTo(101L);

        BizException ex = catchThrowableOfType(
                () -> memberService.create(ctx(), req("13900000106", "重复", 101L)), BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("手机号已注册");
        assertThat(countMembers("13900000106")).isEqualTo(1);
        outbox.drain();
        verify(marketingFeignClient, times(1)).dispatchRewards(any());
    }

    @Test
    @DisplayName("通用创建指定 scene=open_card（大小写/空格容错）：只派发 OPEN_CARD 事件，不派发 REGISTER")
    void createWithExplicitOpenCardScenePublishesOpenCardOnly() {
        MemberDtos.CreateMemberReq r = req("13900000107", "指定开卡", 101L);
        r.setScene(" open_card ");

        MemberDtos.MemberDetailVO vo = memberService.create(ctx(), r);

        List<MarketingApiDtos.DispatchReq> list = dispatches(1);
        MarketingApiDtos.DispatchReq d = only(list, "OPEN_CARD");
        assertThat(d.getBizKey()).isEqualTo("CARD-" + vo.getId());
        assertThat(list.stream().anyMatch(x -> "REGISTER".equals(x.getEventType()))).isFalse();
    }

    @Test
    @DisplayName("通用创建指定 scene=JOIN_MEMBER 且带邀请码：派发 JOIN_MEMBER 并绑定邀请人/发 INVITE_REGISTER")
    void createWithExplicitJoinScenePublishesJoinAndBindsInviter() {
        MemberDtos.CreateMemberReq r = req("13900000108", "指定入会", 101L);
        r.setScene("JOIN_MEMBER");
        r.setInviterCode("WD1001");

        MemberDtos.MemberDetailVO vo = memberService.create(ctx(), r);

        assertThat(vo.getInviterId()).isEqualTo(1001L);
        List<MarketingApiDtos.DispatchReq> list = dispatches(2);
        assertThat(only(list, "JOIN_MEMBER").getBizKey()).isEqualTo("JOIN-" + vo.getId());
        assertThat(only(list, "INVITE_REGISTER").getMemberId()).isEqualTo(1001L);
        assertThat(only(list, "INVITE_REGISTER").getBizKey()).isEqualTo("INVITE-" + vo.getId());
    }

    @Test
    @DisplayName("未知 scene 40001，不落库不派发；跨租户门店 40401「门店不存在」")
    void unknownSceneAndCrossTenantStoreRejected() {
        MemberDtos.CreateMemberReq badScene = req("13900000110", "非法场景", 101L);
        badScene.setScene("VIP_GIFT");
        BizException ex1 = catchThrowableOfType(() -> memberService.create(ctx(), badScene), BizException.class);
        assertThat(ex1).isNotNull();
        assertThat(ex1.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex1.getMessage()).contains("scene 仅支持 REGISTER/OPEN_CARD/JOIN_MEMBER");

        BizException ex2 = catchThrowableOfType(
                () -> memberService.openCard(ctx(), req("13900000111", "跨租户门店", 201L)), BizException.class);
        assertThat(ex2).isNotNull();
        assertThat(ex2.getCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThat(ex2.getMessage()).contains("门店不存在");

        assertThat(countMembers("13900000110")).isZero();
        assertThat(countMembers("13900000111")).isZero();
        outbox.drain();
        verify(marketingFeignClient, never()).dispatchRewards(any());
    }

    // ===================== 内部 register 与 bizKey 规则 =====================

    @Test
    @DisplayName("内部 register 支持 eventType（默认 REGISTER，可 OPEN_CARD/JOIN_MEMBER），重复手机号幂等返回同一会员")
    void internalRegisterSupportsEventTypeAndIsIdempotent() {
        InternalDtos.InternalRegisterReq r = new InternalDtos.InternalRegisterReq();
        r.setTenantId(TENANT);
        r.setPhone("13900000112");
        r.setName("内部开卡");
        r.setRegisterStoreId(101L);
        r.setEventType("OPEN_CARD");

        MemberDtos.MemberBriefVO first = memberService.register(r);
        MemberDtos.MemberBriefVO second = memberService.register(r);

        assertThat(first.getId()).isEqualTo(second.getId());
        assertThat(countMembers("13900000112")).isEqualTo(1);
        List<MarketingApiDtos.DispatchReq> list = dispatches(1);
        assertThat(list).allSatisfy(d -> {
            assertThat(d.getEventType()).isEqualTo("OPEN_CARD");
            assertThat(d.getBizKey()).isEqualTo("CARD-" + first.getId());
            assertThat(d.getMemberId()).isEqualTo(first.getId());
        });

        InternalDtos.InternalRegisterReq bad = new InternalDtos.InternalRegisterReq();
        bad.setTenantId(TENANT);
        bad.setPhone("13900000113");
        bad.setEventType("UNKNOWN");
        BizException ex = catchThrowableOfType(() -> memberService.register(bad), BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("scene 仅支持 REGISTER/OPEN_CARD/JOIN_MEMBER");
        assertThat(countMembers("13900000113")).isZero();
    }

    @Test
    @DisplayName("bizKey 规则：REGISTER=REG-{id} / OPEN_CARD=CARD-{id} / JOIN_MEMBER=JOIN-{id}")
    void memberBizKeyRules() {
        assertThat(MemberService.memberBizKey("REGISTER", 88L)).isEqualTo("REG-88");
        assertThat(MemberService.memberBizKey("OPEN_CARD", 88L)).isEqualTo("CARD-88");
        assertThat(MemberService.memberBizKey("JOIN_MEMBER", 88L)).isEqualTo("JOIN-88");
        assertThat(MemberService.memberBizKey("OTHER", 88L)).isEqualTo("REG-88");
    }

    @Autowired private org.springframework.transaction.PlatformTransactionManager transactions;

    @Test void rolledBackRegistrationNeverEmitsEvent() {
        new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx->{
            memberService.openCard(ctx(),req("13900000118","rollback",101L));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_event_outbox",Integer.class)).isOne();
            tx.setRollbackOnly();
            return null;
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mem_event_outbox",Integer.class)).isZero();
        outbox.drain();
        verify(marketingFeignClient,never()).dispatchRewards(any());
    }
}
