# AGENTS.md — 食刻云（restaurant-saas）迭代维护协议（精简版）

> 完整协议见 `docs/18-迭代维护协议.md`；项目决策记忆见 `AGENT_CONTEXT.md`；运行说明与实测见 `README.md`。
> 本文件面向后续接手本仓库的 AI 编码代理与开发者：**先读本文件与 `AGENT_CONTEXT.md`，再开工。**

## 1. 开工必读（按顺序）

1. `AGENT_CONTEXT.md`（定位、技术栈、已确认决策、What's Built / Next）
2. `README.md`（进度、启动方式、**M2 简化口径**、联调实测）
3. `docs/12-工程约束清单.md`（红线与 TODO）
4. 本次任务相关文档：业务 → `docs/03`/`05`；表/接口/错误码 → `docs/08`；页面 → `docs/13`/`14`；接口 → `docs/15`；部署 → `docs/17`；测试口径 → `docs/16`；交付文档索引 `docs/00~18`
5. `.workbuddy/memory/` 最新日志（最近改动与踩坑）
6. 状态核对：8100~8109 监听、5173 运行、`curl http://localhost:8108/actuator/health`（网关不暴露 `/actuator/**`）

**真源优先级**：代码（`controller/service/entity/Flyway`、`tokens.css`、`frontend/admin/src/api/*.ts`） > `docs/08` > `docs/03/05` > `docs/13~17` > `docs/09/10/12` > `docs/01/00` > `docs/v1`（仅归档参考）。不一致时改文档。

## 2. 红线（不可违反）

- 营销配置**统一落 `mkt_activity`**（`activity_type` 61 值 = 60 玩法 + `COUPON`）；禁止为单个玩法新增配置表；结果表不合并。
- 跨服务**只走 Feign**（契约在 `saas-api`），禁止跨库 JOIN；同步深度 ≤2；内部接口 `/internal/**` 网关不转发。
- `tenantId` 只来自 `UserContext`（网关校验 JWT、剥离伪造 `X-User-*` 并注入受信头 → `UserContextFilter` 重建）；查询必须按 `tenantId` + 数据范围（ALL/BRAND/STORE/member）收敛。
- 金额 `BigDecimal` 两位小数字符串、时间 `LocalDateTime` `yyyy-MM-dd HH:mm:ss`、统一返回 `R<T>{code,msg,data,traceId}`、分页 `PageResult{total,list}`。
- 8 步计价顺序不可改：`ITEM_PRICE → QTY → COMBO → MEMBER → FULL → COUPON → POINTS → 支付后发奖`；试算 `calcHash` 不一致 40904。
- 下单必须 `Idempotency-Key`，沿用「占位单 → 试算 → 锁券 → 扣积分 → 预扣库存 → 落单 → 建支付单 → 失败逆序补偿」。
- 错误码用 `ErrorCode` 枚举（0/40001/40101/40102/40301/40401/40901~40911/42901/50000/50301），不新造。
- 前端：token 存 `sessionStorage`（禁 `localStorage`/URL）；请求统一走 `src/api/request.ts`；颜色引用 `src/styles/tokens.css`（`tokens.css` 是文档 13 真源）；不引新 UI 框架/图表库（趋势图纯 SVG）。
- 技术栈已锁：JDK 8 + Boot 2.7.18 + SC 2021.0.9 + SCA 2021.0.5.0 + MyBatis-Plus 3.4.1 + Flyway 8.5.13；Vue 3.4/Vite 5.2/TS 5.4/Element Plus 2.7/Pinia 2.1/Axios 1.6/Router 4.3。
- **不编造指标**：未压测不写 QPS 结论；未实跑 Docker/K8s 写「静态校验」；失败如实报告。
- 每轮收尾：编译/构建 → 重启受影响服务 → 实测 → 更新 README/AGENT_CONTEXT/相关 docs/`docs/18` 快照/`.workbuddy/memory/YYYY-MM-DD.md` → 交付总结。

## 3. 常用命令

