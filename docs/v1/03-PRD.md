# 文档 03 · PRD（产品需求文档）

> 版本：v1.0（2026-12-15）｜ 第 1 轮·需求层 ｜ 前置：文档 01、02 ｜ 衔接：文档 04/05（功能清单/流程）、文档 08/09（规格书/系统设计）

## 1. 产品目标与衡量指标

| 目标 | 指标 |
|---|---|
| 总部标准可下发、不冲掉门店定制 | 未覆盖门店跟随默认变更 ≤ 3s；覆盖门店不受影响；强制下发留审计 |
| 高峰读多写少稳定 | 峰值 5000 QPS（读 4500 / 写 500），读 P99 ≤ 50ms（缓存命中），下单 P99 ≤ 200ms，成功率 ≥ 99.9% |
| 交易算得对、不重复 | 同幂等 token 只出 1 单；库存不超卖；支付回调重放不重复入账；试算与落单金额一致 |
| 数据按组织隔离 | 品牌管理员看不到其他品牌、店长看不到别店；越权返回 403 |

## 2. 角色、权限点与数据范围

### 2.1 数据范围（从 JWT 声明取，不信任请求参数）

| 角色 | 范围 | 校验规则 |
|---|---|---|
| `CHAIN_ADMIN` | 整个租户 | 目标 `tenant_id` 必须等于令牌 `tid` |
| `BRAND_ADMIN` | 本品牌 | 目标品牌 `brand_id` 必须等于令牌 `bid`；门店必须 `brand_id=bid` |
| `STORE_MANAGER` | 本门店 | 目标门店 `store_id` 必须等于令牌 `sid` |

> 所有业务 SQL 的 `tenant_id` 一律由服务端从令牌注入；请求体中出现的 `tenantId` 直接忽略。

### 2.2 权限点矩阵

| 权限点 | 说明 | CHAIN_ADMIN | BRAND_ADMIN | STORE_MANAGER |
|---|---|---|---|---|
| `org:read` | 查看品牌/门店、门店切换 | ✓ | ✓（本品牌） | ✓（本店） |
| `org:write` | 新建/编辑品牌、门店 | ✓ | ✗ | ✗ |
| `member_rule:read` | 查看生效会员规则（含来源） | ✓ | ✓ | ✓ |
| `member_rule:default:write` | 设连锁默认（TENANT）/ 品牌默认（BRAND） | ✓ | ✓（仅 BRAND 本品牌） | ✗ |
| `member_rule:store:write` | 门店覆盖、重置、强制下发 | ✓ | ✓（本品牌门店） | ✓（仅本店，无强制下发/无品牌默认） |
| `product:chain:write` | 连锁商品主数据、下发 | ✓ | ✗ | ✗ |
| `product:store:write` | 门店改价/恢复跟随、上下架、设库存、自建商品 | ✓ | ✓（本品牌门店） | ✓（本店） |
| `order:read` / `order:write` | 查订单 / 下单、取消 | ✓ | ✓ | ✓ |
| `marketing:write` | 满减活动、券模板 | ✓ | ✓（BRAND/STORE 层） | ✓（仅本店 STORE 层，不发连锁/品牌层） |
| `coupon:grant` | 向会员发券 | ✓ | ✓（范围内） | ✓（本店范围模板） |
| `member:read` | 会员列表/详情 | ✓ | ✓ | ✓ |

> 强制下发（force push）仅 `CHAIN_ADMIN` 可执行（`member_rule:store:write` 中的最高动作，接口二次校验角色）。

## 3. 功能模块需求

### 3.1 组织与登录

- 登录：账号 + 密码（BCrypt 存储）→ 返回 `accessToken`（JWT HS256，30 分钟）+ `refreshToken`（随机串，Redis 存 `{t:tid}:rt:{userId}:{jti}`，7 天，旋转刷新）；登出删除刷新令牌。
- JWT 声明：`uid, tid, role, bid(可空), sid(可空), exp`。
- 品牌/门店：列表、详情、新建、编辑（仅 `CHAIN_ADMIN`）。门店字段：编码、名称、所属品牌、状态（1 启用 / 0 停用）。
- 单店模式：`tenant.mode=SINGLE` 时自动初始化 1 个品牌、1 家门店；前端隐藏品牌/门店管理入口。
- 后台初始化数据（种子 SQL，见文档 08）：1 个连锁租户「味多多餐饮」（2 品牌：味多多面馆、味多多烧烤；品牌 1 下 2 店 A/B，品牌 2 下 1 店 C）、1 个单店租户「陈记小馆」（1 品牌 1 店）、3 个账号、若干演示会员与商品。

