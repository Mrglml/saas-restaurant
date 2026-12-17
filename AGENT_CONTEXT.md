# AGENT_CONTEXT.md

> 项目架构记忆文件。每次 AI 编码会话先读本文件，继承此前所有决策。2026-12-16 更新至 **M2 + 商家后台前端 `frontend/admin`（21 个页面，网关登录已验证，含数据报表与审计日志页）+ `deploy/`（Docker Compose + K8s 清单 + `kustomization.yaml`）+ 全服务 Actuator 健康探针 + 订单统计接口 `/api/trade/stats/orders` + 文档 00~18 全套（第 3 轮视觉/交付层 13~18 + 根 `AGENTS.md` + `tokens.css`）**。
> 新会话开工顺序：本文件 → `README.md` → `docs/18-迭代维护协议.md`（或精简版根 `AGENTS.md`）→ `docs/12-工程约束清单.md` → 任务相关文档。
> 真源顺序：`docs/08-技术规格书.md`（DDL/接口/枚举/错误码） > `docs/03-PRD.md` / `05-核心流程设计.md` > `docs/09-系统设计.md` / `10-工程规范与部署.md` / `12-工程约束清单.md` > `docs/01-项目概览.md`。v1 在 `docs/v1/`（单体版，仅作参考，不作为实现依据）。

## 1. App Purpose

- **应用名称**：食刻云（暂定）｜ 代码库 `restaurant-saas`
- **一句话**：餐饮连锁/单店 B 端 SaaS 后端 + 商家运营后台——总部继承下发会员规则、商品与营销活动，门店本地覆盖/自建/改价；**营销覆盖 6 大类 60 玩法枚举（P0 11 + P1 22 + P2 27）**；Spring Cloud 微服务、峰值 5000 QPS、高可用
- **目标用户**：连锁管理员、品牌管理员、门店店长（单店租户 = 1 品牌 1 门店）；RBAC 可扩展自定义角色
- **项目性质**：求职作品 / 面试项目；不做顾客端小程序；支付为模拟回调；数据全为演示

## 2. Tech Stack（v2.0，已锁，禁止擅自变更；详见文档 08 §1 / 12 §1）

| 层 | 选型 |
|---|---|
| 架构 | **Spring Cloud 微服务**：10 服务（gateway/auth/system/infra/org/member/product/marketing/trade/pay）+ 3 基础库（common/api/framework） |
| 后端 | JDK 8 + Spring Boot 2.7.18 + Spring Cloud 2021.0.9 + Spring Cloud Alibaba 2021.0.5.0 |
| 组件 | Nacos 2.2.3、Gateway、OpenFeign、LoadBalancer、Sentinel 1.8.x（Dashboard 1.8.6 可选）、Seata 1.7.x（可选，默认不进热路径）、MyBatis-Plus 3.4.1、Flyway 8.5.13、Caffeine 2.9.3、jjwt 0.11.5、rocketmq-spring-boot-starter 2.2.3 |
| 中间件 | MySQL 8.0.36（**8 个 schema，禁止跨库 JOIN**）、Redis 7.2.4、RocketMQ 5.1.4（`CFG_CHANGED`、`PAY_SUCCESS`、`PAY_REFUND`、`MEMBER_EVENT`、`ORDER_CLOSED` + 延迟消息）；H2 2.1.214 仅测试 |
| 前端 | Vue 3.4 / Vite 5.2 / TS 5.4 / Element Plus 2.7 / Pinia 2.1 / Axios 1.6 / Vue Router 4.3（`frontend/admin`） |
| 部署 | 本地 Docker Compose + 云上 K8s 多 AZ |

## 3. 已确认的 6 个决策（蓝图 §8 全部按推荐）

