# 食刻云 · restaurant-saas

**餐饮连锁 / 单店 SaaS 商家运营后台**（Spring Cloud 微服务 + Vue 3 / Element Plus）

> 一个能跑、能演示、也能把细节讲清楚的餐饮 SaaS 商家运营后台：从「总部规则下发 → 门店本地覆盖 → 营销活动配置 → 8 步试算 → 幂等下单 → 模拟支付回调 → 部分退款与奖励追回 → 数据报表」，把核心交易链路，以及 RBAC、数据范围、缓存、分布式锁、消息队列、AI Agent 这些关键设计，做成了一套可验证的代码。

**在线演示**：[http://47.98.59.19](http://47.98.59.19)（阿里云轻量 4核8G，Nginx 80 → 前端静态 + `/api` 反代网关 8100）

| 账号 | 角色 | 数据范围 | 口令 |
|---|---|---|---|
| `chain_admin` | 连锁管理员 | `ALL` 全部门店 | `123456` |
| `brand_admin` | 品牌管理员 | `BRAND` 品牌 1 及旗下门店 | `123456` |
| `store_mgr_101` | 门店店长 | `STORE` 门店 101 | `123456` |
| `store_mgr_102` | 门店店长 | `STORE` 门店 102 | `123456` |

租户编码 `weiduoduo`（另有单店租户 `xiaochen` / 账号 `boss`）。

> **项目性质**：餐饮连锁 / 单店 SaaS 商家运营后台（当前为演示环境）；全部数据为演示数据，支付与退款由 `mock-notify` 模拟，不涉及真实资金。

---

## 🐶 新手必读

- 在线演示：[http://47.98.59.19](http://47.98.59.19)（登录后建议按「概览看板」右下角「演示路径建议」走一遍）
- 本地启动：见下方「🚀 快速开始」，完整环境与部署见 [`docs/17-部署与运维手册.md`](docs/17-部署与运维手册.md)
- 接口清单：[`docs/15-API接口文档.md`](docs/15-API接口文档.md)
- 页面规格：[`docs/14-页面与交互规格.md`](docs/14-页面与交互规格.md)
- 测试与验收：[`docs/16-测试与验收报告.md`](docs/16-测试与验收报告.md)、[`docs/19-全链路测试报告（2026-12-21实测）.md`](docs/19-全链路测试报告（2026-12-21实测）.md)
- 缺陷与修复：[`docs/20`](docs/20-缺陷单-DEF-001-数据范围未收敛（2026-12-21）.md) ~ [`docs/23`](docs/23-需要修复的问题清单（2026-12-22全功能实测）.md)（DEF-001~016 全部关闭）
- 交接开发：[`AGENT_CONTEXT.md`](AGENT_CONTEXT.md) → [`AGENTS.md`](AGENTS.md) → [`docs/18-迭代维护协议.md`](docs/18-迭代维护协议.md)
- AI 相关：未配置 `AI_API_KEY` 时自动走内置规则，离线可演示；配置后使用 OpenAI 兼容模型（已用 `deepseek-chat` 实测 Function Calling）

---

## 🐯 平台简介

**食刻云**，以「连锁总部 — 品牌 — 门店」三级运营为背景的餐饮 SaaS 商家后台，服务连锁管理员、品牌管理员、门店店长三类角色，数据范围按 `ALL / BRAND / STORE / CUSTOM` 逐级收敛。

- **Java 后端**：JDK 8 + Spring Boot 2.7.18 + Spring Cloud 2021.0.9 + Spring Cloud Alibaba 2021.0.5.0；13 个 Maven 模块（1 父 POM + 3 基础库 + 10 微服务）
- **注册中心**：Nacos 2.2.3，`NACOS_ENABLED=true` 时 10 个服务全部注册（默认关闭，本地零中间件即可启动）
- **网关与调用**：Spring Cloud Gateway 统一入口（JWT 校验、身份头重建、TraceId、操作日志）；OpenFeign 服务间调用；网关不转发 `/internal/**`
- **数据库**：MySQL 8（8 个独立 schema，Flyway `V1~V4` 管理 55 张业务表）/ 本地与测试用 H2（`MODE=MySQL`）；跨服务禁止跨库 JOIN
- **缓存与锁**：Caffeine（L1）+ Redis（L2）两级缓存；Redis `SET NX PX` + Lua 原子释放的分布式锁，Redis 故障自动降级本地锁
- **消息队列**：RocketMQ 5.1.4，会员事件 Topic `MEMBER_EVENT`（注册 / 开卡 / 入会 / 签到 / 邀请）在事务提交后发送，发送失败降级同步 Feign
- **认证与权限**：JWT HS256；接口级 RBAC 注解鉴权 `@RequiresPermission`（139 个接口方法）；权限点登录时聚合写入 JWT，网关下发 `X-Permissions` 并剥离外部伪造头
- **会员与规则**：7 个会员规则键按 `DEFAULT < TENANT < BRAND < STORE` 稀疏覆盖、强制下发与审计；等级 / 成长值 / 积分 / 储值、标签 AUTO 自动打标、分群 DSL、签到、开卡 / 入会 / 邀请
- **商品与库存**：分类树、连锁商品 + SKU、门店铺货下发（幂等）、门店自建商品、改价 / 上下架、库存预扣 / 回补 / 核销
- **营销与定价**：所有营销配置统一落 `mkt_activity`（`activity_type` 61 个取值 = 60 玩法 + `COUPON` 券模板），禁止按玩法拆配置表；8 步试算；券 / 券包 / 精准营销 / 秒杀 / 拼团 / 积分商城 / 充值 / 发奖
- **交易与支付**：下单强制 `Idempotency-Key`（占位单 → 试算 → 锁券 → 扣积分 → 预扣库存 → 落单 → 建支付单 → 失败逆序补偿）；购物车、部分 / 多次退款、退款追回奖励、核销码、订单数据报表
- **AI 助手与 Agent**：OpenAI 兼容客户端（已实测 `deepseek-chat` Function Calling）—— 智能点餐推荐、AI 客服 Agent（7 个只读工具）、活动草案助手、AI 营销 Agent（8 个工具多步执行）；执行记录落 `ai_agent_run`；未配 Key 自动降级内置规则
- **商家后台**：Vue 3.4 + Vite 5.2 + TypeScript 5.4 + Element Plus 2.7 + Pinia 2.1，26 个页面；**Ember Noir 暗夜鎏金**全站深色主题（黑曜石深咖 + 琥珀橙 + 暖金玻璃），`sessionStorage` 存 token，`tokens.css` 设计令牌；`<760px` 侧栏抽屉、表格自动卡片化、弹窗 / 抽屉 / 表单全量移动端适配
- **质量与交付**：50 个测试类 **397 例**（JUnit 5 + Mockito + Spring Boot Test，真实 H2 / Flyway + MockMvc）、GitHub Actions CI、端到端冒烟脚本、`deploy/`（Docker Compose + K8s 46 资源 + Nginx）、阿里云 4核8G 实测上线

---

## 🐳 架构与项目关系

### 架构图

```text
                         ┌──────────────────────────────────────────────┐
                         │           商家后台 frontend/admin             │
                         │  Vue 3 · Vite · Element Plus · Pinia（26 页）  │
                         └───────────────────────┬──────────────────────┘
                                                 │ /api（Nginx 反向代理 / Vite dev proxy）
                                                 ▼
                         ┌──────────────────────────────────────────────┐
                         │             saas-gateway :8100               │
                         │   JWT 校验 · 剥离伪造头 · 注入 X-User-* 等    │
                         │   /api/** 路由 · 操作日志（脱敏） · CORS       │
                         └───┬──────┬──────┬──────┬──────┬──────┬───────┘
                             ▼      ▼      ▼      ▼      ▼      ▼
     auth 8101 · system 8102 · infra 8103 · org 8104 · member 8105
     product 8106 · marketing 8107 · trade 8108 · pay 8109
     └───────── OpenFeign /internal/**（X-Internal-Token，网关不转发）─────────┘

  数据：MySQL 8（8 schema，Flyway）/ H2（本地·测试）
  中间件：Redis（两级缓存 + 分布式锁）· RocketMQ（MEMBER_EVENT）· Nacos（注册发现）
```

### 运行形态

| 形态 | 状态 | 说明 |
|---|---|---|
| 本地开发 / 测试 | ✅ 已实测 | H2 内存库 + Flyway，零外部中间件；10 服务 `8100~8109`；前端 dev `5173` |
| 阿里云轻量 4核8G | ✅ 已实测（2026-12-21/22） | Ubuntu 22.04 + JDK 8 + MySQL 8.0.46 + Redis 6.0.16 + RocketMQ 5.1.4 + Nacos 2.2.3 + Nginx；systemd 托管 10 服务，健康 10/10 |
| Docker Compose | 🧩 清单就绪 | `deploy/docker-compose.yml`（10 服务 + web）、`docker-compose.mysql.yml`；未在真实 Docker 环境实跑 |
| Kubernetes | 🧩 清单就绪 | `deploy/k8s/` 46 个 YAML（Deployment / Service / Ingress / ConfigMap / Secret / HPA / PDB / `kustomization.yaml`）；未在真实集群 apply |

### 前端与工程

| 路径 | 说明 |
|---|---|
| `frontend/admin` | Vue 3 商家运营后台，26 个页面（登录 + 25 个业务路由）；`npm run build` 含 `vue-tsc --noEmit` 类型检查 |
| `deploy/` | 通用 `Dockerfile`、`docker-compose.yml`、`docker-compose.mysql.yml`、`nginx/admin.conf`（静态 + `/api` 反代 + SPA fallback）、`k8s/` 清单 |
| `scripts/seed_demo_data.py` | 纯 Python 标准库，经网关真实接口生成 100 会员 / 100 订单 / 10 充值，固定幂等键，重复运行不重复建 |
| `scripts/e2e_smoke_test.py` | 经网关端到端冒烟 22 项（登录、会员、商品、营销、交易、支付、越权） |
| `scripts/datascope_probe.py` | 数据范围越权探针（多角色对比列表 / 详情 / 写接口） |
| `.github/workflows/ci.yml` | CI：后端 `mvn -B test`（JDK 8）+ 前端 `npm ci && npm run build`（Node 20） |
| `docs/` | 00~24 共 25 篇文档（见文末文档包）+ `v1/` 单体版归档 |
| `.image/` | README 演示截图（2026-12-22 Ember Noir 暗夜鎏金主题，公网 Playwright 截图） |

---

## 🐼 内置功能

> 说明：`🚀` 标记为比较值得展开讲的设计点；其余为业务基础功能。所有功能均有对应代码与自动化测试。

### 系统与权限

| 功能 | 说明 |
|---|---|
| 租户管理 | 多租户隔离（`weiduoduo`、`xiaochen`）；租户停用 / 不存在登录拦截 |
| 用户管理 | 账号分页 / 新建 / 改密 / 启停 / 角色分配；接口不下发密码哈希 |
| 角色与菜单 | 角色、菜单 / 按钮权限点配置；`sys_menu.permission` 为权限点真源 |
| 🚀 接口级 RBAC | `@RequiresPermission` + `PermissionInterceptor`：支持精确、`前缀:*`、`*`、OR / AND；无权限 403 / 40301（提示缺失权限点），未登录 401 / 40101；覆盖 31 个 Controller、139 个接口方法 |
| 🚀 数据范围 | `ALL / BRAND / STORE / CUSTOM` 贯穿列表、详情、写路径与报表；跨店 / 跨品牌 40301，空范围返回空页 |
| 🚀 身份头防伪 | 网关校验 JWT 后剥离外部 `X-User-*`、`X-Permissions`、`X-Data-Scope`、`X-Internal-Token`，按 claim 重建后下发；下游 `UserContextFilter` 重建 `UserContext` |
| 内部接口保护 | `/internal/**` 校验 `X-Internal-Token`（Feign 自动附加、网关不转发）；无令牌 / 错令牌 403 |
| 登录认证 | `POST /api/auth/login` → BCrypt 校验 → JWT HS256（30 分钟）；`GET /api/auth/me` 返回身份、角色与权限点 |
| 登录日志 | 登录成功 / 失败（失败原因、IP、UA）落库，支持筛选分页 |
| 🚀 操作日志脱敏审计 | 网关异步采集写操作；请求体递归脱敏（口令 / 令牌 / 密钥 / 签名 / 验证码打码，手机号保留前 3 后 4，证件 / 银行卡打码），超 8KB 只记大小，摘要 ≤1024 |
| 业务审计 | 会员规则变更审计（租户 / 操作人 / 前后值 / 强制下发清理覆盖数） |

### 基础设施

| 功能 | 说明 |
|---|---|
| Redis 两级缓存 | Caffeine L1 + Redis L2，覆盖营销活动列表、门店商品价格、会员规则生效值；写后失效；`saas.redis.enabled` 可开关 |
| 分布式锁 | `LocalDistributedLock` 默认 / `RedisDistributedLock`（`SET NX PX` + Lua 校验释放）；AUTO 打标、精准营销执行、订单超时关单、券过期、拼团过期任务；Redis 异常自动降级本地锁 |
| 消息队列 | `MqProducer` + `RocketMqProducer`（Topic `MEMBER_EVENT`）；`MemberEventConsumer` 幂等发奖；`saas.mq.enabled=false` 时与同步 Feign 行为一致 |
| Nacos 注册 | 10 服务注册（`DEFAULT_GROUP`），`NACOS_ENABLED` 开关 |
| 健康检查 | 10 服务 `GET /actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness`；网关不暴露 `/actuator/**` |
| 数据迁移与种子 | Flyway `V1~V4`；H2 / MySQL 双方言种子 `db/seed/{h2,mysql}`；生产可设 `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` 跳过种子 |
| 演示数据脚本 | `scripts/seed_demo_data.py`（会员 / 订单 / 支付 / 退款 / 充值） |
| 自动化测试与 CI | 397 例 / 50 个测试类；GitHub Actions（后端测试 + 前端构建） |
| 部署清单 | Docker Compose（演示 / MySQL overlay）、K8s 46 个资源清单、通用 Dockerfile |

### 会员中心

| 功能 | 说明 |
|---|---|
| 🚀 会员规则继承 | 7 个 `rule_key`（会员折扣、积分抵扣比例 / 兑换、积分有效期、成长值、签到积分等）按 `DEFAULT < TENANT < BRAND < STORE` 稀疏覆盖；门店仅可读写本店覆盖；强制下发清理下级覆盖并写审计 |
| 会员管理 | 分页 / 详情 / 新建 / 开卡 / 入会 / 改资料 / 调积分 / 积分与储值流水；列表、详情、写路径均按数据范围收敛 |
| 会员等级 | 成长值累计晋级、等级折扣、权益配置；等级配置仅连锁 / 品牌管理员可维护 |
| 会员标签 | 标签 CRUD、手动打标、AUTO 规则自动打标（复用分群 DSL）、定时任务 + 手动刷新 + 分布式锁；只维护 `source=AUTO` 绑定，手工绑定保留 |
| 会员分群 | DSL（`and / or / not` + 字段 / 操作符白名单）实时预览、快照刷新写入 `mem_segment_member`；人数按操作人范围实时计算 |
| 会员签到 | 每日签到幂等；基础积分 + `SIGN_IN` 事件奖励 |
| 会员事件 | 注册 / 开卡 / 入会 / 签到 / 邀请 → `MEMBER_EVENT` 异步发奖，失败降级同步 Feign；`bizKey` 幂等；邀请关系写 `mem_invite` |

### 商品中心

| 功能 | 说明 |
|---|---|
| 商品分类 | 多级分类树维护、排序；删除拦截子分类与在售商品 |
| 连锁商品与 SKU | 商品 / 规格维护、会员折扣开关、上下架；仅连锁 / 品牌管理员可维护租户级商品 |
| 门店铺货 | 连锁商品批量下发门店（幂等，返回 `created / skipped / failed`）；门店自建商品（`source=STORE`） |
| 门店商品 | 生效价 = 门店覆盖价 / SKU 最低有效价 / 建议价；改价、上下架、库存查询 / 设置；越权门店 40301 |
| 库存 | 预扣（条件更新 `stock >= qty`，任一不足整体回滚）、回补、核销；批量查价供交易 / 营销复用 |
| AI 点餐推荐 | 见下方「AI 助手与 Agent」 |

### 营销中心

| 功能 | 说明 |
|---|---|
| 🚀 统一活动表 | 全部营销配置落 `mkt_activity`：`activity_type` 61 个取值（60 玩法 + `COUPON` 券模板），参数存 `rule_json`；子表仅 `mkt_activity_item` / `mkt_activity_sku`，不为单个玩法新建配置表；当前已开放券模板 / 券包、满减 / 满折 / 满量 / 第 N 件 / 特价 / 积分抵扣等计价玩法、积分商城、秒杀、拼团、精准营销、充值、订单 / 事件发奖，其余 P1/P2 玩法登记枚举、创建返回「玩法暂未开放」 |
| 活动管理 | 活动创建 / 编辑 / 启用停用 / 列表 / 详情；`ActivitySchemaValidator` 按类型校验 `rule_json`；启用中仅可改名称 / 说明 / 结束时间；列表与写入按数据范围一致收敛 |
| 优惠券 | 券模板（满减 / 折扣 / 无门槛）、券实例状态机 `UNUSED / LOCKED / USED / EXPIRED`、发券、锁券 / 核销 / 解锁、转赠、过期任务；`status=USABLE` = UNUSED 且当前在有效期内 |
| 券包 | 多券模板组合券包、按会员发放并汇总；同 `bizNo` 幂等跳过；发券前校验会员存在且启用 |
| 精准营销 | 分群圈人预览、执行发券（批次号毫秒 + 随机后缀）；已持券 / 已执行跳过；分群快照中超出操作人范围的会员记 `SKIPPED / 超出数据范围`；明细落 `mkt_activity_join`；创建 / 启用校验引用券模板存在、类型与可访问性 |
| 🚀 8 步试算 | `ITEM_PRICE → QTY → COMBO → MEMBER → FULL → COUPON → POINTS → 支付后发奖`；最低价优先、满减互斥取最大 / 打平取高门槛、券门槛按满减后余额、积分双重封顶；试算返回 `calcHash`，下单校验不一致 40904 |
| 活动发奖 | 注册 / 开卡 / 入会 / 签到 / 邀请 / 下单 / 满额 / 满次 / 充值 / 兑换等事件发奖；`mkt_reward_record` 按 `(tenant_id, member_id, activity_id, biz_key)` 幂等；部分失败落 `FAILED` 支持重试补发 |
| 秒杀 | 独立秒杀库存预占 / 释放、`perLimit` 限购、同 `bizNo` 幂等；活动适用门店与下单门店校验 |
| 拼团 | 开团 / 参团 / 满员成团 / 过期；`trade_group_buy_group.joined+1` 条件更新 + 唯一键防重复参团（40001），满员后参团 40910 |
| 积分商城 | 兑换品维护、模拟会员兑换扣积分发核销码 / 券、库存计数；会员存在与数据范围校验先于扣分 / 发码；兑换品按活动范围校验 |
| 储值充值 | 充值规则（多档赠送）、TOPUP 支付回调结算赠送金额 / 积分 / 券 |
| 🚀 退款追回奖励 | 按累计退款比例增量追回已发积分 / 成长值（`mkt_reward_revoke` 幂等），券类不追回；追回失败只告警不阻断退款 |
| 券与积分报表 | 券状态分布、核销率、发放渠道、近 7 日发放 / 核销趋势、发奖成功失败、积分 / 成长发放、兑换次数 |

### 交易与支付

| 功能 | 说明 |
|---|---|
| 试算 | 按门店生效价 + 8 步计价返回明细、优惠步骤、应付金额与 `calcHash`；写路径校验门店、会员与活动范围 |
| 🚀 幂等下单 | `Idempotency-Key` 必填；占位单 → 试算 → 锁券 → 扣积分 → 预扣库存 → 落单 → 建支付单；失败按逆序释放资源；同 token 重放返回原单，参数不同 40902，处理中 40909 |
| 购物车 | 加购合并（同商品 / 规格上限 99）、改量 / 删除 / 清空；列表实时 `price-batch` 算价与可售标记，异常降级；支持从 AI 客服推荐结果一键带入 |
| 订单生命周期 | 创建 / 分页 / 详情 / 取消 / 超时关单（分布式锁）/ 评价；`CREATED → PAID → COMPLETED / REFUNDED / CLOSED`；会员仅见本人订单，门店 / 品牌按范围收敛 |
| 🚀 部分 / 多次退款 | `POST /api/trade/orders/{orderNo}/refund` 的 `amount` 可选；累计退款不超过实付；全额退完置 `REFUNDED` 并回补库存 / 返还抵扣积分，部分退保持原状态；退款即触发奖励追回 |
| 秒杀单 / 拼团单 | 活动价固定，不经 8 步试算；预扣秒杀库存 / 门店库存，失败补偿 |
| 核销码 | 生成（`RC` + Base32）、核销（校验门店范围）、重复核销 40904、过期置 `EXPIRED` |
| 支付 | 支付单创建 / 查询 / 关单；`POST /api/pay/mock-notify` 模拟回调（需登录 + 数据范围校验，`PAY_MOCK_ENABLED=false` 可关闭）；幂等回调、金额不符 40903、回调日志、失败可重放 |
| 退款入口边界 | `/api/trade/orders/{orderNo}/refund` 走订单状态机与支付退款编排；`/api/pay/refunds` 仅处理非 ORDER 支付单（如 TOPUP）并校验范围，ORDER 直退 40001 指引走订单退款 |
| 订单数据报表 | `GET /api/trade/stats/orders`：单量 / 已支付 / 退款 / 营销让利 / 客单价、状态 / 类型分布、近 7 日趋势、门店 Top5，按数据范围收敛 |

### 数据报表与审计

| 功能 | 说明 |
|---|---|
| 概览看板 | 5 个 KPI（会员 / 订单 / 活动 / 券实例 / 门店）、核心能力地图、演示路径建议 |
| 数据报表 | `/report`：订单统计卡、近 7 日 SVG 趋势、状态与类型分布、门店 Top5、活动效果（券发放 / 核销率 / 发奖成功失败 / 兑换次数）、券与积分报表 |
| 审计日志 | `/system/logs`：登录日志 + 操作日志（模块 / 动作 / 方法 / URI / 脱敏请求摘要 / 响应码 / 耗时 / TraceId / 操作人），支持筛选与分页、摘要展开 |

### AI 助手与 Agent

| 功能 | 说明 |
|---|---|
| 🚀 智能客服·推荐点餐 | `POST /api/product/ai/order-assistant`：按门店在售菜单、人数 / 预算 / 辣度 / 品类推荐并合计，支持门店 FAQ；大模型只返回 `productId / qty / reason`，价格 / 库存 / 合计由服务端按生效价计算 |
| 🚀 AI 客服 Agent | `POST /api/product/ai/order-agent`：7 个只读工具（搜菜单 / 搭配推荐 / 价格试算 / 门店信息 / 会员信息 / 会员券 / 查订单）Function Calling ≤8 轮；规则规划降级；工具失败如实返回；缺会员 ID / 订单号时引导补充；全部工具只读不改数据 |
| 🚀 AI 营销活动助手 | `POST /api/marketing/ai/activity/draft` + `/create`：自然语言 → 活动草案（类型 / `ruleJson` / 时间窗）→ `ActivitySchemaValidator` 校验 → 创建草稿或创建并启用；支持浏览器语音输入（Web Speech API） |
| 🚀 AI 营销 Agent | `POST /api/marketing/ai/agent/run`：8 个工具（校验 / 建活动 / 启用 / 查活动 / 分群预览 / 建分群 / 执行 / 查结果）≤8 轮；一句话完成建分群 → 建券模板 → 定向发券 → 启用 → 执行 → 汇总；已有工具副作用时失败不自动重跑 |
| 执行记录 | `ai_agent_run` 落库（营销 / 商品各自库）；历史列表（不回 steps）+ 详情轨迹；租户隔离 |
| 降级开关 | `AI_ENABLED=false` 默认；未配置 Key 或调用失败走内置规则，`source` 标注 `LLM / AGENT_LLM`、`RULE / AGENT_RULE`、`FALLBACK`；`AI_API_KEY` 仅环境变量注入 |
| 真实模型验证 | `deepseek-chat`（OpenAI 兼容）Function Calling 已实测：点餐助手 `LLM`、客服 Agent `AGENT_LLM`、活动草案 `LLM`、营销 Agent `AGENT_LLM`（发券 2/2） |

### 商家后台页面（26 个）

- **登录 / 总览**：`/login`、`/dashboard`、`/report`
- **AI 助手**：`/ai/order`（智能问答 / Agent 工具调用）、`/ai/campaign`（一句话建活动 / Agent 多步执行）
- **会员运营**：`/member/rules`、`/member/members`、`/member/tags`、`/member/segments`
- **商品中心**：`/product/products`、`/product/categories`、`/product/store-products`
- **营销中心**：`/marketing/activities`、`/marketing/coupons`、`/marketing/coupon-packs`、`/marketing/campaigns`、`/marketing/seckill-group`、`/marketing/points-mall`、`/marketing/rewards`
- **交易中心**：`/trade/cart`、`/trade/orders`、`/trade/topup`、`/trade/redeem`
- **组织与系统**：`/org/stores`、`/system`、`/system/logs`

---

## 🐨 技术栈

### 模块（13 个 Maven 模块）

| 项目 | 端口 | 说明 |
|---|---|---|
| `saas-common` | - | `R<T>` / `PageResult`、`ErrorCode` / `BizException`、`UserContext`、`JwtUtil`、`ActivityTypeEnum`（61 个活动类型） |
| `saas-api` | - | Feign 契约与 DTO：系统鉴权、组织、会员、商品、营销、交易、支付、infra、MQ 消息体 |
| `saas-framework` | - | Web 自动配置（全局异常、TraceId、`UserContextFilter`、内部令牌过滤、`@RequiresPermission` 拦截器、Jackson 金额 / 时间格式）、`LlmClient`、两级缓存与分布式锁、RocketMQ 生产者 / 消费者 |
| `saas-gateway` | 8100 | 路由 + JWT 校验 + 身份 / 权限头重建 + `OperLogGlobalFilter`（写操作脱敏摘要上报） |
| `saas-auth` | 8101 | `POST /api/auth/login`、`GET /api/auth/me`；Feign 聚合账号 → BCrypt → JWT；登录成功 / 失败写登录日志 |
| `saas-system` | 8102 | 租户 / 用户 / 角色 / 菜单 / 参数；登录聚合角色、数据范围、权限点；`V3__rbac_permissions.sql` |
| `saas-infra` | 8103 | 登录日志、操作日志（脱敏摘要）写入与分页筛选 |
| `saas-org` | 8104 | 品牌 / 门店；数据范围服务；内部门店查询（含地址 / 电话） |
| `saas-member` | 8105 | 会员规则（7 key 继承 / 覆盖 / 强制下发 / 审计）、等级、会员、标签（AUTO 打标）、分群 DSL、签到、积分 / 成长 / 余额内部接口；会员事件发布 |
| `saas-product` | 8106 | 分类树、连锁商品 + SKU、铺货、门店商品 / 改价 / 上下架 / 库存；AI 点餐助手 + AI 客服 Agent（7 只读工具） |
| `saas-marketing` | 8107 | 统一活动表、券 / 券包、8 步试算、活动发奖、精准营销、积分商城、秒杀 / 拼团活动快照、充值、报表；AI 活动助手 + 营销 Agent；MQ 消费 |
| `saas-trade` | 8108 | 试算、幂等下单与逆序补偿、购物车、订单 / 退款 / 评价、秒杀单、拼团、核销码、订单统计；内部只读订单摘要 |
| `saas-pay` | 8109 | 支付单 / 模拟回调 / 退款 / 充值；回调日志、业务通知、幂等与金额校验 |

### 框架

| 框架 | 说明 | 版本 |
|---|---|---|
| Java | 运行时 | JDK 8 |
| Spring Boot | 应用开发框架 | 2.7.18 |
| Spring Cloud | 微服务框架（Gateway / OpenFeign / LoadBalancer） | 2021.0.9 |
| Spring Cloud Alibaba | Nacos 注册发现 | 2021.0.5.0 |
| Nacos | 注册中心 | 2.2.3 |
| Spring Cloud Gateway | 网关 | 随 Spring Cloud 2021.0.9 |
| OpenFeign | 服务间调用（契约在 `saas-api`） | 随 Spring Cloud 2021.0.9 |
| MyBatis-Plus | ORM | 3.4.1 |
| MySQL | 云上关系型数据库 | 8.0.46 |
| H2 | 本地 / 测试内存库（MODE=MySQL） | 2.1.214 |
| Flyway | 数据库版本迁移（`flyway-mysql` 支持 MySQL 8） | 8.5.13 |
| Redis | 缓存与分布式锁（云上服务端 6.0.16） | 客户端随 Spring Boot 2.7.18 |
| Caffeine | 本地缓存 | 2.9.3 |
| RocketMQ | 消息队列（客户端 `rocketmq-client` 4.9.4） | 5.1.4 |
| jjwt | JWT 签发 / 校验 | 0.11.5 |
| Actuator | 健康探针 | 随 Spring Boot 2.7.18 |
| JUnit 5 + Mockito | 自动化测试 | 随 Spring Boot 2.7.18 test starter |
| Vue | 前端框架 | 3.4 |
| Vite | 构建工具 | 5.2 |
| TypeScript | 类型检查 | 5.4 |
| Element Plus | UI 组件库 | 2.7 |
| Pinia | 状态管理 | 2.1 |
| Vue Router | 路由 | 4.3 |
| Axios | HTTP 客户端 | 1.6 |
| Nginx | 云上静态托管 + `/api` 反代 | 1.18 |
| Node.js | 前端构建 / CI | 20 |

---

## 🐷 演示图

> 截图来自 2026-12-22 Ember Noir 主题公网 Playwright 回归，演示账号 `chain_admin`（截图归档：`.image/`）。

**登录 & 概览看板**

[![登录](.image/login.jpg)](.image/login.jpg)
[![概览看板](.image/dashboard.jpg)](.image/dashboard.jpg)

**AI 智能客服 & 购物车自动算价**

[![AI 客服 Agent 推荐与一键加购](.image/ai-order-agent.jpg)](.image/ai-order-agent.jpg)
[![AI 推荐带入购物车并算价](.image/cart-from-ai.jpg)](.image/cart-from-ai.jpg)

**移动端 390px（抽屉侧栏）**

[![移动端看板](.image/mobile-dashboard.jpg)](.image/mobile-dashboard.jpg)
[![移动端抽屉菜单](.image/mobile-drawer.jpg)](.image/mobile-drawer.jpg)

---

## 🚀 快速开始

环境：JDK 8、Maven 3.6+、Node 20（仅构建前端需要）。默认 H2 内存库 + Flyway，无需安装 MySQL / Redis / RocketMQ / Nacos。

```bash
# 1. 编译打包（根目录，13 个模块）
mvn -DskipTests package

# 2. 启动后端（顺序：system → org → infra → member → product → marketing → trade → pay → auth → gateway）
java -jar saas-system/target/saas-system-2.0.0-SNAPSHOT.jar       # 8102
java -jar saas-org/target/saas-org-2.0.0-SNAPSHOT.jar             # 8104
java -jar saas-infra/target/saas-infra-2.0.0-SNAPSHOT.jar         # 8103
java -jar saas-member/target/saas-member-2.0.0-SNAPSHOT.jar       # 8105
java -jar saas-product/target/saas-product-2.0.0-SNAPSHOT.jar     # 8106
java -jar saas-marketing/target/saas-marketing-2.0.0-SNAPSHOT.jar # 8107
java -jar saas-trade/target/saas-trade-2.0.0-SNAPSHOT.jar         # 8108
java -jar saas-pay/target/saas-pay-2.0.0-SNAPSHOT.jar             # 8109
java -jar saas-auth/target/saas-auth-2.0.0-SNAPSHOT.jar           # 8101
java -jar saas-gateway/target/saas-gateway-2.0.0-SNAPSHOT.jar     # 8100

# 3. 启动商家后台（另开终端；Vite 将 /api 代理到 8100）
cd frontend/admin
npm install
npm run dev                                                       # http://127.0.0.1:5173

# 4. 可选：一键生成演示数据（100 会员 / 100 订单 / 10 充值）
python scripts/seed_demo_data.py --base http://127.0.0.1:8100
```

- 登录：租户 `weiduoduo`，账号 `chain_admin` / `brand_admin` / `store_mgr_101` / `store_mgr_102`，口令 `123456`。
- 接口：经网关 `http://localhost:8100/api/...`，除 `/api/auth/login` 外需带 `Authorization: Bearer <token>`。
- 可选中间件与 AI：`NACOS_ENABLED=true`（+ `NACOS_ADDR`）、`SAAS_REDIS_ENABLED=true`、`SAAS_MQ_ENABLED=true`；`AI_ENABLED=true` + `AI_API_KEY`（仅环境变量）。完整环境变量见 [`deploy/.env.example`](deploy/.env.example) 与 [`docs/17`](docs/17-部署与运维手册.md)。
- 云上部署：`docs/17` §10.1.1（MySQL 8 实测）/ §10.1.2（Redis / RocketMQ / Nacos 实测）；Compose / K8s 清单用法见 `docs/17` §5 / §6。

---

## 🧪 测试与实测

### 自动化测试（397 例 / 50 个测试类，全部通过）

| 模块 | 用例数 | 覆盖摘要 |
|---|---|---|
| `saas-marketing` | 139 | 8 步试算、活动 schema 校验、券 / 券包、精准营销、发奖与退款追回、活动 / 券积分报表、AI 助手与营销 Agent、缓存 / MQ、RBAC 与数据范围 |
| `saas-member` | 65 | 会员规则继承 / 强制下发 / 审计、AUTO 标签、分群 DSL、开卡 / 入会 / 签到事件、成长值变更、MQ 发布、数据范围与 RBAC、配置写守卫 |
| `saas-trade` | 56 | 订单幂等 / 补偿 / 退款追回、购物车、秒杀、拼团、核销码、订单统计、交易写范围、数据范围 API |
| `saas-product` | 37 | 分类、连锁商品 / SKU、铺货、门店商品 / 改价 / 库存、AI 点餐助手、AI 客服 Agent、缓存 |
| `saas-gateway` | 23 | 路由鉴权、身份 / 权限头注入与剥离、操作日志脱敏审计 |
| `saas-pay` | 22 | 支付单 / 回调 / 退款 / 充值、幂等与金额校验、范围校验、RBAC |
| `saas-framework` | 17 | 分布式锁（本地 / Redis 降级）、RBAC 拦截器、内部令牌 |
| `saas-system` | 12 | 鉴权聚合（角色 / 权限点 / 数据范围）、登录回写、租户解析、接口权限 |
| `saas-org` | 10 | 数据范围、门店 / 品牌查询、内部接口、RBAC |
| `saas-auth` | 8 | 登录成功 / 失败与登录日志、JWT 权限 claim |
| `saas-infra` | 8 | 登录 / 操作日志写入截断、租户隔离筛选、接口权限 |
| **合计** | **397** | **50 个测试类**（0 失败 / 0 错误 / 0 跳过） |

### 实测与验收

| 项目 | 结果 |
|---|---|
| 后端全量 `mvn clean test` | **397/397 通过**（50 个测试类；H2 + Flyway + MockMvc，无外部中间件依赖） |
| 前端 `npm run build` | `vue-tsc --noEmit` + `vite build` 通过 |
| 端到端冒烟 `scripts/e2e_smoke_test.py` | 经网关 22 项通过（登录、会员、商品、营销、交易、支付、越权） |
| 公网验收（Playwright + 接口脚本） | **Ember Noir 全站暗色 + 移动端适配 31/31**（26 页面巡检、抽屉 / 弹窗 / 表格卡片化、360 / 390px 无横向溢出）；移动端回归 36/36；AI 推荐一键加购 16/16；RBAC 24/24；DEF-012~016 21/21 |
| 云端部署 | 阿里云轻量 4核8G / Ubuntu 22.04：10 服务健康 10/10；Flyway 8 库 55 张业务表；Redis / RocketMQ / Nacos 实测通过；重启数据保留 |
| 真实大模型 | `deepseek-chat` Function Calling 实测：点餐助手 `LLM`、客服 Agent `AGENT_LLM`、活动草案 `LLM`、营销 Agent `AGENT_LLM`（发券 2/2） |

> 如实标注的未做项：性能压测与容量基线（不写 QPS 结论）；真实浏览器逐页人工点击与麦克风语音；Docker Compose / Kubernetes 真实环境实跑（仅 YAML 解析与结构断言）；HTTPS / 域名备案、真实支付渠道验签、refreshToken 等生产化安全项（当前演示阶段暂缓，详见 `docs/16` §4~§7、`docs/19` §5）。

---

## 📚 文档包（`docs/`，00~24 共 25 篇 + `v1/` 归档）

| 编号 | 文档 | 内容 |
|---|---|---|
| 00~07 | 功能蓝图 / 项目概览 / 需求分析 / PRD / 功能清单 / 核心流程 / 商业分析 / 合规提示 | 需求与规划层（v2.0） |
| 08 | 技术规格书 | 55 张表 DDL、61 个活动类型枚举、`rule_json` 校验、错误码、OpenAPI 摘要 |
| 09 | 系统设计 | 微服务架构、权限、缓存、容量、高可用、一致性 |
| 10 | 工程规范与部署 | 目录规范、编码规范、Compose / K8s 设计、CI、成本 |
| 11~12 | 测试与验收标准 / 工程约束清单 | 用例设计、红线与 TODO |
| 13 | 视觉设计系统 | **Ember Noir 暗夜鎏金**暗色令牌真源 `tokens.css` × Element Plus 暗色变量、布局、组件、移动端适配、状态映射、图表与无障碍规范 |
| 14 | 页面与交互规格 | 25 个业务路由逐页规格、角色与数据范围差异、演示路径 |
| 15 | API 接口文档 | 公共约定、错误码、对外 REST 与内部 Feign 清单、调用链、示例 |
| 16 | 测试与验收报告 | 用例与结果、B1~B38 修复记录、风险 R1~R9、验收对照 |
| 17 | 部署与运维手册 | 拓扑、本地 / Compose / K8s、云上 MySQL 8 实测（§10.1.1）、M3 中间件实测（§10.1.2）、故障排查、安全基线 |
| 18 | 迭代维护协议 | 上下文继承、真源优先级、红线、已知坑、变更 SOP、文档地图 |
| 19 | 全链路测试报告（2026-12-21 实测） | 独立复测证据、越权与并发专项、准入建议 |
| 20~23 | 缺陷单与修复清单（DEF-001~016） | 逐项根因、修复方案、回归证据与公网实测记录 |
| 24 | 技术备忘与联调实测（自 README 归档） | 原 README 的启动命令、M2 / M3 实现口径、历次联调实测与简化口径 |
| 配套 | `AGENT_CONTEXT.md` / `AGENTS.md` | 项目决策记忆 / 迭代维护协议精简版（后续接手先读） |

---

## 🗺️ 后续计划

- **生产化门禁**：性能压测与容量报告、HTTPS / 域名、真实支付渠道验签与回调、refreshToken / 登出、等保与合规材料（当前版本暂缓）
- **测试补齐**：Docker / K8s 真实环境冒烟、Testcontainers MySQL 兼容性验证、逐页真实浏览器人工点击与语音麦克风验收
- **功能演进**：P1 / P2 玩法（61 个类型取值中尚未开放的类型）、导出报表、OpenAPI 机器可读导出、Boot 2.7 → 3.x + JDK 17 升级

---

## 😎 声明

- 本项目为餐饮 SaaS 商家运营后台（演示环境）：所有会员、订单、支付、优惠券均为演示数据，支付与退款由 `mock-notify` 模拟，不接入真实资金渠道。
- 演示环境口令统一为 `123456`，仅用于公网演示；生产部署请替换 `JWT_SECRET`、`INTERNAL_TOKEN`、数据库口令并关闭 `PAY_MOCK_ENABLED`。
- 项目未声明开源许可证；如参考或复用代码 / 文档，请注明来源，并遵守所引用第三方框架（Spring、Vue、Element Plus 等）各自的开源协议。
- 技术栈为 Boot 2.7.18 / Spring Cloud 2021.0.9（JDK 8），生产项目请按 `docs/12` TODO 规划升级至 Boot 3.x + JDK 17。

---

> 演示入口：**[http://47.98.59.19](http://47.98.59.19)**　·　文档：[`docs/`](docs/)　·　交接：[`AGENT_CONTEXT.md`](AGENT_CONTEXT.md)
