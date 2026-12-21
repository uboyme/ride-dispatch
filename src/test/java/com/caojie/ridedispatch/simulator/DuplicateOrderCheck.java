package com.caojie.ridedispatch.simulator;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 重复下单检查：同一个乘客发 N 个下单请求，看最后创建了几单（正确答案是 1）
// 运行前先启动应用（docker compose up -d），参数：
//   -Drequests=10     每轮同一个乘客发几个请求
//   -Drounds=5        跑几轮，每轮换一个新乘客
//   -Dconcurrent=true true：N 个请求同时发出；false：一个接一个发
//   -Durl=http://localhost:8080
public class DuplicateOrderCheck {
    static final String BASE_URL = System.getProperty("url", "http://localhost:8080");
    static final int REQUESTS = Integer.getInteger("requests", 10);
    static final int ROUNDS = Integer.getInteger("rounds", 5);
    static final boolean CONCURRENT = Boolean.parseBoolean(System.getProperty("concurrent", "true"));

    static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public static void main(String[] args) throws Exception {
        System.out.printf("每轮同一个乘客发 %d 个下单请求，%s，共 %d 轮%n",
                REQUESTS, CONCURRENT ? "同时发出" : "一个接一个发", ROUNDS);

        // 每轮先游客登录拿一个新乘客（D5：乘客 id 由服务端分配），不受上次运行留下的订单影响
        long firstPassengerId = 0;
        int badRounds = 0;
        for (int round = 1; round <= ROUNDS; round++) {
            String[] guest = guestLogin();
            String token = guest[0];
            long passengerId = Long.parseLong(guest[1]);
            if (round == 1) firstPassengerId = passengerId;
            List<Integer> statuses = CONCURRENT ? sendConcurrently(token) : sendOneByOne(token);

            Map<Integer, Integer> countByStatus = new TreeMap<>();
            for (int s : statuses) countByStatus.merge(s, 1, Integer::sum);
            int created = countByStatus.getOrDefault(200, 0);
            if (created != 1) badRounds++;
            System.out.printf("第 %d 轮  乘客 %d  HTTP 状态码 %s  → 创建了 %d 单 %s%n",
                    round, passengerId, countByStatus, created, created == 1 ? "✅" : "❌");
        }
        System.out.printf("%d 轮中有 %d 轮创建的订单数不是 1%n", ROUNDS, badRounds);
        System.out.printf("到数据库核对：SELECT passenger_id, COUNT(*) FROM ride_order WHERE passenger_id >= %d GROUP BY passenger_id;%n",
                firstPassengerId);
    }

    // 游客登录，返回 [token, 乘客 id]。只取两个字段，用正则就够了，不为此引入 JSON 库
    static String[] guestLogin() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + "/auth/guest"))
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        String body = CLIENT.send(request, HttpResponse.BodyHandlers.ofString()).body();
        Matcher token = Pattern.compile("\"token\":\"(\\w+)\"").matcher(body);
        Matcher id = Pattern.compile("\"userId\":(\\d+)").matcher(body);
        if (!token.find() || !id.find()) throw new IllegalStateException("游客登录失败：" + body);
        return new String[]{token.group(1), id.group(1)};
    }

    // 同时发出：先让 N 个线程都准备好、停在起跑线上，再一起放行
    static List<Integer> sendConcurrently(String token) throws Exception {
        CountDownLatch ready = new CountDownLatch(REQUESTS); // 每个线程就位时减 1
        CountDownLatch start = new CountDownLatch(1);        // 发令枪：减到 0 时所有线程一起出发
        List<Future<Integer>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < REQUESTS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return createOrder(token);
                }));
            }
            ready.await();     // 等所有线程就位
            start.countDown(); // 开枪
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) statuses.add(f.get());
            return statuses;
        }
    }

    static List<Integer> sendOneByOne(String token) throws Exception {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) statuses.add(createOrder(token));
        return statuses;
    }

    // 返回 HTTP 状态码：200 = 下单成功，409 = 被拦下
    static int createOrder(String token) throws Exception {
        String body = "{\"serviceType\":1,\"startLng\":116.400,\"startLat\":39.910,\"startAddress\":\"重复下单测试\","
                + "\"endLng\":116.480,\"endLat\":39.990,\"endAddress\":\"重复下单测试\"}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + "/orders"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
