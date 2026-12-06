# 压测报告

记录 v2 压测的环境、方法和每一轮结果。优化前后用同样的方法和参数测，才能对比。

## 一、测试环境

| 项目 | 配置 |
|---|---|
| 机器 | 笔记本，Intel Core Ultra 9 285H（16 核：6 性能核 + 10 能效核），32 GB 内存，插电、最佳性能模式 |
| 被测服务 | 本地 Docker Desktop，MySQL 8.4、Redis 7、应用三个容器用 `cpuset` 固定在同一组 2 个 CPU 核心上，模拟 2 核云服务器（`docker-compose.bench.yml`）；内存上限与线上一致（应用 512 MB，堆约 384 MB） |
| 压测工具 | `DriverSimulator`（每个司机一个虚拟线程），跑在 Windows 上，不受 2 核限制 |
| 监控 | Actuator + Prometheus + Grafana（`--profile monitoring`） |

**局限**：这是本地模拟，不是云服务器上的真实数据。Docker 虚拟机里的"2 个核"可能被调度到性能核或能效核上；模拟器测到的耗时包含 Windows 到 Docker 的网络转发。结论用于找拐点和做优化前后对比，不代表线上绝对值。

## 二、压测方法

**模拟的业务**：每个司机每轮上报一次位置、查一次有没有派给自己的订单，然后休息 3 秒；每 5 轮查一次自己是否被设为离线。接到订单后按 70% 接单、15% 拒单、15% 不理处理；接单后跑完整行程（约 8 秒）。一个"乘客"每 2 秒下一单，和司机数无关。

**负载模型**：司机大多数时间空闲时，每个司机约产生 **0.73 req/s**（位置上报 0.33 + 轮询订单 0.33 + 查状态 0.07）。司机数决定总 QPS，下单量固定为 0.5 req/s。

**统一参数**（阶梯压测每一档只改 `drivers`）：

```
-Ddrivers=<N> -Dseconds=210 -Dwarmup=90 -Dramp=60
```

司机在 60 秒内陆续上线，前 90 秒为预热不计入统计，之后统计 120 秒。

**原则**：先测量再优化；一次只改一个变量；同一环境、同一参数才对比；每一轮前清空数据并重启应用（保证每轮都是全新的 JVM）；同一配置至少跑 3 轮；结束后跑正确性校验。

## 三、操作手册

### 端口和地址

| 用途 | 地址 | 说明 |
|---|---|---|
| 业务接口 | `http://localhost:8080` | 模拟器往这里发请求 |
| 接口文档 | `http://localhost:8080/swagger-ui.html` | |
| Grafana | `http://localhost:3000` | Dashboards → ride-dispatch 压测 |
| Prometheus | `http://localhost:9090` | Status → Target health 应为 UP |
| 应用监控接口 | 容器内部 `app:8081` | 只有容器网络内部能访问，Prometheus 从这里抓取 |
| compose 里的 MySQL、Redis | 不对外开放 | 用 `docker compose exec` 进容器操作 |
| 本地开发用的 MySQL、Redis | `localhost:3307`、`localhost:6379` | 另外两个容器，IDEA 跑 dev 环境时用，压测用不到 |

### 1. 每次打开新的 PowerShell 窗口

```powershell
cd <项目目录>
$env:COMPOSE_FILE = "docker-compose.yml;docker-compose.bench.yml"
$env:COMPOSE_PROFILES = "monitoring"
docker compose up -d
docker compose ps        # 5 个服务都在运行
```

**一定要先设这两个环境变量**，否则容器会被重建成没有 2 核限制的版本。确认方法：Grafana 的"应用可用 CPU 核数"显示 2。

### 2. 每一档开始前清空数据

```powershell
docker compose exec mysql mysql -uroot -p ride_dispatch
```

输入 `.env` 里的 `DB_PASSWORD`，然后：

```sql
TRUNCATE ride_order;
TRUNCATE order_reject;
TRUNCATE driver;
SELECT COUNT(*) FROM driver;   -- 应为 0
exit
```

```powershell
docker compose exec redis redis-cli FLUSHALL   # 返回 OK
```

然后重启应用，等约 20 秒启动完成：

```powershell
docker compose restart app
```

不清空的话，上一档的司机以"空闲"状态留在数据库和 GEO 里，新订单可能派给这些不存在的司机，等 15 秒超时才改派，干扰结果。

### 3. 运行

1. Grafana 右上角时间范围选 Last 5 minutes，刷新选 5s。
2. IDEA 中 `DriverSimulator` 的 Run Configuration → VM options 填统一参数，只改 `drivers`。
3. 运行约 3 分半钟。

### 4. 记录

- 模拟器最后打印的**两张表**，整段保存：客户端耗时（模拟器自己测的）和服务端耗时（模拟器结束时按同一个 120 秒窗口去 Prometheus 查的）。两张表对照，就能看出有多少时间花在服务端之外。
- Grafana 截图：QPS、P99、CPU、连接池、连接占用时长、堆内存、GC、Tomcat 线程。截图前把时间范围的 To 设成模拟器打印的"统计结束"时间。

