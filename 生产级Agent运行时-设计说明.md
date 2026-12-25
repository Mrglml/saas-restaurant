# 生产级 Agent 运行时 · 设计说明与接入指南

> 版本：v1.0
> 日期：2026-12-24
> 模块：`saas-framework` · 包 `com.restaurant.saas.framework.ai.runtime`
> 状态：**已实现并测试通过**（`saas-framework` 30 用例，0 失败）

---

## 1. 结论：什么是「生产级 Agent」

「生产级」不是某个新功能，而是**一组可验收的非功能约束**。对照现有 3 个 Agent 的缺口：

| 维度 | 现状（demo 级） | 生产级要求 | 本次是否落地 |
|---|---|---|---|
| 执行隔离 | Agent 直接跑在 Web 请求线程上，模型慢调用会占满 Tomcat 线程 | 专用有界线程池 + 队列上限 + 快速拒绝 | ✅ |
| 限流 | 无，单个租户可刷爆模型调用与费用 | 按租户 RPM 限额 | ✅ |
| 幂等/防重入 | 靠 `Idempotency-Key` 在工具层各自处理 | 同租户 + 幂等键在途重复提交直接拒绝 | ✅ |
| 超时 | 只有单次 HTTP 读超时 | 整次 run 有总 deadline，超时中断 | ✅ |
| 重试/熔断 | 失败直接降级规则，无重试、无熔断 | 瞬时失败指数退避重试；连续失败熔断快速失败 | ✅ |
| 成本预算 | 无 Token 上限，长循环可烧钱 | 单 run Token 预算 + 最大轮数硬上限 | ✅ |
| 可观测 | 有 `ai_agent_run` 轨迹，无聚合指标 | 运行/失败/超时/拒绝/重试/熔断/Token 指标快照 | ✅ |
| 上下文 | ThreadLocal 只在请求线程有效 | 跨线程池自动透传 `UserContext` / `TraceId` | ✅ |
| 回滚 | 无开关 | 整体开关 `saas.ai.runtime.enabled`，关掉同线程直通 | ✅ |
| 语义缓存 / 流式背压 | 无 | 有则更好，属下一阶段 | ⏳ 见 §8 |

> 核心判断：把上述约束做成 `saas-framework` 里的**共享运行时**，一次性服务现有 客服 Agent、营销 Agent，以及后续的经营分析 Agent，而不是在每个 Agent 里复制粘贴。

---

## 2. 运行时在链路中的位置

```
业务 Agent（AiMarketingAgentService / AiOrderAgentService / 未来经营 Agent）
        │  多轮 Function Calling 循环
        ▼
┌────────────────────────── AgentRuntime（执行治理层）──────────────────────────┐
│ 限流(租户RPM) → 幂等防重入 → 线程池隔离(有界队列) → 总 deadline                 │
│   ├─ 模型调用：熔断检查 → Token预算检查 → 重试(退避) → 调用 → 成功/失败记账      │
│   └─ 观测：AgentRuntimeMetrics 计数快照                                          │
└───────────────────────────────────────────────────────────────────────────────┘
        ▼
LlmClient（OpenAI 兼容 Chat Completions / Function Calling）
```

---

## 3. 已落地清单

| 类 | 职责 |
|---|---|
| `AgentRuntime` | 治理层门面：`execute(tenantId, idempotencyKey, task)`；`Session.chat(...)` 为受治理的模型调用 |
| `AgentRuntimeProperties` | `saas.ai.runtime.*` 全部配置（并发、超时、预算、限流、重试、熔断） |
| `AgentRunContext` | 单次运行上下文：runId、租户、deadline、Token 预算、轮数计数 |
| `AgentCircuitBreaker` | 滑动窗口熔断器：CLOSED / OPEN / HALF_OPEN |
| `TenantRateLimiter` | 每租户每分钟固定窗口限流 |
| `AgentRuntimeMetrics` | 运行/失败/超时/拒绝/重试/熔断/Token 计数与 `snapshot()` |
| `AgentCircuitOpenException` / `AgentBudgetExceededException` | 熔断快速失败 / 预算用尽（供业务走降级） |
| `SaasAgentRuntimeAutoConfiguration` | 自动装配（已注册进 `spring.factories`），默认开启 |
| `AgentRuntimeEndpoint` | Actuator 只读端点 `GET /actuator/ai-runtime`，输出 13 项计数 + `circuitState`（随自动装配注册，`@ConditionalOnMissingBean`） |

**对既有代码的改动**：仅给 `LlmClient.ChatResult` 增加了 `totalTokens`（读取响应 `usage.total_tokens`，缺省 0，保留原 2 参构造），用于 Token 预算与观测。其余现有类零改动。

