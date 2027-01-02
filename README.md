<p align="center">
  <img src="frontend/admin/public/mark.svg" width="76" alt="食刻云">
</p>

<h1 align="center">食刻云 · 餐饮 SaaS</h1>

<p align="center">
  <img src="https://img.shields.io/badge/Spring%20Cloud-2021.0.9-2878BD" alt="Spring Cloud 2021.0.9">
  <img src="https://img.shields.io/badge/Spring%20Boot-2.7.18-6DB33F" alt="Spring Boot 2.7.18">
  <img src="https://img.shields.io/badge/Vue-3-42B883" alt="Vue 3">
  <img src="https://img.shields.io/badge/Element%20Plus-2-409EFF" alt="Element Plus 2">
  <a href="https://github.com/Mrglml/saas-restaurant/actions/workflows/ci.yml"><img src="https://github.com/Mrglml/saas-restaurant/actions/workflows/ci.yml/badge.svg?branch=master" alt="master 分支构建状态"></a>
</p>

<p align="center">
  <a href="http://47.98.59.19/"><b>在线演示</b></a> ·
  <a href="#项目架构">项目架构</a> ·
  <a href="#本地启动">快速启动</a> ·
  <a href="docs/deployment.md">部署文档</a> ·
  <a href="docs/architecture-review.md">服务架构与排障</a>
</p>

食刻云是一套面向单店和连锁餐饮企业的多租户管理系统。顾客用手机扫码点餐，店员在收银台接单，后厨按单制作。总部统一管理菜品、会员和促销，门店自己定价、备货、收货。

## 项目架构

[![食刻云技术架构图，展示商家后台、扫码点餐、Nginx、网关、微服务、数据库及可选组件](assets/architecture.svg)](assets/architecture.svg)

图中端口按本地 Docker Compose 配置标注。网关和认证服务不连接业务库，其余 10 个服务各用一个库。顶部四项默认关闭，按需启用。