**模拟器的时间线**（以统一参数为例）：点运行后 0～60 秒司机陆续注册、上线；0～90 秒是预热，不统计；90～210 秒统计 120 秒；之后等还在跑行程的司机收尾（最多约 8 秒）再打印结果。所以**统计结束 = 开始运行 + 210 秒**，模拟器也会直接打印统计开始和结束的时间。

### 5. 什么时候停止加压

出现任何一种：出错数或 5xx 明显增多；位置上报 P99 超过 100 ms；应用 CPU 持续 80% 以上。

## 四、优化前基线：阶梯压测（2026-12-01、12-06）

![阶梯压测：位置上报耗时与 CPU](images/benchmark/ladder-baseline.png)

| 司机数 | 总 QPS | 位置上报 P50 / P99 / 最大 | 轮询订单 P99 | 下单 P99 | 应用 CPU | 环境整体 CPU | 连接池（最多同时用 / 排队） | 出错 |
|---|---|---|---|---|---|---|---|---|
| 500 | 365.2 | 2.7 / 6.3 / 16 ms | 4.6 ms | 22.5 ms | 约 7.5% | 约 14% | — | 0 |
| 1000 | 730.2 | 2.9 / 8.6 / 33 ms | 6.2 ms | 65.0 ms* | 约 12% | 约 20% | 3 / 0 | 0 |
| 2000 | 1457.6 | 3.8 / 26.3 / 146 ms | 20.2 ms | 60.6 ms* | 约 21.5% | 约 30% | 10 / 13（一次） | 0 |
| 3000 | 2185.3 | 5.5 / 64.3 / 1039 ms | 44.4 ms | 222 ms* | 约 31% | 约 44% | 10 / 8（一次） | 0 |

\* 下单每档只有约 60 个请求，P99 基本等于最慢的一个，参考价值低。CPU 为稳定阶段从 Grafana 读取的近似值。

### 观察

1. **QPS 模型准确**：四档的总 QPS 与"司机数 × 0.73"的预测误差都在 1% 以内。
2. **CPU 线性增长，远未用满**：用 500 和 1000 两档的变化量得到"应用 CPU ≈ 3% + 每 100 QPS 约 1.2%"，即每个请求约 0.25 ms CPU，固定开销约 3%（定时扫描、指标抓取、GC、JIT）。该模型预测 2000 档 21%、3000 档 30%，实测 21.5% 和 31%。最早用单个点估算的"每请求 1 ms"把固定开销算进了请求，高估了 4 倍。
3. **P99 在 1000 → 2000 之间开始陡升，而 P50 几乎不变**：QPS 翻倍时 P99 从 8.6 涨到 26.3 ms（3 倍），再到 3000 档的 64.3 ms；P50 只从 2.9 涨到 5.5 ms。大多数请求依旧很快，少数请求碰上了排队。这是拐点的典型形态。
4. **CPU 平均不高，尾部延迟却在上升**：3000 档应用 CPU 平均约 31%、环境整体约 44%，按平均值看还有一半余量，但 P99 已经是 1000 档的 7 倍。平均值掩盖了什么，是下一步要回答的问题。
5. **连接池开始出现瞬时排队**：1000 档最多同时用 3 个；2000、3000 档各出现过一次 10 个全部用满、8～13 个请求排队。都只出现在一次采样中，不是持续状态。
6. **偶发秒级卡顿**：3000 档位置上报最大耗时 1039 ms；2000 档预热阶段（2000 个司机集中创建、上线时）有一次连接占用 1.23 s。
7. **GC 随压力变频繁**：堆内存锯齿从 500 档的约 1.5 分钟一次，变成 1000 档约 30 秒一次；2000、3000 档 JVM 把已申请的堆从 93 MB 扩到 104 MB、113 MB。
8. **整个过程 0 错误**：没有到"撑不住"的程度，下一步优先定位尾部延迟，而不是继续加司机。
9. **高负载下派单仍然正确**：3000 档（约 2185 QPS）跑完后立即执行"同一司机同时有多个进行中的订单"校验，结果为空，没有出现重复派单。

### 待定位：尾部延迟从哪来

| 候选原因 | 怎么验证 |
|---|---|
| CPU 瞬时打满（15 秒平均看不出来） | 缩短 Prometheus 抓取间隔或看更细粒度指标；观察 Tomcat 忙碌线程数 |
| MySQL、Redis 和应用抢同样 2 个核 | 分别看各容器 CPU（`docker stats`）；看 MySQL 和 Redis 自身耗时 |
| 垃圾回收暂停 | 加 `jvm.gc.pause` 指标面板，看暂停时长和频率是否与 P99 尖峰对齐 |
| 连接池瞬时用满 | 看排队尖峰与 P99 尖峰是否同时出现 |
| Windows 到 Docker 的网络转发 | 对比模拟器统计的 P99 与 Grafana 里服务端的 P99 |

