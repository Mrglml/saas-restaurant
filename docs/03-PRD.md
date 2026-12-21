# 文档 03 · 产品需求文档（PRD）

> 版本：v2.0（2026-12-15）｜ 所属：第 1 轮·需求层 ｜ 真源枚举与字段：文档 08 ｜ 流程：文档 05

## 1. 产品结构

```
食刻云（商家运营后台 + 10 个微服务）
├─ 系统管理：租户、账号、角色/权限点/数据范围、菜单、字典、参数、日志、定时任务、触达记录
├─ 组织：品牌、门店
├─ 会员：会员档案、等级表、成长/积分/储值、标签、分群统计、签到、会员规则（继承覆盖）
├─ 商品：分类、菜品/规格、铺货/改价/上下架/自建、库存
├─ 交易：下单（试算→预占→落单）、订单、取消/超时、评价、拼团组队、核销码
├─ 支付：支付单、模拟支付/回调、模拟退款、通知日志
└─ 营销：全部配置落一张活动表 mkt_activity（type 区分：券模板 COUPON + 6 大类 60 玩法），实例/发券/发放/兑换为结果表；
         秒杀、拼团、积分商城、充值优惠
```

## 2. 权限模型（RBAC + 数据范围）

### 2.1 权限点命名

`<模块>:<资源>:<动作>`，例如：`org:store:read`、`member:rule:write`、`product:product:write`、`marketing:activity:write`、`marketing:coupon:grant`、`trade:order:read`、`system:user:write`。`*` 表示全部。菜单表 `sys_menu` 同时挂权限点（`type=MENU/BUTTON`）。

### 2.2 数据范围 `data_scope`

| 值 | 含义 | 过滤方式 |
|---|---|---|
| `ALL` | 本租户全部 | `tenant_id = ?` |
| `BRAND` | 账号所属 `brand_id` 下的门店 | `brand_id = ?` 或 `store_id IN (brand 门店)` |
| `STORE` | 账号 `sys_user_store` 关联门店（店长=1 家，可多店） | `store_id IN (storeIds)` |
| `CUSTOM` | 角色配置的指定门店集合 `sys_role_store` | 同上 |

### 2.3 内置预设角色（随租户初始化）

| 角色 | 权限点 | 数据范围 |
|---|---|---|
| `CHAIN_ADMIN` | `*` | `ALL` |
| `BRAND_ADMIN` | 除 `system:*`、`org:brand:write` 外的读写 | `BRAND` |
| `STORE_MANAGER` | 会员规则覆盖/商品改价/自建/本店活动/发券/订单/会员只读 | `STORE` |

> 所有服务收到请求后由 `saas-framework` 重建 `UserContext{userId, tenantId, roleCodes, brandId, storeIds, dataScope}`；带 `storeId/brandId` 的业务接口必须调 `DataScopeService.check(tenantId, scope, targetId)`，不在范围返回 `40301`。
>
> **接口级 RBAC（2026-12-21 落地）**：对外 Controller 接口以 `@RequiresPermission("<模块>:<资源>:<动作>")` 标注权限点，`saas-framework` `PermissionInterceptor` 在进入业务前校验；登录时由 `saas-system` 聚合 `sys_user_role → sys_role_menu → sys_menu.permission` 写入 JWT `permissions` claim（`CHAIN_ADMIN` 为 `*`），网关透传 `X-Permissions` 并剥离外部伪造头。缺失权限返回 403/`40301`、未登录 401/`40101`；权限点支持 `*` 与前缀通配（`member:*`）。内置角色权限点以 `saas-system/src/main/resources/db/migration/V3__rbac_permissions.sql` 为准：`BRAND_ADMIN` 无 `system:*`/`infra:*`/`org:brand:write`；`STORE_MANAGER` 本店业务读写 + 会员/等级/标签/分群只读 + 会员规则覆盖（`member:rule:write`），无会员写（`member:member:write`）与规则强制下发（`member:rule:push`）。

### 2.4 功能权限矩阵（后台页面 × 角色）

