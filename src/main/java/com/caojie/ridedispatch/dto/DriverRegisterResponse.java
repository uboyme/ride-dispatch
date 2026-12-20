package com.caojie.ridedispatch.dto;

import com.caojie.ridedispatch.entity.Driver;

// 司机注册即登录：返回司机信息和 token
public record DriverRegisterResponse(Driver driver, String token) {}
