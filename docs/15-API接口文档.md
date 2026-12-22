# 15 · API 接口文档（对外 REST + 内部 Feign）

> 版本：v1.0（2026-12-16）｜ 适用：网关 `http://<host>:8100`（前端 dev 经 Vite `/api` 代理）｜ 真源：各服务 `controller/` 代码；字段细节以 `docs/08-技术规格书.md` 与 DTO 类为准。
> 服务端口：gateway 8100 · auth 8101 · system 8102 · infra 8103 · org 8104 · member 8105 · product 8106 · marketing 8107 · trade 8108 · pay 8109。

---

## 1. 公共约定

### 1.1 基础

| 项 | 约定 |
|---|---|
| Base URL | `http://<gateway-host>:8100`，所有对外接口以 `/api/` 开头；网关只路由 `/api/**`，`/internal/**` 不转发（返回 404） |
| 编码/格式 | UTF-8；`Content-Type: application/json`；GET 参数走 query |
| 时间 | `LocalDateTime`，`yyyy-MM-dd HH:mm:ss`，时区 `Asia/Shanghai` |
| 金额 | `BigDecimal`，出参统一序列化为两位小数字符串（如 `"45.00"`），入参可传数字或字符串 |
| 分页 | 请求 `pageNum`（默认 1）、`pageSize`（默认 10，上限 100）；响应 `PageResult`：`{ "total": 3, "list": [ ... ] }` |
| 统一响应 | `{ "code": 0, "msg": "ok", "data": ..., "traceId": "..." }`；`code != 0` 时 `data` 为 null |
| 链路追踪 | 响应头/体带 `X-Trace-Id`；网关生成或透传，下游 `UserContextFilter` 重建上下文 |

### 1.2 鉴权与身份头

1. 登录：`POST /api/auth/login`（白名单，无需 token）→ 返回 `accessToken`（JWT HS256，默认 30 分钟）。
2. 业务请求带 `Authorization: Bearer <accessToken>`。网关校验签名/过期 → **剥离客户端伪造的** `X-User-*` 头 → 注入受信身份头：
   `X-User-Id`、`X-Tenant-Id`、`X-Username`、`X-Role-Codes`、`X-Brand-Id`、`X-Store-Ids`、`X-Data-Scope`、`X-Trace-Id`。
3. 下游 `saas-framework` `UserContextFilter` 重建 `UserContext`；`tenantId` 永不取自请求体/参数。
4. 直连服务（不经网关）需自行带 `X-User-*` 头，仅用于联调；生产不可绕过网关。
5. 错误：缺失/非法 token → `40101`；过期 → `40102`；越权/超数据范围 → `40301`。

### 1.3 错误码（`ErrorCode`）

| code | 枚举 | 含义 | HTTP |
|---|---|---|---|
| 0 | SUCCESS | 成功 | 200 |
| 40001 | BAD_REQUEST | 参数或规则值非法 | 400 |
| 40101 | UNAUTHORIZED | 未登录或凭证无效 | 401 |
| 40102 | TOKEN_EXPIRED | 登录已过期 | 401 |
| 40301 | FORBIDDEN | 无权限或超出数据范围 | 403 |
| 40401 | NOT_FOUND | 资源不存在 | 404 |
| 40901 | STOCK_NOT_ENOUGH | 库存不足 | 409 |
| 40902 | IDEMPOTENT_CONFLICT | 幂等键冲突（同 token 不同请求） | 409 |
| 40903 | PAY_AMOUNT_MISMATCH | 支付金额不符 | 409 |
| 40904 | STATE_CHANGED | 状态已变化（试算 hash 失效/重复核销/重复退款/支付单状态不可支付） | 409 |
| 40905 | COUPON_UNAVAILABLE | 优惠券不可用/并发占用 | 409 |
| 40906 | POINTS_NOT_ENOUGH | 积分不足 | 409 |
| 40907 | PRODUCT_NOT_SALEABLE | 商品不可售 | 409 |
| 40908 | ACTIVITY_NOT_IN_TIME | 活动未开始或已结束 | 409 |
| 40909 | IDEMPOTENT_PROCESSING | 相同请求处理中（>60s 可重试） | 409 |
| 40910 | GROUP_BUY_FULL_OR_EXPIRED | 拼团已满或已过期 | 409 |
| 40911 | COUPON_LIMIT_EXCEEDED | 超过每人限领 | 409 |
| 42901 | RATE_LIMITED | 请求过于频繁（预留） | 429 |
| 50000 | INTERNAL_ERROR | 系统异常 | 500 |
| 50301 | SERVICE_BUSY | 系统繁忙/下游不可用 | 503 |

> HTTP 状态码与业务码同时返回（`GlobalExceptionHandler` 映射）；前端以响应体 `code` 为准。

### 1.4 幂等与并发

- 下单 `POST /api/trade/orders` 必须带请求头 `Idempotency-Key`（≤64 字符）：同 token 同摘要重放返回已落订单；不同摘要 `40902`；处理中 `40909`（占位单超过 60s 允许重试并删除占位）。
- 支付回调 `POST /api/pay/mock-notify`：按 `payNo` 幂等，重复成功回调 `changed=false` 但仍重推业务通知。
- 券锁定/核销、库存预扣使用 DB 条件更新兜底（M3 换 Redis Lua）。
- 试算返回 `calcHash`（sha256），下单携带；价格/活动/券状态变化后旧 hash 失效返回 `40904`。

---

## 2. 对外接口清单（按服务）

> 图例：🔓 无需登录（仅登录接口）｜ 其余均需 Bearer token；数据范围列指接口内部按 `UserContext` 收敛，非额外参数。

### 2.1 auth（8101）

