package com.caojie.ridedispatch.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

// 不用登录就能调的接口。每个接口必须在 @RequireRole 和 @PublicApi 里二选一，
// 都没写的一律拒绝（默认安全）：新加接口时忘了声明，就报错，而不是悄悄对所有人开放
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface PublicApi {}
