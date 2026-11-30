package com.caojie.ridedispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

public record LocationRequest(
        @Schema(description = "经度", example = "116.397")
        @NotNull(message = "不能为空")
        @DecimalMin(value = "-180", message = "必须在 -180 到 180 之间")
        @DecimalMax(value = "180", message = "必须在 -180 到 180 之间") Double lng,
        @Schema(description = "纬度", example = "39.908")
        @NotNull(message = "不能为空")
        @DecimalMin(value = "-90", message = "必须在 -90 到 90 之间")
        @DecimalMax(value = "90", message = "必须在 -90 到 90 之间") Double lat) {
}
