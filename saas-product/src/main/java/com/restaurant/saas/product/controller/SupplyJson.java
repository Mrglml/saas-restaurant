package com.restaurant.saas.product.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.NumberSerializer;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** 库存数量、配方和采购单价需要 3 至 6 位小数。只在这些接口覆盖通用的两位金额格式。 */
@Component
public class SupplyJson {
    private final ObjectMapper mapper;

    public SupplyJson(ObjectMapper standard) {
        SimpleModule numbers = new SimpleModule("supply-quantities");
        numbers.addSerializer(BigDecimal.class, NumberSerializer.instance);
        mapper = standard.copy().registerModule(numbers);
    }

    public JsonNode of(Object response) {
        return mapper.valueToTree(response);
    }
}
