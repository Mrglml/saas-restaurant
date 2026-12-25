# 食刻云 · 门店经营分析 Agent（经营参谋）产品方案

> 版本：v1.0（草案）
> 作者：高级产品经理
> 日期：2026-12-24
> 定位：在现有「点餐 / 客服 / 营销」三个 Agent 之上，新增一个**决策型 Agent**，补齐「分析 → 决策 → 执行」闭环。

---

## 1. 一句话定位

让商家用一句自然语言（如「帮我看看上个月经营情况，重点看会员复购和券核销」），自动完成跨服务数据聚合、指标计算、异常诊断与行动建议，并支持一键把建议转交给营销 Agent 执行。

## 2. 背景与问题

- 现状：项目已有 4 个 AI 能力（点餐推荐、客服 Agent、活动助手、营销 Agent），全部是「操作型 / 执行型」——帮商家「做一件事」。
- 问题：缺少「分析型」能力。餐饮老板最高频、最痛的诉求是「生意怎么样、哪里有问题、该怎么办」，目前只能靠人工翻报表页自己拼结论。
- 机会：交易、会员、营销、商品四个域**已经存在大量统计接口**（订单统计、券与积分报表、活动效果报表），经营 Agent 的本质是「把这些已有统计能力封装成工具 + 补齐 3 个缺口指标 + 用 LLM 做解读」，复用成本低、价值感知强。

## 3. 目标用户与场景

| 角色 | 典型诉求 | 数据范围 |
|---|---|---|
| 连锁管理员 | 看全部门店经营、找出最差门店、跨店对比 | `ALL` |
| 品牌管理员 | 看本品牌门店经营与营销效果 | `BRAND` |
| 门店店长 | 看本店经营、复购、券核销 | `STORE` |

核心场景（可演示）：

1. **经营诊断**：「这个月哪家店最差？为什么？」→ 排行 + 环比 + 规则诊断 + 建议。
2. **会员健康**：「会员复购怎么样？流失严重吗？」→ 复购率 / 活跃 / 流失 + 召回建议。
3. **营销效果**：「上个月的券发出去核销了多少？亏不亏？」→ 券核销率 / 拉动营收。
4. **一键日报 / 周报**：「给我出个本周经营周报」→ 结构化报告，可落库、可导出。
5. **分析转执行**：诊断出「老客回流不足」→ 一键把「给 30 天未到店会员发召回券」转交营销 Agent。

## 4. 能力闭环（见下方架构图）

`自然语言提问 → 分析计划（LLM 规划）→ 调用只读工具跨域取数 → 规则诊断 → LLM 生成洞察与建议 → 一键转交营销 Agent 执行 → 回报结果`

## 5. 核心交互与 demo 效果

输入：**「帮我看看上个月整体经营情况，重点看会员复购和券核销，有问题给我建议」**

Agent 执行轨迹（示例）：

| 步 | 工具 | 作用 |
|---|---|---|
| 1 | get_business_overview | 上月营收 / 订单 / 客单价 / 会员新增 |
| 2 | get_member_health | 复购率 / 活跃 / 流失 |
| 3 | get_coupon_effect | 券发放 / 核销率 / 拉动营收 |
| 4 | diagnose | 规则阈值命中：复购率环比下降、券核销率低于行业基准 |
| 5 | 生成洞察 | 「营收环比 +3%，但复购率 21%（环比 -5pct）、券核销 8%（基准 15%），主要问题是老客回流不足」 |
| 6 | suggest_action | 建议「对 30 天未到店会员发满 50 减 10 召回券」，标记可转交营销 Agent |

最终回复给商家一段自然语言洞察 + 一个「执行建议」按钮。

## 6. 工具集（Toolbox）设计

全部工具执行前校验 `UserContext` 数据范围，只返回范围内数据；指标一律由服务端 SQL 计算，LLM 只读结果、只做解读。