```bash
# 编译/打包（依赖 common/api/framework 时带 -am）
mvn -q -DskipTests package
mvn -q -pl saas-trade -am -DskipTests package

# 启动（先停对应端口旧进程；后台日志 /tmp/saas-logs/<svc>.log；顺序：system/org/infra/member/product/marketing/trade/pay/auth → gateway）
java -jar saas-trade/target/saas-trade-2.0.0-SNAPSHOT.jar

# 前端
cd frontend/admin && npm run build && npm run dev     # 5173，/api 代理 8100

# 部署清单静态校验
python -c "import yaml,os; d=yaml.safe_load(open('deploy/k8s/kustomization.yaml')); assert all(os.path.exists('deploy/k8s/'+r) for r in d['resources'])"
# K8s 部署（需真实集群）
kubectl apply -k deploy/k8s
```

联调：经网关 `http://localhost:8100` 用 **Python `urllib` 脚本**（本机 `curl` 易触发审批超时）；演示账号 `weiduoduo` / `chain_admin`、`brand_admin`、`store_mgr_101`、`store_mgr_102`（`boss` 属 `xiaochen`），口令 `123456`。

## 4. 已知坑（速查）

- Jackson 显式 `null` → `NullNode`：`JsonNode` 判空须 `node != null && !node.isNull()`。
- MyBatis-Plus 3.4.1 `selectCount` 返回 `Integer`。
- H2 种子显式主键后要 `ALTER TABLE ... ALTER COLUMN id RESTART WITH n`。
- Windows 运行中 jar 被锁 → 先停端口进程（`netstat -ano | grep ":810x "` → `taskkill //F //PID <pid>`）再打包；`mvn -pl` 需 `-am`。
- 重启服务 = 该服务 H2 回到种子（演示态预期）；全量重启清空演示订单。
- 秒杀 `mkt_activity_sku` 唯一 `(activity_id, sku_id)`（无 SKU 商品填 0 仅 1 行）；积分商城运行中可上新兑换品但已有兑换记录后禁改 `stockTotal`；启用中活动仅可改 `name/description/endTime`。
- 前端 `setStoreStock(storeId, productId, stock, skuId?)`：`productId` 是 **query** 参数，body 只有 `{stock}`。
- `kustomization.yaml` 不加 `commonLabels`（避免改 selector）。
- 旧轮次重复后台启动任务失败（端口冲突 exit 1）不是故障：以端口监听 + 日志 + 接口实测为准，勿重复启动。
- AI 助手：`LlmClient`（`saas-framework` 自动装配）读 `saas.ai.*`（`AI_ENABLED=false` 默认 / `AI_BASE_URL` / `AI_API_KEY` 仅环境变量 / `AI_MODEL`），未启用或调用失败必须降级内置规则（`ActivityTextRules` / 点餐规则）并在响应 `source` 标注 `RULE`/`RULE_FALLBACK`；大模型只做意图解析与商品 ID 推荐，活动规则仍过 `ActivitySchemaValidator`、推荐价格/库存/合计由服务端按生效价计算；`/ai/campaign` 语音用浏览器 Web Speech API（`webkitSpeechRecognition`，不支持/无权限时提示手动输入）。
- 移动或删除 resources 下迁移/种子文件后，本地 `target/classes` 会残留旧 `V2__seed.sql` 导致 Flyway `Found more than one migration with version 2`；必须 `mvn clean test` / `mvn clean package`，jar 内 `db/seed/{h2,mysql}` 各只应有一份 V2。
- AI 营销 Agent：工具执行统一走 `MarketingAgentTools.invoke`（业务异常转 `ok=false` 观察结果，模型可自修正；规则模式与 Function Calling 共用）；LLM 失败时——若轨迹里尚无工具调用才降级 `AGENT_RULE_FALLBACK`，已有工具副作用（可能已建活动/发券）必须中断不重跑以免重复创建；定向发券规则链路要求券模板 `enable=true` 且模板时间窗覆盖当前时间（`grantOne` 校验模板 ENABLED + now∈[start,end]），否则执行全员 FAILED；`COUPON_DIRECTED` 执行读 `mem_segment_member` 快照，故先 `create_segment`（内部接口建群并 refresh）再建活动。
- AI 客服 Agent（`/ai/order` 的 agent 模式）：`OrderAgentTools` 7 个只读工具（search_menu/recommend_combo/calc_order_price/get_store_info/get_member_info/list_member_coupons/query_order）经 `AiOrderAgentService` 循环调用（≤8 轮，失败无工具→`AGENT_RULE_FALLBACK`、已有工具→中断不重跑）；会员/券/订单工具走新增只读内部接口 `GET /internal/marketing/members/{memberId}/coupons`、`GET /internal/trade/orders/{orderNo}`（均需 tenantId）；会员ID/订单号缺失时不要猜，直接引导用户补充；全部工具只读不改数据。
- AI Agent 执行记录：`ai_agent_run`（marketing/product 各 `V3__ai_agent_run.sql`）由 `AiAgentRunService` 落库（营销 `finish` 回传 `runId`；落库失败只 warn 不影响主流程）；历史接口列表不回 `steps`、详情才解析 `steps_json`；按租户+`agent_type` 隔离（跨租户 40401）。新增迁移后必须 `mvn clean test` 防 `target/classes` 残留旧迁移版本冲突。
- 真实大模型联调（deepseek-chat）：① 客服 Agent 的请求体 `memberId` 必须拼进模型可见的用户消息（`[会话上下文] 当前会员ID=...`），否则模型会反问会员ID；② 大模型创建 COUPON 券模板常把 startTime 取整到未来分钟，`MarketingAgentTools.createActivity` 已对 `COUPON && start > now` 收敛为 `now-5s`（否则 `grantOne` 报「券模板不在发放时间窗内」全员 FAILED）；提示词要求券模板 startTime 直接填当前时间。③ 本机有代理环境变量会阻断 `api.deepseek.com`（curl 隧道 502），Java/直连需 `unset HTTPS_PROXY/HTTP_PROXY`；Key 只放进程环境变量，不写入仓库/脚本。
- 环境变量化数据源：8 个有库服务默认 H2 靠 `${DB_URL:jdbc:h2:mem:...}`，部署切 MySQL 需同时设 `DB_DRIVER=com.mysql.cj.jdbc.Driver`；Flyway 种子在 `db/seed/{vendor}`（`locations` 必须带 `{vendor}` 占位，生产设 `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` 跳过）；MySQL 驱动坐标用 `com.mysql:mysql-connector-j`（Boot 2.7.18 BOM 不管理旧 `mysql:mysql-connector-java`）。
- 测试用 `spring.datasource.url` 覆盖 `DB_URL` 默认值时，`db/seed/h2` 仍按 H2 vendor 加载；新增 V2+ 种子须同时维护 h2（可用 `ALTER COLUMN ... RESTART WITH`）与 mysql（用 `AUTO_INCREMENT = n`）两份，禁止在 `db/migration` 写 H2/RESTART 语句。
- 基础模块测试：`saas-system` 测试需覆写 `saas.demo.init-passwords=false`（否则应用启动会改写种子占位密码哈希）；MockMvc 测试必须同时带 `X-User-Id` 与 `X-Tenant-Id`（可选 `X-Data-Scope`/`X-Brand-Id`/`X-Store-Ids`）才会被 `UserContextFilter` 写入上下文，否则业务读不到租户；H2 种子显式主键后测试自建数据用 `jdbc` + `ALTER TABLE ... ALTER COLUMN id RESTART WITH n` 维持独立内存库与可预期 ID。
- 精准营销执行读 `mem_segment_member` 快照（建/改分群后必须 `POST /api/member/segments/{id}/refresh` 才有成员；`preview` 为规则实时求值）；`CampaignService.execute` 的 `qty>1` 必须走 `couponService.grantQty`（`grantOne` 的 qty 参数不生效，只会发 1 张）。
- 操作日志请求体脱敏：网关 `OperLogGlobalFilter` 读取请求体后必须用 `ServerHttpRequestDecorator` 回放原字节给下游（`Flux.defer` 每次新 `DataBuffer`），否则下游反序列化为空；二进制/multipart/超大（content-length 或实际 > 8KB）不读原文只记大小；`MockServerHttpRequest.body(String)` 不自动带 Content-Length，测试要断言 `[过大 NB]`/`[二进制请求体 NB]` 时需 `.header("Content-Length", "...")` 或走实际字节兜底。
- 会员事件发奖：`MemberEventRelayPublisher` 必须在**事务提交后**（`afterCommit`）才调 marketing `rewards/dispatch`——营销会回调会员服务加积分/成长，事务内调用会读不到未提交会员行；新增事件类型须同时加入 `DISPATCH_EVENTS` 并设置 `bizKey`（幂等）。
- Mockito 重打桩：对已 stub 的 mock 方法再次 `when(mock.x()).thenThrow(...)` 会先执行旧 stub（`any()` 求值为 null → NPE 或旧异常），后续覆盖须用 `doThrow(...).when(mock).x(...)` / `doReturn(...).when(mock).x(...)`；测试 Spring 上下文用独立 H2 库名（`saas_pay_test` / `saas_member_rule_test` / `saas_trade_groupbuy_test` / `saas_trade_seckill_test` 等）。