1. **一致性**：下单「试算 → 锁券 → 扣积分 → Redis 预扣库存 → trade 本地落单 → 失败逆序补偿」，不用 Seata 全局事务；支付回调 pay 同步 Feign 调 trade.orderPaid → 成功后发 `PAY_SUCCESS` → member/marketing/product 幂等消费；Seata 仅充值链路可选；
2. **等级模型**：等级表 `mem_member_level` 可配置（名称/成长门槛/权益折扣/生日礼），支付后按成长值重算；
3. **里程碑**：M3a 运营型 P1 → M3b 交易型 P1（秒杀/拼团/积分商城），M3b 保留 P1、排最后，排期紧可临时降级为 P2（不改数据模型）；
4. **计价顺序（8 步）**：① 商品促销价/折扣（取最低，促销价优先）→ ② 商品满量（每商品最优 1 个）→ ③ 组合（P2 预留）→ ④ 会员折扣（商品级 `join_member_discount` 开关默认参与）→ ⑤ 满减/满折/满额赠礼/满次赠礼（互斥取最大/门槛最高 1 个）→ ⑥ 券 1 张（门槛按⑤后余额）→ ⑦ 积分抵扣（≤余额×MAX_DEDUCT_RATE，抵到 0）→ ⑧ 支付后发奖；
5. **服务粒度**：marketing 一个服务承载券 + 活动 + 发奖 + 精准营销 + 积分商城 + 充值规则；
6. **触达/前端**：短信/微信只做通道接口 + `infra_message_record`（`LogMessageSender`）；不做顾客端；互动类玩法 P2 只登记枚举。

## 4. 架构与模型要点

- 端口：gateway 8100 / auth 8101 / system 8102 / infra 8103 / org 8104 / member 8105 / product 8106 / marketing 8107 / trade 8108 / pay 8109；
- 服务只依赖 common/api/framework，跨服务只走 Feign，禁止跨库 JOIN；同步链深度 ≤2；
- 认证：`POST /api/auth/login {tenantCode, username, password}` → JWT HS256 access 30min + refresh 7d（Redis 旋转）；网关校验并透传 `X-User-Id/X-Tenant-Id/X-Role-Codes/X-Brand-Id/X-Store-Ids/X-Data-Scope/X-Trace-Id`；下游 framework 重建 UserContext；`tenantId` 永不从请求体取；
- 权限：RBAC 权限点（`模块:资源:动作`）+ 数据范围 `ALL/BRAND/STORE/CUSTOM`；预设 CHAIN_ADMIN/BRAND_ADMIN/STORE_MANAGER；
- 会员规则：7 个 `rule_key`（MEMBER.DISCOUNT、POINT.EARN_PER_YUAN、POINT.MAX_DEDUCT_RATE、POINT.DEDUCT_PER_POINT、POINT.EXPIRE_DAYS、GROWTH.PER_YUAN、SIGN_IN.POINTS）；稀疏覆盖 `mem_member_rule`，合并 DEFAULT<TENANT<BRAND<STORE；强制下发删覆盖+写默认+审计；
- 商品：`prod_product`（CHAIN/STORE、`join_member_discount`）+ `prod_sku` + `prod_product_store`（铺货/改价/上下架/库存快照）；生效价 = override ? sale_price : (sku 价 ?? suggest_price)；Redis 库存真源 + DB 快照；
- 营销：**所有营销配置统一落 `mkt_activity` 一张表**，`activity_type` 共 61 个取值（60 玩法 + `COUPON` 券模板），参数在 `rule_json`（含券面/奖励 triggerEvent+rewards/精准营销 segment/储值 tiers/拼团/秒杀）；子表仅 `mkt_activity_item`（范围/赠品/礼包券/积分商城兑换品，item_type 区分）与 `mkt_activity_sku`；结果表 `mkt_activity_join`（活动参与/精准营销明细）、`mkt_coupon_instance`、`mkt_coupon_grant_log`（唯一 `(tenant_id, activity_id, member_id, biz_no)`）、`mkt_coupon_transfer_log`、`mkt_reward_record`（唯一 `(tenant_id, member_id, activity_id, biz_key)`）、`mkt_points_exchange`；**禁止为单个玩法新增配置表**；
- 数据库：8 schema 共 **55 张表**（system 11 / infra 6 / org 2 / member 13 / product 4 / marketing 9 / trade 7 / pay 3），DDL 在文档 08 §2（营销旧表→新表映射见 08 §2.7.2）；
- 业务口径：`ORDER_REWARD` 活动存在时按活动比例发积分，否则按 `POINT.EARN_PER_YUAN`，不叠加；`LEVEL_UP` 事件只触发升级礼不再加成长；
- 缓存 key：`{t:tid}:mcfg:{storeId}`、`plist:{storeId}`、`levels`、`act:store:{storeId}`、`coupon:tpl:{id}`、`stock:{storeId}:{skuKey}`、`sk:{activityId}:{skuId}`、`idem:order:{token}`、`rt:{uid}:{jti}`；
- 错误码：0 / 40001 / 40101 / 40102 / 40301 / 40401 / 40901~40911 / 42901 / 50000 / 50301（详见文档 08 §6）。

