package com.caojie.ridedispatch.simulator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * 司机模拟器：模拟一批司机和乘客，通过 HTTP 调用 ride-dispatch 的接口，并按接口统计耗时。
 *
 * <p>先启动项目，再运行这个类的 main 方法。参数用 JVM 参数覆盖（IDEA：Run Configuration → VM options），例如：
 * <pre>-Ddrivers=500 -Dseconds=180 -Dwarmup=30 -Dramp=20</pre>
 *
 * <p>两种模式（-Dmode）：push（默认）= 司机通过 WebSocket 接收新订单等通知；poll = 司机每轮轮询当前订单（v2 的做法），用来对比。
 *
 * <p>高峰场景：多个乘客线程并发下单、拉长行程，让大部分司机处于忙碌状态，例如
 * <pre>-Ddrivers=2000 -Dpassengers=5 -DorderIntervalMs=200 -DtripSeconds=60</pre>
 * 忙碌司机数 ≈ 每秒下单数 × 每单占用司机的时间。
 *
 * <p>演示场景：-DrealDrive=true 让车真的开过来接人、再开到目的地；-Dspread=0.06 把司机铺得更开，国贸、三里屯附近也有车。
 * 压测不要开：以前的压测数据都是车在原地附近晃，开了就不能直接比。
 */
public class DriverSimulator {

    // ===== 可调参数 =====
    static final String BASE_URL = System.getProperty("url", "http://localhost:8080");
    static final String PROMETHEUS_URL = System.getProperty("prometheus", "http://localhost:9090"); // 结束时去这里查服务端耗时
    static final int DRIVER_COUNT = Integer.getInteger("drivers", 10);           // 司机数量，最多 9999
    static final int RUN_SECONDS = Integer.getInteger("seconds", 120);           // 总运行时长（含预热）
    static final int WARMUP_SECONDS = Integer.getInteger("warmup", 30);          // 预热时长：这段时间的耗时不计入统计
    static final int RAMP_SECONDS = Integer.getInteger("ramp", 10);              // 司机在多少秒内陆续上线
    static final long ORDER_INTERVAL_MS = Long.getLong("orderIntervalMs", 2000); // 每个乘客线程多久下一单
    static final int PASSENGERS = Integer.getInteger("passengers", 1);           // 乘客线程数，下单速度 ≈ passengers × 1000 / orderIntervalMs 单/秒
    static final long TRIP_MS = Long.getLong("tripSeconds", 8) * 1000;           // 一趟行程（接单到完成）多久：接驾 25%、等上车 12.5%、行程 62.5%
    static final long REPORT_INTERVAL_MS = Long.getLong("reportIntervalMs", 3000); // 司机多久上报一次位置
    static final boolean PUSH_MODE = !"poll".equals(System.getProperty("mode", "push")); // push：WebSocket 推送；poll：轮询
    static final double CENTER_LNG = 116.400, CENTER_LAT = 39.910;
    static final double SPREAD = Double.parseDouble(System.getProperty("spread", "0.02")); // 司机和上车点离中心最多多少度，0.02 约 2 公里
    static final double END_SPREAD = SPREAD + 0.03;                                        // 目的地再远一点
    static final boolean REAL_DRIVE = Boolean.getBoolean("realDrive");                     // 车真的沿路线开（演示用），默认只在原地附近晃
    static final double RETURN_STEP = 0.002;        // 送完人离中心太远时，空车每次上报往回开多少度
    static final double ACCEPT_RATE = 0.7;          // 70% 接单
    static final double REJECT_RATE = 0.15;         // 15% 拒单，剩下 15% 不理，等着超时

