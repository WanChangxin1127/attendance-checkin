<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Location, Right, Calendar, ArrowRight, Refresh, Check } from '@element-plus/icons-vue'
import { api, time, dateKey, pad, error, type Row, type Actor } from './api'
import { usePunch } from './usePunch'
const { user } = defineProps<{ user: Actor }>()
const emit = defineEmits<{ navigate: [page: string] }>()
const { today, busy, hint, method, now, load, punch, capture } = usePunch()
const shifts = ref<Row[]>([]),
  consent = ref<Row>({})
const date = computed(() =>
  new Date(now.value).toLocaleDateString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: 'long',
    day: 'numeric',
    weekday: 'long',
  }),
)
const options = [
  ['GPS', 'GPS 定位'],
  ['WIFI', '公司 WiFi'],
  ['FACE', '人脸核身'],
]
const slots = computed(() =>
  ['IN', 'OUT'].map((dir, i) => ({
    dir,
    label: i ? '下班' : '上班',
    planned: (i ? today.value?.shift.end : today.value?.shift.start)?.slice(0, 5),
    rule: i
      ? '早退阈值 ' + today.value?.earlyLeaveThresholdMin
      : '迟到宽限 ' + today.value?.lateGraceMin,
    record: today.value?.records.find((r: Row) => r.direction === dir),
  })),
)
const week = computed(() => {
  const d = new Date(dateKey(now.value) + 'T00:00:00Z')
  d.setUTCDate(d.getUTCDate() - ((d.getUTCDay() + 6) % 7))
  return Array.from('一二三四五六日', (w, i) => {
    const day = new Date(+d + i * 86400000).toISOString().slice(0, 10)
    return { day, w, shift: shifts.value.find((r) => r.workDate === day)?.shift }
  })
})
async function refresh() {
  await load()
  try {
    consent.value = await api('/employees/me/face-consent')
    const months = [...new Set(week.value.map((d) => d.day.slice(0, 7)))]
    shifts.value = (await Promise.all(months.map((m) => api<Row[]>('/schedule/calendar?month=' + m))))
      .flat()
      .filter((r) => r.employeeId === user.id)
      .map((r) => ({ ...r, shift: JSON.parse(r.snapshot) }))
  } catch (e) {
    error(e)
  }
}
onMounted(refresh)
function file(event: Event) {
  const el = event.target as HTMLInputElement
  const f = el.files?.[0]
  if (!f) return
  el.value = ''
  if (f.size > 2000000) return error(new Error('请使用 2 MB 以内的照片'))
  const reader = new FileReader()
  reader.onload = () => (capture.value = String(reader.result).split(',')[1])
  reader.readAsDataURL(f)
}
</script>
<template>
  <div class="today-layout">
    <section class="panel punch">
      <div class="between">
        <h2>{{ date }}</h2>
        <button class="icon" aria-label="刷新班次" @click="refresh"><Refresh /></button>
      </div>
      <div class="clock">
        {{ time(now) }}<span>∶{{ pad(new Date(now).getSeconds()) }}</span>
      </div>
      <p class="muted">北京时间 · {{ today?.shift.name || '今日班次' }}</p>
      <div v-if="hint" class="empty" role="alert">
        {{ hint }}<br /><button class="section" @click="refresh">重新查询</button>
      </div>
      <template v-else-if="today">
        <div class="method">
          <button
            v-for="o in options"
            :key="o[0]"
            :aria-pressed="method === o[0]"
            :class="{ chosen: method === o[0] }"
            @click="
              method = o[0];
              capture = ''
            "
          >
            {{ o[1] }}
          </button>
        </div>
        <p v-if="method === 'GPS'" class="row note">
          <Location />{{ today.office.office_name }} · 允许范围 {{ today.radius }} 米
        </p>
        <p v-else-if="method === 'WIFI'" class="note">无法核验公司网络时，可切换为 GPS 定位。</p>
        <div v-else class="note">
          <button v-if="!consent.granted" class="quiet danger" @click="emit('navigate', 'profile')">
            请先授权使用档案照片 <ArrowRight /></button
          ><span v-else-if="today.mockFace">演示环境 · 模拟核身，不采集人脸</span
          ><label v-else
            >{{ capture ? '已选取当次照片' : '拍摄当次照片'
            }}<input type="file" accept="image/*" capture="user" @change="file"
          /></label>
        </div>
        <div v-for="s in slots" :key="s.dir" class="slot">
          <div>
            <h3>
              {{ s.label }} <b>{{ s.planned }}</b>
            </h3>
            <small>{{ s.rule }} 分钟</small>
          </div>
          <div v-if="s.record" class="success">
            <div class="row"><Check />已打卡 {{ time(s.record.checkTime) }}</div>
            <small
              >{{ s.record.checkType }}
              {{ s.record.faceScore != null ? ' · 相似度 ' + s.record.faceScore : '' }}</small
            >
          </div>
          <button
            v-else
            :class="{ primary: s.dir === 'IN' || slots[0].record }"
            :disabled="
              busy || (method === 'FACE' && (!consent.granted || (!today.mockFace && !capture)))
            "
            @click="punch(s.dir)"
          >
            {{ s.label }}打卡<Right />
          </button>
        </div>
      </template>
      <p v-else class="empty">正在读取排班…</p>
    </section>
    <div class="stack">
      <section class="panel">
        <div class="between">
          <h2>本周排班</h2>
          <button class="quiet" @click="emit('navigate', 'calendar')"><Calendar />日历</button>
        </div>
        <div v-for="d in week" :key="d.day" class="day" :class="{ current: d.day === dateKey(now) }">
          <span
            >周{{ d.w }} <small>{{ d.day.slice(5).replace('-', '/') }}</small></span
          ><span v-if="d.shift">{{ d.shift.start.slice(0, 5) }} – {{ d.shift.end.slice(0, 5) }}</span
          ><span v-else class="muted">未排班</span>
        </div>
      </section>
      <button class="between" @click="emit('navigate', 'exceptions')">
        查看异常与补卡<ArrowRight />
      </button>
    </div>
  </div>
