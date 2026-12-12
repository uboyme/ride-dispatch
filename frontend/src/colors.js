import { DriverStatus, OrderStatus } from './api.js'

// 和 style.css 里的变量保持一致；地图图层需要具体的色值
export const COLORS = {
  available: '#1d9e75',   // 空闲：绿
  dispatched: '#378add',  // 已派单、等司机接单：蓝
  inService: '#a3a39b',   // 服务中：灰（数量最多，用最安静的颜色，不抢眼）
  pending: '#d85a30',     // 等待派单的乘客：珊瑚红（实心 + 水波纹）
  pickup: '#d85a30',      // 司机正在去接的乘客：同色空心圆环
}

export const DRIVER_STATUS_TEXT = { 1: '空闲', 2: '已派单', 3: '服务中' }
export const ORDER_STATUS_TEXT = { 10: '等待派单', 20: '等司机接单', 30: '司机已接单', 40: '司机在路上', 50: '司机已到达' }

export function driverColor(status) {
  if (status === DriverStatus.AVAILABLE) return COLORS.available
  if (status === DriverStatus.DISPATCHED) return COLORS.dispatched
  return COLORS.inService
}

export function isPending(order) {
  return order.status === OrderStatus.PENDING_DISPATCH
}

export function orderColor(order) {
  return isPending(order) ? COLORS.pending : COLORS.pickup
}

// 图层开关：这个状态的司机要不要画
export function showDriver(status, layers) {
  if (status === DriverStatus.AVAILABLE) return layers.available
  if (status === DriverStatus.DISPATCHED) return layers.dispatched
  return layers.inService
}

const fmt = (n) => n.toFixed(5)
export const coord = (lng, lat) => `${fmt(lng)}, ${fmt(lat)}`

// 地图弹窗的内容（高德信息窗体用 HTML 字符串）
export function driverInfoHtml(d, order) {
  return `<div class="info">
    <div class="info-title"><i class="dot" style="background:${driverColor(d.status)}"></i>司机 #${d.id}</div>
    <div class="info-row">状态：${DRIVER_STATUS_TEXT[d.status] ?? d.status}</div>
    <div class="info-row">位置：${coord(d.lng, d.lat)}</div>
    ${order ? `<div class="info-row">订单：#${order.id}（${ORDER_STATUS_TEXT[order.status] ?? ''}）</div>` : ''}
  </div>`
}

export function orderInfoHtml(o) {
  return `<div class="info">
    <div class="info-title"><i class="dot" style="background:${orderColor(o)}"></i>订单 #${o.id}</div>
    <div class="info-row">状态：${ORDER_STATUS_TEXT[o.status] ?? o.status}</div>
    <div class="info-row">上车点：${coord(o.lng, o.lat)}</div>
    ${o.driverId != null ? `<div class="info-row">司机：#${o.driverId}</div>` : ''}
  </div>`
}
