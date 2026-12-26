# 网约车派单系统（ride-dispatch）

乘客下单后，系统在附近的空闲司机里找到最近的一位派单；司机可以接单、拒单或不响应，系统负责改派、超时处理和取消计费。

核心难点是**并发下的正确性**：多个订单同时抢同一个司机时，一个司机不能被派两单，一个订单也不能派给两个司机。

> 在线体验：v1 已部署在阿里云 ECS（2 核 2G），v3 的实时地图部署后公开地址

![实时派单大屏](docs/images/map.png)

*实时派单大屏：300 个司机的演示。绿点空闲、蓝点已派单（等司机接单）、灰点服务中，橙色圆环和虚线是司机正在去接的乘客；右侧是指标、实时事件和忙碌比例趋势。*
>
> 开发过程、设计取舍和排查记录：[docs/PROGRESS.md](docs/PROGRESS.md)

## 核心设计

**1. Redis 推荐候选，MySQL 做最终裁决，不用分布式锁**

派单时先用 Redis GEO 找出起点 3 公里内最近的 10 个空闲司机，再按距离依次用条件更新锁定：

```sql
UPDATE driver SET status = 已派单 WHERE id = ? AND status = 空闲
```

影响 1 行就是抢到了，影响 0 行说明被别的订单抢走了，换下一个。Redis 里的数据可能滞后（司机刚下线、刚被派走），所以只用来缩小范围，以 MySQL 的更新结果为准。抢同一个司机的冲突并不频繁，一条带条件的 UPDATE 就能保证正确，不需要引入分布式锁。

**2. 状态机 + 条件更新，防止跳步和越权**

订单的每一次状态变化都以"当前状态"和"操作人"为条件更新，比如接单：`WHERE id = ? AND status = 已派单 AND driver_id = 本人`。状态不对或不是本人，更新影响 0 行，接口返回冲突。司机在第 15 秒点接单、同时系统判定超时，也由这条更新决定谁成功，不需要加锁。

**3. 超时改派：延迟消息 + 低频扫描兜底**

派单成功、事务提交后，发一条 15 秒后到期的 RabbitMQ 延迟消息（队列 TTL + 死信）。到期时司机还没接单，就退回待派单、换下一个司机，超时处理误差从定时扫描的平均 2.2 秒降到约 13 毫秒。消息万一丢了，每 30 秒一次的低频扫描兜底；下单 5 分钟仍派不出去的订单由系统取消，不收费。

**4. Redis 与 MySQL 不一致时两个方向都能自愈**

GEO 里只存空闲司机：上线时加入，被派单或下线时移除。MySQL 事务回滚不了 Redis，两边可能短暂不一致：

- **GEO 里少了**（司机空闲却不在名单里）：他下次上报位置时发现自己空闲，重新写入 GEO；
- **GEO 里多了**（司机在忙却还在名单里）：派单时条件更新影响 0 行，当场把他移出 GEO。

忙碌司机的状态缓存在 Redis（事务提交后删除 + 30 秒过期），上报位置时不用每次查 MySQL。缓存只决定"要不要把司机放进名单"，派单仍由 MySQL 裁决，所以短暂不一致只影响效率，不影响正确性。

**5. 用数据验证正确性**

写了一个司机模拟器，每个司机是一个虚拟线程，通过 HTTP 调用接口，按概率接单、拒单或不理，跑完完整行程。每次运行后用 SQL 检查"同一司机同时有多个进行中的订单"，结果为空。

```
下单 59｜接单 51｜接单失败 0｜拒单 8｜不理 12｜完成 51｜重新上线 9｜出错 0
```

**6. 同一乘客只能有一个进行中的订单**

乘客连点、网络重试会重复下单。先查再插在并发下会漏（实测同一乘客同时 10 个请求，每轮仍插入 3～6 单），所以用**条件唯一索引**让 MySQL 裁决：生成列 `ongoing_passenger_id` 在订单进行中时等于乘客 ID、结束后为 NULL，在它上面建唯一索引。唯一索引允许多个 NULL，只约束进行中的订单。加上后每轮只插入 1 单。

**7. 面向 2G 小服务器的容器化部署**