---

## 4. 六项核心机制

1. **线程池隔离 + 上下文透传**
   `ThreadPoolExecutor(maxConcurrentRuns, 有界队列 queueCapacity, AbortPolicy)`；提交前捕获 `UserContext`、`TraceId`，在 worker 线程 set、finally clear；队列满抛 `SERVICE_BUSY(50301)`，不拖垮 Web 线程。
2. **租户限流**
   每租户固定窗口（60s）计数，超限抛 `RATE_LIMITED(42901)`；租户间隔离；租户数上限 1 万并有懒清理，避免 map 膨胀。
3. **并发幂等**
   同租户 + 幂等键在途重复提交抛 `IDEMPOTENT_PROCESSING(40909)`；完成后释放，允许重试。持久化幂等仍由业务 `bizNo` / 工具层保证（运行时是防重入第一道闸）。
4. **超时 + 预算**
   整次 run 有 `runTimeoutMs` 硬超时（`future.get` + cancel），上下文同时带 deadline 供循环内检查；单次调用累计 Token 达到 `maxTokensPerRun` 抛 `AgentBudgetExceededException`；循环轮数受 `maxRounds` 限制（`ctx.nextRound()`）。
5. **重试 + 熔断**
   仅对 `LlmException` 做指数退避重试（`retryBackoffMs * 2^(n-1)`）；窗口内失败数达阈值熔断打开，期间调用快速失败抛 `AgentCircuitOpenException`，业务捕获后走内置规则降级；`circuitOpenMs` 后进入半开放一次探测，成功关闭、失败重开。
6. **可观测**
   `AgentRuntimeMetrics.snapshot()` 输出 13 项计数：started/success/failed/rejected/timeout/rateLimited/duplicate/llmCalls/llmRetries/llmFailures/circuitOpenSkips/budgetExceeded/totalTokens。

---

## 5. 接入现有 Agent（三步，行为不变）

以 `AiMarketingAgentService` 为例（可直接照搬到 `AiOrderAgentService`）：

```java
// 1) 注入运行时（Spring 已自动提供 AgentRuntime Bean）
@Autowired(required = false)
private AgentRuntime agentRuntime;

// 2) 把 run 的核心逻辑收进一个方法，整体交给运行时执行
public AiDtos.AgentRunVO run(UserContext ctx, AiDtos.AgentRunReq req) {
    // 参数校验保持在外（无需占用运行时资源）
    return agentRuntime == null
            ? runCore(ctx, req)
            : agentRuntime.execute(ctx.getTenantId(), req.getIdempotencyKey(),
                    session -> runCore(ctx, req, session));
}

// 3) 原来直接调 llmClient.chatWithTools(...) 的地方改为 session.chat(...)
LlmClient.ChatResult res = session.chat(systemPrompt, messages, toolDefs);
```

- 未注入运行时（单测直接 `new` 或关闭开关）时走原路径，既有行为不变。
- 业务循环里捕获 `AgentCircuitOpenException` / `LlmException` 后，原有降级规则逻辑（`runByRules`）无需改。
- 接入现状：仓库里真正做 Function Calling 多轮工具循环的 Agent 实际是 **2 个**——`AiMarketingAgentService`（saas-marketing）与 `AiOrderAgentService`（saas-product），均已按本节接入；`AiActivityAssistantService` / `AiOrderAssistantService` 是单轮 `llmClient.chat` 问答，不走工具循环，不在此列。
- 接入后同步扩展了落库：`ai_agent_run` 增加 `runtime_run_id` / `tokens_used` / `fallback_reason` 三列（marketing `V6__agent_run_runtime.sql`、product `V4__agent_run_runtime.sql`），VO/历史列表回显；`fallbackReason` 取值 `CIRCUIT_OPEN` / `BUDGET_EXCEEDED` / `LLM_FAILED` / `LLM_ERROR`（规则路径为空）。
- 实际签名：`run()` 只做入参校验，核心逻辑收进 `runCore(ctx, ..., session)`；`finish(...)` 从 `session.context()` 取 `runId` / `tokensUsed`。

---

## 6. 配置项（`saas.ai.runtime.*`）

