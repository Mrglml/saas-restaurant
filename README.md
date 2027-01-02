# 食刻云

食刻云是一套餐饮管理系统，支持单店和连锁门店。顾客扫码点餐，店员在后台接单、出餐、收银。总部可以统一铺货、设置会员规则和促销活动，各门店分别管理售价、采购和库存。

[商家后台](http://47.98.59.19/) · [本地开发与部署](docs/deployment.md) · [服务架构与排障](docs/architecture-review.md)

## 试用

演示站使用模拟支付和退款，不涉及真实资金。数据由所有试用者共享，请勿填写真实顾客信息。

登录时填写租户编码 `weiduoduo`，密码为 `123456`。登录页也可以直接选择演示账号。

| 账号 | 角色 | 可查看的门店 |
| --- | --- | --- |
| `chain_admin` | 总部管理员 | 全部门店 |
| `brand_admin` | 品牌管理员 | 所属品牌的门店 |
| `store_mgr_101` | 西湖店店长 | 西湖店 |
| `store_mgr_102` | 滨江店店长 | 滨江店 |

单店示例使用租户 `xiaochen`、账号 `boss`，密码相同。

### 从点餐到出餐

1. 用店长账号登录，进入[桌台点餐码](http://47.98.59.19/trade/tables)，复制一张桌台的点餐链接，在浏览器里打开。也可以用手机扫描桌码。
2. 在点餐页选择菜品、规格和数量，以游客身份提交订单并完成模拟支付。
3. 回到[订单管理](http://47.98.59.19/trade/orders)，按订单号核对菜品和实付金额。在[后厨看板](http://47.98.59.19/trade/kitchen)查看待制作的菜品。

### 门店日常操作

| 要做的事 | 在哪里操作 |
| --- | --- |
| 总部给多家店上新菜 | [连锁运营中心](http://47.98.59.19/product/releases)可以预览铺货结果。新铺的商品库存为零，门店补录库存后才能销售。 |
| 根据原料余量备货 | 在[供应链与库存中心](http://47.98.59.19/supply)维护原料、供应商和菜品配方，查看补货建议，创建采购单并分批收货。 |
| 看会员有没有回来消费 | 在[经营参谋](http://47.98.59.19/ai/insight)输入“过去 30 天会员复购怎么样？发什么券合适？” |
| 核对会员优惠 | 在会员记录里看积分和余额，在订单里核对优惠券、积分抵扣和退款金额。 |

同一租户的会员可以跨店使用积分和余额。员工能查看哪些会员、订单和报表，取决于账号的角色和门店授权。

## 本地启动

以下命令适用于**首次启动的独立演示环境**，使用 JDK 8、Maven、Python 3 和 Docker Compose v2。请先确认本机的 3306、8080 和 8100 端口可用。

```powershell
if (-not (Test-Path deploy/.env)) { Copy-Item deploy/.env.example deploy/.env }
python deploy/provision_db.py
```

在 `deploy/.env` 中设置 `MYSQL_ROOT_PASSWORD`、`JWT_SECRET` 和 `INTERNAL_TOKEN`。生成器会为每个业务库创建独立的凭据文件。已有数据库或凭据时，请先看[升级注意事项](docs/deployment.md#升级注意事项)。

```powershell
mvn -DskipTests package
docker compose -f deploy/docker-compose.yml up -d --build
docker compose -f deploy/docker-compose.yml ps
```

启动后访问 [本地后台](http://localhost:8080/) 和 [网关健康检查](http://localhost:8100/actuator/health)。H5 点餐页需要从桌台链接进入。

开发时也可以[分别运行 Java 服务和前端](docs/deployment.md#分别启动服务)。大模型、Redis、RocketMQ 和 Nacos 都是可选项。模型配置和降级行为见[可选服务](docs/deployment.md#可选服务)。

## 代码目录

| 目录 | 内容 |
| --- | --- |
| [frontend/admin](frontend/admin) | 商家后台，Vue 3、TypeScript、Element Plus |
| [frontend/h5](frontend/h5) | 顾客扫码点餐 |
| [saas-api](saas-api) | 服务间的 Feign 接口、请求和响应类型 |
| [saas-common](saas-common)、[saas-framework](saas-framework) | 用户上下文、权限校验、异常处理、日志、缓存和消息组件 |
| [deploy](deploy) | 数据库账号初始化、Compose、Kubernetes 和 Nginx 配置 |
| [scripts](scripts) | 演示数据、接口测试和数据权限检查 |

后端使用 Spring Boot 2.7、Spring Cloud 和 MySQL 8。根目录的 [pom.xml](pom.xml) 包含 3 个公共模块和 12 个服务，端口及职责见[服务清单](docs/architecture-review.md#服务清单)。

## 运行测试

后端集成测试使用本机 MySQL 8，测试库名称以 `_test` 结尾。Flyway 会清空并重建测试库。请使用独立测试实例，账号需有建库、建表和清理测试数据的权限。

```powershell
mvn -B test
python deploy/test_provision_db.py
```

前端使用 Node.js 20 或更新版本。先构建后台，再构建 H5，最终发布目录为 `frontend/admin/dist`。

```powershell
npm --prefix frontend/admin ci
npm --prefix frontend/admin run typecheck
npm --prefix frontend/admin run build
npm --prefix frontend/h5 ci
npm --prefix frontend/h5 run typecheck
npm --prefix frontend/h5 test
npm --prefix frontend/h5 run build
```

[持续集成配置](.github/workflows/ci.yml)列出了自动执行的检查。[接口测试和数据准备](docs/deployment.md#接口测试和数据准备)需要运行中的服务。

仓库尚未声明开源许可证。第三方依赖按各自的许可证使用。