| 方法 | 路径 | 说明 | 关键请求 / 响应 |
|---|---|---|---|
| POST | `/api/auth/login` | 登录签发 JWT（白名单） | 请求 `{tenantCode, username, password}`；响应 `{accessToken, tokenType:"Bearer", expiresIn, userId, tenantId, username, displayName, roleCodes, dataScope, brandId, storeIds}` |
| GET | `/api/auth/me` | 当前登录上下文 | 响应即鉴权后的 `UserContext`（直出） |

### 2.2 system（8102）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/system/users` | 用户分页（`pageNum/pageSize/keyword`；返回 `UserVO`，不返回密码） |
| GET | `/api/system/roles` | 角色列表 |
| GET | `/api/system/menus` | 菜单/权限点列表 |
| GET | `/api/system/configs/{key}` | 取参数值（租户配置优先，否则平台默认；`{key}` 需 URL 编码） |

### 2.3 infra（8103）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/infra/oper-logs` | 操作日志分页（按租户，`pageNum/pageSize`；可选 `module` 精确、`method` 忽略大小写、`uri` 模糊）；返回 `requestSummary` 为脱敏后的请求摘要 |
| GET | `/api/infra/login-logs` | 登录日志分页（按租户，`pageNum/pageSize`；可选 `username` 模糊、`success`） |

> 说明：写入来源——登录日志由 `saas-auth` 登录成功/失败经 `POST /internal/infra/login-logs` 写入；操作日志由网关 `OperLogGlobalFilter` 对写请求（POST/PUT/DELETE/PATCH，排除登录、mock-notify、actuator、internal）在响应结束后经 `POST /internal/infra/oper-logs` 异步上报。`requestSummary` 为字段级脱敏摘要：`METHOD uri | body: {...}`，口令/令牌/密钥/签名/验证码 → `***`、手机号保留前 3 后 4、证件/银行卡保留首 3 尾 2；超过 8KB 的请求体与二进制/流只记大小（`[过大 NB]` / `[二进制请求体 NB]`），非法 JSON/纯文本只记字节数；无请求体仅 `METHOD uri`；总长 ≤1024。

### 2.4 org（8104）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/org/stores` | 门店列表（`brandId`、`keyword`；受数据范围收敛：STORE 仅本门店集合） |
| GET | `/api/org/stores/{id}` | 门店详情（越权 40301/40401） |
| GET | `/api/org/brands` | 品牌列表（数据范围收敛） |

### 2.5 member（8105）

| 方法 | 路径 | 说明 | 关键参数 |
|---|---|---|---|
| GET | `/api/member/member-rules/effective` | 门店生效规则（`DEFAULT<TENANT<BRAND<STORE` 合并） | `storeId`（可选；不传按租户/平台） |
| GET | `/api/member/member-rules` | 某作用域原始规则 | `scopeType`（TENANT/BRAND/STORE）、`scopeId` |
| PUT | `/api/member/member-rules` | 设置覆盖规则（改默认/覆盖/重置语义由 scope 决定，写审计） | `{scopeType, scopeId?, items:[{ruleKey, ruleValue}]}` |
| DELETE | `/api/member/member-rules` | 删除单条规则/覆盖 | `scopeType, scopeId?, ruleKey` |
| POST | `/api/member/member-rules/force-push` | 强制下发（删下层覆盖 + 写默认 + 审计） | 同 PUT；响应 `{removedOverrides, version}` |
| GET | `/api/member/member-rules/audit` | 规则变更审计分页 | `pageNum/pageSize` |
| GET | `/api/member/levels` / POST `/api/member/levels` / PUT `/api/member/levels/{id}` | 会员等级列表/新增/更新 | 等级名称、成长门槛、权益折扣、生日礼 |
| GET | `/api/member/members` | 会员分页 | `pageNum/pageSize/keyword/tierNo/status` |
| POST | `/api/member/members` | 注册/新建（默认 `REGISTER` 事件；`scene=OPEN_CARD`/`JOIN_MEMBER` 指定场景，已存在手机号 40001） | `{phone, name?, nickname?, gender?, registerStoreId?, scene?, inviterCode?}` |
| POST | `/api/member/members/open-card` | 开卡入口（`OPEN_CARD` 事件，触发开卡礼；已存在会员幂等返回并重发同一 bizKey） | 同 POST（`scene` 固定 OPEN_CARD） |
| POST | `/api/member/members/join` | 入会入口（`JOIN_MEMBER` 事件，触发出会礼；`inviterCode` 绑定邀请人并触发 `INVITE_REGISTER`；已存在会员幂等返回） | 同 POST（`scene` 固定 JOIN_MEMBER） |
| GET | `/api/member/members/{id}` | 会员详情（含统计/标签） | — |
| PUT | `/api/member/members/{id}` | 修改会员资料 | — |
| POST | `/api/member/members/{id}/points/adjust` | 手工调积分（可正可负） | `{delta, remark}`；响应 `{memberId, points, delta}`；不足 40906 |
| GET | `/api/member/members/{id}/points-logs` | 积分流水分页 | `pageNum/pageSize` |
| GET | `/api/member/members/{id}/balance-logs` | 余额流水分页 | `pageNum/pageSize` |
| POST | `/api/member/members/{id}/tags` | 绑定标签 | `{tagIds:[...]}` |
| GET/POST/PUT/DELETE | `/api/member/tags`、`/api/member/tags/{id}` | 标签 CRUD | `{name, color?}` |
| GET | `/api/member/segments` | 分群列表 | — |
| POST/PUT/DELETE | `/api/member/segments`、`/api/member/segments/{id}` | 分群新增/更新/删除 | `{name, ruleJson, status?}` |
| POST | `/api/member/segments/preview` | 分群预览（`segmentId` 优先，或直接 `ruleJson`） | 响应 `{count, sample:[memberId...]}` |
| POST | `/api/member/segments/{id}/refresh` | 刷新固化分群成员 | 响应命中人数 |
| POST | `/api/member/sign-in?memberId=` | 签到（按注册门店生效 `SIGN_IN.POINTS`，幂等） | 响应签到积分/连续天数等 |

