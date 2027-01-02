# 本地开发与部署

首次用 Docker Compose 启动，按 [README](../README.md#本地启动) 操作。下文命令从仓库根目录执行，终端示例使用 PowerShell。

## 升级注意事项

**旧版商品库升级前先处理供应链数据。** [商品库 V12](../saas-product/src/main/resources/db/migration/V12__supply_sync.sql) 会删除旧采购、配方、原料等表以及 `prod_product_store.recipe_version`，不会自动把历史记录移到 `saas_supply`。Flyway 在应用启动时执行迁移。

1. 停止下单、收货和配方变更，停用旧供应链服务。备份数据库、凭据、配置和当前应用版本，先在副本上验证恢复。
2. 要保留历史记录时，先迁移并按租户、门店核对库存、采购单和耗料流水。确认数据一致、配方校验策略生效后再升级。直接写入配方表会绕过商品服务的校验。
3. 已有 MySQL 数据卷不会重新执行初始化脚本。需要新建服务账号时，先核对已有账号和授权，再由管理员导入本环境生成的 `init.sql`。不要删除数据卷或重复创建账号。
4. 商品和供应链都就绪后，核对菜单可售份数、下单扣料和取消回补。检查[待处理任务](architecture-review.md#按订单号排查故障)，确认正常后再恢复营业。若已执行删除表的迁移，回滚时需同时恢复匹配的数据库备份和应用版本。

### 数据库账号

[账号生成器](../deploy/provision_db.py) 为每个业务库创建独立的 `svc_*` 账号，只授予本库读写和 Flyway 迁移所需权限。MySQL 8 的 `partial_revokes` 应关闭，授权语句用反斜杠转义库名中的下划线。生成器遇到已有目录会停止。请限制私密目录的访问权限，勿提交密码、密钥或初始化文件。

- Compose 默认生成允许容器网络连接的账号，主机匹配为 `%`。限制 MySQL 的网络入口。首次创建数据卷时，MySQL 自动执行 `deploy/db-private/init.sql`。
- systemd 单机部署使用 `python3 deploy/provision_db.py --local --target /受控目录/db-private`。在公共配置之后为各服务加载对应的 `EnvironmentFile`。切换后核对 MySQL 会话和授权，移除共享数据库凭据。
- Kubernetes 使用独立生成的凭据。初始化数据库并创建 `saas` 命名空间后，为每个业务服务创建 Secret。例如会员服务使用 `kubectl -n saas create secret generic saas-db-member --from-env-file=deploy/db-private/member.env`。其余服务替换两处 `member`。从共享 Secret 移除 `DB_USERNAME`、`DB_PASSWORD`，核对镜像和配置后应用 [Kustomize 清单](../deploy/k8s/kustomization.yaml)。

## 分别启动服务

### 后端

使用 JDK 8、Maven 和本机 MySQL 8。以下步骤针对空白开发实例，已有数据库请先阅读[升级注意事项](#升级注意事项)。

1. 按[服务清单](architecture-review.md#服务清单)创建 10 个同名业务库，字符集用 `utf8mb4`。运行 `python deploy/provision_db.py --local`。此模式只为本机回环地址创建账号，不建库。
2. 从仓库根目录执行 `mysql -u root -p`，登录后输入 `source deploy/db-private/init.sql`。检查授权是否成功，然后退出 MySQL。
3. 执行 `mvn -DskipTests package`。为所有进程配置相同的 `JWT_SECRET`（至少 32 字节）和 `INTERNAL_TOKEN`，两者使用不同的随机值。直接启动 Java 不会自动读取 Compose 的 `deploy/.env`。
4. 每个服务单独打开一个终端。以下以会员服务为例，把 `member` 换成对应的服务名。网关和认证服务跳过读取凭据的步骤。

```powershell
$name = 'member'
if ($name -notin 'gateway', 'auth') {
    Get-Content "deploy/db-private/$name.env" | ForEach-Object {
        $pair = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($pair[0], $pair[1], 'Process')
    }
}
java -jar "saas-$name/target/saas-$name-2.0.0-SNAPSHOT.jar"
```

在隔离的演示环境中，系统服务可设置 `SAAS_DEMO_INIT_PASSWORDS=true` 初始化演示密码。交易和支付服务均需开启 `PAY_MOCK_ENABLED=true` 才能完整试用模拟支付。正式环境关闭这两个开关及 `C_DEMO_LOGIN_ENABLED`，并检查 Flyway 的种子数据配置。

### 前端

安装依赖后，在两个终端分别启动 H5 和后台。

```powershell
npm --prefix frontend/h5 ci
npm --prefix frontend/h5 run dev
```

```powershell
npm --prefix frontend/admin ci
$env:VITE_H5_BASE_URL = 'http://127.0.0.1:5174/h5'
npm --prefix frontend/admin run dev
```

打开 [商家后台](http://127.0.0.1:5173/)，在“桌台点餐码”复制链接。手机扫码时，把 H5 地址换成手机可访问的主机地址，并确保开发服务器监听该网络接口。两个前端默认代理到 `http://localhost:8100`，可通过 `VITE_API_PROXY_TARGET` 修改。

发布时先构建后台，再构建 H5。H5 输出到 `frontend/admin/dist/h5`，重新构建后台会清空该目录。也可执行 `docker build -f frontend/admin/Dockerfile frontend` 一起打包。

## 可选服务

Compose 读取 [deploy/.env.example](../deploy/.env.example) 对应的环境变量。容器内的 `127.0.0.1` 指向容器自身，连接外部中间件时需填写容器可访问的地址。

| 需求 | 配置 | 未启用时 |
| --- | --- | --- |
| 调用在线大模型 | 设置 `AI_ENABLED=true`、`AI_BASE_URL`、`AI_MODEL` 和 `AI_API_KEY`，服务需兼容 OpenAI 的 `/chat/completions` | 使用内置规则 |
| 共享缓存与分布式锁 | `SAAS_REDIS_ENABLED=true`、`REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` | 使用本地缓存 |
| 投递会员事件 | `SAAS_MQ_ENABLED=true`、`ROCKETMQ_NAMESERVER` | 后台通过 Feign 通知营销服务 |
| 服务注册与发现 | `NACOS_ENABLED=true`、`NACOS_ADDR` | 使用各服务的直连地址 |

### H5 会员登录

游客可以直接下单。会员短信登录需要在交易服务设置 HTTPS 地址 `C_SMS_URL`、`C_SMS_TOKEN` 和至少 32 字节的随机密钥 `C_SMS_SECRET`。短信服务接收带 Bearer 认证的 JSON POST，字段为 `phone`、`code`、`tenantId`、`purpose`（`MEMBER_LOGIN`）和 `expiresIn`（300 秒），成功返回 2xx。验证码 60 秒内不可重发，最多尝试 5 次。

### 支付与退款

支付成功通知需携带 `tenantId` 和 `payNo`。订单部分退款和通过 `/api/pay/refunds` 发起的充值退款，必须提供 `requestId`，格式为 `[a-zA-Z0-9._:-]{1,64}`。每笔新退款使用新编号，超时重试沿用原编号和金额。订单退款省略 `amount` 时退剩余可退金额。

订单退款结果不明时，后台按分钟重试。充值退款结果不明时，用原编号重试。若历史退款处于 `INIT` 且没有请求号，需先人工对账，该支付单才能继续退款。

## 接口测试和数据准备

日常验收用[租户集成脚本](../scripts/tenant_integration.py)通过线上网关访问正式业务库。它只使用已约定的演示账号，不读取数据库密码。以下 PowerShell 命令在本机仓库根目录执行，脚本通过 SSH 在演示主机上访问回环地址的网关。

```powershell
$OutputEncoding = [Text.UTF8Encoding]::new($false)
Get-Content -Raw -Encoding utf8 scripts/tenant_integration.py | ssh -o BatchMode=yes -o StrictHostKeyChecking=yes root@47.98.59.19 'python3 -'
```

1. 核对 `weiduoduo` 和 `xiaochen` 的租户 ID 分别为 1、2。确认两者仍是测试租户，西湖店 101 的商品 501 有库存。
2. 在西湖店创建一笔未付款订单。用另一租户查询同一订单应返回 `40401`。重复提交相同请求应只预扣一份库存。
3. 脚本在退出前尝试取消本次订单，核对库存恢复。已取消订单和审计记录会保留。测试期间同一商品的其他交易也会改变库存，核对失败时请按输出的订单号查看明细。遇到超时先核对订单状态，避免重复下单。

本地 `mvn test` 执行无需重建数据库的用例。完整回归由 GitHub Actions 在一次性 MySQL 容器中运行，容器使用与业务服务相同的库名，任务结束后销毁。租户过滤仅作用于业务查询，不能限制 Flyway 清表的范围。

以下旧脚本用于批量造数或模拟支付，会改变会员、活动和交易记录。仅在独立环境按需使用，日常验收不运行。

```powershell
python scripts/seed_demo_data.py --base http://127.0.0.1:8100
python scripts/e2e_smoke_test.py --base http://127.0.0.1:8100
python scripts/datascope_probe.py
```