| 配置 | 默认 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关；关闭后不注册 Bean / 同线程直通，用于回滚 |
| `max-concurrent-runs` | `8` | 隔离线程池并发 |
| `queue-capacity` | `32` | 队列上限，超出快速失败 |
| `run-timeout-ms` | `30000` | 单次 run 总超时 |
| `max-tokens-per-run` | `12000` | 单次 run Token 预算 |
| `max-rounds` | `8` | 单次 run 最大轮数 |
| `rate-limit-per-minute-per-tenant` | `60` | 每租户每分钟 run 数（0 不限） |
| `retry-max-attempts` | `2` | 模型调用最大尝试次数（含首次） |
| `retry-backoff-ms` | `200` | 退避基数 |
| `circuit-window-size` | `10` | 熔断滑动窗口 |
| `circuit-failure-threshold` | `5` | 窗口内失败阈值 |
| `circuit-open-ms` | `30000` | 熔断打开时长 |

---

## 7. 验证记录

**已运行验证**：
- 全量 `mvn test`：**BUILD SUCCESS**，11 个有测试的模块合计 **438 用例 / 0 失败 / 0 错误**（各模块：31/23/8/15/10/8/66/41/152/58/26）。
- `saas-framework` 31 例（原 17 → 30，新增 13；另 `AgentRuntimeEndpointTest` 1 例验证端点快照字段与计数递增）。
- Agent 接入后原有 mock 调用次数断言（`verify(llmClient, times(2)).chatWithTools(...)`）无需改动即通过（`session.chat` 内部最终仍调 `llmClient.chatWithTools`）。
- 新增接入相关用例：`AgentRuntimeEndpointTest`（端点快照键集 + 执行后计数/熔断状态）、`AiAgentRunLogTest.runtimeGovernanceAndIdempotency`（worker 线程名 `saas-agent-`、tokens 321 落库与详情回显、同 `idempotencyKey` 在途并发返回 `40909`）、`AiOrderAgentTest.runtimeGovernanceWired`（线程名、tokens 156 落库与回显）；两 Agent 降级用例补充断言 `runtimeRunId` 非空、`fallbackReason=LLM_FAILED`。
- 真实网关冒烟（`scripts/e2e_smoke_test.py` 23/23；`scripts/datascope_probe.py` 数据范围口径不变）：
  - `POST /api/marketing/ai/agent/run`（`chain_admin`，规则路径）返回 `source=AGENT_RULE`、`runtimeRunId=e3002b33...`、`tokensUsed=0`，`GET .../runs/{id}` 与列表均回显 `runtimeRunId`；
  - `POST /api/product/ai/order-agent`（store 101）返回 `runtimeRunId=3183e2d5...`、`tokensUsed=0`，详情/列表回显一致；
  - 直连 `GET 8107/actuator/ai-runtime` 与 `8106/actuator/ai-runtime` 返回 200：`startedRuns=1, successRuns=1, ..., circuitState=CLOSED`，随请求递增；网关 8100 不暴露该端点（404）。
- **真实模型（2026-12-24，DeepSeek `deepseek-chat`，仅以进程环境变量注入 8106/8107）**：
  - 营销 Agent：`source=AGENT_LLM`，2 步，`runtimeRunId=a2136cac…`，`tokensUsed=7913`，成功创建并启用活动 100；`8107 /actuator/ai-runtime` → `startedRuns=1, successRuns=1, llmCalls=3, totalTokens=7913, circuitState=CLOSED`；详情/列表回显 `runtimeRunId/tokensUsed=7913/fallbackReason=""`。
  - 点餐 Agent：`source=AGENT_LLM`，1 步，`tokensUsed=4336`，推荐 3 项合计 ¥94.00；`8106` 指标 `startedRuns=1, successRuns=1, llmCalls=2, totalTokens=4336`；详情/列表回显一致。
  - 并发幂等端到端：同 `idempotencyKey` 双发 → 1 个 `200/AGENT_LLM`（tokens 7904）+ 1 个 `409/40909`「相同请求处理中，请勿重复提交」；`duplicateRuns=1`，`ai_agent_run` 共 2 条（首次 + 并发成功那次），未重复建活动。
- **云端上线（2026-12-24，47.98.59.19）**：10 个新 jar 发布到 `/opt/saas/release_20261224`，Flyway 在 MySQL 8 补跑 marketing V6、product V4（及 marketing V5）成功；公网网关实测营销 `AGENT_LLM`（tokens 5061，`runtimeRunId=47d5a91a…`）、点餐 `AGENT_LLM`（tokens 4282，¥94.00），详情/列表与 MySQL 落库回显一致；云端 `8107/8106 /actuator/ai-runtime` 递增（llmCalls 2 / totalTokens 5061、4282），网关 404；公网冒烟 22/23（唯一 FAIL 为 nginx SPA 回落 `/internal/**`，直连 8100 为 404，已知环境差异）。
- 未验证 / 待办：
  - 现有 2 个工具循环 Agent 已接入；真实模型下的熔断打开 / 限流 `42901` / Token 预算拦截端到端演练未跑（单测 mock 覆盖）。
  - 未做压测，SLO 数值（如 P95 延迟）待压测后标定，本文不给出实测结论。
  - 运行时并发幂等仅在单实例内存内生效，跨实例/重启的持久化幂等待做（见 §8）。