### 3.2 会员规则（核心）

**6 个配置项（`rule_key` 固定枚举，写入前按类型校验）**

| rule_key | 含义 | 取值规则 | 系统默认 |
|---|---|---|---|
| `LEVEL.UPGRADE_GROWTH` | 每升 1 级所需成长值；等级 `tierNo = min(floor(growth / 值) + 1, 10)` | 整数 100 ~ 100000 | 1000 |
| `POINT.RATE` | 每 1 元实付获得积分 | 数字 0 ~ 100（可 2 位小数） | 1 |
| `POINT.DEDUCT_RATE` | 多少积分抵 1 元 | 整数 1 ~ 10000 | 100 |
| `POINT.MAX_DEDUCT_RATIO` | 积分最多抵扣订单金额比例 | 小数 0 ~ 1（不含 0） | 0.5 |
| `MEMBER.DISCOUNT` | 会员商品折扣（1 = 不打折） | 小数 0.50 ~ 1.00 | 1.00 |
| `ORDER.CANCEL_TIMEOUT_MINUTES` | 未支付订单超时分钟数 | 整数 1 ~ 120 | 15 |

**继承与覆盖语义**

- 生效值解析顺序：`STORE（本店）> BRAND（本品牌）> TENANT（本连锁）> 系统默认`，**按 rule_key 逐项**首次命中。
- 查看生效规则 `GET /api/stores/{storeId}/member-rules` 返回 `{ rules: { "MEMBER.DISCOUNT": { "value": "0.90", "source": "STORE" }, ... } }`，`source ∈ STORE｜BRAND｜TENANT｜DEFAULT`。
- 门店覆盖：写 `STORE` 层一条（同 key 已存在则更新）；仅影响本店。
- 撤销覆盖：删除 `STORE` 层该 key；生效值自动回落到上层。
- 连锁/品牌修改默认：只改 `TENANT`/`BRAND` 层；**不动任何 STORE 层行**；未覆盖门店自动跟随。
- 强制下发：入参 `targetScope`（`TENANT` 或 `BRAND`）+ `ruleKey` + `value`；服务端在一个事务里：① 删除该范围全部门店对 `ruleKey` 的 STORE 覆盖行 ② 写目标层默认值（值相同也写/不写均可，审计必写 `FORCE_PUSH`，记录 `removedStoreOverrides` 数量）③ 提交后广播范围失效（TENANT 整租户 / BRAND 本品牌门店）。
- 每次变更写审计 `t_member_rule_audit`：`tenant_id, scope_type, scope_id, rule_key, action(SET_DEFAULT|OVERRIDE|RESET|FORCE_PUSH), old_value, new_value, operator, created_at`。
- 值没变化的写入视为幂等，不写审计、不广播（FORCE_PUSH 的删除动作除外，删除数 > 0 也广播）。
- 缓存：生效规则整份缓存，键 `{t:<tenantId>}:mcfg:<storeId>`；本地 Caffeine TTL 10min，Redis TTL 30min；失效靠事件（见 3.7）。

### 3.3 商品中心（核心）

**连锁商品主数据 `product`（`source=CHAIN`）**

| 字段 | 规则 |
|---|---|
| 名称 | 1 ~ 128 字符，必填 |
| 规格 | 0 ~ 64 字符（如「500g/份」） |
| 单位 | 默认「份」 |
| 分类 | `category_id`，0 = 未分类（分类管理 P1） |
| 建议价 | 0 ~ 99999.99，2 位小数；**未改价门店的生效售价** |
| 状态 | 1 在售 / 0 停售（停售后所有门店不可售、下单报错） |

**铺货 `product_store`**

