# 网约车派单系统（ride-dispatch）

乘客下单后，系统在附近的空闲司机里找到最近的一位派单；司机可以接单、拒单或不响应，系统负责改派、超时处理和取消计费。

核心难点是**并发下的正确性**：多个订单同时抢同一个司机时，一个司机不能被派两单，一个订单也不能派给两个司机。

> 在线体验：已部署在阿里云 ECS（2 核 2G），服务器安全加固完成后公开地址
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

**3. 超时改派与兜底取消**

定时任务每 5 秒扫描一轮：派出去 15 秒没响应的订单退回待派单、换下一个司机；下单 5 分钟仍派不出去的订单由系统取消，不收费。

**4. Redis 与 MySQL 不一致时自动修复**

GEO 里只存空闲司机：上线时加入，被派单或下线时移除。MySQL 事务回滚不了 Redis，两边可能短暂不一致；司机每次上报位置时，只要他在 MySQL 里是空闲，就重新写入 GEO，最多一个上报周期后自动修复。

**5. 用数据验证正确性**

写了一个司机模拟器，每个司机是一个虚拟线程，通过 HTTP 调用接口，按概率接单、拒单或不理，跑完完整行程。每次运行后用 SQL 检查"同一司机同时有多个进行中的订单"，结果为空。

```
下单 59｜接单 51｜接单失败 0｜拒单 8｜不理 12｜完成 51｜重新上线 9｜出错 0
```

**6. 面向 2G 小服务器的容器化部署**

Docker Compose 一条命令拉起应用、MySQL、Redis。应用镜像使用多阶段构建和 Spring Boot 分层 jar；每个容器设内存上限，JVM 按容器上限分配堆内存，MySQL 关闭 performance_schema（实测内存从 466MB 降到 197MB）。三个容器在模拟器运行时峰值合计约 540MB。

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
| 存储 | MySQL 8.4、Redis 7（GEO） |
| 接口文档 | springdoc-openapi（Swagger UI） |
| 部署 | Docker、Docker Compose |

## 快速开始

只需要安装 Docker。

```bash
git clone https://github.com/uboyme/ride-dispatch.git
cd ride-dispatch
cp .env.example .env            # 把 DB_PASSWORD 改成自己的密码
docker compose up -d --build
```

启动后打开 http://localhost:8080/swagger-ui.html 查看和调试接口。第一次启动时会自动建表。

**运行司机模拟器**：用 IDE 打开项目，运行 `src/test/java/.../simulator/DriverSimulator.java` 的 `main` 方法。它会创建 10 个司机并持续下单，跑 2 分钟后打印统计。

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
├── job/             定时任务：超时改派、重试派单、系统取消
├── entity/ mapper/  数据表实体和 MyBatis-Plus Mapper
├── enums/           订单状态、司机状态等枚举
├── common/          统一返回、错误码、全局异常处理
└── config/          配置项、接口文档配置
src/test/java/.../simulator/   司机模拟器
sql/schema.sql                 建表语句
docs/PROGRESS.md               迭代记录和设计笔记
```

数据库有三张表：`driver`（司机）、`ride_order`（订单）、`order_reject`（拒单和超时记录，派单时排除这些司机）。

## 迭代计划

- [x] **v1 核心流程**：派单、接单、拒单、行程、取消、超时改派、异常体系、模拟器、Docker 部署、云服务器上线
- [ ] **v2 压测与优化**：JMeter + 模拟器压测，定位瓶颈（连接池、高频位置上报、热点区域抢司机等），用优化前后的数据对比；下单接口幂等
- [ ] **v3 可靠性**：延迟消息替代定时扫描、多实例部署（Nginx 负载均衡，解决定时任务重复执行）、Redis 与 MySQL 对账、批量匹配、地图展示
- [ ] **v4 AI 助手**：基于 Spring AI 的打车助手

## 已知限制

- 接口里的 `driverId`、`passengerId` 由请求传入，没有鉴权，计划在 v4 补上
- 司机端通过轮询获取新订单，真实场景应由服务端推送

完整列表见 [docs/PROGRESS.md 的"已知问题"](docs/PROGRESS.md#已知问题)。