| 页面/能力 | CHAIN_ADMIN | BRAND_ADMIN | STORE_MANAGER | 自定义角色 |
|---|---|---|---|---|
| 概览看板 | 全租户 | 本品牌 | 本店 | 按范围 |
| 门店管理 | 增改 | 改本品牌 | 只读本店 | 按权限点 |
| 账号/角色/菜单/字典/参数 | ✅ | ❌ | ❌ | ❌ |
| 会员规则：设默认 | ✅ | ✅（品牌） | ❌ | 按权限点 |
| 会员规则：覆盖本店 / 重置 | ✅ | ✅ | ✅（本店） | 按权限点 |
| 会员规则：强制下发 | ✅ | ✅（本品牌范围） | ❌ | ❌ |
| 会员/等级/标签/分群 | ✅ | 本品牌 | 只读本店会员 | 按权限点 |
| 商品主数据/下发 | ✅ | 本品牌商品 | ❌ | 按权限点 |
| 门店商品改价/上下架/自建 | ✅ | ✅ | ✅ | 按权限点 |
| 券模板/发券/礼包 | ✅ | ✅ | ✅（本店范围，需 `marketing:coupon:grant`） | 按权限点 |
| 活动创建/启停/删除 | ✅ | ✅（本品牌/门店） | ✅（仅本店范围） | 按权限点 |
| 秒杀/拼团/积分商城/充值优惠 | ✅ | ✅ | ✅（本店范围） | 按权限点 |
| 精准营销 campaign | ✅ | ✅ | ✅（本店范围） | 按权限点 |
| 订单查看/取消/退款 | ✅ | ✅ | 本店 | 按权限点 |
| 操作/登录日志、定时任务 | ✅ | ❌ | ❌ | 按权限点 |

## 3. 会员规则（继承 + 覆盖，沿用 v1 语义）

### 3.1 规则项 `mem_member_rule(tenant_id, scope_type, scope_id, rule_key, rule_value, version)`

| `rule_key` | 含义 | 默认值 | 校验 | 使用方 |
|---|---|---|---|---|
| `MEMBER.DISCOUNT` | 会员等级折扣系数（乘在 ④ 步） | `0.95` | `0.50 ~ 1.00`，2 位小数 | 试算 ④ |
| `POINT.EARN_PER_YUAN` | 每 1 元实付送积分 | `1` | `0 ~ 100` 整数 | 支付后 `ORDER_REWARD` 缺省比例 |
| `POINT.MAX_DEDUCT_RATE` | 积分抵扣占订单余额上限 | `0.50` | `0.00 ~ 1.00` | 试算 ⑦ |
| `POINT.DEDUCT_PER_POINT` | 1 积分抵多少元 | `0.01` | `0.01 ~ 1.00` | 试算 ⑦ `couponDeductible=points*rate` |
| `POINT.EXPIRE_DAYS` | 积分有效期（天，0=永久） | `365` | 0 或 ≥1 | 过期任务 |
| `GROWTH.PER_YUAN` | 每 1 元实付送成长值 | `1` | `0 ~ 100` | 支付后等级重算 |
| `SIGN_IN.POINTS` | 每日签到积分 | `5` | `0 ~ 100` | 签到 |

> 10 个 `rule_key`（v1 是 6 个；新增积分有效期、成长比例拆分、签到积分），语义不变：**按 `(scope_type=STORE|BRAND|TENANT, scope_id, rule_key)` 稀疏行存储，无行=继承上层**。生效值合并顺序：系统默认 < TENANT < BRAND < STORE。

### 3.2 规则值合并与缓存

- `effectiveRules(tenantId, brandId, storeId)` 整份合并后缓存 `{t:tid}:mcfg:{storeId}`（Redis 30min + Caffeine 10min）；
- 写入：DB 事务内写 → `afterCommit` 发 `CFG_CHANGED{tenantId, scopeType, scopeId}` → 各服务清 Caffeine + 删 Redis 对应门店键（`marketing` 按 `tenantId:storeIds` 反查）；MQ 失败靠 TTL 60s 兜底；
- 接口同时返回每项 `source: STORE|BRAND|TENANT|DEFAULT` 给前端展示来源。

