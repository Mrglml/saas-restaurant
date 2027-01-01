package com.restaurant.saas.insight.dto;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;

public final class OwnerDtos {
    private OwnerDtos() {}

    @Data
    public static class Ask {
        private String question;
        private String period = "last_7_days";
        private Long storeId;
        private List<Turn> history = new ArrayList<>();
    }

    @Data
    public static class Turn {
        private String question;
        private String answer;
    }

    @Data
    public static class Advice {
        private String source;
        private String model;
        private String answer;
        private List<String> steps = new ArrayList<>();
        private String script;
        private String cost;
        private String review;
        private List<String> followups = new ArrayList<>();
        private List<String> evidence;
    }
}