## 5. 目录与命名

- 文档：`docs/00-功能蓝图-v2.0.md`、`docs/01~12`（v2.0 已完成）、`docs/13-视觉设计系统.md`、`docs/14-页面与交互规格.md`、`docs/15-API接口文档.md`、`docs/16-测试与验收报告.md`、`docs/17-部署与运维手册.md`、`docs/18-迭代维护协议.md`（第 3 轮视觉/交付层已完成）+ 根 `AGENTS.md`（精简维护协议）+ `docs/v1/`（v1 归档）；
- 前端设计令牌真源：`frontend/admin/src/styles/tokens.css`（由 `main.ts` 在 Element 样式后、`main.css` 前引入；`main.css` 保留重置与全局工具类）；文档 13 描述令牌与规范；
- 代码目录：**M0+M1+M2 + 前端 + deploy 已建**（根 `pom.xml` + `saas-common/api/framework` + 10 个服务 `saas-gateway/auth/system/org/infra/member/product/marketing/trade/pay` + `frontend/admin`（Vue3+Vite+TS+Element Plus，5173 dev，vite proxy `/api`→8100，含 `Dockerfile`）+ `deploy/`（通用服务 `Dockerfile`、`docker-compose.yml` 10 服务 + web Nginx、`nginx/admin.conf` `/api` 反代 + SPA fallback、`k8s/` 46 个 YAML：namespace/configmaps(common-config+secret)/11 deployments/11 services/ingress/10 hpa/10 pdb + 聚合入口 `kustomization.yaml`，`kubectl apply -k deploy/k8s`））；目录树见文档 10 §1；运行说明见根 `README.md`；
- 内部公共件：`saas-api` 有 `SystemAuthFeignClient`、`OrgFeignClient`（`GET /internal/org/stores/{id}`、`GET /internal/org/stores?ids=&brandId=`，默认 url `http://localhost:8104`）；framework 已将 Jackson BigDecimal 统一序列化为两位小数字符串；mybatis-plus 3.4.1 `selectCount` 返回 Integer；
- Java 包 `com.restaurant.saas.<service>.<layer>`；表前缀 `sys_/infra_/org_/mem_/prod_/mkt_/trade_/pay_`；API `/api` 复数 kebab-case；金额 `DECIMAL(10,2)` 字符串出参；时区 `Asia/Shanghai`。

## 6. What's Built