分群 DSL：`ruleJson` 为 `{"and":[...]}` / `{"or":[...]}` / `{"not":...}` 或叶子 `{field, op, value}`（12 个字段：积分、成长值、等级、标签、注册时间、生日等，详见文档 08）。

### 2.6 product（8106）

| 方法 | 路径 | 说明 | 关键参数 |
|---|---|---|---|
| GET | `/api/product/categories` | 分类树 | — |
| POST/PUT/DELETE | `/api/product/categories`、`/api/product/categories/{id}` | 分类增改删（有子分类/被引用则拒绝） | `{name, parentId, sort}` |
| GET | `/api/product/products` | 连锁商品分页 | `pageNum/pageSize/keyword/categoryId/status/source` |
| GET | `/api/product/products/{id}` | 商品详情（含分类、SKU） | — |
| POST/PUT | `/api/product/products`、`/api/product/products/{id}` | 新建/编辑商品（CHAIN/STORE、`joinMemberDiscount` 等） | 商品字段 + SKU 列表（可选） |
| PUT | `/api/product/products/{id}/status` | 上下架 | `{status}` |
| POST | `/api/product/products/{id}/distribute` | 铺货下发（幂等） | `{storeIds:[101,102]}`；响应 `{created, skipped, failed:[{storeId, reason}]}` |
| GET/POST/PUT | `/api/product/products/{id}/skus`、`/api/product/products/{id}/skus/{skuId}` | SKU 列表/新增/更新 | 规格、售价等 |
| GET | `/api/product/stores/{storeId}/products` | 门店商品列表（生效价 + 来源 OVERRIDE/SKU/SUGGEST + 库存） | `keyword/categoryId/status` |
| POST | `/api/product/stores/{storeId}/products` | 门店自建商品 | 商品字段 |
| PUT | `/api/product/stores/{storeId}/products/{productId}/price` | 门店改价/取消改价 | `{salePrice, override}` |
| PUT | `/api/product/stores/{storeId}/products/{productId}/status` | 门店上下架 | `{status}` |
| GET | `/api/product/stores/{storeId}/stock` | 查询库存 | query `productId`、`skuId?` |
| PUT | `/api/product/stores/{storeId}/stock` | 设置库存 | **query `productId`、`skuId?`**；body `{stock}` |

### 2.7 marketing（8107）

| 方法 | 路径 | 说明 | 关键参数 / 响应 |
|---|---|---|---|
| GET | `/api/marketing/activity-types` | 61 个活动类型注册表（含 `implemented` 标记） | — |
| GET | `/api/marketing/activities` | 活动分页 | `pageNum/pageSize/activityType/status/keyword/scopeType` |
| POST | `/api/marketing/activities` | 新建活动（未开放玩法返回 40001「玩法暂未开放」） | `{name, activityType, ruleJson, scopeType, scopeId?, startTime, endTime, quotaTotal?}` |
| GET/PUT | `/api/marketing/activities/{id}` | 活动详情 / 更新（启用中仅允许最小字段） | 同上 |
| PUT | `/api/marketing/activities/{id}/status` | 上下架 | `{status: ENABLED|DISABLED}`（过期由定时/校验处理） |
| GET/PUT | `/api/marketing/activities/{id}/items` | 活动子项（范围/赠品/兑换品/团购商品） | items 列表 |
| GET/PUT | `/api/marketing/activities/{id}/skus` | 活动 SKU（秒杀 SKU 等） | skus 列表 |
| GET | `/api/marketing/coupon-templates` | 券模板分页 | `pageNum/pageSize/keyword/status` |
| POST | `/api/marketing/coupon-templates` | 新建券模板（落 `mkt_activity`，type=COUPON） | 结构化字段→`ruleJson`（满减/折扣、门槛、有效天数、限领、配额） |
| PUT | `/api/marketing/coupon-templates/{id}/status` | 券模板启停 | `{status}` |
| GET | `/api/marketing/coupon-instances` | 券实例分页 | `pageNum/pageSize/memberId/activityId/status` |
| POST | `/api/marketing/coupons/grant` | 发券（定向/全员） | `{templateId, memberIds?, all?, bizNo?, channel?}`；响应 `GrantBatchVO`（granted/skipped/failed 列表与原因） |
| POST | `/api/marketing/coupons/{instanceId}/transfer` | 券转赠 | 受赠会员等 |
| GET/POST/PUT | `/api/marketing/coupon-packs`、`/api/marketing/coupon-packs/{id}` | 券礼包列表/新建/更新 | 礼包 `ruleJson` |
| POST | `/api/marketing/coupon-packs/{id}/grant` | 发放券礼包 | 会员范围 |
| GET/POST/PUT | `/api/marketing/campaigns`、`/api/marketing/campaigns/{id}` | 精准营销活动分页/新建/更新（type=COUPON_DIRECTED） | `{name, ruleJson:{segmentId, segmentName?, couponTemplateId?, channel?}}` |
| POST | `/api/marketing/campaigns/preview` | 分群预览 | `{segmentId}` 或 `{ruleJson}`；响应 `{count, exists, sample?}`（分群不存在 `{count:0, exists:false}`） |
| POST | `/api/marketing/campaigns/{id}/execute` | 执行（发券） | 响应 `{hitMembers, granted, skipped, failed, ...}` |
| GET | `/api/marketing/campaigns/{id}/members` | 执行明细分页 | `pageNum/pageSize/status` |
| GET/POST/PUT | `/api/marketing/seckill`、`/api/marketing/seckill/{id}` | 秒杀活动分页/新建/更新（type=SECKILL，SKU 走 `/skus` 子接口或创建时内嵌） | `{name, ruleJson, skus:[{productId, skuId, activityPrice, stock, perLimit}]}` |
| GET/POST/PUT | `/api/marketing/group-buy`、`/api/marketing/group-buy/{id}` | 拼团活动分页/新建/更新（type=GROUP_BUY，商品走 `/items` 或内嵌） | `{name, ruleJson:{teamSize, validMinutes, perLimit}, items:[...]}` |
| GET | `/api/marketing/points-mall/items` | 积分商城兑换品列表 | `activityId?` |
| POST | `/api/marketing/points-mall/items` | 新增兑换品（仅 EXPIRED 拒绝） | query `activityId?`；body 商品/积分价/库存/限兑 |
| PUT | `/api/marketing/points-mall/items/{id}` | 修改兑换品（有兑换记录后不可改 `stockTotal`） | 同上 |
| POST | `/api/marketing/points-mall/exchanges` | 会员兑换（扣积分、返核销码/券） | `{itemId, qty, memberId?}`；响应 `{exchangeNo, pointsCost, redeemCode, couponCode?, ...}` |
| GET/POST/PUT | `/api/marketing/topup-rules`、`/api/marketing/topup-rules/{id}` | 充值规则分页/新建/更新（type=TOPUP，TOPUP_FULL_GIFT / TOPUP_FIXED_GIFT） | `{name, ruleJson:{tiers:[...]}, ...}` |
| GET | `/api/marketing/reward-rules`；POST `/reward-rules`；PUT `/reward-rules/{id}` | 发奖规则（ORDER_REWARD 等）分页/新建/更新 | `{name, ruleJson:{triggerEvent, rewards:[...]}}` |
| GET | `/api/marketing/reward-records` | 发奖记录分页 | `pageNum/pageSize/memberId/activityId/status` |
| POST | `/api/marketing/reward-records/{id}/retry` | 失败记录重试 | — |
| POST | `/api/marketing/trial-calculate` | 活动试算（item 未带 `unitPrice` 时经 product `price-batch` 自动补价/名称/规格） | 同 trade 试算结构（内部用） |
| GET | `/api/marketing/stats/activity` | 活动效果统计（最近 100 个活动） | `activityId?`；响应 `[{activityId, name, activityType, status, couponGranted, couponUsed, rewardSuccess, rewardFailed, exchangeCount, quotaTotal, quotaUsed}]` |
| GET | `/api/marketing/stats/coupon-points` | 券与积分报表（当前租户）：券状态分布/核销率/转赠次数、发放渠道、近 7 日发放与核销趋势、发奖积分/成长（按事件类型）、积分商城兑换 | 响应 `{coupon:{total,unused,locked,used,expired,transfers,usedRate}, couponTrend:[{date,granted,used}×7], grantTypes:[{name,count}], points:{rewardSuccessCount,rewardFailedCount,rewardPointsIssued,rewardGrowthIssued,exchangeCount,exchangePointsCost,exchangeCashCost}, pointsByBiz:[{bizType,records,points,growth}]}` |