### 3.3 强制下发

`POST /api/member/rules/force-push {scopeType, scopeId, ruleKeys[], values[]}`：仅 `ALL`/对应范围，删除范围内 STORE 覆盖行并写默认值，写 `mem_member_rule_audit(action=FORCE_PUSH, removed_store_overrides=n)`；与「改默认」是两个接口。

## 4. 会员等级、积分、储值、标签、分群

- **等级表** `mem_member_level`：`level_no(1..10)`、名称、`growth_threshold`、`benefit_discount`（权益折扣，0 表示不用）、`birthday_gift`（JSON 描述）；支付成功后 `growth += 实付×GROWTH.PER_YUAN`，按门槛重算 `tier_no`；降级开关 `ALLOW_DOWNGRADE`（配置项，默认 false）。
- **积分**：账户 `mem_member.points`（条件更新 `points >= ?`）；流水 `mem_point_log` 唯一 `(tenant_id, biz_no, biz_type)`；`biz_type ∈ {ORDER_EARN, ORDER_DEDUCT, ORDER_DEDUCT_RELEASE, ORDER_REFUND, SIGN_IN, TOPUP_GIFT, ACTIVITY_REWARD, EXCHANGE, EXPIRE, ADMIN_ADJUST}`。
- **储值**：`mem_member.balance`；流水 `mem_balance_log`（`TOPUP, TOPUP_GIFT, PAY, REFUND`）；首期只做账户+模拟充值+余额支付模拟，**不接真实资金**。
- **标签** `mem_tag`（手打）与规则标签（如「高客单」「沉睡30天」由统计任务打）；`mem_member_tag`。
- **分群** `mem_segment`：条件 JSON（DSL）：
  ```json
  {"and":[{"field":"level","op":">=","value":2},{"field":"last_order_days","op":">=","value":30},{"field":"total_amount","op":">=","value":500},{"field":"tag","op":"in","value":[3,5]},{"field":"store","op":"in","value":[101,102]}]}
  ```
  支持字段：`level, growth, points, total_amount, order_count, last_order_days, avg_amount, tag, store, register_days`；`op ∈ {=, !=, >=, <=, >, <, in, not_in}`；`PREVIEW` 返回人数，`EXECUTE` 固化 `mem_segment_member`（P1）。
- **统计 `mem_member_stats`**：`order_count, total_amount, avg_amount, last_order_time, last_order_store_id`，支付后 MQ 增量更新（幂等）。

## 5. 商品与铺货

| 概念 | 表 | 规则 |
|---|---|---|
| 分类 | `prod_category` | 租户内树形，`parent_id`，排序 |
| 商品 | `prod_product` | `source ∈ {CHAIN, STORE}`；`store_id` 仅 STORE 源；`suggest_price`；`join_member_discount TINYINT`（商品级开关，默认 1：促销价/普价参与会员折扣）；`status` |
| SKU（P1） | `prod_sku` | `product_id, name, price, status`；无 SKU 商品按商品处理 |
| 铺货 | `prod_product_store` | 唯一 `(store_id, product_id)`；`sale_price`、`price_override`、`status`、`stock`（DB 快照） |

- **生效售价**：`price_override=1 ? sale_price : (有SKU取SKU价 : suggest_price)`；`越权/下架/停售` 不可售 → `40907`。
- **下发**：`POST /api/product/products/{id}/distribute {storeIds[]}` 异步批量插入 `prod_product_store`（`INSERT IGNORE` 幂等，默认上架、跟随建议价、库存 0）。
- **门店自建**：`source=STORE, store_id=?`，直接插 `prod_product` + `prod_product_store`。
- **库存**：Redis key `{t:tid}:stock:{storeId}:{skuKey}` 为运行期真源；`INCRBY/DECRBY` Lua 校验 `>=qty`；支付成功后异步把 DB `stock` 扣减（`stock_settled` 标记）；对账任务按 DB 校正 Redis。

## 6. 营销体系

### 6.1 优惠券