Docker Compose 一条命令拉起应用、MySQL、Redis。应用镜像使用多阶段构建和 Spring Boot 分层 jar；每个容器设内存上限，JVM 按容器上限分配堆内存，MySQL 关闭 performance_schema（实测内存从 466MB 降到 197MB）。三个容器在模拟器运行时峰值合计约 540MB。

**8. 实时派单大屏**

Vue 3 + 高德地图，每 2 秒拉一次地图快照：司机按状态着色，等待派单的订单画出候选范围圈，连线指向最近的 10 位空闲司机（就是派单算法要依次尝试的人），右侧是指标和由前后两次快照对比得出的实时事件。快照每秒最多生成一次、所有观看者共用，开再多页面，数据库压力都一样；司机位置写入合并进位置上报原有的 Lua 脚本，不多一次网络往返。Nginx 托管前端，并反向代理接口和 WebSocket。

## 压测与优化（v2）

在本地 Docker 中把应用、MySQL、Redis 限制在 2 个 CPU 核心上，模拟 2 核 2G 的服务器；用模拟器压测，Prometheus + Grafana 观察服务端指标。每轮清空数据、重启应用、预热 90 秒后统计 120 秒，每个配置跑 3 轮，以服务端 P99 衡量。

| 优化 | 做了什么 | 结果 |
|---|---|---|
| 定位瓶颈 | 阶梯压测 500～3000 个司机；区分客户端与服务端计时；逐项排除 Tomcat 线程、Redis 存盘、GC | P99 在 1000～2000 个司机之间出现拐点，CPU 平均只有约 30%；主因是 2 核上资源争抢导致数据库连接瞬间排队 |
| JVM 垃圾回收 | 512 MB 容器里 JVM 自动选了 Serial GC，新生代很小；改为初始堆 = 最大堆 | minor GC 降到约 1/3，压测窗口内不再有 Full GC；P99 在波动范围内，**证明 GC 不是主因**，为稳定性保留 |
| 位置上报快路径 | 派单用的 GEO 里只有空闲司机，所以用 `GEOADD XX` 一条命令同时判断"是否空闲"和更新位置，判断不了时回到原逻辑 | 5000 个司机（约 3600 QPS）下服务端位置上报 P99 **从 40.3 ms 降到 14.5 ms**（3 轮中位数），数据库访问减少约 45%；代码没改的轮询接口 P99 也随之下降 |

数字来自本地模拟环境，用于前后对比，不代表线上容量。完整数据、截图和分析见 [docs/BENCHMARK.md](docs/BENCHMARK.md)。

## 架构

```mermaid
flowchart LR
    P[乘客端] -->|下单 / 取消| API
    D[司机端 / 模拟器] -->|上线 / 上报位置 / 接单 / 行程推进| API
    subgraph APP[Spring Boot 应用]
        API[Controller] --> S[OrderService / DriverService]
        S --> DS[DispatchService 派单]
        JOB[DispatchJob 定时任务<br/>超时改派 / 重试 / 系统取消] --> DS
    end
    DS -->|GEOSEARCH 找附近空闲司机| R[(Redis GEO)]
    DS -->|条件更新锁定司机和订单| M[(MySQL)]
    S --> M
    S -->|空闲司机写入 / 移出| R
    S -->|提交后发 15 秒延迟消息| MQ[(RabbitMQ)]
    MQ -->|到期：超时改派| S
    S -.->|WebSocket 推送新订单| D
    B[浏览器 · 实时大屏] -->|Nginx| API
```

## 派单流程

```mermaid
sequenceDiagram
    participant O as OrderService
    participant D as DispatchService
    participant R as Redis GEO
    participant M as MySQL
    O->>M: 插入订单（待派单）
    O->>D: dispatch(orderId)
    D->>R: GEOSEARCH 起点 3 公里内最近 10 个空闲司机
    D->>M: 排除拒过这一单的司机
    loop 按距离从近到远
        D->>M: UPDATE driver ... WHERE status = 空闲
        alt 影响 1 行
            D->>R: 把司机移出 GEO
            D->>M: UPDATE ride_order ... WHERE status = 待派单
            Note over D,M: 成功即结束；订单已被取消（影响 0 行）时，把司机放回空闲
        else 影响 0 行
            Note over D: 司机被别的订单抢走，试下一个
        end
    end
```

`dispatch()` 整体在一个事务里；派单逻辑单独放在 `DispatchService`，是为了让调用经过 Spring 代理，事务才会生效。

