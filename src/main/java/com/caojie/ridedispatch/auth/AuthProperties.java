package com.caojie.ridedispatch.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("auth")
public record AuthProperties(
        @DefaultValue("7d") Duration tokenTtl,   // 多久不用就失效（每次使用重新计时）
        String adminPassword) {                  // 管理员密码，只从环境变量来；不配就不开放管理员登录
}
