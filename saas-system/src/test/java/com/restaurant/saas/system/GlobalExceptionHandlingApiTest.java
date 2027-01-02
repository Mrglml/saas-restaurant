package com.restaurant.saas.system;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 全局异常映射测试：CI 临时 MySQL 实例 + MockMvc，探针控制器覆盖 @RequestBody / 查询参数 / 路径参数。
 * 非法 JSON、参数类型错误统一返回 40001 参数类错误，不再落入默认的 500/50000；缺参映射保持不变。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_system?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.demo.init-passwords=false",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
@Import(GlobalExceptionHandlingApiTest.ErrorProbeController.class)
class GlobalExceptionHandlingApiTest {

    @Autowired
    private MockMvc mockMvc;

    @RestController
    @RequestMapping("/__probe")
    static class ErrorProbeController {
        @PostMapping("/body")
        public Map<String, Object> body(@RequestBody Map<String, Object> req) {
            return req;
        }

        @GetMapping("/query")
        public Map<String, Object> query(@RequestParam("id") Long id) {
            return Collections.singletonMap("id", id);
        }

        @GetMapping("/path/{id}")
        public Map<String, Object> path(@PathVariable("id") Long id) {
            return Collections.singletonMap("id", id);
        }
    }

    @Test
    @DisplayName("非法 JSON 请求体 → HTTP 400 + code=40001 请求体格式错误（非 500/50000）；合法 JSON 正常")
    void malformedJsonReturns40001() throws Exception {
        mockMvc.perform(post("/__probe/body").contentType(MediaType.APPLICATION_JSON).content("{bad json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("请求体格式错误"));

        mockMvc.perform(post("/__probe/body").contentType(MediaType.APPLICATION_JSON).content("{\"a\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.a").value(1));
    }

    @Test
    @DisplayName("查询/路径参数类型错误 → HTTP 400 + code=40001 参数类型错误: <name>（非 50000）")
    void argumentTypeMismatchReturns40001() throws Exception {
        mockMvc.perform(get("/__probe/query").param("id", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("参数类型错误: id"));
        mockMvc.perform(get("/__probe/path/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("参数类型错误: id"));
    }

    @Test
    @DisplayName("缺参映射保持 40001「缺少参数」不变")
    void existingMissingParamMappingUnchanged() throws Exception {
        mockMvc.perform(get("/__probe/query"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("缺少参数 id"));
    }
}
