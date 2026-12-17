package com.restaurant.saas.member.dto;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;

/** 标签接口出入参。 */
public class TagDtos {

    @Data
    public static class TagReq {
        private String name;
        private String ruleType;
        private String ruleJson;
        private Integer status;
    }

    @Data
    public static class BindTagsReq {
        private List<Long> tagIds = new ArrayList<>();
        private Long tagId;
    }

    /** 单个 AUTO 标签自动打标结果。 */
    @Data
    public static class TagApplyVO {
        private Long tagId;
        private int matched;
        private int added;
        private int removed;
    }

    /** 一次自动打标刷新汇总（手动触发/定时任务返回）。 */
    @Data
    public static class AutoRefreshVO {
        private int tags;
        private int matched;
        private int added;
        private int removed;
        private int failed;
        private List<Long> failedTagIds = new ArrayList<>();
    }
}