| 对象 | 表 | 关键字段 |
|---|---|---|
| 券模板 | `mkt_activity`（`activity_type='COUPON'`） | 通用：`name, scope_type(TENANT/BRAND/STORE), scope_id, quota_total, quota_used, status`；券面在 `rule_json`：`couponType(FIXED/PERCENT/NO_THRESHOLD), thresholdAmount, discountAmount, discountRate, validType(FIXED/DAYS_AFTER_GRANT), validDays, fixedFrom/fixedTo, perMemberLimit` |
| 实例 | `mkt_coupon_instance` | `code, activity_id(指向 COUPON 活动), member_id, name, coupon_type, threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, status, locked_order_no, locked_until, used_order_no, used_time, granted_by, grant_type` |
| 发放记录 | `mkt_coupon_grant_log` | `activity_id, member_id, instance_id, grant_type(MANUAL/DIRECTED/CAMPAIGN/REWARD/PACK/POINTS_MALL/TOPUP), biz_no, operator_id` 唯一 `(tenant_id, activity_id, member_id, biz_no)` 防重复发 |
| 礼包 | `mkt_activity`（`COUPON_PACK`）+ `mkt_activity_item`（`item_type=COUPON, item_id=券模板活动ID, qty`） | 发放写 `mkt_coupon_grant_log`（`grant_type=PACK`，同 `biz_no` 多行），无独立发放表 |
| 转赠 | `mkt_coupon_transfer_log` | `from_member_id, to_member_id, instance_id, transfer_time` |

**券状态机**：`UNUSED → LOCKED → USED`；`LOCKED → UNUSED`（取消/关单/补偿）；`UNUSED → EXPIRED`（定时任务）。锁定条件更新：`UPDATE ... SET status='LOCKED', locked_order_no=?, locked_until=? WHERE id=? AND status='UNUSED' AND valid_to>NOW()`，影响行数 0 → `40905`。

**券叠加**：一单最多 1 张券（⑥ 步）、不可与积分抵扣冲突（可叠加：先券后积分）、门槛按 ⑤ 后余额判断。

### 6.2 活动（统一模型）

**`mkt_activity`（唯一营销配置表）**：`id, tenant_id, name, activity_type(61 = 60 玩法 + COUPON), scope_type(TENANT/BRAND/STORE), scope_id, rule_json(JSON), start_time, end_time, priority, quota_total, quota_used, status(DRAFT/ENABLED/DISABLED/EXPIRED), description, created_by, created_at, updated_at`。

**原则**：券模板、满减/满赠、奖励规则、礼包、精准营销、储值档位、积分商城、秒杀、拼团**全部是 `mkt_activity` 的一行**，用 `activity_type` 区分，差异只在 `rule_json`（JSON Schema 校验）；活动子表只有 `mkt_activity_item`（范围/赠品/礼包券/积分商城兑换品）与 `mkt_activity_sku`（秒杀 SKU 库存）。结果类数据（券实例、发券记录、参与明细、奖励发放、兑换记录）单独建表，不属于活动配置。**新增玩法只加枚举 + Schema + Handler，不加表。**

**活动范围与商品**：

- `mkt_activity_item`：`activity_id, item_type(ALL/CATEGORY/PRODUCT/GIFT/COUPON/POINTS_ITEM), item_id, ref_type, qty, activity_price, discount_rate, points_price, cash_price, stock_total, stock_left, per_limit`；
- `mkt_activity_sku`：秒杀/拼团 SKU 级 `activity_id, product_id, sku_id, activity_price, stock_total, stock_left, per_limit`。

**玩法策略**：每种 `activity_type` 对应一个 `ActivityHandler` 实现（`calculate`、`reward`、`validateRule`）+ 前端配置模板（JSON Schema 描述放在枚举 metadata）。P2 玩法无 Handler，创建接口返回 `40001 玩法暂未开放`。

**60 枚举以 `ActivityTypeEnum` 登记（见文档 08 §4）**；P0/P1 实际实现清单：

