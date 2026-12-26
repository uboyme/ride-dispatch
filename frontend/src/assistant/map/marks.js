// 地图上的标记：两种底图共用同一套样子（样式在 AssistantPage.vue 的全局部分）

const el = (cls, html = '') => {
  const d = document.createElement('div')
  d.className = cls
  d.innerHTML = html
  return d
}

// 地名来自高德和乘客，用 textContent 放进去，不当作 HTML 解析
export function pinEl(kind) {
  const d = el(`tm-pin tm-pin-${kind}`, '<i></i><span></span>')
  return { el: d, setLabel: (t) => { d.querySelector('span').textContent = t ?? '' } }
}

export function carEl() {
  const d = el('tm-car', `<svg viewBox="-26 -26 52 52" width="52" height="52" aria-hidden="true">
    <circle r="23" fill="#fff" stroke="#1d7f60" stroke-width="2.5"/>
    <g><rect x="-7" y="-14" width="14" height="28" rx="5" fill="#1d7f60"/>
    <rect x="-5" y="-7.5" width="10" height="5.5" rx="1.5" fill="#fff"/>
    <rect x="-4.5" y="6.5" width="9" height="3.5" rx="1.2" fill="#a9d6c4"/></g></svg>`)
  const g = d.querySelector('g')
  return { el: d, turn: (angle) => g.setAttribute('transform', `rotate(${angle.toFixed(1)})`) }
}

export const pulseEl = () => el('tm-pulse', '<b></b><b></b>')