### 各档截图

**500 个司机**

![500：QPS](images/benchmark/2026-12-01-ladder-d500-qps.png)
![500：P99](images/benchmark/2026-12-01-ladder-d500-p99.png)
![500：CPU](images/benchmark/2026-12-01-ladder-d500-cpu.png)
![500：连接占用时长](images/benchmark/2026-12-01-ladder-d500-conn-usage.png)
![500：堆内存](images/benchmark/2026-12-01-ladder-d500-heap.png)

**1000 个司机**

![1000：CPU 与堆内存](images/benchmark/2026-12-01-ladder-d1000-cpu-heap.png)
![1000：QPS、P99、连接池](images/benchmark/2026-12-01-ladder-d1000-qps-p99-pool.png)
![1000：连接占用时长](images/benchmark/2026-12-01-ladder-d1000-conn-usage.png)

**2000 个司机**

![2000：QPS 与 P99](images/benchmark/2026-12-06-ladder-d2000-qps-p99.png)
![2000：连接池与 CPU](images/benchmark/2026-12-06-ladder-d2000-pool-cpu.png)
![2000：堆内存](images/benchmark/2026-12-06-ladder-d2000-heap.png)
![2000：连接占用时长](images/benchmark/2026-12-06-ladder-d2000-conn-usage.png)

**3000 个司机**

![3000：QPS 与 P99](images/benchmark/2026-12-06-ladder-d3000-qps-p99.png)
![3000：连接池与 CPU](images/benchmark/2026-12-06-ladder-d3000-pool-cpu.png)
![3000：堆内存](images/benchmark/2026-12-06-ladder-d3000-heap.png)
![3000：连接占用时长](images/benchmark/2026-12-06-ladder-d3000-conn-usage.png)

## 五、统一条件后的基线（2026-12-06）

阶梯压测之后，把每轮的条件统一下来：清空数据、**重启应用**（全新的 JVM）、Redis 关闭持久化、2 核限制；模拟器结束时按同一窗口直接查 Prometheus 输出服务端耗时。3000 个司机跑 3 轮：

| 轮次 | 服务端位置上报 P50 / P99 | 客户端位置上报 P50 / P99 / 最大 | 客户端与服务端 P99 之差 |
|---|---|---|---|
| 基线 1 | 1.9 / 18.8 ms | 5.3 / 33.3 / 156 ms | 14.5 ms |
| 基线 2 | 1.9 / 19.1 ms | 5.2 / 32.7 / 1010 ms | 13.6 ms |
| 基线 3 | 1.8 / 16.2 ms | 5.1 / 27.9 / 116 ms | 11.7 ms |

- **衡量指标**：后续每项优化都用"**服务端位置上报 P99**"衡量。服务端数字只反映我们的代码和 JVM，不受网络转发和模拟器影响；位置上报是流量最大的接口。
- **自然波动**：同一配置下 P99 在 **16.2～19.1 ms**（中位数 18.8 ms）。服务端直方图在 20 ms 附近每格约 5.6 ms 宽，P99 还有几毫秒的分桶误差。所以一项优化要**三轮都明显低于 16 ms**，才能说有效。
- 条件统一前，两轮 3000 档的 P99 差了约 37%；统一后三轮相差不到 3 ms，说明之前的差异主要来自条件不一致（数据没清空、JVM 运行时长不同、Redis 定期存盘）。
- 客户端 P99 中约 40% 花在服务端之外（Windows 到 Docker 的端口转发、在 Tomcat 门口排队、模拟器调度）。

## 六、优化记录

每项优化：改了什么、每个配置跑 3 轮、服务端位置上报 P99 与基线（16.2～19.1 ms）对比。

### 优化 1：JVM 垃圾回收（进行中）

**问题**：512 MB 的容器里 JVM 自动选择了单线程、全程暂停的 Serial GC。新生代初始只申请了约 36 MB，每秒分配约 179 MB，所以每秒 minor GC 约 5 次；老年代也小，每 1～2.5 分钟一次 100 ms 以上的 Full GC。

**实验设计**：只改 `docker-compose.bench.yml` 里 app 的 `JAVA_TOOL_OPTIONS`，一次只改一个变量：

| 配置 | JVM 参数 | 预期 |
|---|---|---|
| A 基线 | `-XX:MaxRAMPercentage=75` | 见第五节 |
| B 堆一开始就分配到上限 | A + `-XX:InitialRAMPercentage=75` | 新生代变大，minor GC 次数降到约 1/3；Full GC 推迟到 3.5 分钟的压测结束以后（要用更长的压测确认，不能当作消失了） |
| C 换并行回收器 | B + `-XX:+UseParallelGC` | 2 个线程并行回收，每次暂停变短 |
| D 换 G1 | B + `-XX:+UseG1GC` | 暂停更可控，但 G1 自身要占内存和 CPU，在 512 MB、2 核下未必划算 |

模拟器结束时会同时输出同一窗口的 GC 次数、总暂停和平均暂停。