| 类别 | P0（11） | P1 运营型（19） | P1 交易型 | P2（27，仅枚举） |
|---|---|---|---|---|
| 消费有礼/满赠 | `ORDER_REWARD` `ORDER_FULL_REDUCE` `ORDER_FULL_DISCOUNT` `ORDER_FULL_GIFT` | `ORDER_FULL_AMOUNT_REWARD` `ORDER_FULL_TIMES_REWARD` `ORDER_TIMES_GIFT` `ORDER_FULL_AMOUNT_GIFT` | — | `ORDER_FULL_EXCHANGE` `ORDER_FULL_AMOUNT_EXCHANGE` `ORDER_RED_PACKET` |
| 商品满量 | `ITEM_DISCOUNT` `ITEM_SPECIAL_PRICE` | `QTY_BUNDLE_PRICE` `QTY_DISCOUNT` `QTY_REDUCE` `QTY_GIFT` `NTH_DISCOUNT` `NTH_REDUCE` | — | `QTY_EXCHANGE` |
| 组合优惠 | — | — | — | `COMBO_OFFER` `COMBO_NTH_DISCOUNT` `COMBO_EXCHANGE` `COMBO_DISCOUNT` |
| 券类/定向 | `COUPON_DIRECTED` | `COUPON_PACK` `PAY_IMMEDIATE_REDUCE` `COUPON_TRANSFER` | — | `BI_MARKETING_COUPON` `SCRM_COUPON` `INVITE_SPLIT_COUPON` `MERCHANT_COUPON` `STORE_PUSH` |
| 互动/任务 | — | `SIGN_IN` `INVITE_TASK` `REVIEW_REWARD` | — | `BROWSE_TASK` `SHARE_TASK` `ASSIST_TASK` `SURVEY_TASK` `ACTIVITY_SIGNUP` `QUIZ_TASK` `FLIP_CARD_GAME` `WECHAT_MINI_GAME` `AUCTION` `QUEUE_REWARD` `ONE_YUAN_GIFT` `GREETING_CARD` |
| 会员/储值/拉新 | `NEW_MEMBER_GIFT` `OPEN_CARD_GIFT` `JOIN_MEMBER_GIFT` `MEMBER_LEVEL_SYSTEM` | `TOPUP_FULL_GIFT` `TOPUP_FIXED_GIFT` `FESTIVAL_GIFT` | — | `MEMBER_AGENT` `CUSTOMER_CENTER_MARKETING` |
| 交易型 | — | — | `SECKILL` `GROUP_BUY` `POINTS_MALL` | — |

### 6.3 奖励规则引擎（事件驱动）

**奖励规则不再单独建表**：就是 `mkt_activity` 中 `activity_type` 为奖励类玩法（`NEW_MEMBER_GIFT`/`OPEN_CARD_GIFT`/`JOIN_MEMBER_GIFT`/`ORDER_REWARD`/`ORDER_FULL_AMOUNT_REWARD`/`ORDER_FULL_TIMES_REWARD`/`SIGN_IN`/`FESTIVAL_GIFT`/`INVITE_TASK` 等）的记录，`rule_json` 形如 `{"triggerEvent":"REGISTER","oncePerMember":true,"condition":{...},"rewards":[{"type":"COUPON","activityId":2,"qty":1},{"type":"POINT","points":50}]}`；`triggerEvent ∈ REGISTER/OPEN_CARD/JOIN_MEMBER/LEVEL_UP/PAY_SUCCESS/BIRTHDAY/FESTIVAL/FULL_AMOUNT/FULL_TIMES/INVITE_REGISTER/REVIEW/TOPUP`；`rewards[].activityId` 指向券模板活动（type=COUPON）。

**`mkt_reward_record`**：`id, tenant_id, member_id, activity_id, biz_key, biz_type, rewards_json, status(SUCCESS/FAILED), fail_reason, created_at`；**唯一 `(tenant_id, member_id, activity_id, biz_key)`**。`biz_key` 约定：订单事件用 `orderNo`，注册用 `memberId`，升级用 `memberId + levelNo`，生日用 `memberId + yyyy`，活动一次性用 `memberId`。

