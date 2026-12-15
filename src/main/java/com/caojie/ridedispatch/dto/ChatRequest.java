package com.caojie.ridedispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ChatRequest(
        @Schema(description = "乘客 ID（D5 改成从登录 token 取）", example = "999002")
        @NotNull(message = "不能为空") Long passengerId,
        @Schema(description = "乘客说的话；点候选按钮时可以不传", example = "我要去望京")
        @Size(max = 200, message = "最长 200 个字") String text,
        @Schema(description = "点了第几个候选（从 0 开始）；打字时不传", example = "0")
        Integer choiceIndex) {
}