## 5. 文档地图（改什么更新什么）

| 改动 | 更新 |
|---|---|
| 任意实质改动 | `.workbuddy/memory/YYYY-MM-DD.md`（追加）、`AGENT_CONTEXT.md`（What's Built/Next） |
| 新服务/页面/端口/开关 | `README.md`、`AGENT_CONTEXT.md`、`docs/14` |
| 接口/错误码 | `docs/15`（+`docs/08 §6`）、`src/api` 与 `types.ts` |
| 业务口径/简化 | `README.md`「简化与口径」、`docs/03`/`08`、代码 `TODO M3` 注释 |
| DDL | `docs/08 §2` + 新 `V<n>__*.sql` |
| 视觉/令牌/页面 | `docs/13`/`docs/14`、`tokens.css` |
| 部署/探针 | `docs/17`、`README.md`、`deploy/**` |
| 测试结论 | `docs/16`、`README.md` 实测摘要 |
| 流程/红线/坑 | `docs/18`、本文件、`docs/12` |

## 6. 当前待办（截至 2026-12-18）

1. M3 中间件：MySQL 配置/驱动/双方言种子/`deploy/docker-compose.mysql.yml` 已先写好（`docs/17 §10.1`，待真实 MySQL 实跑）；Redis 7（缓存/库存 Lua/幂等）+ RocketMQ 5（事件/延迟关单）+ Nacos 注册 + Sentinel/Micrometer 代码改造待做（步骤见 `docs/17 §10`）。
2. 压测与报告（切 MySQL+Redis 后按 `docs/17 §9` 场景）。
3. 自动化测试：10 个服务模块已覆盖（289 例，含 AI 点餐/营销助手/AI 营销 Agent 多步执行与会员内部建群）；页面级 HTTP 验收已通过（25 路由/26 页面模块/29 接口）；可补真实大模型 Function Calling 在线联调（需 `AI_API_KEY`）、真实浏览器语音验收、Testcontainers 做 MySQL 兼容性验证与 UI 自动化。
4. 前端：真实浏览器人工点击验收（`docs/14 §5`）；操作日志可进一步做业务前后值对比（当前为请求体脱敏摘要）。
5. 业务口径补齐：部分退款与退款追回奖励/券、`/internal/**` 内部令牌、`mock-notify` 生产下线/验签、RBAC 注解鉴权、支付异步化（MQ）、refreshToken/登出、购物车、AUTO 标签定时任务多实例分布式锁。
6. K8s/Compose 真实环境冒烟与 TLS/RBAC/NetworkPolicy 生产化；OpenAPI 机器可读导出。
