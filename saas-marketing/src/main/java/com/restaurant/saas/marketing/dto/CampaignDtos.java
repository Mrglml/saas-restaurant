package com.restaurant.saas.marketing.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/** 精准营销（mkt_activity.type=COUPON_DIRECTED）出入参。 */
public class CampaignDtos {

    @Data
    public static class PreviewReq {
        private Long segmentId;
        private JsonNode ruleJson;
    }

    @Data
    public static class PreviewVO {
        private long count;
        private Boolean exists;

        public PreviewVO() {}
        public PreviewVO(long count, Boolean exists) {
            this.count = count;
            this.exists = exists;
        }
    }

    @Data
    public static class ExecuteVO {
        private Long activityId;
        private int total;
        private int sent;
        private int skipped;
        private int failed;
    }
}