## 订单状态机

```mermaid
stateDiagram-v2
    state "待派单 10" as PENDING
    state "已派单 20" as DISPATCHED
    state "已接单 30" as ACCEPTED
    state "接驾中 40" as EN_ROUTE
    state "司机已到达 50" as ARRIVED
    state "行程中 60" as IN_PROGRESS
    state "已完成 70" as COMPLETED
    state "已取消 80" as CANCELLED

    [*] --> PENDING: 乘客下单
    PENDING --> DISPATCHED: 派单成功
    DISPATCHED --> PENDING: 司机拒单 / 15 秒未响应
    DISPATCHED --> ACCEPTED: 司机接单
    ACCEPTED --> EN_ROUTE: 出发
    EN_ROUTE --> ARRIVED: 到达上车点
    ARRIVED --> IN_PROGRESS: 乘客上车
    IN_PROGRESS --> COMPLETED: 完成行程
    PENDING --> CANCELLED: 乘客取消 / 5 分钟无人接单
    DISPATCHED --> CANCELLED: 乘客取消
    ACCEPTED --> CANCELLED: 乘客取消
    EN_ROUTE --> CANCELLED: 乘客取消
    ARRIVED --> CANCELLED: 乘客取消（收费）
```

取消规则：待派单、已派单免费；接单 3 分钟内免费，超过收 5 元；司机到达后取消直接收 5 元；行程中不能取消。

## 技术栈

| 类别 | 选型 |
|---|---|
| 语言 / 框架 | Java 21（虚拟线程）、Spring Boot 4 |
| 数据访问 | MyBatis-Plus |
| 存储 | MySQL 8.4、Redis 7（GEO、司机状态缓存） |
| 消息 / 推送 | RabbitMQ（延迟消息）、WebSocket |
| 前端 | Vue 3、Vite、Element Plus、ECharts、高德地图 JS API |
| 接口文档 | springdoc-openapi（Swagger UI） |
| 监控 | Spring Boot Actuator、Micrometer、Prometheus、Grafana |
| 部署 | Docker、Docker Compose、Nginx |

## 快速开始

只需要安装 Docker。

```bash
git clone https://github.com/uboyme/ride-dispatch.git
cd ride-dispatch
cp .env.example .env            # 改 DB_PASSWORD、MQ_PASSWORD，填 DASHSCOPE_API_KEY；想看真实地图再填 AMAP_KEY 和 AMAP_SECURITY_CODE
docker compose up -d --build
```

启动后：

- http://localhost ：实时派单大屏。没填高德 Key 时用不带底图的简易画布显示；
- http://localhost:8080/swagger-ui.html ：查看和调试接口。第一次启动时会自动建表。

