package com.caojie.ridedispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record ConfirmCardRequest(
        @Schema(description = "乘客 ID（D5 改成从登录 token 取）", example = "999002")
        @NotNull(message = "不能为空") Long passengerId) {
}