    static final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)   // 服务端是普通 HTTP/1.1，不尝试升级 HTTP/2
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);   // 单个请求最多等多久，避免线程无限挂起
    static final JsonMapper json = JsonMapper.builder().build();
    // 手机号 = 13 + 5 位时间戳 + 4 位编号，每次运行（按秒）不重复，最多支持 9999 个司机
    static final long PHONE_BASE = System.currentTimeMillis() / 1000 % 100_000;
    static volatile boolean running = true;

    // ===== 业务统计（整个运行期间） =====
    static final AtomicInteger ordersCreated = new AtomicInteger();
    // 下单要先登录（D5）：启动时用游客登录拿一批乘客 token，下单时轮流用。
    // 同一乘客只能有一个进行中的订单，所以池子要比"同时进行中的订单数"大：
    // 约 每秒下单数 ×（行程 + 派单等待约 60 秒）× 1.5，至少 50 个；也可以用 -DpassengerPool 指定
    static final int PASSENGER_POOL = Integer.getInteger("passengerPool", (int) Math.max(50,
            Math.ceil(PASSENGERS * 1000.0 / ORDER_INTERVAL_MS * (TRIP_MS / 1000.0 + 60) * 1.5)));
    static final List<String> passengerTokens = new ArrayList<>();
    static final AtomicInteger nextPassenger = new AtomicInteger();
    static final AtomicInteger passengerBusy = new AtomicInteger();
    static final Map<Long, String> DRIVER_TOKENS = new ConcurrentHashMap<>();   // 司机 id → 注册时拿到的 token   // 轮到的乘客还有进行中的订单（40905），这次跳过
    static final AtomicInteger accepted = new AtomicInteger();
    static final AtomicInteger acceptFailed = new AtomicInteger();
    static final AtomicInteger rejected = new AtomicInteger();
    static final AtomicInteger ignored = new AtomicInteger();
    static final AtomicInteger completed = new AtomicInteger();
    static final AtomicInteger cancelledMidway = new AtomicInteger();   // 接单后、上车前乘客取消了（真人在页面上取消）
    static final AtomicInteger reOnline = new AtomicInteger();
    // 正在跑行程的司机数（接单成功 → 完成），用来看忙碌比例；统计窗口内每 10 秒采样一次
    static final AtomicInteger inTrip = new AtomicInteger();
    static final AtomicLong busySampleSum = new AtomicLong();
    static final AtomicInteger busySamples = new AtomicInteger();
    // 推送模式：收到的各类推送、WebSocket 连接次数（超过司机数的部分就是重连）
    static final AtomicInteger pushNewOrder = new AtomicInteger();
    static final AtomicInteger pushTimeout = new AtomicInteger();
    static final AtomicInteger pushCancelled = new AtomicInteger();
    static final AtomicInteger wsConnects = new AtomicInteger();
    // 新订单的推送延迟：派单时刻 → 司机收到（只统计预热之后）
    static final EndpointStats PUSH_LATENCY = new EndpointStats();
    static final AtomicInteger errors = new AtomicInteger();

    // ===== 接口耗时统计（只统计预热之后） =====
    static final Map<String, EndpointStats> STATS = new ConcurrentHashMap<>();
    static volatile boolean measuring = false;
    static volatile long measureStartNanos, measureEndNanos;
    static volatile Instant measureStartTime, measureEndTime;   // 统计窗口的墙上时间，用来去 Prometheus 查同一段
    static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        if (DRIVER_COUNT < 1 || DRIVER_COUNT > 9999) throw new IllegalArgumentException("drivers 必须在 1～9999 之间");
        if (WARMUP_SECONDS >= RUN_SECONDS) throw new IllegalArgumentException("warmup 必须小于 seconds");
        if (RAMP_SECONDS > WARMUP_SECONDS) System.out.println("提醒：ramp 大于 warmup，统计开始时还有司机没上线");
        System.out.printf("目标 %s｜司机 %d｜运行 %d 秒（前 %d 秒预热，司机在 %d 秒内陆续上线）｜模式 %s%n",
                BASE_URL, DRIVER_COUNT, RUN_SECONDS, WARMUP_SECONDS, RAMP_SECONDS,
                PUSH_MODE ? "push（WebSocket 推送）" : "poll（轮询）");
        double ordersPerSecond = PASSENGERS * 1000.0 / ORDER_INTERVAL_MS;
        System.out.printf(Locale.ROOT, "下单约 %.1f 单/秒（%d 个乘客线程，各每 %d ms 一单）｜一趟行程 %d 秒｜预计忙碌司机约 %.0f 个%n",
                ordersPerSecond, PASSENGERS, ORDER_INTERVAL_MS, TRIP_MS / 1000,
                Math.min(DRIVER_COUNT, ordersPerSecond * TRIP_MS / 1000));

        loginPassengers();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 1; i <= DRIVER_COUNT; i++) {
                int no = i;
                executor.submit(() -> runDriver(no));
            }
            for (int i = 0; i < PASSENGERS; i++) {
                executor.submit(DriverSimulator::runPassengers);
            }
            executor.submit(DriverSimulator::printStatsLoop);

            Thread.sleep(WARMUP_SECONDS * 1000L);
            measureStartNanos = System.nanoTime();
            measureStartTime = Instant.now();
            measuring = true;
            System.out.println("===== 预热结束，开始统计接口耗时：" + clock(measureStartTime) + " =====");

            Thread.sleep((RUN_SECONDS - WARMUP_SECONDS) * 1000L);
            measuring = false;
            measureEndNanos = System.nanoTime();
            measureEndTime = Instant.now();
            System.out.println("===== 统计结束：" + clock(measureEndTime) + "（Grafana 时间范围的 To 填这个时间）=====");
            running = false;
        }   // 这里会等所有司机线程结束当前这一轮
        System.out.println("===== 模拟结束 =====");
        printStats();
        printReport();
        printPushReport();
        printServerReport();
    }

    private static void runDriver(int no) {
        long driverId;
        double[] pos = {CENTER_LNG + random(-SPREAD, SPREAD), CENTER_LAT + random(-SPREAD, SPREAD)};

        // 0. 按编号错开上线时间，避免所有司机同一瞬间涌入
        try {
            Thread.sleep(RAMP_SECONDS * 1000L * (no - 1) / DRIVER_COUNT);
            driverId = createDriver(no);
            JsonNode r = driverPost(driverId, "/drivers/" + driverId + "/online", location(pos[0], pos[1]));
            // 上线失败（比如 token 不对）要当场报出来：否则司机会悄悄不在线，只在后面看到一堆不相干的错误
            if (r.path("code").asInt() != 0) throw new IllegalStateException("上线失败：" + r);
        } catch (Exception e) {
            reportError("司机 " + no + " 创建或上线失败，放弃这个司机", e);
            return;
        }
        if (PUSH_MODE) runDriverPush(no, driverId, pos);
        else runDriverPoll(no, driverId, pos);
    }

    // 稍微移动一下，上报位置
    static void reportLocation(long driverId, double[] pos) throws Exception {
        pos[0] += random(-0.0005, 0.0005);
        pos[1] += random(-0.0005, 0.0005);
        if (REAL_DRIVE) {
            // 送完人可能在很远的地方，不开回来的话，跑几单就没有车能接到中心附近的乘客了
            pos[0] += towardsCenter(pos[0], CENTER_LNG);
            pos[1] += towardsCenter(pos[1], CENTER_LAT);
        }
        report(driverId, pos);
    }

    // 离中心太远就往回走一步，在范围里就不动
    static double towardsCenter(double at, double center) {
        double away = at - center;
        return Math.abs(away) <= SPREAD ? 0 : -Math.signum(away) * RETURN_STEP;
    }

    static void report(long driverId, double[] pos) throws Exception {
        driverPost(driverId, "/drivers/" + driverId + "/location", location(pos[0], pos[1]));
    }

    // 收到派给自己的单：按比例接单、拒单或不理（不理就等着超时）
    static void decide(long driverId, double[] pos, long orderId) throws Exception {
        double r = ThreadLocalRandom.current().nextDouble();
        if (r < ACCEPT_RATE) {
            runTrip(driverId, pos, orderId);
        } else if (r < ACCEPT_RATE + REJECT_RATE) {
            JsonNode res = driverPost(driverId, "/orders/" + orderId + "/reject", null);
            if (res.path("code").asInt() != 0) throw new IllegalStateException("拒单失败：" + res);
            rejected.incrementAndGet();
        } else {
            ignored.incrementAndGet();
        }
    }

    // ===== 轮询模式（v2 的做法）：每 3 秒上报位置 + 查当前订单，每 5 轮查一次自己的状态 =====
    static void runDriverPoll(int no, long driverId, double[] pos) {
        long ignoredOrderId = -1;   // 决定不理的那一单，避免下一轮又重新决定
        int loop = 0;
        while (running) {
            // 每一轮单独 try-catch：这一轮出错只记一次错误，下一轮继续，司机不会因此"消失"
            try {
                reportLocation(driverId, pos);

                // 看看有没有派给我的新单
                JsonNode order = driverGet(driverId, "/drivers/" + driverId + "/current-order").path("data");
                if (order.isObject() && order.path("status").asInt() == 20) {
                    long orderId = order.path("id").asLong();
                    if (orderId != ignoredOrderId) {
                        ignoredOrderId = orderId;   // 不管接、拒还是不理，这一单都只决定一次
                        decide(driverId, pos, orderId);
                    }
                }

                // 每 5 轮看一次自己是不是被系统设为离线了，是的话重新上线
                if (++loop % 5 == 0) checkOnline(driverId, pos);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                reportError("司机 " + no + " 本轮出错", e);
            }

            try {
                Thread.sleep(REPORT_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // 被系统设为离线（接单超时）就重新上线
    static void checkOnline(long driverId, double[] pos) throws Exception {
        int status = driverGet(driverId, "/drivers/" + driverId).path("data").path("status").asInt();
        if (status == 0) {
            driverPost(driverId, "/drivers/" + driverId + "/online", location(pos[0], pos[1]));
            reOnline.incrementAndGet();
        }
    }

    // ===== 推送模式：每 3 秒上报位置；新订单、超时、取消都由服务端通过 WebSocket 推过来 =====
    static void runDriverPush(int no, long driverId, double[] pos) {
        BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();   // 收到的推送，由司机线程逐条处理
        WebSocket ws = null;
        long nextReportAt = 0;
        int failures = 0;   // 连续出错次数，用来计算退避时间
        while (running) {
            try {
                // 没连上或连接断了：连接，然后主动查一次状态和当前订单，补上断线期间错过的推送
                if (ws == null || ws.isInputClosed()) {
                    ws = connect(driverId, inbox);
                    resync(driverId, pos);
                }
                long now = System.currentTimeMillis();
                if (now >= nextReportAt) {
                    reportLocation(driverId, pos);
                    nextReportAt = now + REPORT_INTERVAL_MS;
                }
                // 等推送，最多等到下次该上报位置的时候
                JsonNode msg = inbox.poll(Math.max(1, nextReportAt - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (msg != null) handlePush(driverId, pos, msg);
                failures = 0;
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                reportError("司机 " + no + " 本轮出错", e);
                try {
                    Thread.sleep(backoffMillis(++failures));
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }

    // 指数退避 + 随机抖动：连续失败 1、2、3… 次后，分别等约 1、2、4… 秒，最多约 30 秒。
    // 如果所有司机都固定 1 秒后重连，服务端一出问题，几千个连接就会同时反复冲上来（重连风暴），让它更难恢复；
    // 随机抖动让大家错开重连的时刻
    static long backoffMillis(int failures) {
        long base = Math.min(30_000L, 1000L << Math.min(failures - 1, 5));
        return base / 2 + ThreadLocalRandom.current().nextLong(base / 2 + 1);
    }

    static WebSocket connect(long driverId, BlockingQueue<JsonNode> inbox) throws Exception {
        // 浏览器和大多数 WebSocket 客户端在握手时没法自定义请求头，token 只能放在地址参数里
        URI uri = URI.create(BASE_URL.replaceFirst("^http", "ws") + "/ws/driver?token=" + DRIVER_TOKENS.get(driverId));
        WebSocket ws;
        try {
            ws = http.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .buildAsync(uri, new PushListener(inbox))
                    .get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            // 握手被拒时把服务端返回的状态码报出来（401 = token 不对），只看异常类名看不出原因
            if (e.getCause() instanceof java.net.http.WebSocketHandshakeException h) {
                throw new IllegalStateException("WebSocket 握手被拒，HTTP " + h.getResponse().statusCode());
            }
            throw e;
        }
        wsConnects.incrementAndGet();
        return ws;
    }

    // 刚连上时：如果之前被设为离线就重新上线；如果有派给自己、还没处理的单，按新单处理
    static void resync(long driverId, double[] pos) throws Exception {
        checkOnline(driverId, pos);
        JsonNode order = driverGet(driverId, "/drivers/" + driverId + "/current-order").path("data");
        if (order.isObject() && order.path("status").asInt() == 20) {
            decide(driverId, pos, order.path("id").asLong());
        }
    }

    static void handlePush(long driverId, double[] pos, JsonNode msg) throws Exception {
        long orderId = msg.path("orderId").asLong();
        switch (msg.path("type").asString()) {
            case "NEW_ORDER" -> {
                pushNewOrder.incrementAndGet();
                if (measuring) {
                    // 派单时刻由服务端记录、收到时刻由模拟器记录，两边时钟只能精确到毫秒级
                    long latencyMs = Math.max(0, System.currentTimeMillis() - msg.path("eventAtMillis").asLong());
                    PUSH_LATENCY.record(latencyMs * 1000, 200);
                }
                decide(driverId, pos, orderId);
            }
            case "ORDER_TIMEOUT" -> {   // 超时没接，被系统设为离线了：重新上线
                pushTimeout.incrementAndGet();
                driverPost(driverId, "/drivers/" + driverId + "/online", location(pos[0], pos[1]));
                reOnline.incrementAndGet();
            }
            case "ORDER_CANCELLED" -> pushCancelled.incrementAndGet();   // 只计数：开车途中被取消，走下一步时会发现（TripCancelledException）
            default -> { }
        }
    }

    // 接收 WebSocket 消息：一条消息可能分几段到达，拼完整了再放进收件箱
    static final class PushListener implements WebSocket.Listener {
        final BlockingQueue<JsonNode> inbox;
        final StringBuilder buffer = new StringBuilder();

        PushListener(BlockingQueue<JsonNode> inbox) {
            this.inbox = inbox;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                try {
                    inbox.add(json.readTree(buffer.toString()));
                } catch (Exception e) {
                    reportError("推送消息解析失败", e);
                }
                buffer.setLength(0);
            }
            ws.request(1);   // 告诉客户端可以再接收下一段（流量控制）
            return null;
        }
    }

    // 行程推进的一步（出发、到达、上车、完成）：失败就抛出去，这一趟算出错，
    // 不能当成"完成"：否则服务端的订单其实卡在半路，模拟器的统计却显示一切正常
    static void tripStep(long driverId, long orderId, String step) throws Exception {
        JsonNode r = driverPost(driverId, "/orders/" + orderId + "/" + step, null);
        int code = r.path("code").asInt();
        if (code == 40902) throw new TripCancelledException();   // 订单已经不是我以为的状态：乘客取消了
        if (code != 0) throw new IllegalStateException(step + " 失败：" + r);
    }

    static final class TripCancelledException extends Exception { }

    // 跑完一趟行程：接单 → 出发 → 到达 → 上车 → 完成
    static void runTrip(long driverId, double[] pos, long orderId) throws Exception {
        // 司机是谁由 token 决定，不再带 ?driverId=
        JsonNode r = driverPost(driverId, "/orders/" + orderId + "/accept", null);
        if (r.path("code").asInt() != 0) {   // 可能刚好超时被改派了
            acceptFailed.incrementAndGet();
            return;
        }
        accepted.incrementAndGet();
        inTrip.incrementAndGet();
        try {
            JsonNode order = REAL_DRIVE ? driverGet(driverId, "/drivers/" + driverId + "/current-order").path("data") : null;
            tripStep(driverId, orderId, "depart");
            drive(driverId, pos, order, "start", TRIP_MS / 4);     // 开车去接乘客
            tripStep(driverId, orderId, "arrive");
            drive(driverId, pos, null, null, TRIP_MS / 8);         // 等乘客上车，车不走
            tripStep(driverId, orderId, "pickup");
            drive(driverId, pos, order, "end", TRIP_MS * 5 / 8);   // 行程中
            tripStep(driverId, orderId, "complete");
            completed.incrementAndGet();
        } catch (TripCancelledException e) {
            cancelledMidway.incrementAndGet();
        } finally {
            inTrip.decrementAndGet();
        }
    }

    // 用 millis 这么久开到订单的起点（"start"）或终点（"end"）；where 为空表示停着等人
    static void drive(long driverId, double[] pos, JsonNode order, String where, long millis) throws Exception {
        if (!REAL_DRIVE) {
            driveFor(driverId, pos, millis);
            return;
        }
        Road road = null;
        boolean onRoute = false;
        if (where != null) {
            double[] target = {order.path(where + "Lng").asDouble(), order.path(where + "Lat").asDouble()};
            road = Road.straight(pos, target);
        }
        long end = System.currentTimeMillis() + millis;
        while (running) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            long step = Math.min(REPORT_INTERVAL_MS, left);
            Thread.sleep(step);
            if (road != null) {
                // 路线是乘客打开地图时才查的，可能比出发晚一点，所以没拿到就先直着开，下一步再问一次
                if (!onRoute) {
                    List<double[]> route = currentRoute(driverId);
                    if (!route.isEmpty()) {
                        road = Road.along(pos, route);
                        onRoute = true;
                    }
                }
                // 剩余时间里走完剩余的路，所以每一步的速度一样，最后一步刚好到
                double[] next = road.advance((double) step / left);
                pos[0] = next[0];
                pos[1] = next[1];
            }
            report(driverId, pos);
        }
    }

    // 乘客地图上画的那条路；没人看地图（比如模拟乘客）时为空
    static List<double[]> currentRoute(long driverId) throws Exception {
        List<double[]> points = new ArrayList<>();
        for (JsonNode p : driverGet(driverId, "/drivers/" + driverId + "/current-route").path("data").path("points")) {
            points.add(new double[]{p.path(0).asDouble(), p.path(1).asDouble()});
        }
        return points;
    }

    // 跑行程的这段时间里也照常每 3 秒上报位置：真实的司机在接人、送人时位置一直在变，乘客要看车到哪了
    static void driveFor(long driverId, double[] pos, long millis) throws Exception {
        long end = System.currentTimeMillis() + millis;
        while (running) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            Thread.sleep(Math.min(REPORT_INTERVAL_MS, left));
            if (System.currentTimeMillis() < end) reportLocation(driverId, pos);
        }
    }

    // 游客登录拿一批乘客 token：乘客 id 由服务端分配，不能自己指定
    static void loginPassengers() throws Exception {
        for (int i = 0; i < PASSENGER_POOL; i++) {
            JsonNode r = post("/auth/guest", null);
            if (r.path("code").asInt() != 0) throw new IllegalStateException("游客登录失败：" + r);
            passengerTokens.add(r.path("data").path("token").asString());
        }
        System.out.printf("已用游客登录准备 %d 个乘客，下单时轮流使用%n", PASSENGER_POOL);
    }

    static long createDriver(int no) throws Exception {
        String phone = String.format("13%09d", PHONE_BASE * 10_000 + no);
        String body = String.format(
                "{\"name\":\"模拟司机%d\",\"phone\":\"%s\",\"carPlate\":\"京S%05d\",\"carModel\":\"测试车\",\"carColor\":\"白色\",\"serviceType\":1}",
                no, phone, no);
        JsonNode r = post("/drivers", body);
        if (r.path("code").asInt() != 0) throw new IllegalStateException("创建司机失败：" + r);
        // 注册即登录：返回司机信息和 token，之后这个司机的所有请求都带它
        long driverId = r.path("data").path("driver").path("id").asLong();
        DRIVER_TOKENS.put(driverId, r.path("data").path("token").asString());
        return driverId;
    }

    // 乘客：每隔一段时间在中心点附近随机下一单（可以开多个线程，见 -Dpassengers）
    static void runPassengers() {
        try {
            // 多个乘客线程错开起步，避免每次都在同一瞬间一起下单
            Thread.sleep(ThreadLocalRandom.current().nextLong(ORDER_INTERVAL_MS + 1));
        } catch (InterruptedException e) {
            return;
        }
        while (running) {
            try {
                String body = String.format(Locale.ROOT,
                        "{\"serviceType\":1,\"startLng\":%.6f,\"startLat\":%.6f,\"startAddress\":\"模拟起点\",\"endLng\":%.6f,\"endLat\":%.6f,\"endAddress\":\"模拟终点\"}",
                        CENTER_LNG + random(-SPREAD, SPREAD), CENTER_LAT + random(-SPREAD, SPREAD),
                        CENTER_LNG + random(-END_SPREAD, END_SPREAD), CENTER_LAT + random(-END_SPREAD, END_SPREAD));
                // 乘客是谁由 token 决定，请求体里不再有 passengerId
                String token = passengerTokens.get(Math.floorMod(nextPassenger.getAndIncrement(), passengerTokens.size()));
                JsonNode r = post("/orders", body, token);
                int code = r.path("code").asInt();
                if (code == 0) ordersCreated.incrementAndGet();
                else if (code == 40905) passengerBusy.incrementAndGet();
                else reportError("下单失败", new IllegalStateException(r.toString()));
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                reportError("下单出错", e);
            }
            try {
                Thread.sleep(ORDER_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // 错误计数；只打印前 20 条，避免压测时刷屏
    static void reportError(String what, Exception e) {
        if (errors.incrementAndGet() <= 20) {
            System.out.println(what + "：" + e);
        }
    }

    static void printStatsLoop() {
        while (running) {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                return;
            }
            if (measuring) {
                busySampleSum.addAndGet(inTrip.get());
                busySamples.incrementAndGet();
            }
            printStats();
        }
    }

    static void printStats() {
        System.out.printf("下单 %d（乘客忙跳过 %d）｜接单 %d｜接单失败 %d｜拒单 %d｜不理 %d｜完成 %d｜中途取消 %d｜重新上线 %d｜出错 %d｜行程中 %d%n",
                ordersCreated.get(), passengerBusy.get(), accepted.get(), acceptFailed.get(), rejected.get(),
                ignored.get(), completed.get(), cancelledMidway.get(), reOnline.get(), errors.get(), inTrip.get());
    }

    // 预热之后的接口耗时报告，按请求数从多到少排序
    static void printReport() {
        double seconds = (measureEndNanos - measureStartNanos) / 1e9;
        System.out.printf(Locale.ROOT, "===== 接口耗时（预热后 %.0f 秒，单位 ms）=====%n", seconds);
        System.out.printf("%8s %8s %8s %8s %8s %8s %6s %6s   %s%n",
                "count", "qps", "avg", "p50", "p99", "max", "4xx", "5xx", "endpoint");
        List<Map.Entry<String, EndpointStats>> rows = new ArrayList<>(STATS.entrySet());
        rows.sort(Comparator.comparingLong((Map.Entry<String, EndpointStats> en) -> en.getValue().count.sum()).reversed());
        long total = 0;
        for (var row : rows) {
            EndpointStats s = row.getValue();
            long count = s.count.sum();
            total += count;
            System.out.printf(Locale.ROOT, "%8d %8.1f %8.2f %8.1f %8.1f %8.1f %6d %6d   %s%n",
                    count, count / seconds, s.avgMs(), s.percentileMs(0.50), s.percentileMs(0.99), s.maxMs(),
                    s.clientError.sum(), s.serverError.sum(), row.getKey());
        }
        System.out.printf(Locale.ROOT, "%8d %8.1f   合计%n", total, total / seconds);
        System.out.println("4xx 多数是正常的业务冲突（如接单时订单已被改派返回 409）；5xx 包括服务端错误和超时、连接失败");
    }

    // 推送模式：收到了多少推送、重连了多少次、新订单从派单到司机收到用了多久
    static void printPushReport() {
        if (!PUSH_MODE) return;
        System.out.println("===== 推送（整个运行期间的次数；延迟只统计预热之后）=====");
        System.out.printf("新订单 %d｜超时收回 %d｜乘客取消 %d｜WebSocket 连接 %d 次（司机 %d 个，多出来的是重连）%n",
                pushNewOrder.get(), pushTimeout.get(), pushCancelled.get(), wsConnects.get(), DRIVER_COUNT);
        System.out.printf(Locale.ROOT, "新订单推送延迟（派单 → 司机收到）：%d 次｜avg %.1f｜p50 %.1f｜p99 %.1f｜max %.1f ms%n",
                PUSH_LATENCY.count.sum(), PUSH_LATENCY.avgMs(), PUSH_LATENCY.percentileMs(0.5),
                PUSH_LATENCY.percentileMs(0.99), PUSH_LATENCY.maxMs());
        System.out.println("派单时刻由服务端记录、收到时刻由模拟器记录，两边时钟不同，只能精确到毫秒级");
    }

    // 同一个统计窗口里，服务端自己统计的耗时（不含网络和模拟器开销），直接从 Prometheus 查，和上面的客户端数据对照
    static void printServerReport() {
        long seconds = Math.round((measureEndNanos - measureStartNanos) / 1e9);
        long at = measureEndTime.getEpochSecond();
        String filter = "{uri!~\"/actuator.*\"}";
        String bucket = "http_server_requests_seconds_bucket" + filter + "[" + seconds + "s]";
        try {
            Map<String, Double> count = queryByUri(
                    "sum by (uri) (increase(http_server_requests_seconds_count" + filter + "[" + seconds + "s]))", at);
            Map<String, Double> p50 = queryByUri("histogram_quantile(0.5, sum by (le, uri) (increase(" + bucket + ")))", at);
            Map<String, Double> p99 = queryByUri("histogram_quantile(0.99, sum by (le, uri) (increase(" + bucket + ")))", at);
            System.out.printf("===== 服务端耗时（同一窗口 %s～%s，Prometheus 统计，单位 ms）=====%n",
                    clock(measureStartTime), clock(measureEndTime));
            System.out.printf("%8s %8s %8s   %s%n", "count", "p50", "p99", "endpoint");
            List<Map.Entry<String, Double>> rows = new ArrayList<>(count.entrySet());
            rows.sort(Map.Entry.<String, Double>comparingByValue().reversed());
            for (var row : rows) {
                String uri = row.getKey();
                System.out.printf(Locale.ROOT, "%8d %8.1f %8.1f   %s%n",
                        Math.round(row.getValue()), p50.getOrDefault(uri, Double.NaN) * 1000,
                        p99.getOrDefault(uri, Double.NaN) * 1000, uri);
            }
            System.out.println("服务端的直方图格子比模拟器粗，P99 有几毫秒误差；请求数和模拟器会差一点，因为 Prometheus 每 5 秒才抓一次，窗口边界对不齐");
            printDbReport(seconds, at);
            printGcReport(seconds, at);
            printTimeoutReport(at);
            printHeapReport(seconds, at);
            printPeakReport(seconds, at);
        } catch (Exception e) {
            System.out.println("没有取到服务端耗时（Prometheus 没启动？用 --profile monitoring 启动）：" + e);
        }
    }

    // 执行一条 PromQL 即时查询，返回 uri → 数值
    static Map<String, Double> queryByUri(String promql, long epochSecond) throws Exception {
        return queryBy(promql, "uri", epochSecond);
    }

    // 执行一条 PromQL 即时查询，返回 指定标签的值 → 数值
    static Map<String, Double> queryBy(String promql, String label, long epochSecond) throws Exception {
        String url = PROMETHEUS_URL + "/api/v1/query?query=" + URLEncoder.encode(promql, StandardCharsets.UTF_8)
                + "&time=" + epochSecond;
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        Map<?, ?> root = json.readValue(response.body(), Map.class);
        if (!"success".equals(root.get("status"))) throw new IllegalStateException(response.body());
        Map<String, Double> result = new HashMap<>();
        for (Object o : (List<?>) ((Map<?, ?>) root.get("data")).get("result")) {
            Map<?, ?> item = (Map<?, ?>) o;
            String key = String.valueOf(((Map<?, ?>) item.get("metric")).get(label));
            List<?> value = (List<?>) item.get("value");   // [时间戳, "数值"]
            result.put(key, Double.parseDouble(String.valueOf(value.get(1))));
        }
        return result;
    }

    // 同一窗口里借了多少次数据库连接：每次查 MySQL 都要借一次，是"数据库访问量"最直接的指标
    static void printDbReport(long seconds, long at) throws Exception {
        Map<String, Double> acquires = queryBy(
                "sum by (pool) (increase(hikaricp_connections_acquire_seconds_count[" + seconds + "s]))", "pool", at);
        Map<String, Double> waitSeconds = queryBy(
                "sum by (pool) (increase(hikaricp_connections_acquire_seconds_sum[" + seconds + "s]))", "pool", at);
        System.out.println("===== 数据库连接（同一窗口）=====");
        for (var e : acquires.entrySet()) {
            double n = e.getValue();
            double avgMs = n == 0 ? 0 : waitSeconds.getOrDefault(e.getKey(), 0.0) * 1000 / n;
            System.out.printf(Locale.ROOT, "借出 %.0f 次（每秒 %.1f）｜平均拿到连接要等 %.2f ms%n", n, n / seconds, avgMs);
        }
    }

    // 接单超时的处理误差 = 实际判定超时的时刻 -（派单时刻 + 超时时间）。
    // 超时次数少（每轮十几次），所以统计整个运行期间而不只是统计窗口。source：mq = 延迟消息，scan = 定时扫描
    static void printTimeoutReport(long at) throws Exception {
        String range = "[" + RUN_SECONDS + "s]";
        Map<String, Double> count = queryBy(
                "sum by (source) (increase(ride_accept_timeout_error_seconds_count" + range + "))", "source", at);
        Map<String, Double> total = queryBy(
                "sum by (source) (increase(ride_accept_timeout_error_seconds_sum" + range + "))", "source", at);
        Map<String, Double> max = queryBy(
                "max by (source) (max_over_time(ride_accept_timeout_error_seconds_max" + range + "))", "source", at);
        System.out.println("===== 接单超时处理误差（整个运行期间）=====");
        if (count.isEmpty()) {
            System.out.println("没有查到接单超时的记录");
            return;
        }
        for (var e : count.entrySet()) {
            double n = e.getValue();
            double avgMs = n == 0 ? 0 : total.getOrDefault(e.getKey(), 0.0) * 1000 / n;
            System.out.printf(Locale.ROOT, "%-5s 约 %3.0f 次｜平均晚 %8.1f ms｜最多晚 %8.1f ms%n",
                    e.getKey(), n, avgMs, max.getOrDefault(e.getKey(), Double.NaN) * 1000);
        }
        System.out.println("mq = 延迟消息，scan = 定时扫描；次数由 Prometheus 按采样推算，可能带小数误差");
    }

    // 同一窗口里的堆内存。"最低"约等于刚做完 GC 时的占用，接近真正还活着的对象；
    // 长连接这类一直存在的对象会被晋升到老年代，所以对比推送和轮询两种模式的老年代，能估算出每条连接占多少内存
    static void printHeapReport(long seconds, long at) throws Exception {
        String range = "[" + seconds + "s:5s]";
        Map<String, Double> min = queryBy(
                "min_over_time(sum by (job) (jvm_memory_used_bytes{area=\"heap\"})" + range + ")", "job", at);
        Map<String, Double> max = queryBy(
                "max_over_time(sum by (job) (jvm_memory_used_bytes{area=\"heap\"})" + range + ")", "job", at);
        Map<String, Double> old = queryBy(
                "max_over_time(sum by (job) (jvm_memory_used_bytes{area=\"heap\",id=~\"Tenured Gen|.*Old Gen\"})" + range + ")",
                "job", at);
        Map<String, Double> limit = queryBy(
                "sum by (job) (jvm_memory_max_bytes{area=\"heap\"})", "job", at);
        // Tomcat 8080 端口同时保持的 TCP 连接数（WebSocket 长连接 + HTTP 连接），上限默认 8192
        Map<String, Double> conns = queryBy(
                "max_over_time(tomcat_connections_current_connections{name=~\".*8080.*\"}" + range + ")", "name", at);
        Map<String, Double> connsMax = queryBy(
                "tomcat_connections_config_max_connections{name=~\".*8080.*\"}", "name", at);
        System.out.println("===== 堆内存（同一窗口）=====");
        for (var e : min.entrySet()) {
            String job = e.getKey();
            System.out.printf(Locale.ROOT, "堆已用：最低 %.0f MB，最高 %.0f MB｜老年代最高 %.0f MB｜堆上限 %.0f MB%n",
                    e.getValue() / 1048576, max.getOrDefault(job, Double.NaN) / 1048576,
                    old.getOrDefault(job, Double.NaN) / 1048576, limit.getOrDefault(job, Double.NaN) / 1048576);
        }
        for (var e : conns.entrySet()) {
            System.out.printf(Locale.ROOT, "Tomcat 连接数（%s）：最高 %.0f｜上限 %.0f%n",
                    e.getKey(), e.getValue(), connsMax.getOrDefault(e.getKey(), Double.NaN));
        }
    }

    // 高峰相关：忙碌司机比例、位置上报走快 / 慢路径的比例、派单冲突次数
    static void printPeakReport(long seconds, long at) throws Exception {
        String range = "[" + seconds + "s]";
        System.out.println("===== 忙碌程度（同一窗口）=====");
        int samples = busySamples.get();
        double avgBusy = samples == 0 ? 0 : (double) busySampleSum.get() / samples;
        System.out.printf(Locale.ROOT, "行程中的司机：平均 %.0f 个，占 %.0f%%（每 10 秒采样一次，共 %d 次）%n",
                avgBusy, avgBusy * 100 / DRIVER_COUNT, samples);
        Map<String, Double> paths = queryBy(
                "sum by (path) (increase(ride_location_report_total" + range + "))", "path", at);
        double fast = paths.getOrDefault("fast", 0.0), slow = paths.getOrDefault("slow", 0.0);
        double cached = paths.getOrDefault("cached", 0.0);   // 查 Redis 里的司机状态就够了，不用查 MySQL
        double total = fast + cached + slow;
        if (total > 0) {
            System.out.printf(Locale.ROOT,
                    "位置上报：快路径 %.0f 次（%.1f%%）｜状态缓存 %.0f 次（%.1f%%）｜慢路径 %.0f 次（%.1f%%，每次都要查 MySQL，每秒 %.0f 次）%n",
                    fast, fast * 100 / total, cached, cached * 100 / total, slow, slow * 100 / total, slow / seconds);
        } else {
            System.out.println("位置上报：没有查到 ride_location_report_total（应用里还没加计数器？）");
        }
        Map<String, Double> conflict = queryBy(
                "sum by (job) (increase(ride_dispatch_conflict_total" + range + "))", "job", at);
        double conflicts = conflict.values().stream().mapToDouble(Double::doubleValue).sum();
        System.out.printf(Locale.ROOT, "派单冲突（选中的司机已不空闲：被别的订单抢走，或残留在 GEO 里）：%.0f 次，每秒 %.1f 次%n",
                conflicts, conflicts / seconds);
    }

    // 同一窗口里的垃圾回收：每种回收器的次数、总暂停、平均暂停
    static void printGcReport(long seconds, long at) throws Exception {
        Map<String, Double> count = queryBy(
                "sum by (gc) (increase(jvm_gc_pause_seconds_count[" + seconds + "s]))", "gc", at);
        Map<String, Double> total = queryBy(
                "sum by (gc) (increase(jvm_gc_pause_seconds_sum[" + seconds + "s]))", "gc", at);
        System.out.println("===== GC（同一窗口）=====");
        if (count.isEmpty()) {
            System.out.println("这段时间没有发生 GC");
            return;
        }
        for (var e : count.entrySet()) {
            double n = e.getValue();
            double totalMs = total.getOrDefault(e.getKey(), 0.0) * 1000;
            System.out.printf(Locale.ROOT, "%-20s 次数 %6.0f（每秒 %.2f）｜总暂停 %8.1f ms（占 %.2f%%）｜平均每次 %6.1f ms%n",
                    e.getKey(), n, n / seconds, totalMs, totalMs / 10.0 / seconds, n == 0 ? 0 : totalMs / n);
        }
        System.out.println("Copy / MarkSweepCompact 是 Serial GC 的新生代 / 老年代；换了回收器后名字会变，比如 G1 Young Generation、PS Scavenge");
    }

    static String clock(Instant instant) {
        return LocalTime.ofInstant(instant, ZoneId.systemDefault()).format(HMS);
    }

    static String location(double lng, double lat) {
        return String.format(Locale.ROOT, "{\"lng\":%.6f,\"lat\":%.6f}", lng, lat);
    }

    static double random(double min, double max) {
        return ThreadLocalRandom.current().nextDouble(min, max);
    }

    static JsonNode post(String path, String body) throws Exception {
        return post(path, body, null);
    }

    // 以某个司机的身份发请求（带上他注册时拿到的 token）
    static JsonNode driverPost(long driverId, String path, String body) throws Exception {
        return post(path, body, DRIVER_TOKENS.get(driverId));
    }

    static JsonNode driverGet(long driverId, String path) throws Exception {
        return get(path, DRIVER_TOKENS.get(driverId));
    }

    // token 不为空时带上 Authorization: Bearer <token>
    static JsonNode post(String path, String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE_URL + path)).timeout(REQUEST_TIMEOUT);
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body == null) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return send(builder.build());
    }

    static JsonNode get(String path) throws Exception {
        return get(path, null);
    }

    static JsonNode get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE_URL + path)).timeout(REQUEST_TIMEOUT).GET();
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return send(builder.build());
    }

    // 发请求并计时：把路径里的数字换成 {id}，同一个接口的请求才能归到一起统计
    static JsonNode send(HttpRequest request) throws Exception {
        String endpoint = request.method() + " " + request.uri().getPath().replaceAll("/\\d+", "/{id}");
        long start = System.nanoTime();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            if (measuring) stats(endpoint).serverError.increment();   // 超时、连接失败
            throw e;
        }
        long micros = (System.nanoTime() - start) / 1000;
        if (measuring) stats(endpoint).record(micros, response.statusCode());
        return json.readTree(response.body());
    }

    static EndpointStats stats(String endpoint) {
        return STATS.computeIfAbsent(endpoint, k -> new EndpointStats());
    }

    /**
     * 一个接口的耗时统计。
     *
     * <p>耗时用"直方图"记录，不保存每一个请求的耗时：把 0～10 秒切成 10 万个 0.1 毫秒宽的格子，
     * 每个请求只在它落进的那一格上加 1。算 P99 时，从最快的格子往后累加，
     * 累加到总数的 99% 时，所在的格子就是 P99。内存固定，和请求量无关；精度是 0.1 毫秒。
     * Prometheus 的 histogram 也是这个思路，只是格子更少、更宽。
     */
    static final class EndpointStats {
        static final int BUCKETS = 100_000;          // 每格 0.1 ms，共 10 秒；更慢的都算进最后一格
        final AtomicLongArray histogram = new AtomicLongArray(BUCKETS);
        final LongAdder count = new LongAdder();
        final LongAdder totalMicros = new LongAdder();
        final AtomicLong maxMicros = new AtomicLong();
        final LongAdder clientError = new LongAdder();   // 4xx
        final LongAdder serverError = new LongAdder();   // 5xx、超时、连接失败

        void record(long micros, int status) {
            histogram.incrementAndGet((int) Math.min(micros / 100, BUCKETS - 1));
            count.increment();
            totalMicros.add(micros);
            maxMicros.accumulateAndGet(micros, Math::max);
            if (status >= 500) serverError.increment();
            else if (status >= 400) clientError.increment();
        }

        double avgMs() {
            long c = count.sum();
            return c == 0 ? 0 : totalMicros.sum() / 1000.0 / c;
        }

        double maxMs() {
            return maxMicros.get() / 1000.0;
        }

        double percentileMs(double p) {
            long total = 0;
            for (int i = 0; i < BUCKETS; i++) total += histogram.get(i);
            if (total == 0) return 0;
            long target = (long) Math.ceil(total * p);   // 第几个请求，比如 1000 个请求的 P99 是第 990 个
            long seen = 0;
            for (int i = 0; i < BUCKETS; i++) {
                seen += histogram.get(i);
                if (seen >= target) return (i + 1) / 10.0;   // 取格子的上沿，宁可报慢一点
            }
            return BUCKETS / 10.0;
        }
    }
}