</template>
<style scoped>
.today-layout {
  display: grid;
  grid-template-columns: minmax(430px, 1.55fr) minmax(310px, 1fr);
  gap: 24px;
  align-items: start;
}
.punch {
  padding: 24px 32px;
}
.clock {
  letter-spacing: -0.06em;
  font-size: 4.4rem;
  font-weight: 600;
  line-height: 1.2;
  margin: 26px 0 8px;
}
.clock span {
  font-size: 1.55rem;
  letter-spacing: 0;
  color: var(--muted);
  margin-left: 12px;
}
.method {
  display: flex;
  gap: 4px;
  background: var(--fill);
  padding: 5px;
  border-radius: 11px;
  margin: 32px 0 16px;
}
.method button {
  flex: 1;
  background: transparent;
  border: 0;
  color: var(--muted);
  padding: 6px 4px;
  font-size: 0.92rem;
}
.method .chosen {
  background: white;
  color: var(--brand);
  font-weight: 650;
  box-shadow: 0 1px 4px #00000014;
}
.note {
  color: var(--muted);
  font-size: 0.92rem;
  margin-bottom: 26px;
  min-height: 32px;
}
.slot,
.day {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-top: 1px solid var(--line);
  gap: 10px;
  flex-wrap: wrap;
  padding: 24px 0;
}
.slot:last-child {
  padding-bottom: 10px;
}
.slot h3 {
  margin-bottom: 4px;
}
.slot b {
  font-size: 1.25rem;
  margin-left: 8px;
}
.slot button {
  min-height: 52px;
  font-weight: 600;
  min-width: 148px;
}
.day {
  padding: 14px 10px;
  font-size: 0.95rem;
}
.day small {
  display: inline;
  margin-left: 8px;
}
.day.current {
  background: var(--tint);
  color: var(--brand);
  border-color: transparent;
  border-radius: 8px;
  font-weight: 600;
}
.current small {
  color: inherit;
}
.current + .day {
  border-color: transparent;
}
.panel .between + .day {
  margin-top: 14px;
}
.day:last-child {
  padding-bottom: 10px;
}
@media (max-width: 1100px) and (min-width: 981px), (max-width: 830px) {
  .today-layout {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 580px) {
  .punch {
    padding: 18px;
  }
  .clock {
    font-size: 3.5rem;
  }
  .slot button {
    min-width: 118px;
    padding: 8px 10px;
  }
  .method button {
    font-size: 0.85rem;
  }
}
</style>
