// 后端接口：统一加 /api 前缀，开发时由 Vite 转发、部署时由 Nginx 转发到后端
const BASE = '/api'

async function get(path) {
  const res = await fetch(BASE + path)
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  const body = await res.json()
  if (body.code !== 0) throw new Error(body.message || '接口返回错误')
  return body.data
}

// 地图快照：后端每秒最多生成一次，所有观看者共用
export const fetchSnapshot = () => get('/admin/map/snapshot')
// 助手最近 7 天的统计：后端每分钟最多算一次
export const fetchAssistantStats = () => get('/assistant/stats')

// 和后端枚举的 code 对应（DriverStatus、OrderStatus 上的 @JsonValue）
export const DriverStatus = { AVAILABLE: 1, DISPATCHED: 2, IN_SERVICE: 3 }
export const OrderStatus = { PENDING_DISPATCH: 10, DISPATCHED: 20, ACCEPTED: 30, EN_ROUTE_TO_PICKUP: 40, ARRIVED: 50 }
