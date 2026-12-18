package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.service.AiOrderAssistantService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** AI 智能客服（点餐推荐）：按门店在售菜单回答咨询与搭配推荐。 */
@RestController
@RequestMapping("/api/product/ai")
public class ProductAiController {

    private final AiOrderAssistantService assistantService;

    public ProductAiController(AiOrderAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @PostMapping("/order-assistant")
    public R<AiDtos.OrderAssistantVO> orderAssistant(@RequestBody(required = false) AiDtos.OrderAssistantReq req) {
        return R.ok(assistantService.assistant(UserContextHolder.require(), req));
    }
}
