import dayUrl from './car-day.webp'
import nightUrl from './car-night.webp'

// 小汽车是预先渲染好的 36 张图（每 10 度一张，6×6 排在一张大图里），转弯时换图，看起来是立体地转过去。
// 夜里的图带车灯，画面要大一圈才放得下光（倍数 ZOOM），所以按倍数放大显示，车身大小和白天一样
const NIGHT_ZOOM = 112 / 34
export const CAR = { day: { url: dayUrl, zoom: 1 }, night: { url: nightUrl, zoom: NIGHT_ZOOM } }

// angle：正北是 0，顺时针
export const frameOf = (angle) => ((Math.round(angle / 10) % 36) + 36) % 36
export const framePosition = (k) => `${(k % 6) * 20}% ${Math.floor(k / 6) * 20}%`
