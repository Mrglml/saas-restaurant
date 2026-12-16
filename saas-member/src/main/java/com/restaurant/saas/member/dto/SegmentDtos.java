package com.restaurant.saas.member.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

/** 分群接口出入参。 */
public class SegmentDtos {

    @Data
    public static class SegmentReq {
        private String name;
        private JsonNode ruleJson;
        private Integer status;
    }

    @Data
    public static class PreviewReq {
        private JsonNode ruleJson;
        private Long segmentId;
    }

    @Data
    public static class PreviewVO {
        private Integer count;
        private List<Long> sample = new ArrayList<>();
    }
}
