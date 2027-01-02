# 服务架构与排障

[![食刻云项目架构](../assets/architecture.svg)](../assets/architecture.svg)

## 服务清单

后台和 H5 都从网关访问业务接口。网关和认证服务不连接业务库，其余服务各用一个 MySQL 库。表中端口为本地默认值。

| 模块 | 端口 | 数据库 | 主要职责 |
| --- | ---: | --- | --- |
| saas-gateway | 8100 | — | 路由、令牌校验、传递用户与租户信息 |
| saas-auth | 8101 | — | 登录、签发令牌 |
| saas-system | 8102 | saas_system | 租户、员工账号、角色与权限 |
| saas-infra | 8103 | saas_infra | 登录日志、操作日志 |
| saas-org | 8104 | saas_org | 品牌、门店与组织关系 |
| saas-member | 8105 | saas_member | 会员、积分、成长值与余额 |
| saas-product | 8106 | saas_product | 商品目录、门店售价、成品库存与预扣 |
| saas-marketing | 8107 | saas_marketing | 活动、优惠券与发奖 |
| saas-trade | 8108 | saas_trade | 桌台、购物车、订单、出餐与退款进度 |
| saas-pay | 8109 | saas_pay | 支付单、支付通知与退款流水 |
| saas-insight | 8110 | saas_insight | 经营分析与门店建议 |
| saas-supply | 8111 | saas_supply | 采购、收货、原料库存、配方与补货建议 |

## 一笔订单经过哪些服务

```mermaid
flowchart LR
  UI[商家后台] --> GW[网关]
  H5[扫码点餐] --> GW
  GW --> T[交易]
  T -->|计价、预扣| P[商品]
  P -->|核对配方、扣原料| S[供应链]
  S -->|编辑配方时查目录| P
  T -->|锁券、核销| M[营销]
  T -->|积分、余额| U[会员]
  T --> B[支付]
  U -->|会员事件| M
  GW --> A[经营参谋]
  A -->|补货测算| S
```

商品服务计算可售份数时，取成品库存和原料可制作份数中较小的值。没有配方时用商品成本，有配方但缺少原料成本时标为未知。供应链编辑配方只读商品目录，避免查询菜单时两个服务反复调用。

下单时，交易服务先记录要执行的步骤，再依次锁券、扣积分、预扣商品。商品服务先单独写入 `prod_supply_sync`，再开始预扣事务。供应链按租户、门店、订单号去重，按原料编号顺序加锁。商品预扣成功后，在同一事务中删除待核对任务。

## 按订单号排查故障

先按租户和订单号核对流水。一次请求可以用 `X-Trace-Id` 在网关和下游日志中查找 `trace=`。后台重试可能生成新的追踪号。以下 SQL 只读，分别在标题指定的库执行。

### 下单失败后优惠券仍被占用，或付款后积分未到账（saas_trade）

普通订单和堂食订单下单失败时，交易服务按相反顺序释放资源。进程中断后，未完成的占位单在 90 秒后进入恢复流程。只有全部释放成功，才能移除占位单。

支付确认和待处理步骤一起提交。营销服务超时时会沿用原业务号重试，只有确认未命中活动才改发基础积分。后台每 10 秒扫描一次，每批最多 50 单，失败后间隔 30 秒重试。

```sql
SELECT tenant_id, order_no, status, aborting, recovery_steps, recovery_attempts, recovery_at
FROM trade_order
WHERE recovery_at IS NOT NULL
ORDER BY recovery_at
LIMIT 50;
```

`aborting = 1` 表示下单失败后仍有资源待释放。`recovery_steps` 是位标记，库存为 1，抵扣积分为 2，优惠券为 4，营销奖励为 8，基础积分和成长值为 16。例如 5 表示库存和券都未处理完。正常取消另查 `release_steps`，退款查退款流水。不要手动清除标记或修改余额。

### 取消后原料库存没有恢复（saas_product）

成品回补和原料释放任务一起提交。后台每 2 秒取最多 50 条到期任务，失败后 30 秒再试。供应链按原始耗料流水回补，即使配方已修改也按原用量恢复。

```sql
SELECT COUNT(*) AS overdue, MIN(due_at) AS oldest_due
FROM prod_supply_sync
WHERE due_at <= NOW();
```

预扣超时或进程退出时，后台在 60 秒后核对预扣记录。已提交且未取消的订单保留耗料，其余订单释放原料。取消后同一订单号不能再次预扣。积压持续增长时，查日志中的 `supply_release_due` 和 `order_recovery_backlog`，核对供应链健康状态、内部令牌和数据库连接。不要删除待处理任务。

### 菜单能显示但无法下单

检查商品库的 `prod_supply_policy`。只有成功确认门店没有配方后，商品服务才能单独根据成品库存接单。首次写入非空配方前，供应链会通知商品服务恢复校验并更新版本。直接往数据库导入配方会绕过这一步。

需要校验配方时，菜单和试算可以使用同租户、同门店、同版本下 60 秒内的可售量和成本快照。重启会清空快照。下单预扣必须实时核对原料，供应链超时时仍会失败。删除最后一份配方或写入失败后，门店也可能继续要求校验。

### 会员已签到但没有收到活动奖励（saas_member）

注册、开卡、入会、签到和邀请与对应事件一起写入数据库。后台每 1.5 秒领取最多 32 条，启用 RocketMQ 时优先发消息，未启用或发送失败时通过 Feign 调用营销服务。异常中断后约 60 秒可重新领取，已发送记录保留 30 天。

```sql
SELECT event_type, COUNT(*) AS pending, MAX(attempts) AS max_attempts, MIN(created_at) AS oldest
FROM mem_event_outbox
WHERE sent_at IS NULL
GROUP BY event_type;
```

有积压时搜索日志中的 `MEMBER_EVENT pending`。有 `sent_at` 只说明营销服务或消息中间件已接收。还要按业务号核对营销发奖流水和 RocketMQ 消费重试记录。事件可能重复投递，营销服务按业务号去重。

### 经营参谋缺少部分数据

先确认账号有对应门店的权限，再看报告中标出的缺失来源。每个实例有 8 个查询线程，队列可容纳 32 个任务。并行取数最多等待 3.5 秒，权限查询和大模型响应另计。排查响应慢的问题时，分别核对这三段耗时。
