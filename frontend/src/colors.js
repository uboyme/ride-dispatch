import { DriverStatus, OrderStatus } from './api.js'

// 地图图层要具体的色值，两套主题各一份
export const PALETTE = {
  day: { ground: '#dfe6ee', road: '#f4f7fa', car: '#ffffff', carEdge: '#8fa0b8', glass: '#26324a', busyDot: '#a3b0c2', wait: '#ff5a36', ink: '#1d2b4f' },
  night: { ground: '#10183a', road: '#1b2550', car: '#c9d1f2', carEdge: '#4a5690', glass: '#1a2145', busyDot: '#5d699e', wait: '#ffd24a', ink: '#ffffff' },
}

export const DRIVER_STATUS_TEXT = { 1: '空车', 2: '等司机接单', 3: '忙碌中' }
export const ORDER_STATUS_TEXT = { 10: '正在找车', 20: '等司机接单', 30: '司机已接单', 40: '司机在路上', 50: '司机已到达' }

export const isPending = (order) => order.status === OrderStatus.PENDING_DISPATCH
export const isBusy = (status) => status !== DriverStatus.AVAILABLE

// 图层开关：这个状态的车要不要画
export const showDriver = (status, layers) => (isBusy(status) ? layers.busy : layers.available)

const coord = (lng, lat) => `${lng.toFixed(5)}, ${lat.toFixed(5)}`

// 点车或订单时弹出的内容。都是数字和固定文字，没有乘客写的东西，可以直接拼 HTML
export function driverInfoHtml(d, order) {
  return `<div class="info"><b>${d.id} 号车</b><span>${DRIVER_STATUS_TEXT[d.status] ?? ''}${order ? `，去接 #${order.id}` : ''}</span><span>${coord(d.lng, d.lat)}</span></div>`
}
export function orderInfoHtml(o) {
  return `<div class="info"><b>#${o.id}</b><span>${ORDER_STATUS_TEXT[o.status] ?? ''}${o.driverId != null ? `，${o.driverId} 号车` : ''}</span><span>${coord(o.lng, o.lat)}</span></div>`
}