| 字段 | 规则 |
|---|---|
| 状态 | 1 上架 / 0 下架（门店维度；仅影响本店） |
| 门店售价 | 门店改过价时生效 |
| 是否改价 `price_override` | 0 = 跟随建议价（生效售价 = 商品建议价）；1 = 用门店售价 |
| 库存 `stock` | 整数 ≥ 0；门店设置库存时同步写 Redis |

**操作与规则**

- **下发**：`POST /api/products/{productId}/publish`，`{ storeIds: [...] }`；仅 `CHAIN` 商品、仅本租户门店。已存在铺货行则不重复插入（幂等）；已存在但下架则重新上架。新铺货行：`sale_price=建议价, price_override=0, status=1, stock=0`。每个门店触发商品列表缓存失效。
- **连锁改主数据**：`PUT /api/products/{productId}`，可改名称/规格/单位/分类/建议价/状态。名称等一经修改，所有铺货门店读时 join 自动生效；建议价变化只影响 `price_override=0` 的门店。
- **门店改价**：`PUT /api/stores/{storeId}/products/{productId}/price`，`{ price }` → `price_override=1, sale_price=price`；价格 ≥ 0。
- **恢复跟随**：同接口 `{ price: null }` → `price_override=0`。
- **门店上下架**：`PUT .../status`，`{ status: 0|1 }`。上架时若主数据已停售，返回明确错误。
- **门店设库存**：`PUT .../stock`，`{ stock }`（≥0）→ 写 DB + `SET {t:tid}:stock:{storeId}:{productId}`。
- **门店自建商品**：`POST /api/stores/{storeId}/products`，`{ name, spec, unit?, categoryId?, price, stock }`。创建 `product(source=STORE, store_id=storeId, suggest_price=price, status=1)` + 一条 `product_store(sale_price=price, price_override=0, status=1, stock)`。自建商品 **不可下发、不出现在连锁商品列表**；仅本店可见可售；改价/上下架按门店商品操作。
- **门店在售列表**：`GET /api/stores/{storeId}/products` 只返回 `ps.status=1 AND p.status=1`，字段：`productId, name, spec, unit, categoryId, source, salePrice（生效价）, suggestPrice, priceOverride, stock`；按 `categoryId, productId` 排序。结果缓存键 `{t:<tenantId>}:plist:<storeId>`。
- **删除**：不做物理删除；连锁商品用停售，门店商品用下架。

### 3.4 会员与积分

- 会员 `member`：`tenant_id, brand_id(0=租户通用), phone, nickname, tier_no, growth, points, balance`（`balance` 预留，首期不启用储值）。首期会员由种子数据 + 后台「新增会员」创建（手机号租户内唯一，演示号段 `1380000xxxx`）。
- 积分 / 成长值只通过**支付成功**与**下单抵扣**变动；任何变动有原因字段入流水表 `t_member_point_log`（P1，首期 P0 可仅落 member 字段 + 订单快照）。
- 等级重算：在支付成功事务内 `tier_no = min(floor(growth / LEVEL.UPGRADE_GROWTH) + 1, 10)`。

### 3.5 交易订单

**下单**：`POST /api/stores/{storeId}/orders`，请求头 `Idempotency-Key: <uuid>`（必填，长度 8~64，租户内唯一）；请求体：

```json
{ "memberId": 1001, "items": [ { "productId": 2001, "qty": 2 } ], "couponInstanceId": 3005, "usePoints": true, "remark": "" }
```