- [x] v2.0 蓝图（已确认，6 点按推荐）→ `docs/00-功能蓝图-v2.0.md`
- [x] v2.1 统一活动表改造（2026-12-15 晚）：营销库 18→9 张，删除 10 张按玩法拆的表并入 `mkt_activity`，全库 64→55 张；已同步 00/01/03/04/05/08/09/10/12。
- [x] v2.0 文档 01~12：需求层 01~07、施工层 08（55 表 DDL + 种子 + 60 枚举 + OpenAPI 摘要 + 错误码 + rule_json 校验）/ 09（Spring Cloud 架构/权限/缓存/容量/HA/一致性）/ 10（目录树/规范/Compose/K8s 多 AZ/成本/CI）、质量层 11（测试用例与验收）/ 12（约束清单与 TODO）
- [x] M0 代码（2026-12-16）：父 POM + `saas-common`（R/ErrorCode/BizException/UserContext/JwtUtil/JsonUtil/MaskUtil/ActivityTypeEnum 61 值）+ `saas-api`（MQ 消息体 + SystemAuthFeignClient）+ `saas-framework`（Web 自动配置：GlobalExceptionHandler/TraceIdFilter/UserContextFilter/Jackson）+ 5 服务：gateway 8100（JWT 鉴权与身份头注入）、auth 8101（登录签发 JWT，Feign 调 system）、system 8102（租户/账号/角色/菜单/参数 + Flyway H2 建表与种子 + DemoPasswordInitializer）、org 8104（品牌/门店 + DataScopeService ALL/BRAND/STORE）、infra 8103（操作/登录日志分页）。`mvn -DskipTests package` 通过；5 服务均成功启动；网关无 token 返回 401 并带 X-Trace-Id、直连 system 无上下文返回 40101、/internal 不转发。
- [x] M1 代码（2026-12-16）：`saas-member` 8105（13 张 mem_ 表 H2 Flyway+种子；RuleEffectiveService 合并 DEFAULT<TENANT<BRAND<STORE + Caffeine 10min 写后租户级失效；MemberRuleService 改默认/覆盖/重置/强制下发+审计；RuleValueValidator 7 key；等级 CRUD、会员分页/详情/开卡/改资料/手工调积分/流水、标签 CRUD+打标、分群 DSL and/or/not 12 字段 preview/refresh、签到幂等；内部 Feign：rules/effective、members/register、members/{id}|batch、points/check|deduct|release|add|refund 幂等、growth/add 重算等级+LEVEL_UP、balance/add 幂等、segments/{id}/members；`MemberEventPublisher` 日志占位 TODO MQ）；`saas-product` 8106（4 张 prod_ 表+种子；分类树、连锁商品+SKU、铺货 distribute 幂等 created/skipped/failed、门店商品列表生效价+来源 OVERRIDE/SKU/SUGGEST + Caffeine 缓存、改价/上下架、门店自建、库存查询设置；内部 price-batch、stock/reserve|release|settle 用 DB 条件更新 `stock>=qty` 兜底 TODO Redis Lua；跨服务经 OrgFeignClient 校验门店归属/数据范围，org 404 映射门店不存在，org 不可用 50301）。网关加 `/api/member/**`、`/api/product/**` 路由。`mvn -DskipTests package` 通过；system/org/member/product/auth/gateway 启动后直连带 X-User-* 头验证通过（规则覆盖/强制下发 removedOverrides=2/审计、积分 40906、签到幂等、分群、开卡、晋级、铺货幂等、库存扣减回补、批量价格、403 越权；网关无 token 新路由 401、/internal 404）。登录 curl 因敏感审批超时未测。
- [x] M2 代码（2026-12-16）：`saas-marketing` 8107（9 张 mkt_ 表 H2 Flyway；统一活动表 CRUD/上下架、券模板/实例与发券、锁券/核销/解锁、8 步试算 CalculateService、trial-calculate 自动补价、活动发奖 RewardService、精准营销 CampaignService preview/execute、积分商城兑换与核销码调用、秒杀预占/释放、拼团活动快照、充值 TOPUP settle；内部接口 `/internal/marketing/**` 供 trade/pay 调）；`saas-trade` 8108（7 张 trade_ 表；试算/下单主流程 OrderService：Idempotency-Key 占位单 + 幂等重放 + 逆序补偿 + 超时关单、券/积分/库存/赠品联动；秒杀单 SeckillOrderService、拼团 GroupBuyService 开团/参团/过期、核销码 RedeemCodeService 生成/核销、评价/全额退款；内部 `/internal/trade/**`）；`saas-pay` 8109（3 张 pay_ 表；支付单创建/查询/关单、`POST /api/pay/mock-notify` 幂等回调与金额校验、驱动 trade.orderPaid / marketing.topup settle、回调日志、模拟退款；内部 `/internal/pay/**`）；网关加 `/api/marketing/**`、`/api/trade/**`、`/api/pay/**` 路由。三服务编译打包通过、启动联调实测通过（详见 README「M2 联调实测」）。
- [x] 前端 `frontend/admin`（2026-12-16）：Vue 3.4 + Vite 5.2 + TS 5.4 + Element Plus 2.7 + Pinia 2.1 + Vue Router 4.3 + Axios 1.6；`src/api/request.ts` 统一 token 注入（sessionStorage，禁 localStorage/URL）、R<T> 解包、40101 清会话跳登录、业务错误 ElMessage；API 模块 auth/org/member/product/marketing/trade/pay/system；19 个页面：登录、概览看板、会员规则、会员管理、分群、连锁商品（SKU/铺货）、商品分类、门店商品、营销活动、优惠券、精准营销、秒杀与拼团（tabs，草稿→启用/停用，SKU/团购商品明细，启用中仅可改名称/说明/结束时间）、积分商城（兑换品维护 + 模拟会员兑换展示核销码/券）、奖励与充值（tabs：充值规则 JSON 模板/启停 + 发奖记录/重试）、订单管理、充值与模拟支付（TOPUP 支付单创建→mock-notify 成功/失败→展示赠送/余额/幂等结果）、核销台、门店与品牌、系统管理。`npm run build` 通过；dev server 5173 全部页面经 Vite 编译 200；经网关实测全部接口。
- [x] 前端补页第二轮（2026-12-16 下午）：新增 `/marketing/seckill-group`（秒杀/拼团）、`/marketing/points-mall`、`/marketing/rewards`（充值规则/发奖记录）、`/trade/topup` 四页 + 菜单图标；经网关实测秒杀创建→启用→启用中最小更新→明细→停用、拼团创建→启用→明细、积分商城加/改兑换品/兑换（超 perLimit 40001、1002 积分不足 40906）、充值规则创建→启用→最小更新→停用、TOPUP 支付单→mock-notify 成功(赠 20，余额 120)→重复回调 changed=false→失败回调置 FAILED→再回调 40904。修复：积分商城 `PointsMallService.addItem` 原限制「仅 DRAFT/DISABLED 可新增兑换品」，种子商城 ENABLED 导致页面新增失败 → 改为仅 EXPIRED 拒绝（运行中可上新兑换品），重打包重启 marketing（task 5dJaZd）。
- [x] 网关登录链路验证（2026-12-16）：10 个服务启动后经 `http://localhost:8100` 用 Python 脚本实测 `POST /api/auth/login`（chain_admin 成功签发 JWT）、`GET /api/auth/me`、`/api/org/stores|brands`、`/api/system/users|roles|menus|configs/{key}`、`/api/product/products|categories|skus|distribute`、`/api/trade/orders`、`/api/marketing/activities`；无 token 返回 40101；商品分类增改删校验、商品新建/加 SKU/铺货（created 2 + skipped 幂等 + failed 999 门店不存在）/停售、门店库存 PUT（query 参数 productId+body{stock}）全部通过；修复前端 `setStoreStock` 未传 query 参数 `productId` 的问题。
- [x] `deploy/` 编排（2026-12-16）：`deploy/Dockerfile`（eclipse-temurin:8-jre + `ARG JAR_FILE`）、`frontend/admin/Dockerfile`（node:20 build → nginx:1.27）、`deploy/nginx/admin.conf`（静态托管 + `/api/` → `http://saas-gateway:8100` + SPA fallback + 静态资源缓存）、`deploy/docker-compose.yml`（11 服务：10 后端 + web；`SAAS_*_URL` 环境变量指向容器名，仅暴露 8100/8080，depends_on 分层，H2 内存库）；YAML 语法已用 PyYAML 校验；**本机无 Docker，未实际构建镜像/启动验证**。
- [x] K8s 清单 + 健康探针（2026-12-16 下午）：`saas-framework` 与 `saas-gateway` 引入 `spring-boot-starter-actuator`，10 个服务 application.yml 统一暴露 `health,info` 并开启 liveness/readiness 探针（`show-details: never`）；全量 `mvn -q -DskipTests package` 通过，重启 10 服务实测 `/actuator/health`、`/health/liveness`、`/health/readiness` 全部 200 UP，网关不路由 `/actuator/**`（404）；生成 `deploy/k8s/` 46 个 YAML（namespace saas、ConfigMap saas-common-config、Secret saas-secret 占位、11 Deployment 含 saas-web、11 Service、Ingress saas.example.com、10 HPA autoscaling/v2 CPU 60%、10 PDB minAvailable 1；Deployment 带 readinessProbe=`/actuator/health/readiness` initialDelay 40s、livenessProbe=`/actuator/health/liveness`、RollingUpdate maxUnavailable=0/maxSurge=1、preStop sleep 5、topologySpreadConstraints 跨 AZ、JAVA_OPTS 按规格）；PyYAML 解析与探针路径断言通过；本机无 K8s 集群未 apply。网关登录/试算冒烟通过。
- [x] 数据报表 + 订单统计接口 + kustomization（2026-12-16 下午）：`saas-trade` 新增 `TradeStatsService` + `TradeDtos.OrderStatsVO` + `GET /api/trade/stats/orders`（按 `UserContext` 数据范围 ALL/BRAND/STORE/member 收敛；聚合 totalOrders/todayOrders/paidOrders/refundOrders/paidAmount/todayPaidAmount/promoAmount（已支付订单促销+券+积分）/refundAmount/avgTicket、byStatus 6 态、byType NORMAL/SECKILL/GROUP_BUY、daily 近 7 日（MM-dd，含 0 值补齐）、topStores 前 5；金额两位小数字符串）；前端新增 `/report` 数据报表页（`ReportView.vue`：6 个指标卡、SVG 近 7 日柱+折线趋势、状态分布进度条、类型分布、门店 Top5、`/marketing/stats/activity` 活动效果表：配额/券发放/核销/核销率/发奖成功失败/兑换），`api/trade.ts` 加 `getOrderStats`、`api/marketing.ts` 加 `listActivityStats`、`types.ts` 加 `OrderStatsVO/ActivityStatsVO`、菜单加「数据报表」（TrendCharts 图标），共 20 路由；`deploy/k8s/kustomization.yaml` 聚合 46 资源（namespace saas）。实测：经网关 chain_admin 下单 3 笔（45.00 已支付、23.75 已支付后退款、12.00 未支付），统计 paid=2/paidAmt=68.75/refund=23.75/promo=19.25/avg=34.38；数据范围 store_mgr_101 仅见门店 101 的 2 单/45.00，store_mgr_102 仅见 102 的 1 单；brand_admin 同 ALL（仅 1 品牌）；`npm run build` 通过，Vite `/report` 与 `ReportView.vue` 200，`/api/marketing/stats/activity` 经网关 200。
- [x] 第 3 轮视觉层/交付层（13~18，2026-12-16 15:00）：`docs/13-视觉设计系统.md`（令牌清单/布局/组件/状态映射/图表规范/无障碍；真源落地 `frontend/admin/src/styles/tokens.css`，`main.css` 移除 `:root`，`main.ts` 引入顺序 Element→tokens→main，报表页全量改用令牌变量 + 仅 `#fff` 圆点例外，`npm run build` 通过）；`docs/14-页面与交互规格.md`（20 路由信息架构、通用交互、20 页逐页规格、角色数据范围差异、演示路径）；`docs/15-API接口文档.md`（公共约定/错误码 21 项/对外 REST 按 9 服务清单/内部 Feign 27 接口与调用链/5 组示例/枚举速查）；`docs/16-测试与验收报告.md`（测试方法与 A~H 60+ 用例结果、9 条缺陷修复记录、性能与 HA 未验证项如实标注、验收对照、遗留 R1~R8 与下一步）；`docs/17-部署与运维手册.md`（拓扑/环境/配置/本地+Compose+K8s/扩缩容回滚/故障排查/压测方法/M3 中间件替换/发布清单/安全基线/演示速查）；`docs/18-迭代维护协议.md`（继承顺序/真源/红线/已知坑/SOP/任务指南/文档地图/状态快照/沟通规范）+ 根 `AGENTS.md` 精简版；README 增文档包表与待办更新。
- [x] 审计日志闭环（2026-12-16 15:50）：`saas-api` 增 `InfraFeignClient`/`InfraLogDtos` 与 `SystemAuthFeignClient.resolveTenantId`；`saas-system` 增 `GET /internal/system/tenants/resolve`；`saas-infra` 增 `InfraInternalController`（POST `/internal/infra/login-logs`、`/internal/infra/oper-logs`，字段截断、回环 IP 归一为 127.0.0.1），登录/操作日志查询支持筛选；`saas-auth` 登录成功/失败经 Feign 写登录日志（IP/UA/失败原因，异常不影响登录）；`saas-gateway` 增 `OperLogGlobalFilter`（order HIGHEST+110，跳过 GET/HEAD/OPTIONS 与登录、支付回调，仅记录写操作，响应结束 doFinally 经 WebClient 异步上报，失败只告警）；前端增 `/system/logs` `LogsView.vue`（登录日志/操作日志 + 筛选 + 分页）与 `api/infra.ts`，共 21 路由。实测：成功/失败/不存在用户登录日志 3 条（租户解析正确、IP 127.0.0.1），POST `/trade/calculate` 与 DELETE 不存在标签（404）均入操作日志，筛选正常，`npm run build` 通过，Vite 页面 200。
- [x] 自动化测试 + CI（2026-12-16 16:25）：新增 4 个测试类共 38 例，`mvn test` 全量通过（约 20s）：`saas-marketing` `CalculateServiceTest`（16 例，Mockito 纯单测：8 步试算黄金链路/特价与折扣取最低/满量组合价/第 N 件/赠品/满赠/满减打平取高门槛/会员折扣 opt-out/积分双重封顶/券门槛按满减后余额校验/券 40905 各分支/可用券推荐排序/会员降级/calcHash 40904/参数校验）、`ActivitySchemaValidatorTest`（10 例，全部规则类型分支与 40001）；`saas-trade` `TradeStatsServiceTest`（5 例，`@SpringBootTest` 独立 H2 + Flyway 真实 SQL：聚合指标/ALL·BRAND·STORE·会员范围/空范围/租户隔离）、`OrderServiceTest`（7 例，真实 H2 + `@MockBean` 全部 Feign：成功下单落库/幂等重放/幂等冲突/库存不足逆序补偿/锁券后积分失败仅释放券/支付单失败保留订单并可重放补建/参数校验）；新增 `.github/workflows/ci.yml`（push/PR：后端 `mvn -B test` JDK8 + 前端 `npm ci && npm run build` Node20）；README 增「自动化测试与 CI」章节；docs/16 更新 R1（部分闭环）与 R5（审计日志已闭环）。
- [x] 前端券包管理页 + 会员标签页 + 事件型发奖自动触发（2026-12-17）：`views/marketing/CouponPacksView.vue`（`/marketing/coupon-packs`，券模板组合/每人限领/启停/按会员逐个发放并汇总）、`views/member/TagsView.vue`（`/member/tags`，标签 CRUD + 给会员打标），路由共 23；`saas-member` 新增 `MemberEventRelayPublisher`（事务提交后同步调 marketing `rewards/dispatch`，`MemberEventMessage` 加 `bizKey`；REGISTER `REG-{memberId}`、SIGN_IN `SIGNIN-{memberId}-{yyyyMMdd}`）；`MemberEventRelayPublisherTest` 5 例；实测注册自动发券+50 积分、签到 5 基础+10 奖励=65。
- [x] 自动化测试扩面（2026-12-17 18:00）：新增 4 个测试类 46 例，全量 `mvn test` 89 例通过：`saas-pay` `PayServiceTest` 16 例（建支付单幂等/校验、回调成功/重复/金额不符 40903/失败/状态冲突 40904、充值结算、业务异常归一与重放自愈、关单、退款累计与越界、查询数据范围）；`saas-member` `MemberRuleServiceTest` 10 例（DEFAULT<TENANT<BRAND<STORE 合并、Caffeine 缓存与失效、upsert+审计、门店覆盖/重置、访问控制、强制下发清理下层覆盖、审计分页）；`saas-trade` `GroupBuyServiceTest` 12 例（开团/参团名额条件更新满员 SUCCESS、限购/过期/状态校验、库存与支付失败补偿、详情降级、过期任务）；`SeckillOrderServiceTest` 8 例（预占秒杀库存→建支付单→落单、幂等重放/冲突/处理中、预占与支付失败回补、无门店/查价降级）。坑：测试中对已有 stub 的 mock 方法再次 `when(mock.x()).thenThrow` 会先触发旧 stub 执行（`any()` 返回 null 导致 NPE 或旧异常），需改用 `doThrow(...).when(mock)` / `doReturn`。
- [x] AUTO 标签自动打标（2026-12-17 18:25）：`TagAutoService`（复用 `SegmentService.matchMemberIds` 分群 DSL；保存即同步打标，`@Scheduled` `TagAutoJob` 每 5 分钟全租户刷新可关，`POST /api/member/tags/auto-refresh` 手动触发；仅维护 `source=AUTO` 绑定，手工 MANUAL 保留；停用/改 MANUAL 清 AUTO 绑定；规则保存前校验：空/坏 JSON/非对象/字段与操作符白名单/in 非数组 40001；存量空规则 AUTO 跳过并计 failed；DSL 校验补字段与操作符白名单）；`TagAutoServiceTest` 8 例；全量 97 例通过；实测新建 `points>=300` 标签自动绑 1001、收紧解绑、or 规则双命中、停用清空；前端标签页加「执行自动打标」。
- [x] 审计日志与核销码自动化断言（2026-12-17 20:57）：新增 4 类 34 例，全量 `mvn test` 131 例通过：`saas-auth` `AuthServiceTest` 8 例（Mockito 隔离 Feign：登录成功/密码错误/账号不存在/查找异常/停用均断言登录日志 tenantId/userId/username/success/failReason/ip/ua，审计写入失败与 touch 失败不影响登录，租户码/用户名裁剪）；`saas-gateway` `OperLogGlobalFilterTest` 8 例（写请求负载全字段断言、缺省头归 0/traceId null/回环 IP 127.0.0.1、未设状态码记 0、根路径回退 gateway、超长 action/IP 截断、GET/HEAD/OPTIONS 与登录/支付模拟回调/actuator/internal 跳过、上报异常吞掉、顺序 HIGHEST_PRECEDENCE+110）；`saas-infra` `AuditLogApiTest` 7 例（真实 H2 + Flyway + MockMvc：内部写入接口字段按列宽截断 64/256/32/8/1024、null 默认值、IPv6 回环归一；查询仅本租户、id 倒序、module/method(忽略大小写)/uri/username/success 筛选；无上下文 401/40101）；`saas-trade` `RedeemCodeServiceTest` 11 例（真实 H2 + Flyway + Mock orgLookup：生成必填 40001、RC 12 位码落库 UNUSED、bizNo 幂等、跨租户隔离；核销 UNUSED→USED、重复核销 40904 保留首次核销人/门店、不存在/跨租户 40401、过期置 EXPIRED 报 40904、空码 40001、门店越权 40301 保持 UNUSED、不传门店跳过范围校验且去空格）。
- [ ] 前端后续页面：操作日志字段级审计展示等；Nacos/Redis/RocketMQ 实装（当前默认 NACOS_ENABLED=false、H2 内存库、服务间 localhost 直连、缓存单机 Caffeine、跨服务事件同步 Feign，TODO M3：Redis Lua 秒杀/缓存、RocketMQ 异步事件与延迟关单、退款追回奖励等）；剩余自动化测试（营销发奖/券全链路、会员事件业务入口、Testcontainers MySQL 兼容性）与压测报告；AUTO 标签自动打标多实例分布式锁。

