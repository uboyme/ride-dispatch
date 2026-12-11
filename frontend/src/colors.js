import { DriverStatus, OrderStatus } from './api.js'

// 和 style.css 里的变量保持一致；地图图层需要具体的色值
export const COLORS = {
  available: '#16a34a',
  dispatched: '#d97706',
  inService: '#2563eb',
  pending: '#dc2626',
  pickup: '#ea580c',
}

export const DRIVER_STATUS_TEXT = { 1: '空闲', 2: '已派单（等司机接单）', 3: '服务中' }
export const ORDER_STATUS_TEXT = { 10: '等待派单', 20: '已派单', 30: '已接单', 40: '司机在路上', 50: '司机已到达' }

export function driverColor(status) {
  if (status === DriverStatus.AVAILABLE) return COLORS.available
  if (status === DriverStatus.DISPATCHED) return COLORS.dispatched
  return COLORS.inService
}

export function isPending(order) {
  return order.status === OrderStatus.PENDING_DISPATCH
}

// 图层开关：这个状态的司机要不要画
export function showDriver(status, layers) {
  if (status === DriverStatus.AVAILABLE) return layers.available
  if (status === DriverStatus.DISPATCHED) return layers.dispatched
  return layers.inService
}