- `memberId` 可空（散客）：无会员折扣、无积分抵扣与积分入账；`couponInstanceId` 需要会员；`items` 至少 1 行，`qty` 1~999。
- 金额计算顺序（全部 `BigDecimal`，单位元，`scale=2, HALF_UP`；具体公式见文档 05）：

  1. **商品小计** `itemAmount = Σ 生效售价 × qty`
  2. **会员折扣** `memberSubtotal = Σ round(生效售价 × MEMBER.DISCOUNT, 2) × qty`；`memberDiscountAmount = itemAmount − memberSubtotal`
  3. **满减** 取本店适用（TENANT/BRAND/STORE 范围）、有效期内、门槛 ≤ `memberSubtotal`、减免最大的 1 个活动；`promoAmount = min(reduce, memberSubtotal)`
  4. **优惠券** 会员自选 1 张：校验归属/UNUSED/在有效期/适用本店/门槛 ≤ `memberSubtotal − promoAmount`；`couponAmount = min(面额, 上一步余额)`
  5. **积分抵扣** 仅 `usePoints=true` 且会员有积分：`maxPoints = floor(余额 × MAX_DEDUCT_RATIO × DEDUCT_RATE)`；`deductPoints = min(会员积分, maxPoints)`；`pointsDeductAmount = floor(deductPoints / DEDUCT_RATE × 100) / 100`
  6. **应付** `payableAmount = max(会员折后 − 满减 − 券 − 积分抵扣, 0)`

- **下单持久化（单事务）**：插入订单 `t_order`（含各项金额、`rule_snapshot` 规则快照、`cancel_timeout_minutes` 快照、`idempotent_token`、`pay_no`）+ 明细 `t_order_item`（商品名/规格/单价快照）+ 优惠券 `UNUSED→LOCKED`（条件更新）+ 积分扣减（`UPDATE ... SET points = points - ? WHERE id=? AND points >= ?`）。任一失败整体回滚，并补偿 Redis 预扣库存。
- **库存预扣（Redis Lua）**：对订单全部明细先校验后扣减（全成功或全不扣）；键不存在时先从 DB `product_store.stock` 初始化再扣；不足返回业务码 `40901 库存不足`。
- **幂等**：先 `SET {t:tid}:idem:{token} NX EX 86400` 占位（值为 `orderNo`）；重复请求轮询/等待 1 次后按 `uk_order_idem(tenant_id, idempotent_token)` 查已有订单返回同一结果；不同请求体复用同 token 返回 `40902 幂等键冲突`。
- **支付方式**：下单同时生成 `t_payment(pay_no, channel=MOCK, status=INIT)`，订单响应返回 `payNo`。
- **模拟支付回调**：`POST /api/mock-pay/notify`，`{ payNo, amount, result: "SUCCESS"|"FAIL" }`（无鉴权，模拟渠道网关；仅允许回调本租户 INIT 支付单）。`SUCCESS` 时单事务：支付单 `INIT→SUCCESS`（条件更新，已成功直接返回成功 = 幂等）→ 订单 `PENDING_PAYMENT→PAID`（条件更新）→ 校验金额一致（不一致 `40903 支付金额不符`，支付单保持 INIT）→ 优惠券 `LOCKED→USED` → 会员：`points += floor(实付 × POINT.RATE)`、`growth += floor(实付)`、重算 `tier_no`、订单写 `points_earned / growth_earned / paid_at` → 异步扣减 DB 库存（条件更新 `stock >= qty`，失败打告警日志）。`FAIL` 仅把支付单置 `FAILED`，订单保持待支付，可重新发起支付（生成新 `payNo`）。
- **取消**：`POST /api/orders/{orderNo}/cancel`，仅 `PENDING_PAYMENT` → `CANCELLED`；释放：Redis 库存回补、优惠券 `LOCKED→UNUSED`（清 `used_order_id`）、积分退回、支付单 `INIT→CLOSED`。
- **超时关单**：定时任务每 30 秒扫 `status=PENDING_PAYMENT AND created_at < now − cancel_timeout_minutes` → `CLOSED_TIMEOUT`，释放逻辑同上；使用 DB 条件更新抢占，幂等可重入。
- **订单查询**：列表（按门店/状态/时间筛选，分页）+ 详情（含明细、支付单、金额拆分）。

**订单状态机**

| 状态 | 说明 | 允许迁移 |
|---|---|---|
| `PENDING_PAYMENT` | 待支付（初始） | → `PAID`（支付成功）；→ `CANCELLED`（主动取消）；→ `CLOSED_TIMEOUT`（超时） |
| `PAID` | 已支付（终态，首期无退款） | 无 |
| `CANCELLED` | 已取消（终态） | 无 |
| `CLOSED_TIMEOUT` | 超时关闭（终态） | 无 |

### 3.6 营销（满减 + 优惠券）

