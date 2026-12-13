package com.caojie.ridedispatch;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// 真启动 Tomcat（随机端口）：WebSocketConfig 要拿 Tomcat 的 WebSocket 容器去调缓冲区，
// 默认的模拟 Web 环境里没有这个容器，会启动失败
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RideDispatchApplicationTests {

	@Test
	void contextLoads() {
	}

}
