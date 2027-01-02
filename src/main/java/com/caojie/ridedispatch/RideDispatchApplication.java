package com.caojie.ridedispatch;

import com.caojie.ridedispatch.assistant.AssistantProperties;
import com.caojie.ridedispatch.assistant.amap.AmapProperties;
import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.assistant.rule.RagProperties;
import com.caojie.ridedispatch.assistant.stats.LlmPrice;
import com.caojie.ridedispatch.auth.AuthProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@MapperScan("com.caojie.ridedispatch.mapper")
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({RideDispatchProperties.class, AmapProperties.class, FareProperties.class, AuthProperties.class, AssistantProperties.class, LlmPrice.class, RagProperties.class})
public class RideDispatchApplication {

	public static void main(String[] args) {
		// Tomcat WebSocket 内部缓冲区默认 8KB（读取帧、发送消息），每条连接都有。
		// 我们的推送只有几百字节，调到 2KB。必须在 Tomcat 加载之前设置，所以放在最前面
		System.setProperty("org.apache.tomcat.websocket.DEFAULT_BUFFER_SIZE", "2048");
		SpringApplication.run(RideDispatchApplication.class, args);
	}

}
