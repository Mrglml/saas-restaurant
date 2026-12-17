package com.restaurant.saas.member.dto;

import com.restaurant.saas.member.entity.MemMemberStats;
import com.restaurant.saas.member.entity.MemTag;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 会员接口出入参。 */
public class MemberDtos {

    @Data
    public static class CreateMemberReq {
        private String phone;
        private String name;
        private String nickname;
        private Integer gender;
        private Long registerStoreId;
        /** 事件场景：REGISTER（默认，注册）/ OPEN_CARD（开卡）/ JOIN_MEMBER（扫码入会）。 */
        private String scene;
        /** 入会邀请码（仅 JOIN_MEMBER 生效；绑定邀请人并触发 INVITE_REGISTER）。 */
        private String inviterCode;
    }

    @Data
    public static class UpdateMemberReq {
        private String name;
        private String nickname;
        private Integer gender;
        private Integer status;
    }

    @Data
    public static class AdjustPointsReq {
        private Integer delta;
        private String remark;
    }

    @Data
    public static class MemberVO {
        private Long id;
        private String phoneMask;
        private String name;
        private String nickname;
        private Integer gender;
        private Integer tierNo;
        private Integer growth;
        private Integer points;
        private BigDecimal balance;
        private Long registerStoreId;
        private String inviteCode;
        private Long inviterId;
        private Integer status;
        private LocalDateTime createdAt;
    }

    @Data
    public static class MemberDetailVO extends MemberVO {
        private MemMemberStats stats;
        private List<MemTag> tags = new ArrayList<>();
    }

    @Data
    public static class MemberBriefVO {
        private Long id;
        private String phoneMask;
        private String name;
        private Integer tierNo;
        private Integer growth;
        private Integer points;
        private BigDecimal balance;
        private Integer status;
    }

    @Data
    public static class PointsAdjustVO {
        private Long memberId;
        private Integer points;
        private Integer delta;

        public PointsAdjustVO() {}
        public PointsAdjustVO(Long memberId, Integer points, Integer delta) {
            this.memberId = memberId;
            this.points = points;
            this.delta = delta;
        }
    }

    @Data
    public static class SignInVO {
        private Long memberId;
        private LocalDate signDate;
        private Integer points;
        private Integer continuousDays;
    }
}
