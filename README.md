# 食刻云 · 餐饮连锁/单店 SaaS（restaurant-saas）

餐饮 SaaS 后端 + 商家运营后台的求职作品项目：**Spring Cloud 微服务**，JDK 8 + Spring Boot 2.7.18 + Spring Cloud 2021.0.9 + Spring Cloud Alibaba 2021.0.5.0。
需求与设计文档在 `docs/`（`00` 功能蓝图、`01~12` v2.0/v2.1、`13~18` 第 3 轮视觉/交付层、`19` 全链路测试报告、`20`/`21` 缺陷单 DEF-001/DEF-002、`v1/` 单体版归档），AI 协作上下文见 `AGENT_CONTEXT.md` 与 `AGENTS.md`；后续接手先读 `docs/18-迭代维护协议.md`。

## 进度：M0 + M1 + M2 已完成，商家后台前端（`frontend/admin`，26 页）、`deploy/`（Compose + K8s 清单）、AI 助手（智能客服·推荐点餐 / 客服 Agent 只读工具 + 营销活动智能创建 / 营销 Agent 多步执行，执行记录落库 `ai_agent_run`）、自动化测试（397 例）、云上 MySQL 8 实测部署（2026-12-21）与 CI 已落地

后端已落地 **13 个 Maven 模块**（父 POM + 3 基础库 + 10 服务），前端 `frontend/admin` 已可构建运行；全部可编译、可启动、H2 + Flyway 自动建表与种子数据：

| 模块 | 端口 | 说明 |
|---|---|---|
| `saas-common` | - | 统一响应 `R`/`PageResult`、错误码、`BizException`、`UserContext`、`JwtUtil`、`ActivityTypeEnum`（61 = 60 玩法 + COUPON） |
| `saas-api` | - | MQ 消息体 + `SystemAuthFeignClient`、`OrgFeignClient`、`MemberFeignClient`、`ProductFeignClient`、`MarketingFeignClient`、`TradeFeignClient`、`PayFeignClient` 及 DTO |
| `saas-framework` | - | Web 自动配置：全局异常、`X-Trace-Id` 过滤器、`UserContext` 过滤器、Jackson 时间格式 + 金额两位小数字符串 |
| `saas-gateway` | 8100 | 路由 + JWT 鉴权：校验 token、剥离伪造身份头、注入 `X-User-*`；白名单 `/api/auth/login`；`/internal/**` 不转发；写操作经 `OperLogGlobalFilter` 异步上报操作日志到 infra（请求体生成脱敏摘要写入 `request_summary`：口令/令牌/密钥/签名/验证码 → `***`、手机号保留前 3 后 4、证件/银行卡保留首 3 尾 2，>8KB 与二进制只记大小，摘要 ≤1024）；`/api/marketing/**`→8107、`/api/trade/**`→8108、`/api/pay/**`→8109 |
| `saas-auth` | 8101 | `POST /api/auth/login`（成功/失败均写登录日志到 infra）、`GET /api/auth/me`；Feign 调 system 聚合账号 → BCrypt 校验 → 签发 JWT |
| `saas-system` | 8102 | 租户/账号/角色/菜单/参数；`/api/system/users`、`/roles`、`/menus`、`/configs/{key}`；内部接口 `/internal/system/users/auth` |
| `saas-infra` | 8103 | 操作日志/登录日志分页查询（用户名/结果、模块/方法/URI 筛选）；内部接口 `/internal/infra/login-logs`、`/internal/infra/oper-logs` 供 auth / 网关写入 |
| `saas-org` | 8104 | 品牌/门店查询，`DataScopeService` 按 `ALL/BRAND/STORE` 收敛数据范围；内部接口 `/internal/org/stores`、`/stores/{id}` |
| `saas-member` | 8105 | 会员规则（7 key 继承覆盖 + 强制下发 + 审计 + Caffeine 缓存）、等级、会员/标签（AUTO 规则自动打标）/分群/签到、积分/成长/储值内部接口 |
| `saas-product` | 8106 | 分类树、连锁商品 + SKU、门店自建商品、铺货下发（幂等）、门店改价/上下架、库存；内部价格/库存接口 |
| `saas-marketing` | 8107 | 统一活动表 `mkt_activity`（61 类型）CRUD/上下架、券模板与实例（发券/锁券/核销/解锁/转赠）、8 步试算、活动试算（trial-calculate）、支付后发奖/充值结算、精准营销（分群预览/执行）、积分商城兑换、秒杀预占/释放、拼团活动快照；内部接口 `/internal/marketing/**` |
| `saas-trade` | 8108 | 试算、下单主流程（幂等键 + 占位单 + 逆序补偿）、订单查询/取消/超时关单、模拟退款、评价、秒杀下单、拼团开团/参团、核销码生成/核销、订单数据报表 `GET /api/trade/stats/orders`（按状态/类型/近 7 日/门店 Top5 聚合，按数据范围收敛）；内部接口 `/internal/trade/**` |
| `saas-pay` | 8109 | 支付单创建/查询/关单、模拟支付回调 `POST /api/pay/mock-notify`（幂等、金额校验、回调日志、驱动业务通知）、模拟退款；内部接口 `/internal/pay/**` |
| `frontend/admin` | 5173(dev) / 8080(compose) | 商家运营后台：Vue 3.4 + Vite 5.2 + TS 5.4 + Element Plus 2.7 + Pinia 2.1 + Vue Router 4.3 + Axios 1.6；登录、概览看板、数据报表、会员规则/会员/分群、连锁商品/SKU/铺货、商品分类、门店商品、营销活动、优惠券、精准营销、订单管理（含模拟支付/取消/退款）、核销台、门店与品牌、系统管理（用户/角色/菜单/参数） |
| `deploy/` | - | `Dockerfile`（通用 JDK8 JRE 服务镜像）、`docker-compose.yml`（10 服务 + 前端 Nginx，一键编排）、`nginx/admin.conf`（静态托管 + `/api` 反代 + SPA fallback）、`k8s/`（K8s 清单：11 Deployment + 11 Service + Ingress + ConfigMap/Secret + 10 HPA + 10 PDB） |

后续待建：Nacos/Redis/RocketMQ 实装（当前仍为 H2 内存库、无 Redis/RocketMQ，缓存仅单机 Caffeine，跨服务事件为同步 Feign，异步化/分布式锁/延迟关单等见 M3 TODO）；前端体验补全（逐页人工验收）；压测、浏览器逐页验收与 K8s/Compose 真实环境冒烟（详见 `docs/16-测试与验收报告.md` 与 `docs/18-迭代维护协议.md` §8）。

> **云上 MySQL 8 实测通过（2026-12-21）**：阿里云轻量 4核8G（Ubuntu 22.04 + JDK 8 + MySQL 8.0.46 + Nginx，无 Docker）部署 10 服务 + 前端，Flyway `V1` 结构 + `V2` MySQL 种子 8 库 61 表全部成功；已跑 `scripts/seed_demo_data.py`（100 会员/100 订单/10 充值）与真实大模型 `deepseek-chat` Function Calling（点餐助手/客服 Agent/营销 Agent），重启服务数据仍保留。部署步骤见 `docs/17` §10.1.1；示例入口 `http://<ECS公网IP>`（Nginx 80 → 前端静态 + `/api` 反代 8100）。
>
> **移动端 390px 响应式（2026-12-21）**：`<760px` 侧栏折叠为抽屉（顶栏菜单按钮 + 遮罩，跳转自动收起）、顶栏仅留头像、看板能力网格单列、`.page` 内边距 12px；公网 Playwright 回归 **36/36 通过**（390px `scrollWidth=390` 无横向溢出、1440px 桌面端回归通过、登录守卫/token 存 sessionStorage/11 API 2xx/零 JS 错误与失败请求）；规范见 `docs/13` §4.3，记录见 `docs/16` B31。
>
> **全链路测试（2026-12-21，`docs/19`）**：本机 H2 环境独立复测——后端自动化 **337/337**（39 份 surefire，含 `saas-infra` 7）、前端类型检查+构建通过、经网关端到端冒烟 **22/22**（`scripts/e2e_smoke_test.py`）、越权与并发专项通过（门店越权 40301、同券并发 6 单 1 成功+5 个 40905）；未发现新功能缺陷；生产上线仍缺压测/人工浏览器与语音/K8s/内部接口鉴权等门禁项（见 `docs/19` §5）。
>
> **DEF-001/DEF-002 修复与安全加固（2026-12-21 20:50，`docs/20`/`docs/21`）**：① DEF-001（P0）：会员列表/详情/改资料/调积分/流水/打标、活动与券模板/券实例、精准营销按 `ALL/BRAND/STORE/CUSTOM` 收敛（跨店 40301、列表与详情一致）；分群人数/预览按范围计算、门店不可管理租户分群。② DEF-002（P1）：营销创建表单与 AI 助手/Agent 按角色默认合法范围（门店自动 `STORE+本店`、品牌 `BRAND+本品牌`）。③ 安全：`/internal/**` 校验 `X-Internal-Token`（Feign 自动附头、网关剥离伪造头）；`mock-notify` 移出白名单（需登录+数据范围，`PAY_MOCK_ENABLED` 可关闭）。全量 `mvn test` **357/357**、前端构建通过、云端 10 服务重建实测通过（公网门店会员只含本店、跨店 403/40301、活动/模板/券实例/精准营销收敛、内部无令牌 403/正确令牌 200、mock 匿名 401）。

> **接口级 RBAC 注解鉴权（2026-12-21 21:15）**：`saas-framework` 新增 `@RequiresPermission` + `PermissionInterceptor`（精确 / `前缀:*` / `*`、OR/AND、OPTIONS 放行；未登录 401/40101、无权限 403/40301），对 31 个对外 Controller **139 个接口**生成权限校验；登录聚合 `sys_user_role→sys_role_menu→sys_menu.permission` 写入 JWT `permissions`（CHAIN_ADMIN=`*`），网关注入并剥离外部伪造 `X-Permissions`；`saas-system` `V3__rbac_permissions.sql` 扩展 51 个权限点并授权 BRAND_ADMIN/STORE_MANAGER（BRAND 无 `system:*`/`infra:*`/`org:brand:write`；STORE 本店业务读写 + 会员/标签/分群只读 + 规则覆盖）。全量 `mvn test` **372/372**（+`PermissionTest` 6、`AuthGlobalFilterTest` 3、`MemberRbacApiTest` 3、`MarketingRbacApiTest` 3），前端构建通过；阿里云 10 服务重建、Flyway V3 执行（sys_menu 67 / role_menu 1:16、2:59、3:48）、公网 RBAC 实测 **24/24**（权限聚合、角色边界 40301、伪造头无效、未登录 401）。记录见 `docs/16` B34/R9。
> **AI 客服推荐转下单（2026-12-21 21:40）**：`/ai/order` 智能问答与 Agent 推荐/试算清单合计下方新增「加入购物车」「去购物车下单」+ 门店/会员提示；点击按 `recommendations` 逐项 `POST /api/trade/cart/items`（未填会员默认 `#1001`），加购后按钮置「已加入购物车」；「去购物车下单」未加购会先加购再跳 `/trade/cart?storeId=&memberId=&auto=1`，购物车页自动加载并完成算价（应付金额直接可见，核对后点「提交订单」）。公网 Playwright 实测 **16/16**（Agent 试算 2 项→加购 3 件→购物车 2 行自动试算应付 ¥57.00→清空恢复演示态；问答模式同样生效；零 JS 错误/失败请求）；记录见 `docs/16` B35、页面规格见 `docs/14`。
> **全功能实测缺陷清单修复（2026-12-22，`docs/22`）**：DEF-003~DEF-011 全部修复——交易写路径（试算/下单/购物车/秒杀/拼团/团详情）按门店+会员+活动适用门店收敛（跨店 40301，`TradeSupport.assertStoreAccess/assertMemberAccess/assertActivityCoversStore`）；营销 Agent 建群透传操作人范围（门店/自定义 40301）；精准营销执行按操作员范围过滤分群成员（跨店 SKIPPED 超出数据范围）；会员建卡/开卡/入会/签到范围校验 + 标签/等级写守卫；券 `USABLE` 映射为 UNUSED+有效期内并修正 `usable` 计数；精准营销批次号毫秒+随机后缀、已执行成员幂等跳过、唯一键冲突安全处理；强制下发累计品牌层删除数；拼团重复参团 40001。全量 `mvn clean test` **387/387**（+15 例）；云端 10 服务重建健康 10/10；公网实测交易/会员/系统日志越权全部 40301、券可用数正确。
> **全功能实测缺陷清单修复（2026-12-22 第二轮，`docs/23`）**：DEF-012~DEF-016 全部修复——`/api/pay/refunds` 接入 `UserContext` 数据范围校验，订单类支付单禁止直接退款（40001 指引 `/api/trade/orders/{orderNo}/refund`），充值类保留并校验范围；积分商城兑换校验会员存在与操作人数据范围（跨店 40301/不存在 40401，先于扣分发码）；积分商城兑换品新增/修改/列表统一活动可访问校验（门店/品牌不可维护租户级商城明细）；发券/券包发放校验会员存在且启用（不落孤儿券）；精准营销创建/修改/启用校验引用券模板存在/类型/可访问性、启用要求模板已启用。全量 `mvn clean test` **397/397**（+10 例）；云端 10 服务重建健康 10/10；公网实测 **21/21** 通过。

