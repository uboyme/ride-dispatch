package com.caojie.ridedispatch.dto;

import com.caojie.ridedispatch.enums.ServiceType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateDriverRequest(
        @Schema(description = "姓名", example = "王五")
        @NotBlank(message = "不能为空") @Size(max = 32, message = "最长 32 个字") String name,
        @Schema(description = "手机号", example = "13800000003")
        @NotBlank(message = "不能为空")
        @Pattern(regexp = "^1\\d{10}$", message = "格式不正确") String phone,
        @Schema(description = "车牌号", example = "京C11111")
        @NotBlank(message = "不能为空") @Size(max = 16, message = "最长 16 个字") String carPlate,
        @Schema(description = "车型", example = "比亚迪秦")
        @NotBlank(message = "不能为空") @Size(max = 32, message = "最长 32 个字") String carModel,
        @Schema(description = "车身颜色", example = "白色")
        @NotBlank(message = "不能为空") @Size(max = 16, message = "最长 16 个字") String carColor,
        @Schema(description = "服务类型：1 快车，2 专车", example = "1")
        @NotNull(message = "不能为空") ServiceType serviceType) {
}