- **满减活动** `t_promotion_activity`：`name, scope_type(TENANT|BRAND|STORE), scope_id, threshold_amount, reduce_amount(0 < reduce ≤ threshold), start_time, end_time, status`。可操作范围随角色：连锁管理员任意层；品牌管理员 `BRAND=本品牌` 或 `STORE=本品牌门店`；店长仅 `STORE=本店`。下单时从 TENANT/BRAND/STORE 三层候选中自动取满足条件且 `reduce_amount` 最大的一条，**不叠加多条满减**。
- **优惠券模板** `t_coupon_template`：`name, threshold_amount, discount_amount(>0), valid_from, valid_to, total_qty(0=不限), per_member_limit(默认 1), scope_type, scope_id, status`。仅满减券一种类型（`type=FULL_REDUCTION` 预留列）。
- **发券** `POST /api/coupons/grant`：`{ templateId, memberIds: [...] }`；校验模板在范围内、总量/每人限领、会员属同租户。每张生成 `t_coupon_instance` 快照模板范围与有效期，初始 `UNUSED`。发券记录可查。
- **券实例状态机**：`UNUSED`（初始）→ `LOCKED`（下单占用，写 `used_order_id`）→ `USED`（支付成功）；`LOCKED` → `UNUSED`（取消/超时释放，清 `used_order_id`）；`UNUSED` → `EXPIRED`（到期，读取时惰性判断 + 定时任务置位）。
- **叠加规则**：会员折扣（全单）→ 1 个满减 → 1 张券 → 积分抵扣；券不可叠加多张；券不找零、不抵现。
- **退券**：订单取消/超时释放券回 `UNUSED`；过期后不恢复。

### 3.7 缓存与变更失效（横切需求）

- 生效配置类读取一律走 `ConfigCache`：本地 Caffeine（max 20000，TTL 10min）→ Redis（TTL 30min）→ 回源 DB 并回填两级。
- 失效键：`{t:<tenantId>}:mcfg:<storeId>`（会员规则）、`{t:<tenantId>}:plist:<storeId>`（门店在售商品）。
- 写路径（必须）：DB 事务提交后（`afterCommit`）发布 `ConfigChangedEvent{type, tenantId, brandId, storeId}`；本实例清本地 + Redis；同时发 RocketMQ topic `CFG_CHANGED`，**各实例独立消费组**收到后清自己本地缓存与 Redis。范围：STORE → 清该店两类键；BRAND → 清本品牌所有门店键；TENANT → 按 Redis `SCAN {t:tid}:*` 清租户下所有键。Redis 不可用降级只清本地 + 依赖 TTL；MQ 不可用依赖 Redis 删除 + TTL。
- 兜底：TTL 保证最长 10 分钟（本地）/30 分钟（Redis）一致；正常 < 500ms、验收 ≤ 3s。

### 3.8 后台页面清单（轻量，10 页）

| # | 页面 | 角色 | 关键内容 |
|---|---|---|---|
| 1 | 登录 `/login` | 全部 | 账号密码、演示账号提示 |
| 2 | 概览 `/dashboard` | 全部 | 今日订单数/实收、门店数、待处理提醒（演示数据） |
| 3 | 门店管理 `/stores` | 连锁/品牌 | 门店列表与状态；编辑、新建（连锁管理员） |
| 4 | 品牌管理 `/brands` | 连锁 | 品牌列表、新建/编辑 |
| 5 | 会员规则 `/member-rules` | 全部 | 门店上下文切换；6 项生效值 + 来源角标；覆盖/重置/设默认/强制下发；说明文案 |
| 6 | 连锁商品 `/products` | 连锁 | 商品列表、新建/编辑、选择门店下发 |
| 7 | 门店商品 `/stores/:id/products` | 全部（在范围内） | 在售列表（含自建标记）、改价/恢复跟随、上下架、设库存、自建商品 |
| 8 | 会员管理 `/members` | 全部 | 会员列表/详情（等级、积分、成长值）、发券入口（P1 新增会员） |
| 9 | 订单管理 `/orders` | 全部 | 订单列表（状态筛选）、详情（金额拆分、支付单、明细） |
| 10 | 营销中心 `/marketing` | 全部（在范围内） | 满减活动列表/新建；券模板列表/新建；发券记录 |

