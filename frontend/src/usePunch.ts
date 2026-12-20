import { ref, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, Failure, time, error, type Row } from './api'
function locate(): Promise<Row> {
  return new Promise((resolve, reject) => {
    if (!navigator.geolocation) {
      reject(new Error('浏览器不支持定位'))
      return
    }
    navigator.geolocation.getCurrentPosition(
      (p) => resolve({ lat: p.coords.latitude, lng: p.coords.longitude }),
      () => reject(new Error('未取得定位，请检查浏览器权限后重试')),
      { timeout: 9000, enableHighAccuracy: true },
    )
  })
}
export function usePunch() {
  const today = ref<Row>(),
    busy = ref(false),
    hint = ref(''),
    method = ref('GPS'),
    now = ref(Date.now()),
    photoVersion = ref(0),
    capture = ref('')
  let offset = 0
  const timer = setInterval(() => (now.value = Date.now() + offset), 1000)
  onUnmounted(() => {
    clearInterval(timer)
    capture.value = ''
  })
  async function load() {
    try {
      today.value = await api('/attendance/today')
      offset = Date.parse(today.value!.serverTime) - Date.now()
      now.value = Date.now() + offset
      hint.value = ''
    } catch (e) {
      today.value = undefined
      hint.value = e instanceof Error ? e.message : '加载失败'
    }
  }
  async function submit(
    direction: string,
    confirmed = false,
    mode = method.value,
    fallbackId?: string,
  ) {
    let payload: Row = {
      direction,
      workDate: today.value?.workDate,
      checkType: mode,
      earlyOutConfirmed: confirmed,
    }
    if (mode === 'FACE') payload.photoVersion = photoVersion.value
    if (mode === 'GPS' || fallbackId || (mode === 'FACE' && today.value?.mockFace))
      payload = { ...payload, ...(await locate()) }
    if (fallbackId) payload.fallbackId = fallbackId
    else if (mode === 'FACE' && !today.value?.mockFace) payload.capture = capture.value
    // 企业终端可注入一次性凭据，服务端仍需独立验证
    if (mode === 'WIFI') {
      const bridge = (
        window as Window & { attendanceNetwork?: { getProof: () => Promise<string> } }
      ).attendanceNetwork
      if (bridge)
        try {
          payload.wifiProof = await bridge.getProof()
        } catch {
          payload.wifiProof = ''
        }
    }
    try {
      const result = await api('/attendance/check-in', payload)
      if (result.status === 'DEGRADED') ElMessage.success('人脸核身暂不可用，已通过定位打卡')
      else
        ElMessage.success(
          (direction === 'IN' ? '上班' : '下班') + '打卡成功 · ' + time(result.checkTime),
        )
      await load()
    } catch (e) {
      if (!(e instanceof Failure)) throw e
      if (e.code === 4002 && e.data.office)
        throw new Error(
          '已超出' + e.data.office + '的打卡范围（' + e.data.radius + ' 米），请在范围内重试。',
        )
      if (e.code === 4005) {
        await load()
        throw new Error(
          '已打' +
            (direction === 'IN' ? '上班' : '下班') +
            '卡，原打卡时间 ' +
            time(e.data.originalCheckTime),
        )
      }
      if (e.code === 4006) {
        await ElMessageBox.confirm(
          '距离下班还有 ' +
            e.data.minutes +
            ' 分钟，早退阈值为 ' +
            e.data.threshold +
            ' 分钟。' +
            (e.data.early ? '本次将记为早退。' : '本次不会记为早退。'),
          '确认提前下班？',
          { confirmButtonText: '确认下班', cancelButtonText: '取消' },
        )
        await submit(direction, true, mode, fallbackId)
        return
      }
      if ([4007, 4010, 4018].includes(e.code)) {
        capture.value = ''
        await ElMessageBox.confirm(e.message, '切换打卡方式', {
          confirmButtonText: '使用 GPS',
          cancelButtonText: '取消',
        })
        method.value = 'GPS'
        const retry = e.code === 4010 ? e.data.fallbackId : undefined
        await submit(direction, confirmed, retry ? 'FACE' : 'GPS', retry)
        return
      }
      throw e
    }
  }
  async function punch(dir: string) {
    if (busy.value) return
    busy.value = true
    try {
      await submit(dir)
    } catch (e) {
      if (e !== 'cancel' && e !== 'close') error(e)
    } finally {
      busy.value = false
      capture.value = ''
    }
  }
  return { today, busy, hint, method, now, load, punch, capture, photoVersion }
}