[查看服务端口和库名](docs/architecture-review.md#服务清单) · [跟踪一笔订单](docs/architecture-review.md#一笔订单经过哪些服务) · [配置可选组件](docs/deployment.md#可选服务)

## 🍜 新手必读

* **商家后台**　打开 [在线演示](http://47.98.59.19/)，在登录页选择演示账号，或按下表填写。演示密码统一为 `123456`。
* **顾客点餐**　用店长账号进入 [桌台点餐码](http://47.98.59.19/trade/tables)，选择桌台，扫码或复制链接打开 H5。每张桌台的链接都不同。
* **本地开发**　可以用 [Docker Compose 启动整套系统](#本地启动)，也可以[分别启动后端和前端](docs/deployment.md#分别启动服务)。

| 租户编码 | 账号 | 身份 | 适合体验 |
| --- | --- | --- | --- |
| `weiduoduo` | `chain_admin` | 总部管理员 | 多店铺货、跨店经营分析 |
| `weiduoduo` | `brand_admin` | 品牌管理员 | 查看所属品牌的门店 |
| `weiduoduo` | `store_mgr_101` | 西湖店店长 | 扫码点餐、收银、出餐 |
| `weiduoduo` | `store_mgr_102` | 滨江店店长 | 切换门店，对比可见订单和库存 |
| `xiaochen` | `boss` | 单店老板 | 单店经营和会员管理 |

> 演示站使用模拟支付和退款，不涉及真实资金。试用数据由多人共享，请勿录入真实顾客信息。

## 🥢 平台简介

以两家店卖同一道菜为例，总部只需在商品库建一次菜品，铺到西湖店和滨江店。两家店可以分别设置售价和库存。会员换一家店吃饭，仍能使用同一租户下的积分和余额。店长能查哪些订单、会员和报表，由角色和门店授权决定。

| 使用端 | 使用者 | 项目目录 | 本地开发端口 |
| --- | --- | --- | ---: |
| 商家后台 | 总部、品牌、门店员工 | [frontend/admin](frontend/admin) | 5173 |
| 扫码点餐 H5 | 到店顾客 | [frontend/h5](frontend/h5) | 5174 |
| API 网关 | 后台与 H5 共用 | [saas-gateway](saas-gateway) | 8100 |

## 📋 内置功能

### 堂食与收银

| 功能 | 说明 |
| --- | --- |
| [桌台点餐码](http://47.98.59.19/trade/tables) | 按门店和桌台生成二维码，支持游客点餐和会员登录 |
| [堂食收银台](http://47.98.59.19/trade/pos) | 店员选桌、选菜、核对金额并收银 |
| [后厨看板](http://47.98.59.19/trade/kitchen) | 查看待制作菜品，跟进制作和出餐进度 |
| [订单管理](http://47.98.59.19/trade/orders) | 核对实付金额、券和积分抵扣，处理取消、部分退款和剩余金额退款 |
| [充值与模拟支付](http://47.98.59.19/trade/topup) | 试用会员充值、支付确认和退款，详见[退款请求规则](docs/deployment.md#支付与退款) |

### 连锁与供应链

| 功能 | 说明 |
| --- | --- |
| [门店与品牌](http://47.98.59.19/org/stores) | 维护品牌、门店及所属关系 |
| [连锁运营中心](http://47.98.59.19/product/releases) | 总部选择目标门店，预览铺货结果。新铺商品的初始库存为零，门店补录后才能销售 |
| [门店商品](http://47.98.59.19/product/store-products) | 按店维护售价、上下架状态和成品库存 |
| [采购与收货](http://47.98.59.19/supply) | 维护原料和供应商，按补货建议创建采购单，支持分批收货 |
| [配方与库存](http://47.98.59.19/supply) | 按配方核算成本和可售份数，下单扣料，取消时按原耗料流水回补 |

例如，门店还剩 20 份牛肉面，按配方计算牛肉只够做 12 份，点餐页最多可售 **12 份**。如果顾客取消订单，即使期间改过配方，系统也按下单时实际扣掉的原料数量回补。

### 会员与营销

| 功能 | 说明 |
| --- | --- |
| [会员资产](http://47.98.59.19/member/assets) | 查询积分、成长值和储值余额，核对会员权益 |
| [会员分群](http://47.98.59.19/member/segments) | 结合会员标签筛选人群，配合[精准营销](http://47.98.59.19/marketing/campaigns)开展活动 |
| [优惠券](http://47.98.59.19/marketing/coupons) | 管理优惠券和[券包](http://47.98.59.19/marketing/coupon-packs)，下单锁券，支付后核销 |
| [营销活动](http://47.98.59.19/marketing/activities) | 配置会员活动，管理[秒杀与拼团](http://47.98.59.19/marketing/seckill-group)、[积分商城](http://47.98.59.19/marketing/points-mall)和充值奖励 |

### 经营分析与 AI 助手

| 入口 | 可以试试 |
| --- | --- |
| [经营与财务](http://47.98.59.19/finance) · [数据报表](http://47.98.59.19/report) | 对比不同门店的营收和订单表现 |
| [AI 值班店长](http://47.98.59.19/ai/manager) | 开店前查看今天有哪些事需要先处理 |
| [经营参谋](http://47.98.59.19/ai/insight) | “过去 30 天老客回来得少了，怎么判断是菜品问题还是优惠没吸引力？” |
| [AI 营销助手](http://47.98.59.19/ai/campaign) | “工作日下午客人少，帮我想个两人到店的促销活动。” |

本地默认使用内置规则。需要调用在线大模型时，按[可选服务](docs/deployment.md#可选服务)配置模型地址、名称和密钥。经营参谋按账号的门店权限取数，报告会标明未能取得的数据。

## 🧭 演示流程

首次体验建议用西湖店店长账号，把商家后台和点餐页分别开在两个窗口，按订单号核对同一笔订单。

```mermaid
flowchart LR
    A[桌台点餐码] -->|扫码或打开链接| B[顾客选菜]
    B -->|游客下单| C[模拟支付]
    C --> D[订单管理]
    C --> E[后厨看板]
    D --> F[核对桌号和实付金额]
    E --> G[查看菜品和出餐进度]
```

## 🛠 技术栈

### 框架

| 类别 | 技术 | 用途 |
| --- | --- | --- |
| 后端 | JDK 8、Spring Boot 2.7.18、Spring Cloud 2021.0.9 | 服务启动、网关路由、Feign 调用 |
| 数据库 | MySQL 8、MyBatis-Plus 3.4.1、Flyway 8.5.13 | 数据访问、按服务管理表结构迁移 |
| 前端 | Vue 3、TypeScript、Vite、Element Plus、Pinia | 商家后台和 H5 采用 Vue 3，后台使用 Element Plus 和 Pinia |
| 缓存与消息 | Caffeine、Redis、RocketMQ | 本地缓存、分布式锁、会员事件投递 |
| 部署 | Nginx、Docker Compose、Kubernetes | 静态文件、反向代理、服务编排 |

Redis、RocketMQ 和 Nacos 均可按需启用。依赖版本见 [pom.xml](pom.xml)、[后台 package.json](frontend/admin/package.json) 和 [H5 package.json](frontend/h5/package.json)。

### 微服务

后端包括 3 个公共模块和 12 个服务。下表按职责列出各模块的源码目录。

| 项目 | 说明 |
| --- | --- |
| [saas-common](saas-common) · [saas-framework](saas-framework) · [saas-api](saas-api) | 公共类型、权限与日志组件、服务间接口 |
| [saas-gateway](saas-gateway) · [saas-auth](saas-auth) | API 网关、登录与令牌 |
| [saas-system](saas-system) · [saas-org](saas-org) · [saas-infra](saas-infra) | 租户、角色、品牌门店、登录和操作日志 |
| [saas-product](saas-product) · [saas-supply](saas-supply) | 商品、售价、成品库存、采购、配方与原料 |
| [saas-trade](saas-trade) · [saas-pay](saas-pay) | 订单、桌台、出餐、支付和退款 |
| [saas-member](saas-member) · [saas-marketing](saas-marketing) | 会员资产、优惠券、活动和奖励 |
| [saas-insight](saas-insight) | 经营数据查询、分析与建议 |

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

部署文件见 [deploy](deploy)，演示数据和接口测试脚本见 [scripts](scripts)。

<details>
<summary><b>展开查看本地测试与构建命令</b></summary>

日常集成验收通过线上网关使用正式业务库里的[测试租户](docs/deployment.md#接口测试和数据准备)。本机执行下列命令不会新建测试库。需要重建表和种子数据的用例由 GitHub Actions 在一次性 MySQL 容器中运行。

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

</details>

## 📄 许可证

仓库尚未声明开源许可证。第三方依赖按各自的许可证使用。