| 工具 | 入参 | 出参 | 数据源服务 | 是否新做 |
|---|---|---|---|---|
| get_business_overview | dateRange, storeId? | 营收/订单/客单价/会员新增/营销让利 | trade + member | 复用统计接口 |
| get_sales_trend | granularity, dateRange, storeId? | 按日/周趋势序列 | trade | 复用 |
| get_store_ranking | dateRange, topN | 门店营收/订单排行 + 环比 | trade | 复用 |
| get_member_health | dateRange, storeId? | 新增/活跃/流失/**复购率**/等级分布 | member + trade | **新增复购/流失口径** |
| get_coupon_effect | dateRange | 发放/核销/核销率/拉动营收 | marketing | 复用 |
| get_activity_effect | dateRange | 活动参与/转化/让利/发奖 | marketing | 复用 |
| get_product_insight | dateRange, storeId? | 热销 Top/滞销/**动销率** | product + trade | **新增动销口径** |
| diagnose | dateRange | 异常清单（规则阈值，非 LLM 判断） | 规则引擎 | 新增 |
| generate_report | dateRange, type | 结构化日报/周报（落库可导出） | 汇总 | 新增 |
| suggest_action | insightId | 可执行建议 + 是否可转营销 Agent | LLM | 新增 |

## 7. 关键设计

### 7.1 可信边界（对齐现有 Agent 原则）

- 所有指标、人数、金额以 DB 计算为准，LLM **禁止编造数字**，只能引用工具返回结果做解读。
- 诊断（diagnose）用**可配置规则阈值**判定「异常」，不由 LLM 拍脑袋。
- 数据范围 `ALL / BRAND / STORE` 贯穿每个工具，店长只能看到本店数据，跨店越权返回 403。

### 7.2 多轮编排

- 复用现有 `LlmClient.chatWithTools` 的 OpenAI 兼容 Function Calling，最多 8 轮。
- LLM 不可用 / 未配 Key 且未产生副作用时，降级为内置规则生成固定结构日报（`source=RULE`），保证功能持续可用。

### 7.3 可观测

- 复用 `ai_agent_run` 落库模式：逐步记录 `thought / tool / args / result / ok / elapsedMs`，前端可展开轨迹。

### 7.4 分析 → 执行闭环（最亮点）

- `suggest_action` 返回「可执行动作 + 是否可转交营销 Agent」标记。
- 转交时构造一条自然语言目标（如「给 30 天未到店会员发满 50 减 10 召回券，明天开始 7 天，执行并回报」），直接调用现有 `AiMarketingAgentService`，复用其「建分群 → 建券模板 → 定向发券 → 执行」能力。
- **安全护栏**：分析 → 执行必须经过人工确认（默认只生成建议草稿，不自动发券），防止老板误操作造成真实让利损失。

## 8. 验收标准（可测）

| 编号 | 验收项 | 判定 |
|---|---|---|
| AC1 | 输入「帮我看看这个月经营情况」，返回结构化报告，营收/订单/客单价与 `/api/trade/stats/orders` 完全一致（误差为 0） | 通过 |
| AC2 | 店长查询「全部门店排行」时，只能看到本店数据或返回 403 | 通过 |
| AC3 | 复购率环比下降时，diagnose 命中「复购下滑」，suggest_action 给出召回券建议并标记可转营销 Agent | 通过 |
| AC4 | 转交营销 Agent 执行后，能实际完成「建分群 → 发券 → 回报」，复用现有轨迹落库 | 通过 |
| AC5 | 未配置 AI_API_KEY 时，返回固定结构日报，`source=RULE`，功能不中断 | 通过 |
| AC6 | LLM 编造的数字无法进入报告（所有数字取工具返回，接口层二次校验） | 通过 |

## 9. 不做范围（Not in scope）

- **不做营收 / 需求预测**：需训练模型、口径难收敛、风险高，排除。
- **不做实时经营大屏**：性能与前端工作量不匹配本期价值。
- **不做自动执行建议**：分析 → 执行一律需人工确认。
- **不接入外部数据**：只基于本系统数据，不接支付渠道、美团/饿了么等外部数据源。

## 10. 技术落点

| 事项 | 方案 |
|---|---|
| 服务归属 | 推荐新增 `saas-insight`（经营洞察服务），跨服务 Feign 聚合 trade/member/marketing/product/org；理由：避免 marketing 职责膨胀，且「聚合层」是简历里微服务编排的加分点。备选：先放 saas-marketing 快速验证。 |
| LLM 调用 | 复用 `LlmClient.chatWithTools`，无需改造。 |
| 工具注册 | 本期先仿现有 `MarketingAgentTools` 手写 toolDefinitions + invoke；M3 抽成可扩展的「Tool 注册表」，去掉重复代码（工程化加分点）。 |
| 缺口指标 | 复购率 / 会员流失、商品动销 3 个口径，分别落在 member / trade / product 的 `/internal/**` 接口。 |
| 落库 | 新增 insight schema + `ai_agent_run` 表（或复用 marketing 的建表脚本）。 |
| 前端 | 新增 `/ai/insight` 页面，复用 `/ai/campaign` 的轨迹展开交互。 |

## 11. 迭代计划

| 阶段 | 内容 | 交付 |
|---|---|---|
| M1（MVP） | 8 个只读工具 + diagnose 规则 + 一句话日报；对接已有统计接口 + 新增 3 个缺口指标 | 可演示「一句话出日报 / 诊断」 |
| M2 | suggest_action + 与营销 Agent 联动（分析→执行闭环）+ 报告落库导出 | 可演示「问 → 决策 → 干」闭环 |
| M3 | SSE 流式输出（背压）+ 定时自主日报（每天自动跑）+ 工具注册表重构 | 工程化收尾，简历可写 |

## 12. 风险与假设

- **口径需确认**：复购率（N 天内 ≥ 2 次到店）、流失（N 天未到店）等新指标口径需与业务确认后再写死，否则数字不可信。
- **跨服务性能**：工具串行 Feign 拉 4~5 个服务有延迟，量大需改为并行调用或加缓存，MVP 阶段可接受。
- **成本**：每次诊断多轮 LLM 调用有 Token 成本，建议对「日报」做语义缓存，命中后跳过 LLM（这也是简历「语义缓存」的落点）。

---

### 附：为什么不是另外两个方向

| 候选方向 | 结论 |
|---|---|
| 流式 SSE + 背压 / 限流 | 是「工程加固」不是「新功能」，demo 感知弱；建议作为 M3 的收尾，而非独立立项 |
| 多 Agent 协作（Planner / Reflection） | 架构深但 demo 感知弱；可作为经营 Agent 内部实现手法（规划 → 执行 → 反思），不单独立项 |

---

## 13. 落地状态（2026-12-25 已上线云端）

- **已交付**：`saas-insight`（8110，`/api/insight/**`，权限 `insight:ai:use`）已打包上线；6 个只读取数工具 + 规则诊断 `InsightDiagnosisRules` + LLM 解读/降级规则；**分析 → 执行 → 复盘闭环**：`POST /actions/execute`（人工 `confirmed=true` 确认后转交营销 Agent 真实建群/建券/发券，`(tenant_id,run_id,action_code)` 幂等回放）、`GET /executions/**`、`GET /executions/{id}/review`（默认执行后 3 天可复盘，按执行范围快照对比上一等长周期券核销率，`GOOD/LOW/NO_DATA`，`DONE` 后缓存）；**定时自主巡检**：`GET/PUT /patrol`、`POST /patrol/run-now`，每用户订阅 + 每日 08:30 巡检（`SCHEDULED`、原子抢占当日资格）、08:45 到期复盘，巡检只读不自动执行、发现异常置 `alerted`。前端新增 `/ai/insight`「经营参谋」页（对话 + 结构化报告 + 异常诊断 + 行动建议 + 确认执行/幂等提示/复盘 + 巡检开关/立即巡检 + 历史与执行抽屉）。
- **数据模型**：`insight_agent_run`（+`trigger_type`/`alerted`/`runtime_run_id`/`tokens_used`/`fallback_reason`）；`insight_action_execution`（执行结果/营销 runId/分群/发券汇总/复盘缓存）；`insight_patrol_subscription`（巡检配置与上次结果）。Flyway `V1`/`V2`（insight）、`V4`（system 权限 `insight:ai:use` 授品牌管理员与店长）。
- **主要配置**：阈值 `saas.insight.rules.*`（env `INSIGHT_*`）、沉睡天数 `INSIGHT_DORMANT_DAYS`(30)、复盘天数 `INSIGHT_REVIEW_DAYS`(3)、巡检开关/示例 `SAAS_INSIGHT_PATROL_*`；营销 Agent 新增 `saas.ai.runtime` 预算覆盖（60000 token / 12 轮 / 90s）；网关 insight 路由 `metadata.response-timeout=120000`（毫秒）；insight→marketing Feign `read-timeout=100s`。
- **实测结论**：本地与云端均跑通真实 DeepSeek 全链路——分析返回 `INSIGHT_LLM`（约 0.9~1.1 万 token、6~7 步）、命中 `CHURN_HIGH` 等异常并给出可执行建议；确认执行后营销 Agent `AGENT_LLM` 13~15 步、约 2.3~2.7 万 token，真实建分群/券模板/定向发券活动并发出 46 张券（9.7s）；重复提交幂等返回同记录；复盘到期返回 `DONE/LOW` 并缓存；巡检开关与立即巡检落库；店长仅能看本店且不能读他人记录（403）。全量单测 461 例 0 失败。
- **未做/限制**：SSE 流式与工具注册表重构（M3 剩余）；当前仅 `CHURN_HIGH` 一个可执行动作（其余建议为手工处理，避免模型编造让利）；FAILED 执行记录按幂等回放，不支持原地重试（需重新分析）；跨多实例的定时巡检独占依赖单实例事务抢占（多副本同时触发时 `claimDaily` 原子更新可保证当日只跑一次，但 `last_patrol_date` 回滚需注意）。