**触发点**：
- 注册/开卡/入会：`member` 服务发 `MEMBER_EVENT{eventType, memberId}` → `marketing` 消费发奖；
- 升级：`member` 计算等级变化后发 `MEMBER_EVENT{LEVEL_UP}`；
- 支付成功：`PAY_SUCCESS` → `marketing` 消费 `ORDER_REWARD`、满额/满次、支付有礼、满额赠礼（赠品在下单时已占）；
- 生日/节日：`infra` 定时任务按日扫描 → 调 `marketing` 批量发奖（幂等 biz_key 含日期）；
- 充值：支付成功且 `biz_type=TOPUP` → `marketing` 按充值优惠档位发赠（`biz_key=payNo`）。

### 6.4 精准营销 campaign

精准营销也是活动：`mkt_activity`（`activity_type=COUPON_DIRECTED`），`rule_json`：`segmentId / condition / couponActivityId / qty / channel(SITE/SMS/WECHAT_TEMPLATE) / skipGranted / scheduleTime`；状态复用 `status(DRAFT/ENABLED/DISABLED/EXPIRED)` + `start_time` 作为计划执行时间。成员执行明细写 `mkt_activity_join`（`activity_id, member_id, biz_no=批次号, status(PENDING/SENT/FAILED/SKIPPED), coupon_instance_id, reason`）；触达写 `infra_message_record`（`channel, template_code, target, content, biz_type=CAMPAIGN, biz_no=activityId, status`）。首期“短信/微信”只做通道接口与记录，不真实发送。

### 6.5 秒杀 / 拼团 / 积分商城 / 充值优惠

| 玩法 | 表 | 规则 |
|---|---|---|
| 秒杀 `SECKILL` | `mkt_activity`（type=SECKILL, rule_json: perLimit/场次）+ `mkt_activity_item` + `mkt_activity_sku`（活动库存） | 活动时间窗内；Redis Lua：`stock_left>=qty && userBought+qty<=per_limit` → 扣活动库存 + 记用户已购；订单 cancel 回补；独立 key `{t:tid}:sk:{activityId}:{skuId}` |
| 拼团 `GROUP_BUY` | `mkt_activity(type=GROUP_BUY, rule_json:{teamSize, validMinutes, perLimit})` + `mkt_activity_item(activity_price=团购价)` + `trade_group_buy_group`（`activity_id, leader_member_id, team_size, joined, status(OPEN/SUCCESS/FAILED/EXPIRED), expire_time, order_nos`）+ `trade_group_buy_member` | 开团即下单；参团条件更新 `joined<team_size` 且未过期；满员 → `SUCCESS` 订单转待支付/已支付；超时未满 → `FAILED` 关闭未支付订单并退款；用户同时只能在一个同活动未成团团里 |
| 积分商城 `POINTS_MALL` | `mkt_activity(type=POINTS_MALL)` + `mkt_activity_item(item_type=POINTS_ITEM, ref_type=COUPON/PRODUCT/GIFT, item_id, points_price, cash_price, stock_total, stock_left, per_limit)` + `mkt_points_exchange(activity_id, item_id→activity_item.id)` + `trade_redeem_code` | 积分条件扣减；生成兑换实例（券）或核销码；门店核销一码一次 |
| 充值优惠 `TOPUP_FIXED_GIFT`/`TOPUP_FULL_GIFT` | `mkt_activity`（`type=TOPUP_FIXED_GIFT`: `rule_json.tiers[{payAmount,giftAmount,giftPoints,giftCoupons:[{activityId,qty}]}]`；`type=TOPUP_FULL_GIFT`: `{thresholdAmount,giftAmount,giftPoints,giftCoupons}`） | 充值支付单 `biz_type=TOPUP` 成功后发赠；`biz_key=payNo` 幂等 |

### 6.6 营销试算（8 步，纯计算）

`POST /api/marketing/calculate`（内部 Feign + 可对外开放 `POST /api/marketing/trial-calculate`）：