### 2.8 trade（8108）

| 方法 | 路径 | 说明 | 关键参数 / 响应 |
|---|---|---|---|
| GET | `/api/trade/stats/orders` | **订单数据报表**（按数据范围聚合） | 响应 `OrderStatsVO`：`totalOrders/todayOrders/paidOrders/refundOrders/paidAmount/todayPaidAmount/promoAmount/refundAmount/avgTicket/byStatus/byType/daily(近7日 MM-dd)/topStores(前5)` |
| POST | `/api/trade/calculate` | 8 步试算（不写库） | `{storeId, memberId?, items:[{productId, skuId?, qty}], couponInstanceId?, usePoints?}`；响应含 `items/steps/promos/availableCoupons/totalAmount/promoAmount/couponAmount/pointsAmount/payableAmount/calcHash` |
| POST | `/api/trade/orders` | 下单（幂等） | 头 `Idempotency-Key`；body `{storeId, memberId?, items, couponInstanceId?, usePoints?, calcHash}`；响应 `{orderNo, payNo, payableAmount, status, expireTime, ...}`；错误 40902/40904/40905/40906/40901/40909 |
| GET | `/api/trade/orders` | 订单分页（数据范围收敛） | `pageNum/pageSize/status/orderType/memberId/storeId` |
| GET | `/api/trade/orders/{orderNo}` | 订单详情（items/promos/steps/review/支付信息） | 越权 40301/40401 |
| POST | `/api/trade/orders/{orderNo}/cancel` | 取消（仅 CREATED，释放库存/积分/券、关支付单） | `{reason?}`；重复取消幂等 |
| POST | `/api/trade/orders/{orderNo}/refund` | 退款（**支持部分退款/多次退款**）：`amount` 缺省退剩余可退；累计≤实付；全额退完置 REFUNDED 并回补库存/返还抵扣积分并追回活动奖励积分/成长值，部分退款保持 PAID/COMPLETED 且不释放资源；券不退回 | `{amount?, reason?}` → `{orderNo, orderStatus, refundNo, refundStatus, amount, reason, refundedAmount, remainingRefundable, fullRefund}`；超可退/金额≤0 40001，状态不符 40904 |
| POST | `/api/trade/orders/{orderNo}/review` | 评价（1–5 星） | `{rating, content?}` |
| POST | `/api/trade/seckill-orders` | 秒杀下单（固定活动价，不走 8 步试算） | 头 `Idempotency-Key`（可选）；`{activityId, skuId, qty, storeId, memberId}`；超 perLimit 40901、活动时间 40908 |
| POST | `/api/trade/group-buy/groups` | 拼团开团 | `{activityId, productId, qty, storeId, memberId}` |
| POST | `/api/trade/group-buy/groups/{id}/join` | 参团（满员/过期 40910，同会员重复参团 40001） | `{memberId, productId?, qty?, storeId?}` |
| GET | `/api/trade/group-buy/groups/{id}` | 团详情（成员列表、need、状态） | — |
| POST | `/api/trade/redeem-codes/{code}/verify` | 核销码核销（UNUSED→USED） | `{verifyStoreId}`；重复 40904（带核销时间）、不存在 40401 |

