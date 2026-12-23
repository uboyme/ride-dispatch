package com.caojie.ridedispatch.push;

// 推给乘客的一条行程消息。text 直接显示；status 给前端更新进度条用
public record PassengerPush(String type, Long orderId, int status, String statusText, String text, long at) {}