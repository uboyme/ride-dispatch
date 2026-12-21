package com.caojie.ridedispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

public record ChatRequest(
        @Schema(description = "乘客说的话；点候选按钮时可以不传", example = "我要去望京")
        @Size(max = 200, message = "最长 200 个字") String text,
        // 不写 example：Swagger 会把 example 预填进请求体，打字时也带上 choiceIndex，和 text 同时出现就报参数错误
        @Schema(description = "点了第几个候选（从 0 开始）；打字时不传")
        Integer choiceIndex) {
}