**购物车（2026-12-21 新增，门户/后台通用）**：

| 方法 | 路径 | 说明 | 请求 | 响应 |
|---|---|---|---|---|
| GET | `/api/trade/cart` | 购物车列表（实时算价） | `storeId`（必填）、`memberId?`（不传用当前用户） | `{storeId, memberId, totalQty, totalAmount, allSaleable, items:[{id, storeId, productId, skuId, qty, productName, spec, unit, price, saleable, amount}]}` |
| POST | `/api/trade/cart/items` | 加入购物车（同商品同规格合并，上限 99） | `{storeId, productId, skuId?, qty(1~99), memberId?}` | 同购物车列表 |
| PUT | `/api/trade/cart/items/{id}` | 修改数量（`qty<=0` 删除） | `{qty}` | 同购物车列表 |
| DELETE | `/api/trade/cart/items/{id}` | 删除条目 | 路径 id | 同购物车列表 |
| DELETE | `/api/trade/cart` | 清空该门店购物车 | `storeId`、`memberId?` | 空购物车 |


### 2.9 pay（8109）

| 方法 | 路径 | 说明 | 关键参数 / 响应 |
|---|---|---|---|
| POST | `/api/pay/payments` | 创建支付单（ORDER 可省略——下单自动建；TOPUP 由本接口建） | `{bizType:"ORDER"|"TOPUP", amount, storeId?, memberId?, bizNo?, payNo?}`；响应 `PaymentVO`（`payNo, status, amount, bizType, ...`） |
| GET | `/api/pay/payments/{payNo}` | 查询支付单（按数据范围） | 响应 `PaymentVO` |
| POST | `/api/pay/mock-notify` | **模拟支付回调**（幂等；金额校验 40903；FAILED 后再回调 40904） | `{payNo, amount, success}`；响应 `{changed, bizResult, status, ...}`（ORDER→`ORDER:PAID`/trade 通知；TOPUP→含 `giftAmount/balance`） |
| POST | `/api/pay/refunds` | 对外退款（仅 TOPUP 等非订单支付单；按支付单归属校验数据范围） | `{payNo, amount, bizNo?, reason?}`；跨店 40301；`bizType=ORDER` 40001「订单退款请调用 /api/trade/orders/{orderNo}/refund」；超退 40001「退款金额超过可退金额」 |

> 支付单号规则：订单支付单 `payNo = "P" + orderNo.substring(1)`；充值 `PT` + 时间 + 序号；退款 `R` 开头；核销码 `RC` + 10 位 Base32。

---

## 3. 内部接口（`/internal/**`，不对外，仅服务间 Feign）

| 提供方 | 方法 | 路径 | 调用方 / 用途 |
|---|---|---|---|
| system | GET | `/internal/system/users/auth` | auth 登录：按 `tenantCode + username` 取账号/密码哈希/角色/数据范围 |
| system | POST | `/internal/system/users/{userId}/login-success` | auth：更新最近登录时间 |
| org | GET | `/internal/org/stores/{id}` | member/product/trade：校验门店存在与归属 |
| org | GET | `/internal/org/stores?ids=&brandId=` | 批量门店查询 |
| member | GET | `/internal/member/rules/effective` | marketing/trade 试算取生效会员规则 |
| member | POST | `/internal/member/members/register` | trade：会员自动注册（如需要）；`eventType` 可选 `REGISTER`/`OPEN_CARD`/`JOIN_MEMBER`（默认 REGISTER），重复手机号幂等返回并重发同一 bizKey |
| member | GET | `/internal/member/members/{id}`、`/members/batch` | 批量取会员摘要 |
| member | POST | `/internal/member/points/check`、`/points/deduct`、`/points/release`、`/points/add`、`/points/refund`、`/points/change` | trade/marketing/pay：积分校验、扣减、回补、返还（幂等 bizNo） |
| member | GET | `/internal/member/members/ids` | marketing 精准营销：全员发券取会员 ID |
| member | POST | `/internal/member/growth/add` | trade/marketing：成长值累加 + 重算等级（触发 LEVEL_UP） |
| member | POST | `/internal/member/growth/change` | 退款追回奖励：成长值负数扣减（最高扣到 0、不降级、`GROWTH_CHANGE` 流水按 bizNo 幂等） |
| member | POST | `/internal/member/balance/add` | marketing 充值结算：余额入账（幂等） |
| member | POST | `/internal/member/segments/preview` | marketing 精准营销预览 |
| member | GET | `/internal/member/segments/{id}/members` | marketing 精准营销执行取分群成员 |
| product | POST | `/internal/product/price-batch` | marketing/trade：批量取门店生效价与商品信息 |
| product | POST | `/internal/product/stock/reserve`、`/stock/release`、`/stock/settle` | trade：预扣/释放/结算库存（DB 条件更新 `stock >= qty`） |
| marketing | POST | `/internal/marketing/calculate` | trade 试算（8 步计价） |
| marketing | POST | `/internal/marketing/coupons/lock`、`/release`、`/use` | trade 下单锁券/失败释放/支付核销 |
| marketing | POST | `/internal/marketing/coupons/grant` | trade/pay 发券 |
| marketing | POST | `/internal/marketing/rewards/dispatch` | trade `orderPaid` 后发奖（ORDER_REWARD） |
| marketing | POST | `/internal/marketing/rewards/revoke` | trade 退款后追回奖励（按累计退款比例增量追回积分/成长值，券不追回，幂等 orderNo+refundNo） |
| marketing | POST | `/internal/marketing/topup/settle` | pay 充值回调结算赠送 |
| marketing | POST | `/internal/marketing/seckill/reserve`、`/release` | trade 秒杀预占/取消回补 |
| marketing | GET | `/internal/marketing/activities/{id}/snapshot` | trade 拼团/秒杀活动快照 |
| trade | POST | `/internal/trade/orders/{orderNo}/paid` | pay：支付成功驱动订单 PAID（券核销/库存结算/发奖） |
| trade | POST | `/internal/trade/redeem-codes` | marketing 积分商城兑换生成核销码 |
| pay | POST | `/internal/pay/payments` | trade 下单后创建支付单 |
| pay | POST | `/internal/pay/payments/{payNo}/close` | trade 取消/关单同步关支付单 |
| pay | POST | `/internal/pay/refunds` | trade 退款调 pay |

