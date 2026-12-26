import AMapLoader from '@amap/amap-jsapi-loader'

// 两个页面共用的高德底图：同一套配色，楼立起来换成我们的颜色

// 楼的颜色：透明度在前面，ff 是不透明
const LOOK = {
  day: { style: 'whitesmoke', roof: 'ffffffff', wall: 'ffd3dfee' },
  night: { style: 'darkblue', roof: 'ff4a58a8', wall: 'ff2b3674' },
}
const BEIJING = [[115.4, 39.4], [117.6, 39.4], [117.6, 41.1], [115.4, 41.1]]

export async function loadAmap(el, { key, securityCode, center, zoom, theme, plugins = [] }) {
  window._AMapSecurityConfig = { securityJsCode: securityCode }   // 必须在加载之前设置
  const AMap = await AMapLoader.load({ key, version: '2.0', plugins: ['AMap.Buildings', ...plugins] })
  const map = new AMap.Map(el, {
    viewMode: '3D', pitch: 0, pitchEnable: false, rotateEnable: false, zoom, center,
    mapStyle: `amap://styles/${LOOK[theme].style}`,
    features: ['bg', 'road'],                  // 不显示商店、医院这些点；楼用下面自己上色的
    showBuildingBlock: false,
  })

  let buildings = null
  // 放得够近才看得到楼，拉远是平的
  function setTheme(next) {
    const t = LOOK[next]
    el.dataset.theme = next
    map.setMapStyle(`amap://styles/${t.style}`)
    try {
      if (buildings) map.remove(buildings)
      buildings = new AMap.Buildings({ zooms: [14, 20], zIndex: 60, heightFactor: 1.4 })
      buildings.setStyle({ hideWithoutStyle: false, areas: [{ rejectTexture: true, visible: true, color1: t.roof, color2: t.wall, path: BEIJING }] })
      map.add(buildings)
    } catch (e) { console.warn('楼没有画出来，不影响使用', e) }
  }
  return { AMap, map, setTheme }
}
