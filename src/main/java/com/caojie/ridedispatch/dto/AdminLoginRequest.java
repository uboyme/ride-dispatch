package com.caojie.ridedispatch.dto;

import jakarta.validation.constraints.NotBlank;

public record AdminLoginRequest(@NotBlank(message = "不能为空") String password) {}