## 7. In Progress / Next

- 后端 M0~M2、前端 `frontend/admin`（23 页，含数据报表、审计日志、券包管理、会员标签）、`deploy/`（Compose + K8s 清单 + kustomization）、全服务 Actuator 探针、订单统计接口、审计日志闭环（登录日志 + 网关操作日志）、自动化测试 131 例 + GitHub Actions CI、事件型发奖自动触发（会员事件中继 REGISTER/SIGN_IN）、文档 00~18（含 13~18 交付层）+ `AGENTS.md` + `tokens.css` 已完成；**用户口径（2026-12-16）：本地暂不安装 MySQL/Redis/RocketMQ/Nacos 等中间件，继续按 H2 + Caffeine + 同步 Feign 开发业务代码；中间件后续在云服务器上安装后再做 M3 适配（步骤见文档 17 §10）。** 下一步优先：业务功能补全（JOIN_MEMBER/OPEN_CARD 等事件入口、操作日志字段级审计）、审计日志/核销码等剩余模块测试、浏览器逐页验收、营销「券/积分」报表；云服务器中间件就绪后再做 M3 替换与压测。核心业务简化口径见 README「M2 实现说明」；测试与 CI 见 README「自动化测试与 CI」；维护协议见根 `AGENTS.md`。

## 8. Out of Scope

- 顾客端小程序/微信生态互动玩法（P2）、真实支付/退款/储值真实资金、外卖配送、供应链 ERP、分销/代理商、分库分表实装、多语言、等保落地

## 9. AI / Agent

- 无 AI 功能，不使用 RAG / Agent

## 10. TODO（见文档 12 §7）

- Boot 2.7 + JDK 8 → Boot 3 + JDK 17（EOL 风险）；Nacos 2.2.3/Seata 1.7 加固；分库分表；秒杀热点分桶；完整可观测栈；补偿任务表；报表页；真实触达/支付。