---

## 8. 下一阶段

| 优先级 | 事项 | 状态 | 说明 |
|---|---|---|---|
| P1 | 把现有 Agent 接入运行时 | ✅ 已做（2 个工具循环 Agent） | 接入后 `ai_agent_run` 补记 `runtime_run_id` / `tokens_used` / `fallback_reason`；新增 `idempotencyKey` 入参 |
| P1 | 指标接 Actuator / 日志 | ✅ 已做 | 暴露 `GET /actuator/ai-runtime`（10 个业务服务 yml 已加入 exposure；网关不暴露 actuator）；定时打点日志未做 |
| P2 | 语义缓存（同租户相似目标跳过模型） | 未做 | 依赖 embedding 或目标归一化，控制成本 |
| P2 | SSE 流式输出 + 有界队列背压 | 未做 | 对应简历「流式背压」 |
| P2 | 持久化幂等（`ai_agent_run` 幂等键唯一索引） | 未做 | 覆盖跨实例 / 进程重启后的重复提交 |

---

## 9. 风险与假设

- **假设**：额度按「每租户每分钟 run 数」而非 Token 精确计费；若按 Token 计费，可在 `AgentRuntimeMetrics.totalTokens` 上扩展限额。
- **假设**：多实例部署下限流/熔断为单实例本地状态；如需全局配额，需改用 Redis（可复用 `saas.redis.enabled` 的降级模式）。
- **风险**：接入后既有单测若对模型调用次数有精确断言，重试可能改变次数；本次两 Agent 接入后 438 用例全过（调用次数未变），后续新增 Agent 接入仍需逐例核对。

---

## 10. 真实多步 Agent 端到端后的调参与超时链路（2026-12-25）

经营参谋（`saas-insight`）「分析 → 一键转交营销 Agent 执行 → 复盘」接入真实 DeepSeek 后暴露并修复：

1. **默认预算/轮数不够跑完一个多步营销任务**：建分群→建券模板→建定向发券→启用→执行→总结，真实模型约 6~10 次模型调用、累计 1.5~3 万 token（每轮携带全部历史 tool 消息），运行时默认 `max-tokens-per-run=12000` / `max-rounds=8` 会中途抛 `AgentBudgetExceededException`，营销 Agent 表现为「AI 服务中断，已执行 N 步」、`fallback_reason=BUDGET_EXCEEDED`。
   - `saas-marketing/application.yml` 增加 `saas.ai.runtime`：`max-tokens-per-run: 60000`、`max-rounds: 12`、`run-timeout-ms: 90000`（均可用 `AI_RUNTIME_*` 环境变量覆盖）；`AiMarketingAgentService.MAX_ROUNDS` 8 → 12 与运行时上限对齐。
   - `saas-insight/application.yml` 增加 `max-tokens-per-run: 40000`、`run-timeout-ms: 60000`（参谋多轮取数+解读实测 0.8~1.1 万 token）。
   - 说明：`max-tokens-per-run` 是「单次 run 累计 token」不是「单次请求 token」；多步 FC 的成本随轮数近似平方增长，预算/超时应按 Agent 任务复杂度而非单次对话设置。未配置覆盖的服务仍沿用框架默认 12000/8 轮。
2. **同步链路的超时必须逐层对齐**（实测营销 Agent 真实执行约 8.5~11.3s）：
   - 网关：`spring.cloud.gateway.httpclient.response-timeout` 全局 10s → `saas-insight` 路由 `metadata.response-timeout: 120000`（SCG 3.1.9 支持按路由毫秒覆盖）；否则一键执行会先 504，后台仍完成并落库，用户重复点击时靠 `(tenant_id, run_id, action_code)` 幂等回放拿到结果。
   - Insight→Marketing Feign：Spring Cloud 2021 下有效前缀是 `feign.client.config`（`spring.cloud.openfeign.*` 不生效），insight yml 设 `default.read-timeout=8000`、`saas-marketing.read-timeout=100000`。
   - 前端 axios 默认 15s：insight run/execute/patrol-now 与营销 Agent run 放宽到 120~130s；nginx `/api/` `proxy_read_timeout/proxy_send_timeout` 120s。
   - 时间预算：营销 Agent run ≤ 90s（运行时超时）→ Feign 100s → 网关路由 120s → nginx 120s → 前端 130s，逐层递增留 10~20s 余量。
