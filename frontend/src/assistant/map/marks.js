// 地图上的标记：两种底图共用同一套样子（样式在 AssistantPage.vue 的全局部分）
import { CAR, frameOf, framePosition } from '../../shared/carSprite.js'

const SIZE = 78      // 自己这辆车的大小（像素）

const el = (cls, html = '') => {
  const d = document.createElement('div')
  d.className = cls
  d.innerHTML = html
  return d
}

// 地名来自高德和乘客，用 textContent 放进去，不当作 HTML 解析
export function pinEl(kind) {
  const d = el(`tm-pin tm-pin-${kind}`, `<svg width="40" height="52" viewBox="-20 -50 40 52" aria-hidden="true">
    <ellipse cy="1" rx="9" ry="3.5" fill="#0004"/><path d="M0 0C-4-13-18-19-18-32A18 18 0 0 1 18-32C18-19 4-13 0 0Z"/><circle cy="-32" r="7"/></svg><span></span>`)
  return { el: d, setLabel: (t) => { d.querySelector('span').textContent = t ?? '' } }
}

export function carEl() {
  const d = el('tm-car', '<i></i><div class="tm-tag" hidden><em></em><span></span></div>')
  const [img, tag] = d.children
  const [plate, text] = tag.children
  let shown = -1
  return {
    el: d,
    setTheme(theme) {
      const { url, zoom } = CAR[theme]
      const size = SIZE * zoom
      img.style.cssText = `width:${size}px;height:${size}px;background-image:url(${url})`
      shown = -1
    },
    turn(angle) {
      const k = frameOf(angle)
      if (k === shown) return
      shown = k
      img.style.backgroundPosition = framePosition(k)
    },
    setTag(t) {
      tag.hidden = !t
      if (!t) return
      plate.textContent = t.plate.replace(/^(..)/, '$1·')      // 京A12345 → 京A·12345，和真车牌一样
      text.textContent = t.text
      text.hidden = !t.text
    },
  }
}

export const pulseEl = () => el('tm-pulse', '<b></b><b></b>')

// 附近空闲车的小图标：从大图里裁出 8 个方向
export async function carIcons() {
  const sheet = new Image()
  sheet.src = CAR.day.url
  await sheet.decode()
  return Array.from({ length: 8 }, (_, i) => {
    const k = Math.round((i * 36) / 8) % 36
    const c = document.createElement('canvas')
    c.width = c.height = 80
    c.getContext('2d').drawImage(sheet, (k % 6) * 200, Math.floor(k / 6) * 200, 200, 200, 0, 0, 80, 80)
    return c.toDataURL('image/png')
  })
}