### 3.1 同步调用链

```
auth ──▶ system(/users/auth)
trade ──▶ product(price-batch, stock/*)   ──▶ member(rules/effective, points/*, growth/add)
      ──▶ marketing(calculate, coupons/*, rewards/dispatch, seckill/*, snapshot)
      ──▶ pay(payments)
      ──▶ org(/stores/{id})
pay(orderPaid) ──▶ trade ──▶ marketing(rewards/dispatch) / member(points|growth add) / product(stock settle)
pay(topup) ──▶ marketing(topup/settle) ──▶ member(balance/add, points/add, coupons/grant)
marketing(exchange) ──▶ trade(redeem-codes) / member(points/deduct)
```
> 全部为同步 Feign（`TODO M3` 换 RocketMQ：`PAY_SUCCESS`/`CFG_CHANGED`/`ORDER_CLOSED` 等领域事件）；同步深度 ≤2。

---

## 4. 关键流程示例

### 4.1 登录

```http
POST /api/auth/login
Content-Type: application/json

{"tenantCode":"weiduoduo","username":"chain_admin","password":"123456"}
```
```json
{"code":0,"msg":"ok","data":{"accessToken":"eyJhbGciOiJIUzI1NiJ9....","tokenType":"Bearer","expiresIn":1800,"userId":10001,"tenantId":1,"username":"chain_admin","displayName":"连锁管理员","roleCodes":["CHAIN_ADMIN"],"dataScope":"ALL"},"traceId":"..."}
```

### 4.2 试算（8 步）

```http
POST /api/trade/calculate
Authorization: Bearer <token>

{"storeId":101,"memberId":1001,"items":[{"productId":501,"qty":2}],"usePoints":50}
```
```json
{"code":0,"msg":"ok","data":{
  "items":[{"productId":501,"productName":"...","qty":2,"unitPrice":"28.00","amount":"56.00"}],
  "totalAmount":"56.00","promoAmount":"11.00","couponAmount":"0.00","pointsAmount":"0.00","payableAmount":"45.00",
  "steps":[{"step":"ITEM_PRICE","afterAmount":"56.00"},{"step":"QTY","afterAmount":"56.00"},{"step":"COMBO","afterAmount":"56.00"},
           {"step":"MEMBER","afterAmount":"50.40"},{"step":"FULL","afterAmount":"45.00"},{"step":"COUPON","afterAmount":"45.00"},
           {"step":"POINTS","afterAmount":"45.00"}],
  "calcHash":"32a9f37b8e4af8b52003455add54a9883156a28a7f25fe1d0420233a3a39d1cd"}}
```
> 实际金额随会员规则/活动/券变化；`steps` 与 `promos` 为简化示例，以响应实际值为准。

### 4.3 下单（幂等）+ 支付回调

```http
POST /api/trade/orders
Authorization: Bearer <token>
Idempotency-Key: ord-demo-001

{"storeId":101,"memberId":1001,"items":[{"productId":501,"qty":2}],"calcHash":"32a9f37b..."}
```
```json
{"code":0,"msg":"ok","data":{"orderNo":"O202612161428177810","status":"CREATED","payableAmount":"45.00","payNo":"P202612161428177810","expireTime":"2026-12-16 14:43:17"}}
```
```http
POST http://<pay-host>:8109/api/pay/mock-notify
Content-Type: application/json

{"payNo":"P202612161428177810","amount":"45.00","success":true}
```
```json
{"code":0,"msg":"ok","data":{"changed":true,"bizResult":"ORDER:PAID"}}
```
- 重复同一 `mock-notify`：`{"changed":false,"bizResult":"ORDER:PAID"}`（仍重推业务，幂等）。
- 金额不符：`{"code":40903,"msg":"支付金额不符"}`；已 FAILED 再回调：`40904`。
- 同 `Idempotency-Key` 重放：同摘要返回同一订单（并补建支付单）；不同摘要 `40902`；处理中 `40909`。

### 4.4 充值（TOPUP）

```http
POST /api/pay/payments
Authorization: Bearer <token>

{"bizType":"TOPUP","amount":100,"storeId":101,"memberId":1001}
```
```json
{"code":0,"msg":"ok","data":{"payNo":"PT202612161307303475","bizType":"TOPUP","status":"INIT","amount":"100.00"}}
```
```http
POST /api/pay/mock-notify
{"payNo":"PT202612161307303475","amount":"100.00","success":true}
```
```json
{"code":0,"msg":"ok","data":{"changed":true,"bizResult":"TOPUP:gift=20.00, balance=120.00","giftAmount":"20.00","balance":"120.00"}}
```

### 4.5 订单报表

