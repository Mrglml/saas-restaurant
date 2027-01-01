<p align="center">
  <img src="https://img.shields.io/badge/JDK-8-blue.svg" alt="JDK 8">
  <img src="https://img.shields.io/badge/Spring%20Boot-2.7.18-blue.svg" alt="Spring Boot 2.7.18">
  <img src="https://img.shields.io/badge/Spring%20Cloud-2021.0.9-blue.svg" alt="Spring Cloud 2021.0.9">
  <img src="https://img.shields.io/badge/Vue-3.4-42b883.svg" alt="Vue 3.4">
</p>

# 食刻云 · restaurant-saas

餐饮连锁 / 单店 SaaS 商家运营后台，Spring Cloud 微服务 + Vue 3 / Element Plus。

面向「总部 — 可选品牌 — 门店」和独立单店运营，覆盖会员、商品、营销计价、交易支付、数据报表与 AI 助手。

在线演示：<http://47.98.59.19>（演示环境，数据均为演示数据；支付与退款由 `mock-notify` 模拟）

## 新手必读

- 本地启动：见 [快速开始](#快速开始)；登录后可按概览看板的「演示路径建议」走一遍主流程
- AI 助手与 Agent 默认关闭（`AI_ENABLED=false`）；未配置 `AI_API_KEY` 或调用失败时走内置规则，启用方式见[快速开始](#快速开始)

演示账号（租户 `weiduoduo`，口令 `123456`）：

| 账号 | 角色 | 数据范围 |
|---|---|---|
| `chain_admin` | 连锁管理员 | `ALL` 全部门店 |
| `brand_admin` | 品牌管理员 | `BRAND` 品牌 1 及旗下门店 |
| `store_mgr_101` | 门店店长 | `STORE` 门店 101 |
| `store_mgr_102` | 门店店长 | `STORE` 门店 102 |

另有单店租户 `xiaochen`（账号 `boss`）。

## 运行形态

| 形态 | 状态 | 说明 |
|---|---|---|
| 本地开发 / 测试 | 可用 | 本机 MySQL 8 + Flyway（初始化见「快速开始」）；Redis / RocketMQ / Nacos 默认关闭；11 个服务端口 `8100~8110`，前端 dev `5173` |
| 阿里云轻量 4核8G | 已实测 | Ubuntu 22.04 + JDK 8 + MySQL 8.0.46 + Redis 6.0.16 + RocketMQ 5.1.4 + Nacos 2.2.3 + Nginx；systemd 托管 10 个服务，健康检查通过 |
| Docker Compose | 清单就绪，未实跑 | `deploy/docker-compose.yml`（MySQL 8 + 12 个服务 + web） |
| Kubernetes | 清单就绪，未 apply | `deploy/k8s/`：Deployment、Service、Ingress、ConfigMap、Secret、HPA、PDB、`kustomization.yaml` |

## 平台简介

**食刻云**以「连锁总部 — 品牌 — 门店」三级运营为背景，服务连锁管理员、品牌管理员与门店店长三类角色，数据范围按 `ALL / BRAND / STORE / CUSTOM` 逐级收敛。

![食刻云平台架构图](assets/architecture.svg)

- **Java 后端**：JDK 8 + Spring Boot 2.7.18 + Spring Cloud 2021.0.9 + Spring Cloud Alibaba 2021.0.5.0，13 个 Maven 模块（3 个基础模块 + 10 个服务）
- **网关与调用**：Spring Cloud Gateway 统一入口，负责 JWT 校验、剥离伪造头并重建 `X-User-*` / `X-Permissions`、路由与操作日志脱敏上报；服务间只走 OpenFeign `/internal/**`（`X-Internal-Token`），网关不转发 `/internal/**`
- **注册中心**：Nacos 2.2.3，`NACOS_ENABLED=true` 时 10 个服务全部注册，默认关闭，本地零中间件即可启动
- **数据与中间件**：MySQL 8（9 个独立 schema，Flyway 管理表结构与演示种子）；Caffeine + Redis 两级缓存；Redis 分布式锁可降级本地锁；RocketMQ 会员事件 Topic `MEMBER_EVENT`，发送失败降级同步 Feign；跨服务禁止跨库 JOIN
- **权限与数据范围**：JWT HS256；接口级 RBAC 注解 `@RequiresPermission`；`tenantId` 仅来自 `UserContext`；数据范围贯穿列表、详情、写路径与报表
- **核心链路**：会员规则继承与下发 → 商品与门店铺货 → 统一活动表配置营销 → 8 步试算 → `Idempotency-Key` 幂等下单与失败补偿 → 模拟支付回调 → 部分 / 多次退款与奖励追回 → 数据报表
- **AI 助手与 Agent**：可选接入 OpenAI 兼容模型，用于点餐推荐、客服 Agent、活动草案与营销 Agent；未配置时走内置规则；执行记录落 `ai_agent_run`
- **商家后台**：Vue 3.4 + Vite 5.2 + TypeScript 5.4 + Element Plus 2.7 + Pinia 2.1，36 个页面；Ember Noir 暗夜鎏金深色主题，令牌统一在 `frontend/admin/src/styles/tokens.css`，token 存 `sessionStorage`，适配移动端布局

## 工程结构

| 路径 | 说明 |
|---|---|
| `frontend/h5` | 扫码点餐，`npm test` 检查下单重试和支付提示，构建输出到 `frontend/admin/dist/h5` |
| `frontend/admin` | 商家运营后台（Vue 3 + Vite），36 个页面（登录 + 35 个业务路由）；`npm run build` 含 `vue-tsc --noEmit` 类型检查 |
| `deploy/` | 通用 `Dockerfile`、`docker-compose.yml`、`docker-compose.mysql.yml`、`nginx/admin.conf`（静态托管 + `/api` 反代 + SPA fallback）与 `k8s/` 清单 |
| `scripts/seed_demo_data.py` | 经网关真实接口生成演示数据（100 会员 / 100 订单 / 10 充值），固定幂等键，重复运行不重复创建 |
| `scripts/e2e_smoke_test.py` | 经网关的端到端冒烟：登录、会员、商品、营销、交易、支付、越权 |
| `scripts/datascope_probe.py` | 多角色数据范围越权探测 |
| `.github/workflows/ci.yml` | CI：后端 `mvn -B test`（JDK 8）+ 前端 `npm ci && npm run build`（Node 20） |
| `assets/architecture.svg` | 平台架构图 |

## 内置功能

### 系统与权限

| 功能 | 说明 |
|---|---|
| 租户管理 | 多租户隔离（`weiduoduo`、`xiaochen`）；租户停用或不存在时登录拦截 |
| 平台运营与订阅 | /billing 平台运营账号由 sys_operator 单独绑定，商户通配权限无权跨租户。平台可开通连锁和单店、启停商户后台、发布套餐、录入线下凭证并查看确认金额。商户负责人可申请订阅。演示环境在 saas-system 设置 `PAY_MOCK_ENABLED=true` 后，可在订阅台账确认模拟支付，立即开通或续期。模拟凭证以 SIM- 开头，状态为 MOCK_PAID，单独统计，不计入线下实收。关闭开关不会撤销已开通的权益。旧商户首次签约前保留权益，新商户和过期商户使用基础版。可选增值模块为 AI 经营与经营财务。到期日当天零点失效，有效期内仅可续原套餐。停用后台不关闭顾客端。 |
| 供应链与库存中心 | /supply 统一维护原料和供应商，门店采购入库、盘点、预警、报损和调拨。按移动加权均价计算原料成本。门店按商品配置配方，各规格共用，套餐子品单独扣料。已配置的商品按原料余量限制可售份数，订单释放时按原始消耗回补。 |
| AI 智能经营中心 | /ai/center 按授权范围和门店查看等长周期趋势、异常证据、商品建议和快捷问数。单店仅查询交易指标，全范围深度分析沿用经营参谋。上期至少 5 单且净营收下降至少 20% 标记门店；两期至少 10 单且客单价下降至少 15%、退款不少于 50 元且占原支付额至少 10% 时分别触发预警。 |
| 经营与财务 | /finance 需要交易统计与支付单查看权限，开班交班另需支付写权限。查询最长 90 天，每侧最多一万条，按付款日归属累计退款。内部订单与支付单对账，跨日请扩大查询窗口。交班按班次发生额计算，余额净支付不计外部收款。 |
| 会员资产中心 | /member/assets 查看余额、积分与成长流水，跳转充值。订单详情中的余额支付要求支付写、订单写和会员列表权限，收银员取得会员同意后核对手机尾号。仅可使用本租户订单绑定的会员余额，门店按订单范围收款，会员档案仍受数据范围约束。超时沿原订单重试，部分或全额退款走订单退款。 |
| 堂食收银与后厨 | /trade/pos 开台、挂单取单、改菜、试算和下单，使用已有模拟支付。挂单不锁库存，下单后追加另开一单。/trade/kitchen 汇总同店已支付堂食单，按整单接单、出餐、送达。未支付可取消，已支付退款走订单管理。 |
| 菜单管理 | 总部和独立单店可配置按星期、日期、时段、渠道生效的菜单，启用前校验铺货，扫码堂食展示菜单分组。优先级相同取较大菜单 ID，门店自定价优先，配料单独计价。支持历史版本载入、批量调整商品建议价、封面素材复用 |
| 用户管理 | 账号分页、新建、改密、启停、角色分配；接口不下发密码哈希 |
| 角色与菜单 | 角色、菜单与按钮权限点配置；权限点定义在 `sys_menu.permission` |
| 接口级 RBAC | `@RequiresPermission` + `PermissionInterceptor`，支持精确值、`前缀:*`、`*` 以及 OR / AND 组合；无权限返回 40301，未登录返回 40101 |
| 数据范围 | `ALL / BRAND / STORE / CUSTOM` 贯穿列表、详情、写路径与报表；跨店、跨品牌返回 40301，空范围返回空页 |
| 身份头防伪 | 网关校验 JWT 后剥离外部 `X-User-*`、`X-Permissions`、`X-Data-Scope`、`X-Internal-Token`，用签名身份向系统服务查询最新授权后下发；下游 `UserContextFilter` 重建 `UserContext` |
| 内部接口保护 | `/internal/**` 校验 `X-Internal-Token`（Feign 自动附加，网关不转发）；无令牌或错令牌返回 403 |
| 登录认证 | `POST /api/auth/login` → BCrypt 校验 → JWT HS256（30 分钟）；`GET /api/auth/me` 返回身份、角色与权限点 |
| 登录日志 | 登录成功与失败（失败原因、IP、UA）落库，支持筛选分页 |
| 操作日志脱敏 | 网关异步采集写操作，请求体递归脱敏（口令、令牌、密钥、签名、验证码打码；手机号保留前 3 后 4；证件、银行卡打码）；超 8KB 只记大小，摘要不超过 1024 字节 |
| 业务审计 | 会员规则变更审计，记录租户、操作人、前后值及强制下发清理的覆盖数 |

### 基础设施

| 功能 | 说明 |
|---|---|
| 两级缓存 | Caffeine L1 + Redis L2，覆盖营销活动列表、门店商品价格、会员规则生效值；写后失效；`saas.redis.enabled` 可开关 |
| 分布式锁 | 默认本地锁；`RedisDistributedLock` 基于 `SET NX PX` + Lua 校验释放；用于自动打标、精准营销执行、订单超时关单、券过期与拼团过期任务，Redis 异常时降级本地锁 |
| 消息队列 | `MqProducer` / `RocketMqProducer` 向 Topic `MEMBER_EVENT` 发送会员事件；`MemberEventConsumer` 幂等发奖；`saas.mq.enabled=false` 时与同步 Feign 行为一致 |
| 注册中心 | Nacos 2.2.3，10 个服务注册（`DEFAULT_GROUP`），`NACOS_ENABLED` 开关，默认关闭 |
| 健康检查 | 各服务提供 `GET /actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness`；网关不暴露 `/actuator/**` |
| 数据迁移与种子 | Flyway 管理 9 个服务 schema 的表结构（`db/migration`）与 MySQL 演示种子（`db/seed/mysql`）；生产可设 `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` 跳过种子 |
| 演示数据 | `scripts/seed_demo_data.py` 生成会员、订单、支付、退款与充值数据 |
| 测试与 CI | 64 个测试类、528 个用例（MySQL 8 测试库 + Flyway）；GitHub Actions 运行后端测试与前端构建 |
| 部署清单 | Docker Compose（默认与 MySQL overlay）、K8s 清单、通用 Dockerfile |

### 会员中心

| 功能 | 说明 |
|---|---|
| 会员规则继承 | 7 个 `rule_key`（会员折扣、积分抵扣比例与兑换、积分有效期、成长值、签到积分等）按 `DEFAULT < TENANT < BRAND < STORE` 稀疏覆盖；门店仅可读写本店覆盖；强制下发清理下级覆盖并写审计 |
| 会员管理 | 分页、详情、新建、开卡、入会、改资料、调积分、积分与储值流水；列表、详情与写路径按数据范围收敛 |
| 会员等级 | 成长值累计晋级、等级折扣与权益配置；等级配置仅连锁 / 品牌管理员可维护 |
| 会员标签 | 标签 CRUD、手动打标、AUTO 规则自动打标（复用分群 DSL）；定时任务与手动刷新使用分布式锁；仅维护 `source=AUTO` 绑定，手工绑定保留 |
| 会员分群 | DSL（`and / or / not` 与字段、操作符白名单）实时预览；快照刷新写入 `mem_segment_member`；人数按操作人范围实时计算 |
| 会员签到 | 每日签到幂等；基础积分 + `SIGN_IN` 事件奖励 |
| 会员事件 | 注册、开卡、入会、签到、邀请事件经 `MEMBER_EVENT` 异步发奖，失败降级同步 Feign；`bizKey` 幂等；邀请关系写入 `mem_invite` |

### 连锁与单店经营权限 2.0

- 连锁可同时经营直属店和品牌店。直属店使用品牌编号 0，总部能管理全部门店，品牌角色按所属品牌管理。单店新增商品自动加入本店，初始库存为零。
- 门店可自建商品，分别覆盖下发商品的名称、菜单分类、售卖时间和价格。设置恢复默认后跟随总部，库存仍由各店盘点。门店级会员规则优先于品牌和总部默认值。
- 同一商户内，顾客跨品牌及直属店扫码登录共用会员、积分和余额，保留首店归属。员工查看会员名单、订单和报表仍受数据范围约束。
- 商户管理员可创建经营角色并调整员工授权。店长只能管理仅归属本店的普通店员。后台每次请求由网关获取实时授权，系统服务不可用时拒绝受保护请求。
- 发布需先升级系统服务和组织服务，再启用新网关。商品库 V7 新增三个门店覆盖字段，无需迁移会员资产。

### 连锁运营中心

从「组织与系统 → 连锁运营中心」进入，路径为 /product/releases。仅连锁全租户范围且有商品维护权限的账号可操作。总部可按品牌、直属店、地址中的城市或关键词选店，保存静态门店分组和商品清单模板。模板更新不会改变已提交任务。

1. 勾选门店和在售商品。每批最多 500 家、500 款、20,000 个组合。
2. 预览新增、保留与恢复默认数量。新商品库存为零，默认不清除门店覆盖。指定恢复范围只涉及门店名称、分类、时段和统一价，不重置独立规格价。
3. 立即执行或设置未来 90 天内的时间。每 30 秒扫描到期任务，重新核对操作者权限和预览快照。批次失败整体回滚，从记录重新载入并预览。
4. 记录展示最近 50 次任务和每批前 500 项变更。回滚时若检测到相关字段变化或新铺货存在库存、规格配置，整批拒绝撤销。新增表由商品服务 V8 迁移。

### 商品中心 2.0

| 功能 | 说明 |
|---|---|
| 商品分类 | 多级分类树维护与排序；删除时拦截子分类与在售商品 |
| 连锁商品与 SKU | 封面、编码、标签、成本、多维规格组合、批量上下架、表格粘贴导入和 CSV 导出。总部或独立单店老板可维护租户级商品 |
| 门店铺货 | 连锁商品批量下发门店，幂等并返回 `created / skipped / failed`；支持门店自建商品（`source=STORE`） |
| 门店商品 | 选定规格后按门店规格价、门店统一价、连锁规格价、建议价依次取价。改价、上下架、库存查询与设置；越权门店返回 40301 |
| 点餐配置 | 设置售卖时段、口味、加料和套餐。H5 选项参与计价，订单保存选择和成本快照 |
| 商品分析 | 查看销量、销售额与预估毛利，历史订单缺少成本时无法还原毛利 |
| 库存 | 支持门店规格独立库存，未设置时共享商品库存。按订单记录实际扣减明细以便回补。预扣（条件更新 `stock >= qty`，任一不足整体回滚）、回补与核销；批量查价供交易与营销复用 |

### 营销中心

| 功能 | 说明 |
|---|---|
| 统一活动表 | 所有营销配置落 `mkt_activity`：`activity_type` 共 61 个取值（60 个玩法 + `COUPON` 券模板），参数存 `rule_json`，子表仅 `mkt_activity_item` / `mkt_activity_sku`，不按玩法拆配置表；已开放券模板、券包、满减 / 满折 / 满量 / 第 N 件 / 特价 / 积分抵扣等计价玩法、积分商城、秒杀、拼团、精准营销、充值、订单与事件发奖；其余 P1 / P2 玩法登记枚举，创建时返回「玩法暂未开放」 |
| 活动管理 | 活动创建、编辑、启用停用、列表与详情；`ActivitySchemaValidator` 按类型校验 `rule_json`；启用中仅可修改名称、说明与结束时间；列表与写入按数据范围一致收敛 |
| 优惠券 | 券模板（满减、折扣、无门槛）；券实例状态机 `UNUSED / LOCKED / USED / EXPIRED`；发券、锁券、核销、解锁、转赠与过期任务；`status=USABLE` 表示未使用且在有效期内 |
| 券包 | 多券模板组合为券包，按会员发放并汇总；同 `bizNo` 幂等跳过；发券前校验会员存在且启用 |
| 精准营销 | 分群圈人预览与执行发券；已持券或已执行跳过；分群快照中超出操作人范围的会员记 `SKIPPED`；明细落 `mkt_activity_join`；创建与启用时校验引用券模板存在、类型与可访问性 |
| 8 步试算 | `ITEM_PRICE → QTY → COMBO → MEMBER → FULL → COUPON → POINTS → 支付后发奖`；最低价优先，满减互斥取最大、打平取高门槛，券门槛按满减后余额计算，积分双重封顶；试算返回 `calcHash`，下单校验不一致返回 40904 |
| 活动发奖 | 覆盖注册、开卡、入会、签到、邀请、下单、满额、满次、充值、兑换等事件；`mkt_reward_record` 按 `(tenant_id, member_id, activity_id, biz_key)` 幂等；部分失败记 `FAILED` 并支持重试补发 |
| 秒杀 | 独立秒杀库存预占与释放、`perLimit` 限购、同 `bizNo` 幂等；校验活动适用门店与下单门店 |
| 拼团 | 开团、参团、满员成团与过期；`trade_group_buy_group.joined+1` 条件更新配合唯一键防重复参团（40001），满员后参团返回 40910 |
| 积分商城 | 兑换品维护、会员兑换扣积分并发放核销码或券、库存计数；先校验会员与数据范围再扣分发码；兑换品按活动范围校验 |
| 储值充值 | 充值规则（多档赠送）；`TOPUP` 支付回调结算赠送金额、积分与券 |
| 退款追回奖励 | 按累计退款比例增量追回已发积分与成长值（`mkt_reward_revoke` 幂等），券类不追回；基础积分与成长值按累计退款比例向下取整追回，不降低会员等级。奖励追回失败后后台重试 |
| 券与积分报表 | 券状态分布、核销率、发放渠道、近 7 日发放与核销趋势、发奖成功失败、积分与成长发放、兑换次数 |

### 交易与支付

| 功能 | 说明 |
|---|---|
| 试算 | 按门店生效价与 8 步计价返回明细、优惠步骤、应付金额与 `calcHash`；写路径校验门店、会员与活动范围 |
| 幂等下单 | `Idempotency-Key` 必填；占位单 → 试算 → 锁券 → 扣积分 → 预扣库存 → 落单 → 建支付单，失败按逆序释放资源；同 token 重放返回原单，参数不同返回 40902，处理中返回 40909 |
| 购物车 | 加购合并（同商品 / 规格上限 99）、改量、删除与清空；列表实时调用 `price-batch` 算价并标记可售，异常时降级；可从 AI 客服推荐结果一键带入 |
| 订单生命周期 | 创建、分页、详情、取消、超时关单（分布式锁）与评价；状态流转为 `CREATED → PAID → COMPLETED / REFUNDED / CLOSED`；会员仅见本人订单，门店与品牌按范围收敛 |
| 部分 / 多次退款 | `POST /api/trade/orders/{orderNo}/refund` 的 `amount` 可选，累计退款不超过实付；全额退完置 `REFUNDED` 并回补库存、返还抵扣积分，部分退保持原状态；退款同时触发奖励追回 |
| 秒杀单 / 拼团单 | 按活动价固定，不经 8 步试算；预扣秒杀库存或门店库存，失败补偿 |
| 核销码 | 生成（`RC` + Base32）与核销（校验门店范围）；重复核销返回 40904，过期置 `EXPIRED` |
| 支付与回调 | 支付单创建、查询、关单；`POST /api/pay/mock-notify` 为模拟回调，需登录并校验数据范围，默认关闭，演示时需在交易和支付服务同时设置 `PAY_MOCK_ENABLED=true`；回调幂等，金额不符返回 40903，记录回调日志，失败可重放 |
| 退款入口边界 | 订单退款走 `/api/trade/orders/{orderNo}/refund` 的订单状态机与支付编排；`/api/pay/refunds` 仅处理非 ORDER 支付单（如 TOPUP）并校验范围，ORDER 直退返回 40001 并提示走订单退款 |
| 订单报表 | `GET /api/trade/stats/orders`：单量、已支付、退款、营销让利、客单价、状态与类型分布、近 7 日趋势、门店 Top5，按数据范围收敛 |

### 数据报表与审计

| 功能 | 说明 |
|---|---|
| 概览看板 | 5 个 KPI（会员、订单、活动、券实例、门店）、核心能力地图与演示路径建议 |
| 数据报表 | `/report`：订单统计卡、近 7 日 SVG 趋势、状态与类型分布、门店 Top5、活动效果（券发放、核销率、发奖成功失败、兑换次数）、券与积分报表 |
| 审计日志 | `/system/logs`：登录日志与操作日志（模块、动作、方法、URI、脱敏请求摘要、响应码、耗时、TraceId、操作人），支持筛选分页与摘要展开 |

### AI 助手与 Agent

| 功能 | 说明 |
|---|---|
| 点餐推荐 | `POST /api/product/ai/order-assistant`：按门店在售菜单、人数、预算、辣度、品类推荐并合计，支持门店 FAQ；模型只返回 `productId / qty / reason`，价格、库存与合计由服务端按生效价计算 |
| AI 客服 Agent | `POST /api/product/ai/order-agent`：7 个只读工具（搜菜单、搭配推荐、价格试算、门店信息、会员信息、会员券、查订单），Function Calling 最多 8 轮；失败时降级规则规划；缺会员 ID 或订单号时引导补充 |
| 活动助手 | `POST /api/marketing/ai/activity/draft` 与 `/create`：自然语言生成活动草案（类型、`ruleJson`、时间窗），经 `ActivitySchemaValidator` 校验后创建草稿或创建并启用；页面支持浏览器语音输入（Web Speech API） |
| AI 营销 Agent | `POST /api/marketing/ai/agent/run`：8 个工具（校验、建活动、启用、查活动、分群预览、建分群、执行、查结果），最多 8 轮；可完成建分群 → 建券模板 → 定向发券 → 启用 → 执行 → 汇总；已有工具副作用时失败不自动重跑 |
| 执行记录 | `ai_agent_run` 分别落库于营销库与商品库；历史列表不返回 steps，详情返回轨迹；按租户隔离 |
| 降级开关 | `AI_ENABLED=false` 默认；未配置 Key 或调用失败走内置规则，`source` 标注 `LLM / AGENT_LLM`、`RULE / AGENT_RULE`、`FALLBACK`；`AI_API_KEY` 仅通过环境变量注入 |

### 商家后台页面

- 登录与总览：`/login`、`/dashboard`、`/report`
- AI 助手：`/ai/order`、`/ai/campaign`
- 会员运营：`/member/rules`、`/member/members`、`/member/tags`、`/member/segments`
- 商品中心：`/product/products`、`/product/categories`、`/product/store-products`、`/product/analysis`
- 营销中心：`/marketing/activities`、`/marketing/coupons`、`/marketing/coupon-packs`、`/marketing/campaigns`、`/marketing/seckill-group`、`/marketing/points-mall`、`/marketing/rewards`
- 交易中心：`/trade/cart`、`/trade/orders`、`/trade/topup`、`/trade/redeem`
- 组织与系统：`/org/stores`、`/system`、`/system/logs`

## 技术栈

### 模块（13 个 Maven 模块）

| 项目 | 端口 | 说明 |
|---|---|---|
| `saas-common` | - | `R<T>` / `PageResult`、`ErrorCode` / `BizException`、`UserContext`、`JwtUtil`、`ActivityTypeEnum`（61 个活动类型） |
| `saas-api` | - | Feign 契约与 DTO：鉴权、组织、会员、商品、营销、交易、支付、infra、MQ 消息体 |
| `saas-framework` | - | Web 自动配置（全局异常、TraceId、`UserContextFilter`、内部令牌过滤、`@RequiresPermission` 拦截器、Jackson 金额与时间格式）、`LlmClient`、两级缓存与分布式锁、RocketMQ 生产者与消费者 |
| `saas-gateway` | 8100 | 路由、JWT 校验、身份与权限头重建、`OperLogGlobalFilter`（写操作脱敏摘要上报） |
| `saas-auth` | 8101 | `POST /api/auth/login`、`GET /api/auth/me`；Feign 聚合账号 → BCrypt → JWT；登录成功与失败写登录日志 |
| `saas-system` | 8102 | 租户、用户、角色、菜单、参数；登录时聚合角色、数据范围与权限点 |
| `saas-infra` | 8103 | 登录日志、操作日志（脱敏摘要）写入与分页筛选 |
| `saas-org` | 8104 | 品牌与门店；数据范围服务；内部门店查询（含地址、电话） |
| `saas-member` | 8105 | 会员规则（7 key 继承、覆盖、强制下发、审计）、等级、会员、标签（AUTO 打标）、分群 DSL、签到、积分 / 成长 / 余额内部接口；会员事件发布 |
| `saas-supply` | 8111 | 采购、收货、原料库存、配方、补货建议和订单耗料 |
| `saas-product` | 8106 | 分类树、连锁商品与 SKU、铺货、门店商品、改价、上下架、库存；AI 点餐助手与客服 Agent（7 个只读工具） |
| `saas-marketing` | 8107 | 统一活动表、券与券包、8 步试算、活动发奖、精准营销、积分商城、秒杀与拼团活动快照、充值、报表；AI 活动助手与营销 Agent；MQ 消费 |
| `saas-trade` | 8108 | 试算、幂等下单与逆序补偿、购物车、订单、退款、评价、秒杀单、拼团、核销码、订单统计；内部只读订单摘要 |
| `saas-pay` | 8109 | 支付单、模拟回调、退款、充值；回调日志、业务通知、幂等与金额校验 |

### 框架

| 框架 | 版本 | 说明 |
|---|---|---|
| Java | JDK 8 | 运行时 |
| Spring Boot | 2.7.18 | 应用开发框架 |
| Spring Cloud | 2021.0.9 | Gateway、OpenFeign、LoadBalancer |
| Spring Cloud Alibaba | 2021.0.5.0 | Nacos 注册发现 |
| Nacos | 2.2.3 | 注册中心 |
| Spring Cloud Gateway | 随 Spring Cloud 2021.0.9 | 服务网关 |
| OpenFeign | 随 Spring Cloud 2021.0.9 | 服务间调用，契约在 `saas-api` |
| MyBatis-Plus | 3.4.1 | ORM |
| MySQL | 8.0 | 唯一关系型数据库（云上 8.0.46，本地 / 测试同为 MySQL 8） |
| Flyway | 8.5.13 | 数据库版本迁移（`flyway-mysql` 支持 MySQL 8） |
| Redis | 服务端 6.0.16 | 缓存与分布式锁；客户端随 Spring Boot 2.7.18 |
| Caffeine | 2.9.3 | 本地缓存 |
| RocketMQ | 5.1.4 | 消息队列；客户端 `rocketmq-client` 4.9.4 |
| jjwt | 0.11.5 | JWT 签发与校验 |
| Actuator | 随 Spring Boot 2.7.18 | 健康探针 |
| JUnit 5 + Mockito | 随 Spring Boot 2.7.18 test starter | 自动化测试 |
| Vue | 3.4 | 前端框架 |
| Vite | 5.2 | 构建工具 |
| TypeScript | 5.4 | 类型检查 |
| Element Plus | 2.7 | UI 组件库 |
| Pinia | 2.1 | 状态管理 |
| Vue Router | 4.3 | 路由 |
| Axios | 1.6 | HTTP 客户端 |
| Nginx | 1.18 | 云上静态托管与 `/api` 反代 |
| Node.js | 20 | 前端构建与 CI |

## 快速开始

环境要求：JDK 8、Maven 3.6+、Node 20（仅构建前端需要）、**MySQL 8.0**（Flyway 8.5 不支持 MySQL 5.7；Redis、RocketMQ、Nacos 默认关闭，无需安装）。

本地默认连接 `127.0.0.1:3306` 的 MySQL 8（每服务 `saas_<服务>`、测试用 `saas_<服务>_test`；首次启动由 JDBC `createDatabaseIfNotExist` 自动建库，再由 Flyway 建表并写入演示种子），初始化开发账号：

```sql
CREATE USER IF NOT EXISTS 'saas'@'localhost' IDENTIFIED BY 'saas123456';
CREATE USER IF NOT EXISTS 'saas'@'127.0.0.1' IDENTIFIED BY 'saas123456';
GRANT ALL PRIVILEGES ON `saas_%`.* TO 'saas'@'localhost';
GRANT ALL PRIVILEGES ON `saas_%`.* TO 'saas'@'127.0.0.1';
FLUSH PRIVILEGES;
```

> 若本机 MySQL 端口或账号不同，可用环境变量覆盖：`DB_URL=jdbc:mysql://127.0.0.1:3306/saas_system?...`、`DB_USERNAME`、`DB_PASSWORD`（生产 `/opt/saas/env` 即如此覆盖）；运行 `mvn test` 的测试库地址在测试类属性中，默认 3306。

```bash
# 1. 编译打包（根目录）
mvn -DskipTests package

# 2. 启动后端（建议顺序：system → org → infra → member → supply → product → marketing → trade → pay → auth → gateway）
# 仅在隔离演示环境开启模拟支付，启动 trade 和 pay 的终端都需设置
export PAY_MOCK_ENABLED=true
java -jar saas-system/target/saas-system-2.0.0-SNAPSHOT.jar       # 8102
java -jar saas-org/target/saas-org-2.0.0-SNAPSHOT.jar             # 8104
java -jar saas-infra/target/saas-infra-2.0.0-SNAPSHOT.jar         # 8103
java -jar saas-member/target/saas-member-2.0.0-SNAPSHOT.jar       # 8105
java -jar saas-supply/target/saas-supply-2.0.0-SNAPSHOT.jar        # 8111
java -jar saas-product/target/saas-product-2.0.0-SNAPSHOT.jar     # 8106
java -jar saas-marketing/target/saas-marketing-2.0.0-SNAPSHOT.jar # 8107
java -jar saas-trade/target/saas-trade-2.0.0-SNAPSHOT.jar         # 8108
java -jar saas-pay/target/saas-pay-2.0.0-SNAPSHOT.jar             # 8109
java -jar saas-auth/target/saas-auth-2.0.0-SNAPSHOT.jar           # 8101
java -jar saas-gateway/target/saas-gateway-2.0.0-SNAPSHOT.jar     # 8100

# 3. 启动商家后台（另开终端；Vite 将 /api 代理到 8100）
cd frontend/admin
npm ci
VITE_H5_BASE_URL=http://127.0.0.1:5174/h5 npm run dev                                                       # http://127.0.0.1:5173

# 4. 从项目根目录另开终端启动扫码点餐
cd frontend/h5
npm ci
npm test
npm run dev  # http://127.0.0.1:5174/h5/

# 5. 从项目根目录可选生成演示数据（100 会员 / 100 订单 / 10 充值）
python scripts/seed_demo_data.py --base http://127.0.0.1:8100
```

- 登录：租户 `weiduoduo`，账号 `chain_admin` / `brand_admin` / `store_mgr_101` / `store_mgr_102`，口令 `123456`
- 接口：经网关访问 `http://localhost:8100/api/...`，商家后台除 `/api/auth/login` 外需带 `Authorization: Bearer <token>`
- 可选中间件与 AI：`NACOS_ENABLED=true`（+ `NACOS_ADDR`）、`SAAS_REDIS_ENABLED=true`、`SAAS_MQ_ENABLED=true`；`AI_ENABLED=true` + `AI_API_KEY`（仅环境变量）。完整环境变量见 [`deploy/.env.example`](deploy/.env.example)
- 云上与容器部署：`deploy/docker-compose.yml`（内置 MySQL 8 容器）、`deploy/k8s/`、`deploy/nginx/admin.conf`；服务默认连本地 MySQL 8，部署时通过 `DB_DRIVER=com.mysql.cj.jdbc.Driver`、`DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 指向实际数据库（K8s 模板需注入对应环境变量）

## 测试与验证

### 扫码登录和升级说明

- H5 默认支持游客下单。会员登录需在 `saas-trade` 配置 `C_SMS_URL`（HTTPS）、`C_SMS_TOKEN` 和 `C_SMS_SECRET`（至少 32 字节的随机密钥）。短信服务接收 Bearer 认证的 JSON POST，字段为 `phone`、`code`、`tenantId`、`purpose`（`MEMBER_LOGIN`）、`expiresIn`（300 秒），成功返回 2xx。60 秒内限制重发，最多尝试 5 次。仅隔离演示可开 `C_DEMO_LOGIN_ENABLED=true` 使用 `C_MEMBER_CODE`（默认 `123456`）。
- Compose 默认启用模拟支付，正式部署须关闭 `PAY_MOCK_ENABLED` 和 `C_DEMO_LOGIN_ENABLED`。从根目录执行 `docker build -f frontend/admin/Dockerfile frontend` 可打包两个前端。手动构建时先在 admin 再在 h5 执行 `npm ci && npm run build`，发布整个 `frontend/admin/dist`。
- 升级前备份数据库，协调更新前后端和内部调用方。支付成功通知须携带 `tenantId` 和 `payNo`。服务启动时 Flyway 执行 system V8、product V5、trade V4–V6、pay V2。system V8 仅清理没有对应角色的演示授权，保留已有角色的有效授权。
- 订单退款指定 `amount` 时，以及调用 `/api/pay/refunds` 退充值款时，JSON 请求体必须带 `requestId`，格式为 `[a-zA-Z0-9._:-]{1,64}`。每笔新退款使用新编号，超时重试沿用原编号和金额。订单退款省略金额时退剩余可退金额，也建议传编号。
- 订单退款结果不明时保留处理中状态，后台按分钟重试。充值退款结果不明时使用原编号重试。升级前处于 `INIT` 且无请求号的历史退款会阻止该支付单继续退款，需人工对账后处理。

### 自动化测试（528 例 / 64 个测试类）

| 模块 | 用例数 | 覆盖内容 |
|---|---|---|
| `saas-marketing` | 153 | 8 步试算、活动 schema 校验、券与券包、精准营销、发奖与退款追回、活动与券积分报表、AI 助手与营销 Agent、缓存与 MQ、RBAC 与数据范围 |
| `saas-member` | 74 | 会员规则继承、强制下发、审计、AUTO 标签、分群 DSL、开卡入会与签到事件、成长值变更、MQ 发布、数据范围与 RBAC、配置写守卫 |
| `saas-trade` | 74 | 订单幂等、补偿、退款追回、购物车、秒杀、拼团、核销码、订单统计、交易写范围、数据范围 API |
| `saas-product` | 60 | 分类、连锁商品与 SKU、铺货、门店商品、改价、库存、AI 点餐助手、AI 客服 Agent、缓存 |
| `saas-pay` | 35 | 支付单、回调、退款、充值、幂等与金额校验、范围校验、RBAC |
| `saas-gateway` | 27 | 路由鉴权、身份与权限头注入和剥离、操作日志脱敏审计 |
| `saas-framework` | 31 | 分布式锁（本地与 Redis 降级）、RBAC 拦截器、内部令牌 |
| `saas-system` | 20 | 鉴权聚合（角色、权限点、数据范围）、登录回写、租户解析、接口权限 |
| `saas-org` | 13 | 数据范围、门店与品牌查询、内部接口、RBAC |
| `saas-auth` | 8 | 登录成功与失败、登录日志、JWT 权限 claim |
| `saas-infra` | 8 | 登录与操作日志写入截断、租户隔离筛选、接口权限 |
| `saas-insight` | 25 | 经营参谋 Agent、闭环复盘、诊断规则与统计周期 |
| **合计** | **528** | **64 个测试类**（0 失败 / 0 错误 / 0 跳过） |

### 运行验证

| 项目 | 结果 |
|---|---|
| 后端 `mvn test` | 528/528 通过（64 个测试类；MySQL 8 测试库 + Flyway + MockMvc，每个测试类 clean+migrate 隔离） |
| 前端 | admin 和 h5 均通过 `npm ci`、类型检查和构建，H5 的 2 个测试通过 |
| 端到端冒烟 | `scripts/e2e_smoke_test.py` 经网关覆盖登录、会员、商品、营销、交易、支付与越权检查 |
| 公网环境 | 26 个页面在 360 / 390px 宽度下无横向溢出；RBAC、AI 推荐加购、支付退款与积分商城流程可用 |
| 云上部署 | 阿里云轻量 4核8G：11 个服务健康；MySQL 8.0.46 管理 9 个 schema 共 69 张表；Redis、RocketMQ、Nacos 联通；重启后数据保留 |
| 真实模型 | `deepseek-chat` Function Calling：点餐助手、客服 Agent、活动草案与营销 Agent 均返回预期 `source` |

> 尚未验证：性能压测与容量基线（不给出 QPS 结论）；真实浏览器逐页人工点击与麦克风语音；Docker Compose 与 Kubernetes 在真实环境运行（仅做过 YAML 解析与结构校验）；HTTPS、域名备案、真实支付渠道验签、refreshToken 等生产化项暂未接入。

## 声明

- 本项目为餐饮 SaaS 商家运营后台，当前为演示环境：会员、订单、支付、优惠券均为演示数据，支付与退款由 `mock-notify` 模拟，不接入真实资金渠道。
- 演示账号口令统一为 `123456`，仅用于公网演示；正式部署请替换 `JWT_SECRET`、`INTERNAL_TOKEN` 与数据库口令，并关闭 `PAY_MOCK_ENABLED`。
- 项目未声明开源许可证；如参考或复用代码，请注明来源，并遵守 Spring、Vue、Element Plus 等第三方框架各自的开源协议。
- 当前技术栈为 Spring Boot 2.7.18 / Spring Cloud 2021.0.9（JDK 8），生产使用建议规划升级至 Boot 3.x + JDK 17。


### 供应链独立部署

本次预生产切换从空库开始。先备份 saas_product，创建 saas_supply 并授予应用账号该库权限。商品服务 V12 会删除旧采购、原料、供应商、配方表及配方版本列，保留商品和订单预扣记录。有业务数据的环境须先另行迁移。回滚时停止写入，恢复商品库备份和配套服务版本。

网关将 /api/supply/** 转给 saas-supply。商品服务批量读取门店配方成本，订单预扣按租户、门店和业务号去重。原料服务不可用时预扣失败，商品事务回滚。商品库 prod_supply_sync 保存未确认的任务，后台每 2 秒检查到期任务。持续积压时检查供应链服务、内部鉴权和连接池。经营参谋直接读取补货建议。

参见[供应链拆分后的架构评审](docs/architecture-review.md)。

部署前请按[账号初始化和运行检查](docs/architecture-review.md)生成各服务的数据库凭据。
