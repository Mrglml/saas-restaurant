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
}
