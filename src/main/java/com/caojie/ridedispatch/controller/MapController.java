package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.auth.PublicApi;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.map.MapSnapshot;
import com.caojie.ridedispatch.map.MapSnapshotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@PublicApi   // 大屏快照：本来就对所有人公开
@Tag(name = "地图", description = "监控大屏用的实时快照")
@RestController
@RequestMapping("/admin/map")
@RequiredArgsConstructor
public class MapController {
    private final MapSnapshotService snapshotService;

    @Operation(summary = "地图快照", description = "在线司机的位置和状态、还没上车的订单；每秒最多生成一次")
    @GetMapping("/snapshot")
    public Result<MapSnapshot> snapshot() {
        return Result.ok(snapshotService.get());
    }
}