```http
GET /api/trade/stats/orders
Authorization: Bearer <token>
```
```json
{"code":0,"msg":"ok","data":{
  "totalOrders":3,"todayOrders":3,"paidOrders":2,"refundOrders":1,
  "paidAmount":"68.75","todayPaidAmount":"68.75","promoAmount":"19.25","refundAmount":"23.75","avgTicket":"34.38",
  "byStatus":[{"status":"CREATED","count":1,"amount":"0.00"},{"status":"PAID","count":1,"amount":"45.00"},
              {"status":"COMPLETED","count":0,"amount":"0.00"},{"status":"REFUNDING","count":0,"amount":"0.00"},
              {"status":"REFUNDED","count":1,"amount":"23.75"},{"status":"CLOSED","count":0,"amount":"0.00"}],
  "byType":[{"orderType":"NORMAL","count":3,"amount":"68.75"}],
  "daily":[{"date":"12-14","orderCount":0,"paidAmount":"0.00"}, "... 7 天 ...", {"date":"12-16","orderCount":3,"paidAmount":"68.75"}],
  "topStores":[{"storeId":101,"orderCount":1,"paidAmount":"45.00"},{"storeId":102,"orderCount":1,"paidAmount":"23.75"}]}}
```
> 口径：`paidOrders/paidAmount/promoAmount/avgTicket/toppedStores` 仅统计发生过支付（`paidTime` 非空）的订单，含后续退款单；`refundAmount` 为 `REFUNDED` 订单实付合计；`avgTicket = paidAmount / paidOrders`；金额均为两位小数字符串；数据范围 ALL/BRAND/STORE/member 自动收敛（空范围返回全 0 与空数组）。

---

## 5. 字段与枚举速查

| 枚举 | 取值 |
|---|---|
| 数据范围 `dataScope` | `ALL` / `BRAND` / `STORE` / `CUSTOM`（当前角色预设前三种 + 会员本人按 `memberId=userId` 兜底） |
| 活动类型 `activity_type` | 61 个（60 玩法 + `COUPON`），清单见 `docs/00-功能蓝图-v2.0.md` 与 `ActivityTypeEnum`；当前开放实现：`COUPON`、计价类（满减/满折/特价/会员折扣/积分抵扣等）、`POINTS_MALL`、`SECKILL`、`GROUP_BUY`、`COUPON_DIRECTED`、`TOPUP`（`TOPUP_FULL_GIFT`/`TOPUP_FIXED_GIFT`）、`ORDER_REWARD` |
| 活动状态 | `DRAFT` / `ENABLED` / `DISABLED` / `EXPIRED` |
| 订单状态 | `CREATED` / `PAID` / `COMPLETED` / `REFUNDING` / `REFUNDED` / `CLOSED` |
| 订单类型 | `NORMAL` / `SECKILL` / `GROUP_BUY` |
| 券实例状态 | `UNUSED` / `LOCKED` / `USED` / `EXPIRED` |
| 支付单状态 | `INIT` / `SUCCESS` / `FAILED` / `CLOSED` |
| 支付业务类型 | `ORDER` / `TOPUP` |
| 商品类型 / 价格来源 | `CHAIN` / `STORE`；`OVERRIDE` / `SKU` / `SUGGEST` |
| 会员规则 key | `MEMBER.DISCOUNT` `POINT.EARN_PER_YUAN` `POINT.MAX_DEDUCT_RATE` `POINT.DEDUCT_PER_POINT` `POINT.EXPIRE_DAYS` `GROWTH.PER_YUAN` `SIGN_IN.POINTS` |
| 规则作用域 | `TENANT` / `BRAND` / `STORE`（另 `DEFAULT` 为平台默认仅读） |

---

## 6. 版本与兼容

- 当前为演示版 v2.0.0-SNAPSHOT，无版本前缀（`/api/...`）；破坏性变更需同步更新 `frontend/admin/src/api/*.ts`、`docs/08` 与本文档。
- 新增接口遵循：路径 `/api/<域复数>/<资源>`（kebab-case）、统一返回 `R<T>`、分页 `PageResult`、金额字符串、时间 `yyyy-MM-dd HH:mm:ss`；内部接口放 `/internal/<服务>/...` 不得经网关暴露。
> **接口级权限（2026-12-21）**：所有 `/api/**` 业务接口按 `@RequiresPermission` 校验权限点（如 `member:member:list`、`marketing:coupon:grant`、`trade:order:refund`、`pay:payment:write`）；无权限返回 HTTP 403 + `code=40301`（`message` 含缺失权限点），未登录 401 + `40101`；登录响应与 `GET /api/auth/me` 返回 `permissions`（`*` 为全部权限）；`/api/auth/login` 白名单、`/api/auth/me` 仅需登录、`/internal/**` 由 `X-Internal-Token` 保护不经网关。

- 外部压测/联调请使用测试租户 `weiduoduo` / `xiaochen` 与演示账号（`chain_admin` 等，口令 `123456`）；`POST /api/pay/mock-notify` 须登录（经网关带 Bearer token，已不在白名单），按租户+数据范围校验支付单，`PAY_MOCK_ENABLED=false` 可关闭（生产替换真实渠道验签）；`/internal/**` 须带 `X-Internal-Token`（仅服务间 Feign 自动附加，网关不转发）。

### AI 助手接口（2026-12-18）