请求：`storeId, memberId(可空), items[{productId, skuId, qty, unitPrice}], couponInstanceId(可空), usePoints(可空), idempotencyKey, orderNo(可选)`；其中 `unitPrice` 由 `trade` 调 `product` 取生效价传入。
返回：`steps[8]`（每步名称、基数、减免、结果、命中活动列表）、`payableAmount`、`giftItems[]`、`availableCoupons[]`、`usedPoints/pointsDeductible`、`calcHash`（对入参+命中的活动版本生成，用于下单校验试算一致性）。

**计算顺序（已确认）**：

| 步骤 | 计算 | 取优/叠加规则 |
|---|---|---|
| ① 商品促销价/折扣 | 按商品取 `ITEM_SPECIAL_PRICE`（活动价）或 `ITEM_DISCOUNT`（折扣） | 同商品同时命中取最低价；促销价优先于折扣 |
| ② 商品满量促销 | 满量一口价/折扣/立减/赠品/第 N 份 | 同一商品只取最优 1 个；赠品只送 1 份 |
| ③ 组合优惠 | P2 预留 | 本期不参与 |
| ④ 会员折扣 | `MEMBER.DISCOUNT`（规则继承覆盖） | 乘在①②后的商品金额上；`prod_product.join_member_discount=0` 的商品不参与 |
| ⑤ 满额满减/打折/赠礼/满次赠礼 | 门槛按 ④ 后商品金额之和 | 满减/打折/立减互斥取减免最大 1 个；赠礼取门槛最高 1 个，赠品按 0 元加入明细 |
| ⑥ 优惠券 1 张 | 门槛按 ⑤ 后余额判断 | `FIXED` 减 `discount_amount`（不超过余额）；`PERCENT` 减 `balance×(1-rate)`；不可叠加 |
| ⑦ 积分抵扣 | `deductible = min(points×DEDUCT_PER_POINT, balance×MAX_DEDUCT_RATE)`；`usePoints` 指定时 `min(usePoints, 可抵积分, 会员可用积分)` | 最多抵到应付 0；1 积分= `DEDUCT_PER_POINT` 元 |
| ⑧ 支付有礼/消费有礼 | 支付成功后发放 | 不影响应付 |
| 应付 | `max(余额, 0)`，向下取 0 | 不找零 |

**试算一致性校验**：`trade` 落单时带 `calcHash`，`marketing` 重算比对；若活动在试算后被改/停用导致不一致 → `40904 价格已变化，请重试`，不锁券不扣库存。

### 6.7 后台页面（约 20 页，按模块）

登录｜概览看板｜门店管理｜账号/角色/菜单/字典/参数｜操作日志/登录日志｜定时任务｜触达记录｜会员规则（含审计）｜会员列表/详情｜等级表｜标签/分群｜商品管理（分类/商品/下发）｜门店商品（改价/上下架/自建/库存）｜订单列表/详情｜券模板/券实例/发券/礼包｜活动列表/编辑器（按玩法模板）/活动商品｜奖励规则｜精准营销 campaign（分群→预览→发券→记录）｜秒杀/拼团/积分商城/充值优惠｜报表（P1：营业/会员/活动效果）。

## 7. 订单与支付

**订单状态机**：`CREATED`（待支付，预占库存/券/积分）→ `PAID`（支付成功）→ `COMPLETED`（完成，核销/确认收货）｜`CLOSED`（用户取消/超时/拼团失败，释放预占）｜`REFUNDING`（P1）→ `REFUNDED`。

**金额快照**：订单保存 `total_amount`（商品原价合计）、`promo_amount`（①②④⑤减免合计）、`coupon_amount`、`points_amount`、`payable_amount`，以及 `trade_order_promo` 明细（活动 ID、类型、减免、赠品、券实例、积分）。

**下单编排**（详见文档 05）：试算 → 锁券 → 扣积分 → 预扣库存 → trade 落单 → 失败逆序补偿。**`Idempotency-Key` 必填**，`trade_order` 唯一 `(tenant_id, idempotent_token)`。

**支付**：`pay_payment(pay_no, order_no, biz_type=ORDER, amount, channel=MOCK, status=INIT/SUCCESS/FAILED/CLOSED, notify_time)`；`/api/pay/mock-notify {payNo, amount, success}` 校验金额 → 条件更新 → 调 `trade.orderPaid`（条件更新 `CREATED→PAID`）→ 发 `PAY_SUCCESS`。

