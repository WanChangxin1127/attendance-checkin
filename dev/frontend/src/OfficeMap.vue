<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
interface Point {
  lng: number
  lat: number
}
interface MapView {
  on(name: string, callback: (event: { lnglat: Point }) => void): void
  setCenter(point: number[]): void
  destroy(): void
}
interface MapApi {
  Map: new (node: HTMLElement, options: object) => MapView
  Marker: new (options: object) => { setPosition(position: number[]): void }
}
const { lng, lat } = defineProps<Point>()
const emit = defineEmits<{ pick: [point: Point] }>()
const root = ref<HTMLDivElement>(),
  failed = ref(false)
const key = import.meta.env.VITE_AMAP_KEY
let map: MapView | undefined, marker: InstanceType<MapApi['Marker']> | undefined
function init() {
  const sdk = (window as Window & { AMap?: MapApi }).AMap
  if (!root.value || !sdk) {
    failed.value = true
    return
  }
  const center = [lng, lat]
  map = new sdk.Map(root.value, { zoom: 16, center })
  marker = new sdk.Marker({ map, position: center })
  map.on('click', ({ lnglat }) => emit('pick', { lng: lnglat.lng, lat: lnglat.lat }))
}
onMounted(() => {
  if (!key) return
  if ('AMap' in window) {
    init()
    return
  }
  const tag = document.createElement('script')
  tag.src = 'https://webapi.amap.com/maps?v=2.0&key=' + encodeURIComponent(key)
  tag.onload = init
  tag.onerror = () => (failed.value = true)
  document.head.appendChild(tag)
})
watch(
  () => [lng, lat],
  (point) => {
    if (point.every(Number.isFinite)) {
      map?.setCenter(point)
      marker?.setPosition(point)
    }
  },
)
onUnmounted(() => map?.destroy())
</script>
<template>
  <div v-if="key && !failed">
    <div class="map" ref="root" aria-label="选择办公点位置"></div>
    <small>点击地图选点，或在下方填写与定位来源一致的坐标。</small>
  </div>
  <p v-else class="muted">地图未连接，可手动填写办公点坐标。围栏半径按员工考勤组设置。</p>
</template>
<style scoped>
.map {
  height: 280px;
  border-radius: 10px;
  overflow: hidden;
}
</style>
