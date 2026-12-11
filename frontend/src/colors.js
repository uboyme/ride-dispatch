import { DriverStatus, OrderStatus } from './api.js'

// 和 style.css 里的变量保持一致；地图图层需要具体的色值
export const COLORS = {
  available: '#22c55e',
  dispatched: '#facc15',
  inService: '#3b82f6',
  pending: '#ef4444',
  pickup: '#fb923c',
}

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