## 8. 接口清单（前缀 `/api`，详见文档 08 §5）

| 服务 | 接口示例 |
|---|---|
| auth | `POST /api/auth/login`、`POST /api/auth/refresh`、`POST /api/auth/logout`、`GET /api/auth/me` |
| system | `/api/system/users`、`/roles`、`/menus`、`/dicts`、`/configs`、`/tenants` |
| infra | `/api/infra/oper-logs`、`/login-logs`、`/jobs`、`/messages` |
| org | `/api/org/brands`、`/stores`、`/stores/{id}/scope-check` |
| member | `/api/member/levels`、`/members`、`/members/{id}`、`/member-rules`、`/member-rules/batch`、`/member-rules/force-push`、`/member-rules/audit`、`/member-tags`、`/member-segments`、`/member-segments/preview`、`/member-sign-ins`、`/points-logs`、`/balance-logs` |
| product | `/api/product/categories`、`/products`、`/products/{id}/distribute`、`/stores/{storeId}/products`、`/stores/{storeId}/products/{productId}/price`、`/stores/{storeId}/products/{productId}/status`、`/stores/{storeId}/stock` |
| marketing | `/api/marketing/coupon-templates`、`/coupon-instances`、`/coupons/grant`、`/coupons/{instanceId}/transfer`、`/coupon-packs`、`/activities`、`/activities/{id}/items`、`/reward-rules`、`/campaigns`、`/campaigns/{id}/preview`、`/campaigns/{id}/execute`、`/seckill`、`/group-buy`、`/points-mall`、`/topup-rules`、`/calculate`、`/trial-calculate` |
| trade | `/api/trade/calculate`、`/orders`、`/orders/{id}`、`/orders/{orderNo}/cancel`、`/orders/{orderNo}/paid`（内部）、`/orders/{orderNo}/refund`（P1）、`/orders/{orderNo}/review`（P1）、`/group-buy/groups`、`/redeem-codes/{code}/verify` |
| pay | `/api/pay/payments`、`/payments/{payNo}`、`/mock-notify`、`/refunds`（P1） |

## 9. 缓存键规范（全服务统一）

| Key | 内容 | TTL |
|---|---|---|
| `{t:tid}:mcfg:{storeId}` | 合并后的会员规则 Map | Redis 30min / Caffeine 10min |
| `{t:tid}:mcfg:raw:{storeId}` | 各层原始规则行 | 30min |
| `{t:tid}:plist:{storeId}` | 门店可售商品+生效价+状态 | Redis 30min / Caffeine 10min |
| `{t:tid}:level:{tid}` | 等级表 | 30min |
| `{t:tid}:act:store:{storeId}:{ts}` | 门店生效活动集合（按时间窗过滤） | 5min |
| `{t:tid}:coupon:tpl:{templateId}` | 券模板 | 30min |
| `{t:tid}:stock:{storeId}:{skuKey}` | 库存（运行期真源） | 永不过期（对账） |
| `{t:tid}:sk:{activityId}:{skuId}` | 秒杀库存 | 活动期 |
| `{t:tid}:idem:order:{token}` | 下单幂等占位 | 30min |
| `{t:tid}:rt:{uid}:{jti}` | refresh token | 7d |
| `{t:tid}:lock:job:{name}` | 定时任务/分群刷新分布式锁 | 任务期 |

## 10. 异常与提示（用户可见文案示例）

| 错误码 | 文案 |
|---|---|
| 40901 | 库存不足，请调整数量后重试 |
| 40902 | 请勿重复提交 |
| 40903 | 支付金额与订单不一致 |
| 40904 | 活动或价格已变化，请重新计算 |
| 40905 | 优惠券不可用或已被占用 |
| 40906 | 积分不足 |
| 40907 | 商品已下架或停售 |
| 40909 | 订单处理中，请稍后查询 |
| 40301 | 无权操作该门店/品牌数据 |
| 42901 | 操作过于频繁，请稍后再试 |
