package com.caojie.ridedispatch.assistant.amap;

// 一个候选地点：名称、所在区、经纬度
public record Place(String name, String district, double lng, double lat) {}