| 方法 | 路径 | 说明 | 请求 | 响应 |
|---|---|---|---|---|
| POST | `/api/product/ai/order-assistant` | AI 智能客服 · 推荐点餐（需登录网关头；按门店在售菜单与生效价） | `{storeId, message, history?:[{role:"user"\|"assistant", content}]}`（message ≤300 字） | `{reply, source("LLM"\|"RULE"\|"RULE_FALLBACK"), sourceLabel, storeId, storeName, recommendations:[{productId,name,spec,unit,categoryName,unitPrice,qty,subtotal,joinMemberDiscount,reason}], totalAmount, suggestions[]}` |
| POST | `/api/marketing/ai/activity/draft` | 营销活动智能助手：自然语言/语音文本 → 活动草案（不落库） | `{text}`（≤300 字） | `{valid, source, sourceLabel, reply, error?, activityType, activityTypeName, name, description, scopeType, ruleJson, startTime, endTime, warnings[], suggestions[]}` |
| POST | `/api/marketing/ai/activity/create` | 营销活动智能助手：确认创建（`enable=true` 创建后立即启用） | `{activityType, name, description, scopeType, ruleJson, startTime, endTime, enable}` | `{activity: ActivityVO, enabled, enableError?, reply}` |
| POST | `/api/marketing/ai/agent/run` | AI 营销 Agent（多步执行）：一句话目标 → Function Calling 工具调用循环（最多 8 轮）/ 内置规则多步规划，返回执行轨迹与结果，并落库 `ai_agent_run` | `{goal}`（≤300 字） | `{runId?, goal, reply, source("AGENT_LLM"\|"AGENT_RULE"\|"AGENT_RULE_FALLBACK"), sourceLabel, success, stepCount, totalElapsedMs, steps:[{index, thought?, tool?, args?, result?, ok?, elapsedMs?}], suggestions[], activityIds[], segmentId?, segmentCount?, campaignTotal?, campaignSent?, campaignSkipped?, campaignFailed?}` |
| GET | `/api/marketing/ai/agent/runs` | 营销 Agent 执行历史（落库 `ai_agent_run`，按时间倒序分页，摘要不含 steps） | `pageNum`（默认 1）、`pageSize`（默认 10，≤50） | `PageResult<{id, goal, reply, source, sourceLabel, success, stepCount, totalElapsedMs, activityIds[], segmentId?, createdAt, steps:[]}>` |
| GET | `/api/marketing/ai/agent/runs/{id}` | 营销 Agent 执行历史详情（含完整执行轨迹 steps） | 路径 `id`；记录不存在/跨租户 40401 | `{id, goal, reply, source, sourceLabel, success, stepCount, totalElapsedMs, activityIds[], segmentId?, createdAt, steps:[{index, thought?, tool?, args?, result?, ok?, elapsedMs?}]}` |
| POST | `/api/product/ai/order-agent` | AI 客服 Agent（只读工具多步执行）：一句话咨询 → Function Calling 工具循环（最多 8 轮）/ 内置规则工具规划，返回结果与执行轨迹，并落库 `ai_agent_run` | `{storeId, message(≤300 字), memberId?, history?:[{role, content}]}` | `{runId?, reply, source("AGENT_LLM"\|"AGENT_RULE"\|"AGENT_RULE_FALLBACK"), sourceLabel, success, storeId, storeName, stepCount, totalElapsedMs, steps:[{index, thought?, tool?, args?, result?, ok?, elapsedMs?}], recommendations:[同 order-assistant], totalAmount, suggestions[]}` |
| GET | `/api/product/ai/order-agent/runs` | 客服 Agent 执行历史（落库 `ai_agent_run`，分页摘要不含 steps） | `pageNum`（默认 1）、`pageSize`（默认 10，≤50） | `PageResult<{id, message, reply, source, sourceLabel, success, stepCount, totalElapsedMs, createdAt, steps:[]}>` |
| GET | `/api/product/ai/order-agent/runs/{id}` | 客服 Agent 执行历史详情（含完整轨迹 steps） | 路径 `id`；记录不存在/跨租户 40401 | `{id, message, reply, source, sourceLabel, success, stepCount, totalElapsedMs, createdAt, steps:[{index, thought?, tool?, args?, result?, ok?, elapsedMs?}]}` |

> 说明：AI 相关接口在 `AI_ENABLED=false` 或未配置 `AI_API_KEY` 时自动使用内置规则引擎（离线可演示），响应 `source` 标注来源；配置后走 OpenAI 兼容 `/chat/completions`，失败自动降级 `RULE_FALLBACK`。未识别/校验失败返回 HTTP 200 且 `valid=false`（由前端展示原因与建议示例）；缺少必填参数返回 40001；未登录 40101。

> AI Agent 工具清单（大模型 Function Calling 与规则规划共用）：`validate_activity_rule`、`create_activity`、`enable_activity`、`get_activity`、`preview_segment`、`create_segment`、`execute_campaign`、`query_campaign_result`。可操作类型 = 22 类免明细玩法 + `COUPON` + `COUPON_DIRECTED`。
> 会员服务内部接口新增（网关不转发）：`POST /internal/member/segments`（`{tenantId, operatorId?, name, ruleJson, refresh?}` → `{segmentId, count}`，默认立即刷新成员快照）、`POST /internal/member/segments/{id}/refresh?tenantId=`（→ 命中人数）。
> 客服 Agent 跨服务只读内部接口新增（网关不转发）：`GET /internal/marketing/members/{memberId}/coupons?tenantId=&status=&limit=`（→ `{memberId, total, usable, coupons:[{instanceId, activityId, name, couponType, thresholdAmount, discountAmount, discountRate, scopeType, scopeId, status, validFrom, validTo}]}`，`limit` 1~50 默认 20，`status` 如 `USABLE`）、`GET /internal/trade/orders/{orderNo}?tenantId=`（→ `{orderNo, orderType, status, storeId, memberId, totalAmount, promoAmount, couponAmount, pointsAmount, payableAmount, paidAmount, createdAt, paidTime, closedTime, items:[{productName, spec, qty, finalUnitPrice, amount}]}`）。
> 客服 Agent 工具清单（大模型 Function Calling 与规则规划共用，全部只读）：`search_menu`、`recommend_combo`、`calc_order_price`、`get_store_info`、`get_member_info`、`list_member_coupons`、`query_order`；规则规划优先级：订单号 → 试算（需匹配在售商品+数量）→ 会员券（需会员ID）→ 会员资料（需会员ID）→ 门店 FAQ/问候 → 搭配推荐。`ai_agent_run` 表（`saas-marketing`/`saas-product` 各 V3 迁移）：`id, tenant_id, agent_type(MARKETING|ORDER_SERVICE), user_id, goal, source, source_label, success, reply, step_count, total_elapsed_ms, activity_ids, segment_id, steps_json, created_at`，按租户隔离，落库失败不影响主流程。
