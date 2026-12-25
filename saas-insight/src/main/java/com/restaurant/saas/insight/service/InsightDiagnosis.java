package com.restaurant.saas.insight.service;

import com.restaurant.saas.insight.dto.InsightDtos;

import java.util.ArrayList;
import java.util.List;

/** 规则诊断结果：异常清单、对应行动建议与健康亮点（全部由服务端基于真实指标与阈值生成）。 */
public class InsightDiagnosis {

    private final List<InsightDtos.AnomalyVO> anomalies = new ArrayList<>();
    private final List<InsightDtos.ActionVO> actions = new ArrayList<>();
    private final List<String> highlights = new ArrayList<>();

    public List<InsightDtos.AnomalyVO> getAnomalies() { return anomalies; }
    public List<InsightDtos.ActionVO> getActions() { return actions; }
    public List<String> getHighlights() { return highlights; }
}