### 文档包（`docs/`，00~23 共 24 篇 + `v1/` 归档）

| 编号 | 文档 | 内容 |
|---|---|---|
| 00~07 | 蓝图 / 概览 / 需求 / PRD / 功能清单 / 流程 / 商业 / 合规 | 需求与规划层（v2.0） |
| 08~12 | 技术规格书 / 系统设计 / 工程规范与部署 / 测试验收标准 / 工程约束清单 | 施工与质量层（55 表 DDL、60 玩法枚举、错误码、架构与部署设计） |
| 13 | 视觉设计系统 | 设计令牌（真源 `frontend/admin/src/styles/tokens.css`）、字体/布局/组件/状态映射/数据可视化/无障碍规范 |
| 14 | 页面与交互规格 | 25 个路由页面逐页规格、通用交互约定、角色与数据范围差异、演示路径 |
| 15 | API 接口文档 | 公共约定与错误码、对外 REST 清单（auth/system/infra/org/member/product/marketing/trade/pay）、内部 Feign 清单与调用链、关键流程示例、枚举速查 |
| 16 | 测试与验收报告 | 测试方法与用例结果（A~H 共 60+ 项）、缺陷修复记录、性能/HA 现状、验收对照、遗留风险与下一步测试计划 |
| 17 | 部署与运维手册 | 拓扑、环境要求、配置清单、本地/Compose/K8s 部署、扩缩容与回滚、故障排查、压测方法、M3 中间件替换指引、发布清单、安全基线 |
| 18 | 迭代维护协议 | 上下文继承顺序、真源优先级、红线、已知坑、变更 SOP、常见任务指南、文档维护地图、状态快照（配套根 `AGENTS.md`） |
| 19 | 全链路测试报告（2026-12-21 实测） | 独立复测证据：自动化 337/337（含 `saas-infra` 7 例）、前端构建、端到端冒烟 22/22、越权与并发专项、遗留风险与准入建议 |
| 20 | 缺陷单 DEF-001（数据范围未收敛，2026-12-21） | P0 越权缺陷复现证据、根因定位、修复方案、TC-DS-001~011 回归与 §7 修复记录/357 例全量回归/公网实测 |
| 21 | 缺陷单 DEF-002（门店账号创建活动失败，2026-12-21） | P1 门店/品牌账号前端默认 TENANT & AI 硬编码 TENANT 的范围默认修复、复测与 §7 全量回归上线记录 |
| 22 | 需要修复的问题清单（2026-12-21 全功能实测） | DEF-003~011 逐项根因/修复建议/回归清单 + 2026-12-22 修复记录（387 例 + 公网实测） |
| 23 | 需要修复的问题清单（2026-12-22 全功能实测） | DEF-012~016 逐项根因/修复建议/回归清单 + 2026-12-22 修复记录（397 例 + 公网 21/21） |

## 构建与运行

环境：JDK 8、Maven 3.6+（用户级 `~/.m2/settings.xml` 已指向阿里云镜像，本地仓库 `D:/java_software/maven_repository`）。

```bash
# 编译 / 打包
mvn -DskipTests compile
mvn -DskipTests package

# 依次启动（各开一个终端；默认关闭 Nacos 注册，服务间用 localhost 直连）
java -jar saas-system/target/saas-system-2.0.0-SNAPSHOT.jar     # 8102
java -jar saas-org/target/saas-org-2.0.0-SNAPSHOT.jar           # 8104
java -jar saas-infra/target/saas-infra-2.0.0-SNAPSHOT.jar       # 8103
java -jar saas-member/target/saas-member-2.0.0-SNAPSHOT.jar     # 8105
java -jar saas-product/target/saas-product-2.0.0-SNAPSHOT.jar   # 8106
java -jar saas-marketing/target/saas-marketing-2.0.0-SNAPSHOT.jar # 8107
java -jar saas-trade/target/saas-trade-2.0.0-SNAPSHOT.jar       # 8108
java -jar saas-pay/target/saas-pay-2.0.0-SNAPSHOT.jar           # 8109
java -jar saas-auth/target/saas-auth-2.0.0-SNAPSHOT.jar         # 8101
java -jar saas-gateway/target/saas-gateway-2.0.0-SNAPSHOT.jar   # 8100
```

- 每个服务默认用 **H2 内存库（MODE=MySQL）+ Flyway**，启动时自动建表；演示密码占位符由 `DemoPasswordInitializer` 首次启动写成 BCrypt。
- 演示账号（租户 `weiduoduo` / `xiaochen`）：`chain_admin`（连锁管理员）、`brand_admin`（品牌管理员）、`store_mgr_101` / `store_mgr_102`（门店店长）、`boss`（单店老板）；密码统一为演示口令 `123456`。
- 打开 Nacos 注册：启动参数加 `--NACOS_ENABLED=true --NACOS_ADDR=127.0.0.1:8848`；JWT 密钥用环境变量 `JWT_SECRET` 覆盖（至少 32 字节）。
- **环境解耦（云服务器/MySQL 就绪前已写好配置）**：8 个有库服务数据源已全部环境变量化——不设时仍用 H2（本地/测试行为不变），部署时设 `DB_DRIVER=com.mysql.cj.jdbc.Driver`、`DB_URL=jdbc:mysql://<host>:3306/<db>?...`、`DB_USERNAME`、`DB_PASSWORD` 即切 MySQL（MySQL 驱动 `com.mysql:mysql-connector-j` 已加入 8 服务 runtime）；Flyway 结构脚本 `db/migration` 通用、演示种子按数据库方言放在 `db/seed/h2` 与 `db/seed/mysql`（`locations=classpath:db/migration,classpath:db/seed/{vendor}`，生产用 `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` 跳过种子）；网关 CORS 可用 `CORS_ALLOWED_ORIGINS` 覆盖（逗号分隔，生产勿用 `*`）；日志级别用 Spring 原生 `LOGGING_LEVEL_COM_RESTAURANT_SAAS=INFO` 覆盖（无需改 yml）；另提供 `deploy/docker-compose.mysql.yml` 覆盖文件（mysql:8 + 8 服务 MySQL 数据源）、`deploy/.env.example`、根/前端 `.dockerignore`。注：本机无 Docker/MySQL，MySQL 侧仅做脚本静态审计与 H2 回归，未真实连库实测。
- 经网关访问：`http://localhost:8100/api/...`，除 `/api/auth/login` 外都需 `Authorization: Bearer <token>`。
- 启动前端（需先启动后端 10 个服务，Vite 代理 `/api` → `http://localhost:8100`）：

```bash
cd frontend/admin
npm install
npm run dev        # http://127.0.0.1:5173
npm run build      # 类型检查 vue-tsc + 产物构建到 dist/
```