高德 Key 在[高德开放平台](https://lbs.amap.com)申请，服务平台选「Web端(JS API)」。开着代理时注意让 `amap.com` 走直连，否则地图校验请求会被断开，底图一片空白。

**只改前端时**不用重建镜像：在 `frontend/` 下新建 `.env.local` 写入 `VITE_AMAP_KEY`、`VITE_AMAP_SECURITY_CODE`，然后 `npm install && npm run dev`，打开 http://localhost:5173 ，接口会转发给 8080。

**在 IDEA 里开发、跑测试**：应用跑在本机，MySQL、Redis、RabbitMQ 跑在容器里。`docker-compose.yml` 是给服务器用的，不对外开数据库端口；本地要叠加 `docker-compose.dev.yml`，把这三个端口开在 127.0.0.1 上：

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d mysql redis rabbitmq
```

`.env` 只对 docker compose 生效。IDEA 的运行配置要自己填环境变量 `DB_PASSWORD`、`MQ_PASSWORD`、`DASHSCOPE_API_KEY`、`AMAP_WEB_KEY`；测试最好填在 JUnit 的配置模板里（Run → Edit Configurations → Edit configuration templates → JUnit），新建的测试配置会自动带上。要在 IDEA 里启动应用本身时，先 `docker compose stop app` 让出 8080。

调真实接口的测试（高德、百炼）默认跳过，设 `RUN_LIVE=true` 才跑。

**运行司机模拟器**：用 IDE 打开项目，运行 `src/test/java/.../simulator/DriverSimulator.java` 的 `main` 方法。它会创建 10 个司机并持续下单，跑 2 分钟后打印统计。司机数、时长等可以用 VM 参数调整，压测步骤见 [docs/BENCHMARK.md](docs/BENCHMARK.md)。

看大屏推荐这组参数（300 个司机、每秒约 2.6 单、跑 15 分钟，约一半司机在忙）：

```
-Ddrivers=300 -Dseconds=900 -Dwarmup=30 -Dramp=30 -Dpassengers=1 -DorderIntervalMs=350 -DtripSeconds=60
```

常用命令：

```bash
docker compose ps               # 查看状态
docker compose logs -f app      # 查看应用日志
docker compose down             # 停止（数据保留）；加 -v 会连数据一起删除
```

## 接口一览

| 接口 | 说明 |
|---|---|
| `POST /drivers` | 新增司机（默认离线） |
| `GET /drivers/{id}` | 查询司机 |
| `POST /drivers/{id}/online` | 上线：离线 → 空闲，加入 GEO |
| `POST /drivers/{id}/location` | 上报位置（建议每 3 秒一次） |
| `POST /drivers/{id}/offline` | 下线：空闲 → 离线，移出 GEO |
| `GET /drivers/{id}/current-order` | 查询司机当前进行中的订单（司机端轮询） |
| `POST /orders` | 乘客下单并立即尝试派单 |
| `POST /orders/{id}/accept?driverId=` | 接单 |
| `POST /orders/{id}/reject?driverId=` | 拒单，订单改派给其他司机 |
| `POST /orders/{id}/depart?driverId=` | 出发去接乘客 |
| `POST /orders/{id}/arrive?driverId=` | 到达上车点 |
| `POST /orders/{id}/pickup?driverId=` | 乘客上车 |
| `POST /orders/{id}/complete?driverId=` | 完成行程，司机恢复空闲 |
| `POST /orders/{id}/cancel?passengerId=` | 乘客取消，按状态和时间计算取消费 |

所有接口返回统一格式 `{"code": 0, "message": "success", "data": ...}`。出错时 HTTP 状态码表示错误类别（400 参数错误、404 不存在、409 状态冲突、500 系统错误），`code` 表示具体错误。

## 项目结构

```
src/main/java/com/caojie/ridedispatch
├── controller/      接口层
├── service/         业务逻辑；DispatchService 负责派单
├── job/             定时任务：超时兜底、重试派单、系统取消
├── mq/              RabbitMQ 延迟消息：接单超时
├── push/            WebSocket 推送：新订单、订单收回
├── map/             实时大屏的地图快照
├── entity/ mapper/  数据表实体和 MyBatis-Plus Mapper
├── enums/           订单状态、司机状态等枚举
├── common/          统一返回、错误码、全局异常处理
└── config/          配置项、接口文档配置
src/test/java/.../simulator/   司机模拟器
frontend/                      实时派单大屏（Vue 3 + 高德地图）和 Nginx 配置
sql/schema.sql                 建表语句
docs/PROGRESS.md               迭代记录和设计笔记
```

数据库有三张表：`driver`（司机）、`ride_order`（订单）、`order_reject`（拒单和超时记录，派单时排除这些司机）。

## 迭代计划

- [x] **v1 核心流程**：派单、接单、拒单、行程、取消、超时改派、异常体系、模拟器、Docker 部署、云服务器上线
- [x] **v2 压测与优化**：监控、模拟器压测、定位尾部延迟、GC 实验、位置上报快路径、防重复下单（见上方"压测与优化"）
- [x] **v3 可靠性与可视化**：延迟消息替代定时扫描、WebSocket 推送替代轮询、高峰场景压测与 Redis 司机状态缓存、实时派单大屏（Vue 3 + 高德地图 + Nginx），已部署到阿里云
- [ ] **v4 AI 助手**：基于 Spring AI 的打车助手

## 已知限制

- 接口里的 `driverId`、`passengerId` 由请求传入，没有鉴权，计划在 v4 补上
- 实时大屏的接口没有鉴权，任何人都能看到司机位置（这里都是模拟数据）；高德安全密钥直接打包进了前端，正式环境应由 Nginx 代理转发时再加上

完整列表见 [docs/PROGRESS.md 的"已知问题"](docs/PROGRESS.md#已知问题)。