前端不写业务计算逻辑（金额一律以后端试算/订单为准）；**会员规则页必须直观展示"来源"**，这是演示重点。

## 4. 接口清单（概要，完整 OpenAPI 在文档 08 施工层）

| 模块 | 方法与路径（前缀 `/api`） |
|---|---|
| 认证 | `POST /auth/login`、`POST /auth/refresh`、`POST /auth/logout`、`GET /auth/me` |
| 组织 | `GET /brands`、`POST /brands`、`PUT /brands/{id}`、`GET /stores`、`POST /stores`、`PUT /stores/{id}` |
| 会员规则 | `GET /stores/{storeId}/member-rules`、`PUT /stores/{storeId}/member-rules/{ruleKey}`、`DELETE /stores/{storeId}/member-rules/{ruleKey}`、`PUT /tenants/{tenantId}/member-rules/{ruleKey}`、`PUT /tenants/{tenantId}/brands/{brandId}/member-rules/{ruleKey}`、`POST /tenants/{tenantId}/member-rules/force-push`、`GET /tenants/{tenantId}/member-rule-audits` |
| 商品 | `GET /products`、`POST /products`、`PUT /products/{id}`、`POST /products/{id}/publish`、`GET /stores/{storeId}/products`、`POST /stores/{storeId}/products`、`PUT /stores/{storeId}/products/{productId}/price`、`PUT /stores/{storeId}/products/{productId}/status`、`PUT /stores/{storeId}/products/{productId}/stock` |
| 会员 | `GET /members`、`GET /members/{id}`、`POST /members`（P1） |
| 订单 | `POST /stores/{storeId}/orders`、`GET /stores/{storeId}/orders`、`GET /orders/{orderNo}`、`POST /orders/{orderNo}/cancel` |
| 支付（模拟） | `POST /mock-pay/notify` |
| 营销 | `GET/POST/PUT /promotion-activities`、`GET/POST/PUT /coupon-templates`、`POST /coupons/grant`、`GET /coupons/instances` |

统一响应体：`{ "code": 0, "message": "OK", "data": ..., "traceId": "..." }`；错误码表见文档 08。

## 5. 全局业务约束

- 金额一律 `DECIMAL(10,2)` / `BigDecimal`，禁止 double；时间 `Asia/Shanghai`，接口 ISO-8601（`2026-12-15T22:00:00+08:00`）。
- 所有列表默认分页 `page`（从 1 起）+ `pageSize`（默认 20，最大 100）；排序固定，避免分页抖动。
- 审计/流水只增不改；订单金额字段落库后不可改（除状态与支付结果字段）。
- 停用的品牌/门店不可登录/不可下单；所有写接口按角色二次鉴权。

## 6. 非功能需求（与文档 02 一致）

- 峰值 5000 QPS（读 4500 / 写 500）；读缓存命中 P99 ≤ 50ms、下单 P99 ≤ 200ms；可用性目标 99.95%。
- 接口限流（按账号 + 租户维度，Sentinel 或自研令牌桶）；统一异常处理不暴露堆栈；日志脱敏（手机号中间 4 位打码、不打印密码/令牌）。
- `/health`（存活）、`/ready`（就绪：DB/Redis 可用）。

## 7. 明确不做

顾客端点餐与会员中心、真实支付/退款/储值、外卖配送、供应链、财务对账、发票、分库分表实装、多语言、等保测评落地。

## 8. 验收标准（摘要，完整见文档 11）

1. 第 3.2 / 3.3 节所有规则：单测覆盖继承/覆盖/重置/强制下发/缓存失效。
2. 下单金额四步与状态机：集成测试覆盖成功、库存不足、幂等重放、支付回调重放、取消、超时。
3. 压测：本地单实例读 ≥ 1500 QPS 且 P99 ≤ 50ms；云上拓扑文档说明 6 实例支撑 5000 QPS 的推算与实测口径。
4. 越权用例：品牌管理员访问别品牌门店、店长覆盖别店规则 → 403。
5. 演示剧本（文档 01 第 8 节）6 步全部手工可复现。