前端页面（25 个路由）：`/login` 登录、`/dashboard` 概览看板、`/report` 数据报表（订单统计卡、近 7 日订单/支付趋势、状态与类型分布、门店支付 Top5、营销活动效果：券发放/核销率、发奖成功/失败、兑换次数；券与积分报表：券状态分布/核销率/转赠、发放渠道、近 7 日券发放/核销趋势、发奖积分/成长、积分商城兑换与按事件类型发奖明细）、`/member/rules` 会员规则、`/member/members` 会员管理、`/member/tags` 会员标签（标签 CRUD + 给会员打标 + AUTO 规则自动打标与「执行自动打标」）、`/member/segments` 会员分群、`/product/products` 连锁商品（SKU/铺货下发）、`/product/categories` 商品分类、`/product/store-products` 门店商品、`/marketing/activities` 营销活动、`/marketing/coupons` 优惠券（模板/实例/发券）、`/marketing/coupon-packs` 券包管理（按券模板组合券包、启停、按会员发放并汇总结果）、`/marketing/campaigns` 精准营销、`/marketing/seckill-group` 秒杀与拼团（草稿→启用/停用、SKU/团购商品明细）、`/marketing/points-mall` 积分商城（兑换品维护 + 模拟会员兑换生成核销码/券）、`/marketing/rewards` 奖励与充值（充值规则 + 发奖记录/重试）、`/trade/orders` 订单管理、`/trade/topup` 充值与模拟支付（创建 TOPUP 支付单 → 模拟回调成功/失败 → 查看赠送与余额）、`/trade/redeem` 核销台、`/org/stores` 门店与品牌、`/system` 系统管理（用户/角色/菜单/参数）、`/system/logs` 审计日志（登录日志：成功/失败/原因/IP/UA；操作日志：模块/动作/方法/URI/请求摘要（脱敏，可展开查看）/响应码/耗时/TraceId/操作人，均支持筛选分页）、`/ai/order` AI 智能客服（智能问答：按门店在售菜单与真实售价和库存推荐，支持人数/预算/不辣/辣/面/饭/饮品/小食与门店地址/电话/营业时间咨询；Agent 工具调用：可选填会员ID，只读工具查菜单/搭配推荐/价格试算/门店信息/会员等级积分/会员优惠券/订单状态，展示执行轨迹与「历史记录」抽屉）、`/ai/campaign` AI 营销助手（手动输入或语音一句话创建活动：自然语言解析为类型/规则/时间窗 → 校验 → 创建为草稿或创建并启用）；并支持「Agent 多步执行」模式：一句话目标自动规划并调用工具完成建分群→建券模板→定向发券→启用→执行→汇总，逐步展示执行轨迹；「历史记录」抽屉分页查看落库 `ai_agent_run` 的执行记录与轨迹。演示账号同后端种子（`weiduoduo` / `chain_admin`、`brand_admin`、`store_mgr_101`、`store_mgr_102`，口令 `123456`）。
- 审计日志写入：登录成功/失败由 `saas-auth` 经 `InfraFeignClient` 写入 `saas-infra`（记录租户/用户/失败原因/IP/UA，写日志失败不影响登录）；经网关的写操作（POST/PUT/DELETE/PATCH，登录与支付回调除外）由 `OperLogGlobalFilter` 在响应结束后经 WebClient 异步上报（/internal/** 网关不转发），并读取请求体生成**脱敏摘要**写入 `request_summary`（`METHOD uri | body: {...}`，口令/令牌/密钥/签名/验证码整体打码、手机号保留前 3 后 4、证件/银行卡保留首 3 尾 2；非法 JSON/纯文本/二进制/超过 8KB 不落原文只记字节数；原请求体经装饰器原样回放给下游，不影响业务）。
前端约定：令牌存 `sessionStorage`（按标签页隔离，不落 `localStorage`、不进 URL）；`src/api/request.ts` 统一注入 `Authorization`、解包 `R<T>`、401 自动清理会话并跳登录、业务错误统一提示；API 模块按域拆分 `src/api/{auth,org,member,product,marketing,trade,pay,system}.ts`；生产部署需 Nginx 将 `/api` 反代到 gateway 8100 并做 SPA history fallback（见 `deploy/nginx/admin.conf`）。
- **AI 助手（智能客服·推荐点餐 / 营销活动智能创建）**：`saas-framework` 新增 OpenAI 兼容 Chat Completions 客户端（`LlmClient` + `AiProperties`，仅用 Spring Web `RestTemplate`，无额外 SDK）；`saas-product` 新增 `POST /api/product/ai/order-assistant`（以门店在售菜单为唯一上下文，按人数/预算/不辣/辣/面/饭/饮品/小食推荐并合计，支持地址/电话/营业时间咨询；大模型只返回商品 ID 与理由，价格/库存/合计由服务端按生效价计算）；`saas-marketing` 新增 `POST /api/marketing/ai/activity/draft`（自然语言→活动草案：类型/ruleJson/时间窗 + `ActivitySchemaValidator` 校验）与 `POST /api/marketing/ai/activity/create`（创建草稿或创建并启用）；环境变量：`AI_ENABLED`（默认 `false`）、`AI_BASE_URL`（默认 `https://api.deepseek.com/v1`）、`AI_API_KEY`（仅环境变量注入，勿入仓库）、`AI_MODEL`（默认 `deepseek-chat`）、`AI_TIMEOUT_MS`；未启用/未配 Key 或模型调用失败时自动降级内置规则解析（离线可演示），前端展示来源标签（大模型 / 内置规则 / 已降级）。前端「AI 助手」菜单两页：`/ai/order`（聊天 + 推荐卡片）、`/ai/campaign`（手动输入或浏览器语音输入 Web Speech API → 草案卡片 → 创建为草稿/创建并启用）。商品演示种子扩充到 14 个商品 4 个分类（招牌面食/饮品/特色米饭/小食，H2 与 MySQL 种子同步）。
- **AI 营销 Agent（多步执行，2026-12-18）**：新增 `POST /api/marketing/ai/agent/run`（`{goal}`）。大模型可用时走 OpenAI 兼容 Function Calling 循环（最多 8 轮，8 个工具：`validate_activity_rule` / `create_activity` / `enable_activity` / `get_activity` / `preview_segment` / `create_segment` / `execute_campaign` / `query_campaign_result`），模型自主选工具并依据观察结果修正；未配置或调用失败且尚未产生副作用时降级内置多步规则规划（`MarketingGoalRules`），返回 `{reply, source(AGENT_LLM/AGENT_RULE/AGENT_RULE_FALLBACK), success, steps:[{index, thought, tool, args, result, ok, elapsedMs}], activityIds, segmentId, segmentCount, campaignTotal/Sent/Skipped/Failed}`。一句话可完成「建分群（会员服务内部 `POST /internal/member/segments` 创建并刷新成员快照）→ 预览 → 建并启用券模板 COUPON → 建定向发券活动 COUPON_DIRECTED → 启用 → 执行 → 查明细」全链路。前端 `/ai/campaign` 顶部可在「一句话建活动 / Agent 多步执行」切换；Agent 消息显示任务状态、步数耗时、分群/执行指标条与可折叠执行轨迹（规划说明、工具名、参数、结果、成功/失败、耗时）。
- **容器编排（Docker Compose）**：`deploy/docker-compose.yml` 将 10 个后端服务 + 前端 Nginx 放入同一 bridge 网络；服务间通过环境变量 `SAAS_*_URL=http://saas-xxx:port` 覆盖 Feign/网关地址，对外只暴露网关 `8100` 与商家后台 `8080`：

- **AI 客服 Agent（只读工具多步执行，2026-12-18）**：新增 `POST /api/product/ai/order-agent`（`{storeId, message, memberId?, history?}`）。大模型可用时走 Function Calling 循环（≤8 轮，7 个只读工具：`search_menu` / `recommend_combo` / `calc_order_price` / `get_store_info` / `get_member_info` / `list_member_coupons` / `query_order`）；未配置或调用失败且尚未调用工具时降级内置规则工具规划（同一批工具 + 执行轨迹），已调用过只读工具则保留轨迹不重跑；响应 `{runId?, reply, source(AGENT_LLM/AGENT_RULE/AGENT_RULE_FALLBACK), sourceLabel, success, storeId, storeName, stepCount, totalElapsedMs, steps:[{index, thought?, tool?, args?, result?, ok?, elapsedMs?}], recommendations[], totalAmount, suggestions[]}`。全部工具只读：不落单、不发券、不改价；价格/合计服务端按门店在售菜单生效价计算。跨服务新增内部只读接口：`GET /internal/marketing/members/{memberId}/coupons?tenantId=&status=&limit=`（会员券张数/可用数/券面）、`GET /internal/trade/orders/{orderNo}?tenantId=`（订单状态/金额/商品明细）；`saas-product` 配置 `saas.member.url/saas.marketing.url/saas.trade.url`（对应 `SAAS_*_URL`）。前端 `/ai/order` 顶部切换「智能问答 / Agent 工具调用」，Agent 模式支持会员ID输入、推荐/试算卡片、可折叠执行轨迹与「历史记录」抽屉（分页 + 查看轨迹）。
- **M3 中间件已实装并上线（2026-12-21）**：  - **Redis**（`saas-framework` `DistributedLock`：`LocalDistributedLock` 默认 + `RedisDistributedLock` SET NX PX + Lua 校验释放，`saas.redis.enabled=true` 启用，Redis 故障自动降级本地锁；`member/product/marketing/trade` 引入 `spring-boot-starter-data-redis`）：`MarketingCache` / `ProductCache` / `RuleEffectiveService` 改为两级缓存（L1 Caffeine + L2 Redis，key 前缀 `saas:cache:mkt:` / `saas:cache:prod:plist:` / `saas:cache:member:rule:`，TTL 5/5/10 分钟，写后清本地 + 删 Redis）；AUTO 标签打标、精准营销执行、订单超时关单、券过期、拼团过期任务加分布式锁（多实例仅一个执行）。  - **RocketMQ**（`rocketmq-client 4.9.4`，`saas.mq.enabled=true` 启用）：`MemberEventRelayPublisher` 在事务提交后发送 Topic `MEMBER_EVENT`（tag=事件类型、key=bizKey），发送失败/异常自动降级同步 Feign；`saas-marketing` 新增 `MemberEventConsumer`（订阅 `REGISTER || OPEN_CARD || JOIN_MEMBER || SIGN_IN || INVITE_REGISTER`，反序列化后调 `RewardService.dispatch` 幂等发奖，异常抛出让 Broker 重试；启动失败自动重试 3 次）；关闭开关时行为与 M2 完全一致（同步中继）。  - **Nacos**：10 个服务接入 `spring-cloud-starter-alibaba-nacos-discovery`，`NACOS_ENABLED=true` 时全部注册到 Nacos 单机（`DEFAULT_GROUP`），网关/Feign 仍 URL 直连（`SAAS_*_URL` 可平滑保留）。- **业务遗留补全（2026-12-21）**：① **部分退款/多次退款**（`POST /api/trade/orders/{orderNo}/refund` `amount` 可选，累计不超过实付；全额退完置 `REFUNDED` 并回补库存/返还抵扣积分，部分退款保持原状态；`trade_order.refunded_amount` 迁移 V2）；② **退款追回活动奖励**（`RewardRevokeService` + `mkt_reward_revoke` 迁移 V4：按累计退款比例增量追回已发积分/成长值，全额退完追回剩余；幂等靠会员 bizNo + 追回记录；会员 `POST /internal/member/growth/change` 支持负数扣减最低到 0 不降级；券类奖励不追回；追回失败只告警不阻断退款）；③ **购物车**（`trade_cart_item` + `CartService`/`CartController`：`/api/trade/cart` 增删改查/清空，同商品同规格合并上限 99，列表实时经 product `price-batch` 算价/可售标记、异常降级；前端 `/trade/cart` 页面支持选商品加购、数量步进、算价试算与提交订单）；④ 前端订单页退款弹窗改为支持部分退款（可退金额/已退/剩余可退/全额标记），列表与详情显示已退金额。

- **AI Agent 执行记录落库（`ai_agent_run`，2026-12-18）**：`saas-marketing` 与 `saas-product` 各新增 Flyway `V3__ai_agent_run.sql`（`ai_agent_run`：tenant_id、agent_type、user_id、goal、source、source_label、success、reply、step_count、total_elapsed_ms、activity_ids、segment_id、steps_json、created_at + 索引）与实体/Mapper/服务；营销 Agent 每次执行落一条（含活动/分群 ID 与完整轨迹 JSON），客服 Agent 落问与答 + 轨迹；落库失败只记日志不影响主流程。历史接口：`GET /api/marketing/ai/agent/runs`（分页摘要）、`GET /api/marketing/ai/agent/runs/{id}`（含 steps）、`GET /api/product/ai/order-agent/runs`、`GET /api/product/ai/order-agent/runs/{id}`；前端两个 AI 页面均支持历史抽屉查看轨迹。

```bash
mvn -DskipTests package                                        # 先产出各模块 jar
docker compose -f deploy/docker-compose.yml up -d --build      # 启动 10 服务 + 前端
# 商家后台：http://localhost:8080   网关：http://localhost:8100/api/...
```

  相关文件：`deploy/Dockerfile`（通用 `eclipse-temurin:8-jre` 服务镜像）、`frontend/admin/Dockerfile`（Node 构建 → Nginx 托管）、`deploy/nginx/admin.conf`（静态托管 + `/api` 反代到 `saas-gateway:8100` + SPA history fallback）。
  说明：编写本机未安装 Docker，编排文件未在本机实测；compose 仍是演示配置（H2 内存库、无 Nacos/Redis/MQ），生产中间件替换见 M3 规划。
  部署前配置：`cp deploy/.env.example deploy/.env` 后改 `JWT_SECRET`（≥32 字节随机）/`CORS_ALLOWED_ORIGINS`/`LOG_LEVEL`；compose 读取同目录 `.env` 并注入。切 MySQL 演示用 `docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.mysql.yml up -d --build`（mysql:8 容器 + 8 服务 `DB_URL`，`createDatabaseIfNotExist=true` 自动建库，仅演示口径；生产用 RDS+最小权限账号并设 `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` 不跑种子）。
- **演示数据一键生成（`scripts/seed_demo_data.py`，仅用 Python 3 标准库，经网关调真实接口）**：`python scripts/seed_demo_data.py --base http://127.0.0.1:8100` 默认生成 100 名会员（手机号 `13900000001`~`13900000100`）、100 笔订单（门店 101/102 交替，走真实试算→下单→模拟支付回调；每 10 笔中 1 笔全额退款、1 笔保留待支付）、10 笔 100 元充值（TOPUP 支付单 → 模拟回调，触发充值赠送）；固定手机号与 `Idempotency-Key`（`seed-order-001`~`100`），重复运行幂等复用不重复建；云上部署后同样执行，只需把 `--base` 改为 `http://<ECS公网IP>:8080`（经 Nginx 反代）。实测（本机 2026-12-18）：会员 102（100 新 + 2 种子）、订单 100（已支付 90 / 退款 10 / 待支付 10）、充值 10、券 101 张、发奖记录 190 条，并打印订单/券积分报表快照。
- **健康检查（Actuator）**：`saas-framework` 与 `saas-gateway` 均已引入 `spring-boot-starter-actuator`，全部 10 个服务暴露 `GET /actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness`（`show-details: never`；网关只路由 `/api/**`，`/actuator/**` 不对外暴露）。实测 10 个服务三端点均返回 `200`, `{"status":"UP"}`，供 K8s 探针/负载均衡健康检查使用。
- **K8s 部署清单（`deploy/k8s/`）**：与 `docs/10-工程规范与部署.md` §5 对齐，共 46 个 YAML：
  - `namespace.yaml`（命名空间 `saas`）、`configmaps/common-config.yaml`（`NACOS_ENABLED=false` + `SAAS_*_URL=http://saas-xxx:端口`）、`configmaps/secret.yaml`（`JWT_SECRET` 占位模板，生产用 KMS/SealedSecret）；
  - `deployments/*.yaml`（11 个：gateway 3、auth/system/infra/pay 各 2、org 3、member/product/marketing/trade 各 4、web 2）：镜像 `saas/saas-xxx:2.0.0-SNAPSHOT`、`RollingUpdate maxUnavailable=0/maxSurge=1`、`preStop sleep 5`、`readinessProbe`→`/actuator/health/readiness`（initialDelay 40s）、`livenessProbe`→`/actuator/health/liveness`、`topologySpreadConstraints` 跨 AZ 打散、requests/limits 按文档（核心服务 512m/1.5Gi，其余 256m/1Gi）；
  - `services/*.yaml`（11 个 ClusterIP）、`ingress.yaml`（`saas.example.com`：`/`→`saas-web:80`、`/api`→`saas-gateway:8100`，生产补 TLS）；
  - `hpa/*.yaml`（10 个 `autoscaling/v2`，CPU 60% 触发，min=副本数下限、max 8，网关 max 10，缩容 5 分钟稳定窗）、`pdb/*.yaml`（10 个 `minAvailable: 1`）。
  - 用法：镜像推仓库后 `kubectl apply -k deploy/k8s`（`kustomization.yaml` 已聚合全部 46 个资源，`namespace: saas`）；也可按目录分别 `kubectl apply -f deploy/k8s/namespace.yaml -f deploy/k8s/configmaps ...`。当前清单仍是演示口径（H2 内存库、无 Nacos/Redis/MQ；MySQL/Redis/RocketMQ 集群留到 M3）。本机无 K8s 集群，仅做 YAML 解析与字段断言校验（46 文件 + kustomization 全部通过），未实际 apply。
- `saas-member` / `saas-product` 通过 Feign 调 `saas-org`（`saas.org.url`，默认 `http://localhost:8104`），校验门店归属/品牌层；联调时请先启动 system/org。

```bash
# 登录
curl -X POST http://localhost:8100/api/auth/login -H "Content-Type: application/json" \
  -d '{"tenantCode":"weiduoduo","username":"chain_admin","password":"123456"}'

# 带 token 查询
curl http://localhost:8100/api/system/users -H "Authorization: Bearer <accessToken>"
curl http://localhost:8100/api/org/stores -H "Authorization: Bearer <accessToken>"

# 会员规则：生效合并（门店 101 的 MEMBER.DISCOUNT 来源 STORE=0.90）
curl "http://localhost:8100/api/member/member-rules/effective?storeId=101" -H "Authorization: Bearer <accessToken>"
# 门店覆盖 / 连锁强制下发
curl -X PUT http://localhost:8100/api/member/member-rules -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"scopeType":"STORE","scopeId":101,"items":[{"ruleKey":"MEMBER.DISCOUNT","ruleValue":"0.90"}]}'
curl -X POST http://localhost:8100/api/member/member-rules/force-push -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"scopeType":"BRAND","scopeId":1,"items":[{"ruleKey":"MEMBER.DISCOUNT","ruleValue":"0.92"}]}'
# 会员分页 / 调积分 / 签到 / 分群预览
curl "http://localhost:8100/api/member/members?pageSize=5" -H "Authorization: Bearer <accessToken>"
curl -X POST http://localhost:8100/api/member/members/1001/points/adjust -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"delta":50,"remark":"补偿"}'
curl -X POST "http://localhost:8100/api/member/sign-in?memberId=1001" -H "Authorization: Bearer <accessToken>"
curl -X POST http://localhost:8100/api/member/segments/preview -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"ruleJson":{"and":[{"field":"points","op":">=","value":300}]}}'
# 门店商品（生效价/来源/库存）/ 改价 / 连锁下发
curl http://localhost:8100/api/product/stores/101/products -H "Authorization: Bearer <accessToken>"
curl -X PUT http://localhost:8100/api/product/stores/101/products/501/price -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"salePrice":29.90,"override":true}'
curl -X POST http://localhost:8100/api/product/products/501/distribute -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"storeIds":[101,102]}'

# ===== M2：营销 8107 / 交易 8108 / 支付 8109（以会员 1001 为例） =====
# 试算（8 步：ITEM_PRICE→QTY→COMBO→MEMBER→FULL→COUPON→POINTS）
curl -X POST http://localhost:8100/api/trade/calculate -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"storeId":101,"memberId":1001,"items":[{"productId":501,"qty":2},{"productId":502,"qty":1}],"couponInstanceId":3001,"usePoints":50}'
# 下单（Idempotency-Key 必填；带上次试算返回的 calcHash）
curl -X POST http://localhost:8100/api/trade/orders -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: ord-demo-001" \
  -d '{"storeId":101,"memberId":1001,"items":[{"productId":501,"qty":2},{"productId":502,"qty":1}],"couponInstanceId":3001,"usePoints":50,"calcHash":"<calcHash>"}'
# 模拟支付回调（需登录：已移出网关白名单；自动校验租户/数据范围，PAY_MOCK_ENABLED=false 可关闭）
curl -X POST http://localhost:8100/api/pay/mock-notify -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"payNo":"P<订单号去掉O>","amount":"46.50","success":true}'
# 订单查询 / 取消 / 全额退款 / 评价
curl "http://localhost:8100/api/trade/orders?pageNum=1&pageSize=10" -H "Authorization: Bearer <accessToken>"
curl -X POST http://localhost:8100/api/trade/orders/<orderNo>/cancel -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" -d '{"reason":"不想要了"}'
curl -X POST http://localhost:8100/api/trade/orders/<orderNo>/refund -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" -d '{"reason":"演示退款"}'
curl -X POST http://localhost:8100/api/trade/orders/<orderNo>/review -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" -d '{"rating":5,"content":"好吃"}'
# 充值（会员端下单 + 模拟回调）
curl -X POST http://localhost:8100/api/pay/payments -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"bizType":"TOPUP","amount":100,"storeId":101}'
curl -X POST http://localhost:8100/api/pay/mock-notify -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"payNo":"<PT 开头的 payNo>","amount":"100.00","success":true}'
# 精准营销：分群预览 / 执行（活动 8 种子里已有，ruleJson 可按需更新）
curl -X POST http://localhost:8100/api/marketing/campaigns/preview -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"segmentId":1}'
curl -X POST http://localhost:8100/api/marketing/campaigns/8/execute -H "Authorization: Bearer <accessToken>"
# 秒杀下单 / 拼团开团、参团 / 核销码核销
curl -X POST http://localhost:8100/api/trade/seckill-orders -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"activityId":100,"skuId":501,"qty":1,"storeId":101,"memberId":1001}'
curl -X POST http://localhost:8100/api/trade/group-buy/groups -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"activityId":101,"productId":501,"qty":1,"storeId":101,"memberId":1001}'
curl -X POST http://localhost:8100/api/trade/group-buy/groups/1/join -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
  -d '{"memberId":1002}'
# 订单数据报表（按当前登录账号数据范围聚合：状态/类型/近 7 日/门店 Top5）
curl http://localhost:8100/api/trade/stats/orders -H "Authorization: Bearer <accessToken>"
# 营销活动效果统计（券发放/核销、发奖成功/失败、兑换次数、配额）
curl http://localhost:8100/api/marketing/stats/activity -H "Authorization: Bearer <accessToken>"
# 核销码核销
curl -X POST http://localhost:8100/api/trade/redeem-codes/<code>/verify -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" -d '{"verifyStoreId":101}'
```

## M2 实现说明（简化与口径）

- **统一活动表**：61 个 `activity_type` 取值均归口 `mkt_activity`，无按玩法新增的配置表；`mkt_activity` + `mkt_activity_item` + `mkt_activity_sku` 承载规则与商品范围，结果表独立（`mkt_activity_join`/`mkt_coupon_instance`/`mkt_coupon_grant_log`/`mkt_coupon_transfer_log`/`mkt_reward_record`/`mkt_points_exchange`）；当前实现开放的类型：券模板 COUPON、满减/满折/特价/会员折扣/积分抵扣等计价类、积分商城 POINTS_MALL、秒杀 SECKILL、拼团 GROUP_BUY、精准营销 COUPON_DIRECTED、储值 TOPUP、订单奖励 ORDER_REWARD；其余 P1/P2 玩法创建时返回「玩法暂未开放」。
- **下单幂等**：`Idempotency-Key` 必填，`uk_order_idem(tenant_id, idempotent_token)` 抢占位单；同 token 重放：摘要一致返回已落订单（顺带补建支付单），摘要不一致 40902，处理中 40909；超过 60s 的占位单允许删除重试。
- **补偿**：下单失败按逆序释放库存（含赠品）→ 积分 → 锁券并删除占位单；`@Scheduled` 每 60s 关超时 CREATED 订单并释放资源；`release_done` 幂等 + 兜底扫 `CLOSED AND release_done=0`；可配置 `saas.trade.close-expired-enabled/interval-ms`。
- **支付单号**：`payNo = "P" + orderNo.substring(1)`（订单号去掉 O），充值 `PT` 开头，退款 `R` 开头，核销码 `RC` + 10 位 Base32。`mock-notify` 金额不符 40903；重复回调幂等但会重推业务通知。
- **AI 助手口径**：大模型走 OpenAI 兼容 `/chat/completions`（`AI_ENABLED/AI_BASE_URL/AI_API_KEY/AI_MODEL`，默认关闭）；关闭或调用失败自动降级内置规则（`ActivityTextRules` 支持中文数字/折扣/时间窗解析与 22 类无需商品/SKU 明细的玩法，秒杀/拼团/积分商城/券包/定向发券引导到活动页手动创建；点餐规则按人数、预算、不辣/辣、面/饭/饮品/小食贪心搭配且总价不超预算）。语音输入使用浏览器原生 Web Speech API（Chrome/Edge 且需麦克风权限，不可用时提示手动输入）。大模型只负责意图识别/推荐商品 ID，价格、库存、合计与活动规则校验均以服务端实时数据为准。
- **AI 营销 Agent 口径**：`POST /api/marketing/ai/agent/run` 返回执行轨迹（规划/工具/参数/结果/耗时）。大模型模式为 Function Calling 循环（最多 8 轮，工具见上），模型每次返回 `tool_calls` 由服务端执行并把 `{ok, summary, data}` 作为 tool 消息回灌；未配置或调用失败且轨迹中尚无工具调用时，整体降级内置规则规划（`MarketingGoalRules` 解析券面/分群条件/时间窗/草稿开关）；若已执行过工具（可能已产生活动/发券副作用）则不再自动降级重跑，只返回中断说明避免重复创建。规则模式下定向发券标准链路为 validate COUPON → create_segment（内部接口建群并刷新快照）→ preview_segment → create COUPON（enable=true，模板时间窗覆盖当前）→ create COUPON_DIRECTED（草稿）→ enable → execute → query；命中 0 人时停止后续步骤。

- **AI 客服 Agent 口径**：所有工具只读且受租户与门店数据范围校验；推荐/试算复用点餐规则引擎（人数、预算、不辣、面/饭/饮品/小食）并以门店在售菜单生效价计价；会员资料/会员券必须提供会员ID（请求体 `memberId` 或消息中「会员1001」），订单必须提供订单号（如 `O2026...` 或「查询订单 O...」），缺失时不调用跨服务工具而是引导补充；大模型模式下由模型选工具并把 `{ok, summary, data}` 作为 tool 消息回灌，禁止编造会员/券/订单信息，工具失败如实说明。规则规划优先级：订单查询 → 价格试算（消息含试算/多少钱/合计等且能匹配在售商品+数量）→ 会员券（含券/领券）→ 会员资料（有会员ID且问等级/积分/余额）→ 门店 FAQ/问候 → 默认搭配推荐。
- **AI Agent 执行记录口径**：`ai_agent_run` 按服务分库存放（营销库 `agent_type=MARKETING`、商品库 `agent_type=ORDER_SERVICE`），保存 `runId` 回传前端；列表接口不返回 `steps` 控制响应体积，详情接口按 `steps_json` 反序列化完整轨迹；查询按 `tenant_id` 隔离，跨租户/不存在返回 40401；`steps_json` 超长截断（12 万字符）保证写入稳定。
- **M3 中间件口径**：`saas.redis.enabled`（仅 member/product/marketing/trade 消费，其余服务无 Redis 依赖自动跳过）、`saas.mq.enabled`（仅 member 发布 / marketing 消费）、`NACOS_ENABLED`（10 服务）默认全部 `false`，H2 本地/单测零中间件；云上在 `/opt/saas/env` 设 `SAAS_REDIS_ENABLED=true`、`SAAS_MQ_ENABLED=true`、`ROCKETMQ_NAMESERVER=127.0.0.1:9876`、`NACOS_ENABLED=true`、`NACOS_ADDR=127.0.0.1:8848`。RocketMQ 消费者首次队列重平衡约 20s，之后毫秒级；MQ 发送失败降级同步 Feign 保证发奖不丢。订单退款：部分退款不释放库存/抵扣积分，仅全额退完释放；退款追回奖励按累计退款比例 floor 计算增量，券不追回。

- **支付成功联动**：pay → trade `orderPaid`（标记 PAID、券核销、库存结算）→ marketing `rewards/dispatch`（ORDER_REWARD 活动）；若未命中 ORDER_REWARD，则按会员规则 `POINT.EARN_PER_YUAN` / `GROWTH.PER_YUAN` 补基础积分/成长（bizNo 后缀 `-EARN`/`-GROWTH`，幂等）；TOPUP 回调 → marketing `topup/settle` 发放赠送金额/积分/券并累加余额。
- **事件型发奖（会员事件中继）**：`saas-member` 在会员事件（`REGISTER` / `SIGN_IN` / `OPEN_CARD` / `JOIN_MEMBER` / `INVITE_REGISTER`）发生时，经 `MemberEventRelayPublisher` 在**事务提交后**同步调用 marketing `/internal/marketing/rewards/dispatch`（`bizKey` 幂等：注册 `REG-{memberId}`、开卡 `CARD-{memberId}`、入会 `JOIN-{memberId}`、邀请 `INVITE-{被邀会员id}`、签到 `SIGNIN-{memberId}-{yyyyMMdd}`；营销失败仅告警不阻塞会员主流程；`LEVEL_UP` 仅记录日志）；`TODO M3` 换 RocketMQ `MEMBER_EVENT` 异步消费。业务入口：`POST /api/member/members`（默认 `REGISTER`，可用 `scene` 指定 `OPEN_CARD`/`JOIN_MEMBER`，已存在手机号 40001）、`POST /api/member/members/open-card`（开卡入口，已存在会员幂等返回并重发同一 bizKey）、`POST /api/member/members/join`（入会入口，可带 `inviterCode` 绑定 `mem_member.inviter_id` + 写 `mem_invite` 并派发 `INVITE_REGISTER`，已存在会员幂等返回、已绑定邀请人不改绑不重发）；内部 `/internal/member/members/register` 支持 `eventType`（默认 REGISTER）；营销种子新增活动 11「开卡有礼」(`OPEN_CARD_GIFT`) 与 12「入会礼」(`JOIN_MEMBER_GIFT`)。
- **秒杀/拼团**：秒杀库存与门店日常库存独立，perLimit 按 `JOINED` 记录计数，同 bizNo 幂等；取消/超时/失败调用 `seckill/release` 回补；拼团开团/参团先锁活动快照与活动价，再预扣门店库存，`trade_group_buy_group` 条件更新 `joined+1` 并在满员时置 SUCCESS，`uk_gb_member` 防重复参团，过期由定时任务置 EXPIRED。
- **简化口径（有意省略，TODO M3）**：
  - 订单明细 `trade_order_item` 的 `unitPrice/promoUnitPrice/finalUnitPrice` 在 NORMAL 订单中统一记门店生效价原价，活动/会员/券/积分减免明细记在 `trade_order_promo` 与 `calc_steps_json`；`calc_steps_json` 为 VARCHAR(8000) JSON 字符串（H2 不原生支持 JSON 列）。
  - 退款仅支持全额；券不退回（已核销保持 USED）；已发积分/成长/奖励不追回；退款单直接 SUCCESS（模拟通道）。
  - 秒杀单/拼团单不经 8 步试算（固定活动价），券/积分不参与；拼团 `memberLimitCheck` 按该会员该活动非 CLOSED 订单数估算。
  - 积分商城：`mkt_activity_sku` 唯一键为 `(activity_id, sku_id)`，同一秒杀活动内 `skuId` 不可重复（无 SKU 商品填 0，仅能配置 1 个）；积分商城运行中（ENABLED）仍可新增兑换品（仅 EXPIRED 拒绝），但兑换品已有兑换记录（stockLeft≠stockTotal）后不可再调整 `stockTotal`；兑换品 `perLimit` 按成功兑换累计数量校验。
  - 跨服务事件全部同步 Feign（`TODO M3` 换 RocketMQ）；无 Redis 分布式锁/缓存，库存用 DB 条件更新 `stock >= qty` 兜底，幂等靠 DB 唯一键与条件更新。
- **M2 联调实测（2026-12-16，直连 + 手工 X-User-* 头，服务 8104/8105/8106/8107/8108/8109）**：
  - 试算 501×2+502×1 + 券 3001 + 50 积分：total 68.00 → 促销 -6.00 → 会员 0.90 折 -5.00 → 满减未达 → 券 -10.00 → 积分 -0.50 → payable 46.50；下单 `calcHash` 校验通过；改价后旧 hash 40904。
  - 幂等：同 token 重放返回同单；同 token 不同 body 40902；无 token 40001；并发同券下单 40905；积分不足 40906；库存不足 40901。
  - 支付：金额不符 40903；成功回调 changed=true、订单 PAID、券 USED、活动积分/成长奖励落 `mkt_reward_record`；重复回调幂等；已关闭支付单回调 40904。
  - 取消/超时：取消后订单 CLOSED、`release_done=1`、库存/积分/券回补、支付单 CLOSED，重复取消幂等。
  - 充值：100.00 回调 → `TOPUP:gift=20.00`，余额 120.00；重复回调幂等。
  - 秒杀：超 perLimit 40901；取消回补库存；支付后按规则补基础积分/成长。
  - 拼团：2 人成团 SUCCESS，第 3 人 40910「该团已拼满」；门店库存预扣。
  - 核销码：生成/核销 USED，重复核销 40904（提示带核销时间），核销码不存在 40401。
  - 评价/退款：评价 5 星；全额退款订单 REFUNDED；重复退款 40904；pay 侧超退 40001「退款金额超过可退金额」；库存与抵扣积分回补，券保持 USED。
  - 券与积分报表（2026-12-18）：种子态 `GET /api/marketing/stats/coupon-points` 返回券 1 张（今日发放 trend 末位 granted=1）、发奖 0；经网关新建会员 2001（`13900000401`，触发注册新人有礼：券 1 张 + 50 积分）后报表变为券总量 2（MANUAL 1 + REWARD 1）、近 7 日今日发放 2、`rewardSuccessCount=1`、`rewardPointsIssued=50`、`pointsByBiz=[{REGISTER, records=1, points=50, growth=0}]`；旧 `/api/marketing/stats/activity` 仍返回 12 个活动统计。
  - 页面级 HTTP 验收（2026-12-18）：Vite 23 条路由 HTML 均 200 且含 `#app`；24 个页面/布局组件模块按需编译均 200（无编译错误）；经网关 25 个页面主数据接口（系统/审计/组织/商品/会员/营销/报表）均 `code=0`。
  - 精准营销：分群 `refresh` 后 `execute` 命中 2 人、发券 1 人、已持有同模板券 skip 1 人；`preview` 支持 `segmentId` / `ruleJson` / 两者同传（segmentId 优先），分群不存在返回 `{count:0, exists:false}`。（2026-12-18 复测：新建分群 `refresh` 后 3 人；`qty=2` 活动 `execute` → `total=3, sent=2, skipped=1, failed=0`，SENT 会员各得 2 张 `CAMPAIGN` 券（bizNo 追号 `#1/#2`），SKIPPED 会员（1001）不重复发券，配额与实例数一致；修复 `CampaignService.execute` 对 `qty>1` 只发 1 张的问题——多张改走 `grantQty`）。
  - AI 智能客服（2026-12-18）：经网关 `POST /api/product/ai/order-assistant`（门店 101）「两个人吃，预算100以内推荐一下」→ 招牌牛肉面×2（¥28，会员折扣）+ 本店限定酸梅汤×2（¥10）+ 鲜肉小笼包×1（¥18）= **¥94.00**（不超预算）；「有哪些不辣的菜？」→ 列出不辣可选并避开香辣牛肉拌面；「四个人来点喝的」→ 本店限定酸梅汤×4 = ¥40.00；「一个人吃，预算15元」→ 预算不足提示最便宜主食番茄鸡蛋面 ¥22；「门店地址在哪里？」→ 杭州市西湖区文三路 1 号（种子门店电话为空时提示未维护）。
  - AI 营销助手（2026-12-18）：「满100减20，明天开始，持续7天」→ 草案 `ORDER_FULL_REDUCE`，时间 `2026-12-19 00:00:00 ~ 2026-12-25 23:59:59`；创建为草稿 → 活动 #100 `DRAFT`；「充值满200送30」→ 创建并启用 → 活动 #101 `ENABLED`；「满100减200」→ 校验失败 `reduceAmount 不能大于 thresholdAmount`；「秒杀」→ 提示需手动创建；「第二份半价 / 每天签到送5积分 / 满3单送50积分 / 圣诞有礼送20积分 / 下单每消费1元送2积分」均解析为对应类型；活动列表按关键字可查到 #100/#101；Vite `/ai/order`、`/ai/campaign` HTML 200 且模块编译通过。未配置 `AI_API_KEY`，大模型实际联网调用未验证（仅以不可达地址单测验证降级）。
  - AI 营销 Agent 多步执行（2026-12-18）：经网关 `POST /api/marketing/ai/agent/run`「给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果」→ `source=AGENT_RULE`，9 步约 430ms：validate_activity_rule（COUPON 通过）→ create_segment #103（命中 2 人）→ preview_segment（2 人）→ create_activity #100「满100减20券」（COUPON，ENABLED）→ create_activity #101「AI·定向发券·满100减20券」（COUPON_DIRECTED，DRAFT）→ enable_activity（#101 ENABLED）→ execute_campaign（目标 2 / 已发 2 / 跳过 0 / 失败 0）→ query_campaign_result（明细 2 条 SENT）；会员 1001/1002 各得 1 张 `CAMPAIGN` 券（`CMP101-…`），`/api/member/segments` 可见新分群。复测：「创建一个充值满200送30的活动并启用」→ 5 步创建并启用 #104；「给等级2以上会员发满200打8.5折的券，只创建草稿，不要执行」→ 6 步（命中 1 人，券模板 ENABLED、定向活动 DRAFT 未执行）；「随便聊聊」「满100减200」→ 无副作用并返回未识别/校验失败原因。页面验收 25 路由 / 26 页面模块 / 29 接口（含 4 个 AI POST 接口）全部通过。

  - AI 客服 Agent（2026-12-19）：经网关 `POST /api/product/ai/order-agent`（`AGENT_RULE`）：「两个人吃，预算100以内推荐一下」→ 2 步（规划 thought + `recommend_combo`）合计 ¥94.00（3 项）；「帮我试算 2份招牌牛肉面 1杯酸梅汤 多少钱」→ 2 步 `calc_order_price` 合计 ¥66.00（56+10）；「门店地址在哪里？」→ `get_store_info`（地址/编号 HZ-XH/在售 14 款）；请求体带 `memberId=1001`「查一下会员的积分和余额」→ `get_member_info` 经真实会员服务返回等级 2/积分 300/成长值 800；「会员1001有哪些可用的券？」→ `list_member_coupons` 经真实营销内部接口返回共 0 张/可用 0 张（新库无券实例）；缺会员ID「我的优惠券还有吗？」→ 不调用工具，返回会员ID引导（成功 1 步未完成）；真实下单 `O202612190009543902`（门店 101 会员 1001，应付 45.00，优惠 11.00）后「查订单 O202612190009543902 状态」→ `query_order` 经真实交易内部接口返回 CREATED/应付 ¥45.00/优惠 ¥11.00/招牌牛肉面×2；不存在订单 `O2026121800010001` → 工具失败 `ok=false` 并如实说明「订单不存在」。
  - AI Agent 执行记录落库（2026-12-19）：营销 Agent「给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果」→ `AGENT_RULE` 9 步约 325ms、`runId=1`，建分群 #100（2 人）→模板 #100 ENABLED→定向活动 #101 ENABLED→目标 2/已发 2/跳过 0/失败 0；`GET /api/marketing/ai/agent/runs` total=1 且列表 `steps=[]`，详情 `steps` 9 步（含规划步与 8 个工具）；客服 Agent 连续 8 次调用后 `GET /api/product/ai/order-agent/runs` total=8（含成功/失败/未完成记录），详情轨迹完整；`npm run build` 通过，Vite `/ai/order`、`/ai/campaign` 与模块 200。未配置 `AI_API_KEY`，真实大模型 Function Calling 联网调用、真实浏览器人工点击与麦克风语音未实测。
  - **M3 中间件上线实测（2026-12-21）**：阿里云 4核8G 上安装 Redis 6.0.16（127.0.0.1:6379，maxmemory 256MB）、RocketMQ 5.1.4（NameServer+Broker，systemd，broker 限 768m）、Nacos 2.2.3（standalone，systemd，限 512m），新版 10 服务重启后：`[REDIS] 分布式锁启用 Redis 实现`、`[MQ] RocketMQ producer started`、`[MQ] RocketMQ consumer started group=GID_saas-marketing_member-event-consumer`、Nacos 服务列表 count=10（`saas-auth/gateway/system/infra/org/member/product/marketing/trade/pay` 全部注册），内存 used≈5.2G/8G（swap 未用）。实测：① 门店商品/会员规则/营销有效活动读取后 Redis 出现 `saas:cache:prod:plist:1:101`、`saas:cache:member:rule:1:1:101`、`saas:cache:mkt:1:active:1:101`；② `POST /api/member/members/join` 新会员 2100 → member 日志 `MQ 已发送 topic=MEMBER_EVENT tag=JOIN_MEMBER key=JOIN-2100 status=SEND_OK` → marketing 消费 `consumed event=JOIN_MEMBER memberId=2100 applied=1`，`mkt_reward_record#291` 命中活动 12 JOIN_MEMBER_GIFT，会员积分 +20/成长 +10；二次开卡会员 2101 0.6s 内到账 30 分（`mqadmin consumerProgress` MEMBER_EVENT offset=1 diff=0）；③ 购物车：加购 2 件照烧鸡腿饭（¥26）→ 改数量 3 → 合计 ¥78.00 → `calculate` 促销减 10 应付 ¥68.00 → 下单 `O202612211843577852` → mock 支付 → `refund 10.00`（状态保持 PAID、已退 10、剩余 58）→ 再退剩余 58（REFUNDED、已退 68、`fullRefund=true`）→ 退款成功即触发 `RewardRevokeService`：`mkt_reward_record#290` 奖励 68 积分 + 68 成长，两次追回 `mkt_reward_revoke` 10/10 与 58/58，会员流水 `ORDER_REFUND_REVOKE -10/-58`、`GROWTH_CHANGE -10/-58`，累计追回 68/68 与奖励完全一致；④ 公网 `http://47.98.59.19/trade/cart`、`/trade/orders`、`/ai/order`、`/ai/campaign` 均 200，前端 `npm run build` 通过。部署注意：服务器上重建 jar 前必须先停对应服务或在新目录构建后切换（本次因热覆盖运行中 jar 导致 `NoClassDefFoundError`，已重启恢复并改为停服务/新目录构建）。

  - **真实大模型 Function Calling 在线联调（2026-12-19，`deepseek-chat`）**：配置 `AI_ENABLED=true` + `AI_BASE_URL=https://api.deepseek.com/v1` + `AI_API_KEY`（本机环境变量注入，未落仓库）后重启 product(8106)/marketing(8107)，实测：① `POST /api/product/ai/order-assistant` → `source=LLM`「大模型 · deepseek-chat」，两人预算100 给出招牌牛肉面+番茄鸡蛋面+古法酸梅汤+本店限定酸梅汤合计 ¥72.00（价格/合计仍由服务端按在售菜单计算）；② `POST /api/product/ai/order-agent`（`memberId=1001`）「查一下会员的积分和余额，再看看有没有可用的优惠券」→ `source=AGENT_LLM` 3 步 2349ms `runId=1`：模型思考 → `get_member_info`（等级 2/积分 300/余额 ¥0.00/成长值 800）→ `list_member_coupons`（共 0 张/可用 0 张），模型汇总中文回复；③ `POST /api/marketing/ai/activity/draft`「满100减20，明天开始，持续7天」→ `source=LLM` `ORDER_FULL_REDUCE` 规则与时间窗正确；④ `POST /api/marketing/ai/agent/run`「给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果」→ `source=AGENT_LLM` 9 步 9432ms `runId=1`：`create_segment` 分群 #101（2 人）→ `validate_activity_rule` → `create_activity` 券模板 #100 ENABLED → `create_activity` 定向活动 #101 ENABLED → `execute_campaign` 目标 2/已发 2/跳过 0/失败 0 → `query_campaign_result` 明细 SENT 2；历史接口 `runs` total=1 且 `steps=[]`、详情含完整 9 步 / 3 步轨迹。
  - **联调发现并修复的 2 个真实问题（2026-12-19）**：① 客服 Agent 的 `req.memberId` 之前未进入大模型消息上下文，模型会反问会员ID → `AiOrderAgentService.runByLlm` 在用户消息末尾追加 `[会话上下文] 当前会员ID=...`（规则模式原本已支持），`AiOrderAgentTest.llmAgentToolLoop` 增断言；② 营销 Agent 模型把券模板 `startTime` 取整到未来分钟（如 01:40），执行时 01:37 不在模板发放时间窗 → 全员 FAILED「券模板不在发放时间窗内」→ `MarketingAgentTools.createActivity` 对 `COUPON` 且 `start > now` 自动收敛为 `now-5s`，并在系统提示强调「startTime 直接填当前时间，绝不可晚于当前时间」，新增 `AiAgentRunLogTest.couponStartClamped`；复测营销 Agent 发券 2/2 成功。
  - DeepSeek 账号模型列表为 `deepseek-flash` / `deepseek-v4-pro`，但 `deepseek-chat` 别名可正常对话与 Function Calling（tools 返回 `tool_calls`），项目默认配置无需改动。
  - 订单分页数据范围：ALL 全量；STORE 仅本门店集合；BRAND 按 brand_id；会员仅本人。
- **开卡/入会事件入口实测（2026-12-17）**：
  - 开卡入口 `POST /api/member/members/open-card`（新手机号 + 门店 101）→ 建会员并触发活动 11「开卡有礼」：发券 1 张（满50减10券）+ 30 积分，奖励记录 `bizType=OPEN_CARD, bizKey=CARD-{memberId}, SUCCESS`；同手机号重复开卡返回同一会员，记录仍 1 条、积分不重复；营销中继日志 `dispatch event=OPEN_CARD applied=1/0`。
  - 入会入口 `POST /api/member/members/join`（带 `inviterCode=WD1001`）→ 会员 `inviterId=1001`，`mem_invite` 写入邀请关系，触发活动 12「入会礼」：20 积分 + 10 成长值，奖励记录 `bizKey=JOIN-{memberId}`；同时中继 `INVITE_REGISTER` 给邀请人（`bizKey=INVITE-{inviteeId}`, applied=0 因无邀请活动）；重复入会换邀请码不改绑、不重发邀请事件、入会礼仍 1 次；非法邀请码 40001「邀请码无效」、自己邀请码 40001「不能使用自己的邀请码」。
  - 默认创建 `POST /api/member/members` 仍触发活动 6「注册新人有礼」（券 1 张 + 50 积分，`bizKey=REG-{memberId}`）；指定 `scene=OPEN_CARD` 仅触发开卡礼；前端会员页新增「开卡」「入会」按钮与表单（场景说明/邀请码/门店 ID），详情展示邀请人 ID。
- **事件型发奖实测（2026-12-17）**：
  - 新建会员（`registerStoreId=101`）→ 事务提交后自动命中活动 6「注册新人有礼」：发「新客无门槛5元券」1 张 + 50 积分，`mkt_reward_record` 记录 `bizType=REGISTER, bizKey=REG-{memberId}, SUCCESS`；重复手机号 40001「手机号已注册」不重复发奖。
  - 新建并启用 `SIGN_IN` 活动（`oncePerMember=false`，奖励 POINT 10）→ 会员签到：基础签到积分 5 + 事件奖励 10，累计积分 50→65；同日重复签到幂等，发奖记录 `SIGNIN-{memberId}-{yyyyMMdd}` 仅 1 条。
  - 券包管理 / 会员标签页经网关实测：建标签→改 AUTO 规则→给会员 1001 打标（详情 tags 可见）→重复打标幂等→删标签联动解绑；建券包（DRAFT）→编辑→启用→给会员 1002 发放得券码 → 同 `bizNo` 重放 `skipped=true`「已发放（幂等跳过）」→ 超模板每人限领 40911、停用后发放 40908。
  - 注：`saas-marketing` 的 `trial-calculate` 在 item 未带 `unitPrice` 时会经 product `price-batch` 自动补价、补分类/名称/规格。
- **AUTO 标签自动打标**：`MemTag.ruleType=AUTO` 的 `ruleJson` 复用分群条件 DSL（叶子 `{field,op,value}` 或 `and/or/not` 组合，字段/操作符白名单校验）；保存即同步打标，另有 `@Scheduled` 定时任务（`saas.member.tag-auto-interval-ms` 默认 300000，`saas.member.tag-auto-enabled` 开关）与「执行自动打标」按钮（`POST /api/member/tags/auto-refresh`）。仅维护 `source=AUTO` 绑定：命中补绑、不再命中/停用/改 MANUAL 时只清理 AUTO 绑定，手工 MANUAL 绑定始终保留；存量空规则 AUTO 标签跳过并计入 `failedTagIds`；多实例部署需补分布式锁（TODO M3）。
- **AUTO 标签实测（2026-12-17）**：新建 AUTO 标签（`points >= 300`）立即绑定会员 1001（points=300 边界命中）不绑 1002；`POST /api/member/tags/auto-refresh` 返回 `tags=1, matched=1, added=0, removed=0, failed=0`；规则收紧为 `points >= 1000` 后 1001 自动解绑，改 `or(points>=300, level=1)` 后 1001/1002 均命中；停用标签后自动绑定全部清理；非法规则（`{"and":[]}`）创建返回 40001。

## 自动化测试与 CI

- **测试用例（357 例，全部通过，无外部中间件依赖）**：

| 测试类 | 模块 | 数量 | 覆盖点 |
|---|---|---|---|
| `CalculateServiceTest` | `saas-marketing` | 16 | 8 步试算黄金链路（特价→满量→满减/满折→会员折扣→券→积分）、最低价优先、QTY 组合价/第 N 件/赠品、满赠、满减取最大与打平取高门槛、券门槛按满减后余额校验及各类 40905、可用券推荐排序、积分双重封顶、会员服务降级（degraded / 50301）、calcHash 不一致 40904、参数校验 |
| `ActivitySchemaValidatorTest` | `saas-marketing` | 10 | 61 类型 rule_json 校验：满减/满折/满赠、三类券模板与有效期、商品/满量/第 N 件、秒杀/拼团/充值/定向券/券包/积分商城、13 类发奖型触发事件与 rewards 项、未知类型与 P2 未开放玩法（40001）、小数位与负数校验 |
| `TradeStatsServiceTest` | `saas-trade` | 5 | 真实 H2 + Flyway + MyBatis-Plus：订单统计聚合（单量/已支付含后续退款/退款额/营销让利/客单价/状态/类型/近 7 日/门店 TOP）、ALL/BRAND/STORE/会员数据范围收敛与空范围、租户隔离 |
| `MemberEventRelayPublisherTest` | `saas-member` | 5 | 会员事件中继：无事务立即调用 marketing `rewards/dispatch`、事务内延迟到 `afterCommit` 调用、营销异常被吞不阻塞会员主流程、`LEVEL_UP` 不派发、`bizKey` 兜底生成 |
| `OrderServiceTest` | `saas-trade` | 11 | 真实 H2 + Mock 全部 Feign：成功下单落库（订单/明细/支付单）、幂等重放、幂等冲突 40902、库存不足逆序补偿（释放券+返积分+删占位单）、锁券后积分失败仅释放券、建支付单失败保留订单可重放补建、参数校验；内部只读订单摘要（状态/金额/明细、缺参 40001、不存在与跨租户 40401） |；部分退款/多次退款至退完（状态/累计已退/剩余可退/释放库存/追回调用）、校验与支付失败回滚、无会员不追回
| `DistributedLockTest` | `saas-framework` | 7 | 本地锁互斥/异常释放/过期；Redis 锁 SET NX PX+Lua 释放、未获取跳过、Redis 异常降级本地、释放失败吞掉 |
| `MarketingCacheTest` / `ProductCacheTest` / `RuleEffectiveRedisTest` | marketing / product / member | 5 / 4 / 4 | 两级缓存：未命中回源+写 Redis(JSON/TTL)、新实例读 Redis 反序列化(LocalDateTime/BigDecimal)+回填本地、按租户/门店失效、关闭 Redis 走本地、Redis 异常/坏 JSON 降级 |
| `MemberEventConsumerTest` / `MemberEventRelayPublisherTest` | marketing / member | 6 / 10 | MQ 发布：事务提交后发 MEMBER_EVENT、发送失败/异常降级同步 Feign、LEVEL_UP 不发；消费：订阅注册、反序列化 dispatch、缺省 bizKey、非法消息忽略、失败抛异常重试 |
| `RewardRevokeServiceTest` / `MemberGrowthChangeTest` | marketing / member | 6 / 3 | 退款追回：部分退款按累计比例增量追回积分/成长值、全额退完追回剩余、无奖励不追、会员失败只告警、参数校验；成长值扣减落库/流水/最低到 0/幂等/正数拒绝 |
| `CartServiceTest` | `saas-trade` | 5 | 购物车：加购合并与上限 99、列表实时算价/小计/合计/可售标记、下架与算价异常降级、改数量(0 删除)/删除/清空、租户隔离与参数校验 |
| `PayServiceTest` | `saas-pay` | 16 | 真实 H2 + Flyway + Mock trade/marketing Feign：建支付单自动 PT 单号与同 payNo 幂等/校验；渠道回调成功（INIT→SUCCESS + 通知 orderPaid + 回调日志）、重复回调幂等重推、金额不符 40903、失败回调及重复（FAILED_IDEMPOTENT）、已成功/已关闭再回调 40904、充值回调结算回填赠金/积分/余额/券；业务通知异常归一（40904 原样 / 50301）与回调重放自愈；关单（INIT→CLOSED/幂等/已支付原样/缺租户 40001）；退款默认全额、分次累计、超退 40001、未支付 40904、退款单落库 SUCCESS；查询数据范围（ALL/BRAND/STORE/会员越权 40301、跨租户 40401） |
| `MemberRuleServiceTest` | `saas-member` | 10 | 真实 H2 + Flyway + Mock 组织 Feign：DEFAULT < TENANT < BRAND < STORE 生效合并与无配置租户走 DEFAULT；Caffeine 缓存命中/写路径与 `invalidateTenant` 失效；upsert 版本递增 + 每次审计；门店覆盖 OVERRIDE 与 deleteRule RESET 回落；参数校验与多 item 事务原子性（部分非法整批回滚）；读/写访问控制（门店仅本店、品牌仅本品牌、TENANT 仅连锁管理员）；强制下发 TENANT/BRAND/STORE 清理下层覆盖（含 org 不可用 50301）；审计分页租户隔离与分页边界 |
| `TagAutoServiceTest` | `saas-member` | 8 | 真实 H2 + Flyway（不 Mock）：新建 AUTO 标签立即打标与重复执行幂等（边界值命中）；规则收紧移除失效 AUTO 绑定、放宽重新补绑；手工 MANUAL 绑定不被移除/不重复插入；and/or/not 组合规则；停用/改 MANUAL 只清 AUTO 绑定（重新启用自动补回）；AUTO 规则校验（空/坏 JSON/非对象/缺 op/未知字段/非法操作符/tag 非法操作符/in 非数组 → 40001）；租户刷新跳过存量空规则标签、非法规则计 failed 不阻断其它标签；多租户隔离与全量任务 |
| `CampaignServiceTest` | `saas-marketing` | 14 | 真实 H2 + Flyway + Mock 会员分群 Feign：精准营销活动创建/改名/分页仅认 `COUPON_DIRECTED`（非精准营销 40001、跨租户 40401、缺 segmentId/condition 40001、缺 couponActivityId 40001、券模板须本租户 COUPON）；圈人预览 `segmentId`/`ruleJson` 透传租户并回填人数，返回 null/空计数归 0，分群不存在 40401 → `{count:0, exists:false}`，BAD_REQUEST 透传、会员异常 50301；执行分批发券写 SENT 明细（批次号 `CMP{活动id}-时间戳`、券 CAMPAIGN 发放、明细指向首张实例、配额累加）；默认 `skipGranted=true` 已持券记 SKIPPED「已持有该券模板的券」且重复执行全跳过不增券；`skipGranted=false` 允许同模板多张；`qty=2` 一次发 2 张（发放日志 `#1/#2`）；配额耗尽/超每人限领/券模板未启用记 FAILED 不阻断其他会员；停用/过期 40908、缺 segmentId/缺 couponActivityId/券模板类型错误 40001、不存在 40401；分群拉取异常 50301/40401 不落数据；空分群全 0；分群满 100 人翻页共 103 人全部发券；执行明细分页倒序/状态筛选/size 收敛/租户隔离 |
| `OrgDataScopeApiTest` | `saas-org` | 9 | 真实 H2 + Flyway + MockMvc：ALL/BRAND/STORE/CUSTOM 数据范围收敛品牌与门店列表、BRAND 缺 brandId 返回空、STORE 仅分配门店、CUSTOM 多门店与空集合；门店详情跨租户/不存在 404、越权 403；brandId 精确 + keyword 匹配名称/编码；内部接口 `/internal/org/stores/{id}` 返回实体、缺失 404、列表支持 ids/brandId/全量且按 id 升序；缺网关头 401/40101 |
| `SystemAuthApiTest` | `saas-system` | 11 | 真实 H2 + Flyway + MockMvc（`saas.demo.init-passwords=false`）：登录鉴权聚合（租户+账号+角色：CHAIN_ADMIN→ALL、BRAND_ADMIN→BRAND+brandId、STORE_MANAGER→storeIds）；多角色取最高数据范围（STORE+CUSTOM→CUSTOM、再加 BRAND→BRAND 带品牌）、停用角色忽略、无角色默认 STORE、门店归属汇总；租户停用/不存在 40101、账号不存在/跨租户 40101、账号停用返回 status=0；resolveTenantId 去空格/停用仍解析/空归 0；touchLoginSuccess 只更新目标账号；用户分页租户隔离/倒序/关键字/尺寸收敛；配置取值租户优先于平台默认、缺失 40401；角色列表租户隔离、菜单只返回启用且按 parentId/sort 排序；用户接口不下发密码哈希；内部鉴权/租户解析/登录成功回写协议 |
| `ProductServiceTest` | `saas-product` | 7 | 真实 H2 + Flyway + Mock OrgFeignClient：分类树多级嵌套与排序、增改校验（空名/父不存在/跨租户/父为自己/缺失 404）、删除拦截子分类与在售商品；商品创建权限（仅 ALL/BRAND）、名称/价格/两位小数/分类归属/会员折扣标记校验、SKU 校验失败整单回滚、默认字段（单位/规格/加入会员折扣/createdBy）与 SKU 排序；更新与上下架（门店自建不可改、状态 0/1、跨租户 404）；分页默认只查 CHAIN、source 校验、关键字/分类/状态筛选、门店自建按数据范围收口；连锁商品下发（去重/幂等跳过/门店不存在与越权进失败明细/门店自建与停售与空参与超 500 拦截/新建行默认字段）；SKU 生命周期（重名/默认值/排序/更新重名/跨商品 404）；批量查价（门店覆盖价优先、SKU 最低有效价/指定 SKU/停售 SKU、商品停售/门店下架/未铺货/库存不足/跨租户原因、会员折扣标记、qty 边界与非法参数） |
| `StoreProductServiceTest` | `saas-product` | 7 | 真实 H2 + Flyway + Mock OrgFeignClient：门店商品列表字段与生效价来源（OVERRIDE/SUGGEST）、关键字/分类/状态筛选、上下架后缓存失效、数据范围与门店不存在；门店改价（override=true 覆盖生效价、false 保留售价但不参与计算、负价/空值/三位小数/未铺货/跨品牌）；门店上下架校验与自建商品（STORE 来源、自动铺货、默认售价、SKU 生效最低价、越权与校验失败回滚）；库存查询/设置（默认 SKU 0、负数/空值校验、未铺货 404）；库存预扣（扣减、任一不足整体回滚、未铺货失败项、参数校验、跨租户扣不到、缓存失效）；回补与核销（部分失败明细、回补累加、核销不动库存但校验参数）；组织服务查询异常归一（租户不符/Feign 404→40401、5xx/未知异常→50301、ALL/BRAND/STORE 访问校验、批量门店按租户过滤） |
| `StatsServiceTest` | `saas-marketing` | 4 | 真实 H2 + Flyway + MockMvc：券状态分布（UNUSED/LOCKED/USED/EXPIRED）、核销率 1 位小数、转赠次数累加、发放渠道分组按数量倒序/名称升序；近 7 日发放与核销趋势（窗口外 10 天前过期券计总数不计趋势；当日/前一日/3 天前计数）；发奖记录成功/失败计数、解析 rewards_json 累加 POINT/GROWTH、按事件类型分组排序、积分商城兑换次数/积分消耗/现金补差；空租户全 0 与 7 天空趋势；坏 JSON/缺 rewards 数组/null/空 bizType 容错；报表接口按网关租户上下文隔离、缺上下文 401/40101 |
| `AiActivityAssistantTest` | `saas-marketing` | 12 | 真实 H2 + Flyway + MockMvc（未配置 AI → 内置规则解析）：满100减20/明天开始/持续7天（`ORDER_FULL_REDUCE` + 时间窗）；满200打8.5折（本周日截止）；第二份半价/第三份减5元/买2件减10元/2件50元/满3件8折；充值满200送30、多档固定赠送、中文数字「充一百送二十」；下单每消费1元送2积分、满3单送50积分、满100元送20成长值；签到/新人/开卡/圣诞节日礼（triggerEvent + rewards）；支付满减/立减、全场8.5折长期有效（1 年）；满100减200 校验失败；秒杀等不支持类型明确引导；未识别示例；空/超长 40001；确认创建草稿/创建并启用/过期启用失败保留草稿；创建参数与规则校验 40001；MockMvc `/api/marketing/ai/activity/draft` + `/create` 与未登录 401/40101 |
| `AiActivityFallbackTest` | `saas-marketing` | 2 | 开启大模型但地址不可达（`saas.ai.enabled=true` + `127.0.0.1:1`）：活动草案接口降级内置规则（`source=RULE_FALLBACK` + 降级告警，仍可创建草稿）；营销 Agent 在未执行任何工具前整体降级内置多步规划（`source=AGENT_RULE_FALLBACK`，仍完成目标并产出轨迹） |
| `AiMarketingAgentTest` | `saas-marketing` | 7 | 真实 H2 + Flyway + MockMvc + Mock 会员分群 Feign（未配置 AI → 内置规则多步规划）：一句话创建并启用满减（轨迹 validate→create→enable→get，DB ENABLED）；未说启用仅建草稿（validate→create→get，DRAFT）；定向发券全链路（validate→create_segment→preview_segment→create COUPON 并启用→create COUPON_DIRECTED→enable→execute→query；验证建群参数 tenant/operator/level>=1、券模板 FIXED 100/20/限领1/30天、定向规则 segmentId/couponActivityId/qty/skipGranted、2 名会员各得 1 张 CAMPAIGN 券且明细 SENT 2、汇总与明细一致）；分群命中 0 人只建群不建券不建活动（含沉睡 30 天/无门槛 5 元券解析）；「等级2以上+满200打8.5折券+只创建草稿不要执行」（PERCENT 规则、模板 ENABLED、活动 DRAFT 无明细）；未识别/规则非法无副作用、空/超长目标 40001；MockMvc `/api/marketing/ai/agent/run` 与未登录 401/40101 |
| `SegmentInternalApiTest` | `saas-member` | 2 | 真实 H2 + Flyway + MockMvc：`POST /internal/member/segments` 创建分群并立即刷新快照（level>=1 命中 2 人、`member_count` 与 `mem_segment_member` 一致、`updated_by=9001`）、`POST /internal/member/segments/{id}/refresh` 手动刷新恢复 2 人；缺 tenantId/空名称/非法规则字段/空规则 40001、刷新不存在分群 40401 |
| `AiOrderAssistantTest` | `saas-product` | 10 | 真实 H2 + Flyway + Mock OrgFeignClient（未配置 AI → 内置规则推荐）：两人预算100 → 招牌牛肉面×2 + 本店限定酸梅汤×2 + 鲜肉小笼包×1 = 94.00（明细单价/小计/合计一致且≤预算、会员折扣理由）；不辣排除含辣菜并列出不辣可选；辣味优先香辣牛肉拌面；门店地址/电话/营业时间/问候 FAQ；四人饮品×4；纯小食；预算不足提示最便宜主食与建议预算；想吃饭按饭筛选且预算 40 恰好用完；空消息/缺 storeId/超长 40001、门店越权 40301、不存在 40401；空菜单门店提示；MockMvc `/api/product/ai/order-assistant` 与无上下文 401/40101 |
| `AiOrderAgentTest` | `saas-product` | 9 | 真实 H2 + Flyway + MockMvc + Mock 远端 Feign/LlmClient：规则推荐 2 步 94.00 且落库 `ai_agent_run`（agent_type=ORDER_SERVICE、goal、steps_json、success、step_count）；试算识别「2份招牌牛肉面 1杯本店限定酸梅汤」→ 66.00（2 项 3 件、会员折扣提示），未识别商品回落推荐；门店 FAQ 调用 get_store_info、问候仅思考步；会员 1001 资料/可用券（status=USABLE 透传、缺会员ID 不调工具并引导、请求体 memberId）；订单查询成功与不存在（工具失败如实说明）；LLM 模式 tool_calls→工具执行→tool 消息回填（含历史消息）→第二轮总结，推荐/试算结构化回填；LLM 失败无工具→AGENT_RULE_FALLBACK，已有工具后中断→AGENT_LLM 不重跑；参数与越权/不存在校验；MockMvc order-agent + runs 列表/详情 + 未登录 401 |
| `AiAgentRunLogTest` | `saas-marketing` | 4 | 真实 H2 + Flyway + MockMvc + Mock LlmClient：规则规划落库（MARKETING、goal、source、success、step_count、elapsed_ms、activity_ids、steps_json）并可查列表（steps 为空）/详情（steps 完整）；租户隔离（他租户详情 40401/列表 0）与未登录 401；LLM 工具循环落库（tool_calls 回放、tool 消息、活动落库 DRAFT、source=AGENT_LLM、轨迹含思考与 create_activity）；LLM 失败无副作用降级 AGENT_RULE_FALLBACK 落库；详情参数校验 40001/40401 |
| `MemberEventEntryTest` | `saas-member` | 14 | 真实 H2 + Flyway + Mock 组织/营销 Feign：开卡入口新手机号建会员并派发 `OPEN_CARD`（`CARD-{id}`，含品牌归属）；已存在会员开卡幂等返回并重发同一 bizKey（营销去重）、等级取当前等级；营销中继 dispatch 抛异常不影响开卡落库；入会入口带邀请码（去空格）绑定 `inviter_id` + 写 `mem_invite`，派发 `JOIN_MEMBER`（`JOIN-{id}`）与 `INVITE_REGISTER`（发给邀请人、`INVITE-{inviteeId}`、取邀请人等级）；不带邀请码仅发 `JOIN_MEMBER`；非法邀请码 40001 无副作用、自己邀请码 40001、已注册会员补入会仅绑定/仅发一次邀请奖励且重复入会不改绑；默认创建 `REGISTER`（`REG-{id}`）重复手机号 40001；`scene=open_card` 仅发开卡事件、`scene=JOIN_MEMBER` 绑定邀请人；未知 scene 40001、跨租户门店 40401；内部 register 支持 eventType 且重复手机号幂等；bizKey 规则 |
| `GroupBuyServiceTest` | `saas-trade` | 12 | 真实 H2 + Flyway + Mock 全部 Feign：开团落库（团 OPEN/joined=1 + 订单 GROUP_BUY + 明细 + 活动优惠 + 团长记录 + 建支付单）；活动类型/未启用/未开始/商品不在范围/超限购/快照不存在/营销异常校验；每人限购按非 CLOSED 订单累计与关闭释放；库存不足 40901 无副作用；建支付单失败回补库存不落库；无门店与活动 STORE 范围补全门店；参团名额条件更新（第 3 人置 SUCCESS）、重复参团 40904、满员/过期/FAILED 40910、过期团置 EXPIRED；参团库存/支付失败补偿（成员与 joined 不变）；团详情查询降级与跨租户 40401；过期任务只处理超时 OPEN 团 |
| `SeckillOrderServiceTest` | `saas-trade` | 8 | 真实 H2 + Flyway + Mock 全部 Feign：秒杀成功（营销预占秒杀库存 → 建支付单 → 落单 + 明细/活动明细/试算步骤、不占门店库存）；幂等重放不重复预占/建支付单、同 key 不同请求 40902、处理中 40909、订单类型不符 40902；参数与登录校验；预占失败透传 40901 / 未知异常与空响应 50301；建支付单失败回补秒杀库存（bizNo=orderNo/qty 一致）不落库；无门店跳过查价名称兜底；查价异常降级 |
| `AuthServiceTest` | `saas-auth` | 8 | Mockito 隔离 Feign：登录成功返回令牌与租户/角色/门店上下文并写登录日志（success=1、ip/ua 透传）；密码错误 / 账号不存在（租户码解析 tenantId、userId=0）/ 账号服务异常（租户解析失败归 0）写失败日志 reason=账号或密码错误；账号停用写 reason=账号已停用；审计写入失败与 touch 登录时间失败不影响登录；租户码/用户名裁剪 |
| `OperLogGlobalFilterTest` | `saas-gateway` | 8 | 网关操作日志：写请求负载完整断言（租户/用户/模块/动作 `POST /trade/orders/...`/方法/URI 含 query/状态码/耗时/TraceId/XFF 首跳 IP）；缺省头归 0、traceId 透传 null（infra 落库为空串）、回环 IP 归一 127.0.0.1；未设状态码记 0；根路径回退 gateway 模块；超长 action/IP 截断；GET/HEAD/OPTIONS 与登录、支付模拟回调、actuator、internal 路径跳过；上报异常吞掉；顺序 HIGHEST_PRECEDENCE+110 |
| `OperLogBodyAuditTest` | `saas-gateway` | 12 | 网关操作日志字段级审计（请求体脱敏摘要）：JSON 递归脱敏（password/oldPwd/accessToken/refreshToken/secret/sign/verifyCode → `***`，手机号 `138****8000`，18 位证件 `330******34`，非标准银行卡 `***`）；超长字符串（>100）与数组（>10 项）截断并标注；null/布尔/数字/普通字符串保留；非法 JSON 与纯文本不泄露原文只记字节数；表单 `application/x-www-form-urlencoded` 按字段脱敏；图片等二进制与 content-length > 8KB 不读原文只记大小；无 content-length 超 8KB 按实际字节兜底；摘要截断 1024 且下游请求体原样回放；DELETE/空体保持 `METHOD uri` 原格式；脱敏回退规则（非 11 位号码、末位 X 证件号、过短/空值） |
| `AuditLogApiTest` | `saas-infra` | 7 | 真实 H2 + Flyway + MockMvc：登录/操作日志内部写入接口字段按列宽截断（64/256/32/8/1024）、null 默认值、IPv6 回环归一 127.0.0.1；查询仅返回本租户、按 id 倒序，module 精确 / method 忽略大小写 / uri 模糊 / username 模糊 / success 筛选；无 `X-User-Id`/`X-Tenant-Id` 返回 401/40101 |
| `RedeemCodeServiceTest` | `saas-trade` | 11 | 真实 H2 + Flyway + Mock orgLookup：生成必填校验 40001、RC 前缀 12 位码落库 UNUSED 与字段完整、同 tenant+bizType+bizNo 幂等仅一条、跨租户同 bizNo 独立生成；核销 UNUSED→USED 写核销门店/人/时间并校验门店范围、重复核销 40904 保留首次核销人与门店、不存在/跨租户 40401、过期置 EXPIRED 报 40904 不写核销人、空码 40001、门店越权 40301 保持 UNUSED、不传门店跳过范围校验且 code 去空格 |
| `CouponServiceTest` | `saas-marketing` | 18 | 真实 H2 + Flyway + Mock 会员 Feign：券模板创建/规则校验 40001/启停/非 COUPON 编辑 40401/跨租户；发券成功（CP 23 位码、UNUSED 全字段、发券日志、配额 +1）；同 bizNo 幂等 skipped 原码；未启用/未到时间窗 40908、配额耗尽 40905、每人限领 40911；FIXED/PERCENT 有效期与折扣口径；批量发券成功/跳过/失败汇总、all 走会员服务与异常 50301；grantQty 追加 `#1/#2` 且重放跳过；券包按条 qty 发放与重放全跳过、未启用/非券包拒绝；锁券→释放→核销状态机（同单幂等、跨会员/占单/未锁核销/已核销释放 40905+40904、ttl 不越券有效期）；必填 40001/券不存在与跨租户 40401/已过期 40905；转赠仅一次并写日志、不可转自己/锁定券/接收人不存在；过期任务（UNUSED 过期、锁定超时回退 UNUSED/EXPIRED）；可用性（TENANT/STORE 范围、状态、时间窗）与 FIXED/PERCENT 抵扣封顶；实例分页租户隔离与会员/活动/状态筛选、memberUnusedCoupons |
| `RewardServiceTest` | `saas-marketing` | 14 | 真实 H2 + Flyway + Mock 会员/组织 Feign：dispatch 必填 40001、memberId 空/0 未处理；REGISTER 按 rewards 顺序发券(qty)/积分/成长并写 SUCCESS 记录与 bizNo 序号、券发放日志 `-A{id}-1#n`；同 bizKey 重放幂等；默认 oncePerMember 每人一次（新 bizKey 跳过、其他会员可发）、关闭后不同 bizKey 可重复；ORDER_REWARD 按实付向下取整发积分/成长、重放 orderRewardApplied=true 不重发；FULL_AMOUNT 门槛与空金额、FULL_TIMES 累计次数；部分失败保留已发券落 FAILED、retry 补发且券幂等跳过；SUCCESS 重试不重发、跨租户/不存在 40401；数据范围（门店反查品牌命中 TENANT+BRAND、组织异常降级仅 TENANT、跨租户活动不触发）；DRAFT/过期活动不派发；OPEN_CARD/JOIN_MEMBER 事件映射；奖励记录分页租户隔离/会员/活动/状态筛选 |

- **运行方式**：
  - 全量：`mvn test`（约 140s，各 Spring 测试类使用独立内存库；报告在各模块 `target/surefire-reports/`）。
  - 单模块：`mvn -pl saas-marketing -am test` / `mvn -pl saas-trade -am test` / `mvn -pl saas-pay -am test` / `mvn -pl saas-member -am test` / `mvn -pl saas-auth -am test` / `mvn -pl saas-gateway -am test` / `mvn -pl saas-infra -am test` / `mvn -pl saas-org -am test` / `mvn -pl saas-system -am test` / `mvn -pl saas-product -am test`。
  - 测试使用独立内存库（`saas_trade_stats_test` / `saas_trade_order_test` / `saas_trade_groupbuy_test` / `saas_trade_seckill_test` / `saas_pay_test` / `saas_member_rule_test` / `saas_member_tag_auto_test` / `saas_trade_redeem_test` / `saas_infra_audit_test` / `saas_marketing_coupon_test` / `saas_marketing_reward_test` / `saas_marketing_campaign_test` / `saas_marketing_stats_test` / `saas_member_event_entry_test` / `saas_org_test` / `saas_system_test` / `saas_product_service_test` / `saas_product_store_test` / `saas_marketing_ai_test` / `saas_marketing_ai_fallback_test` / `saas_product_ai_test` / `saas_marketing_agent_test` / `saas_member_segment_internal_test`），不影响本地运行中的 H2 数据；`saas.trade.close-expired-enabled=false` 关闭定时任务。
- **CI**：`.github/workflows/ci.yml` 在 push / PR 到 `main` 时触发两个任务：后端 `mvn -B test`（Temurin JDK 8 + Maven 缓存，上传 surefire 报告）；前端 `npm ci && npm run build`（Node 20，含 `vue-tsc` 类型检查）。

## 约定（详见 `docs/12-工程约束清单.md`）

- 营销配置统一落 `mkt_activity` 一张表，`activity_type` 区分（60 玩法 + `COUPON` 券模板，共 61 个取值）；禁止为单个玩法新增配置表。
- 跨服务只走 Feign，禁止跨库 JOIN；`tenant_id` 永不从请求体取，一律来自 `UserContext`。
- 金额 `BigDecimal` 两位小数（出参统一序列化为字符串如 `"28.00"`）；时间 `LocalDateTime`（`yyyy-MM-dd HH:mm:ss`，`Asia/Shanghai`）；统一返回 `R<T>`。
- 内部接口路径 `/internal/**`，网关不转发；后续补内部令牌校验。
- 会员规则 7 个 key：`MEMBER.DISCOUNT` `POINT.EARN_PER_YUAN` `POINT.MAX_DEDUCT_RATE` `POINT.DEDUCT_PER_POINT` `POINT.EXPIRE_DAYS` `GROWTH.PER_YUAN` `SIGN_IN.POINTS`；`DEFAULT < TENANT < BRAND < STORE` 稀疏覆盖。
