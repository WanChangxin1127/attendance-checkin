<script setup lang="ts">
import FormDialog from './FormDialog.vue'
import OfficeMap from './OfficeMap.vue'
import WifiSettings from './WifiSettings.vue'
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api, error, type Row } from './api'
const groups = ref<Row[]>([]),
  shifts = ref<Row[]>([]),
  fence = ref<Row>({}),
  office = ref<Row>(),
  group = ref<Row>(),
  shift = ref<Row>()
const fields = [
  ['lateGraceMin', '迟到宽限（分）', 'late_grace_min'],
  ['earlyLeaveThresholdMin', '早退阈值（分）', 'early_leave_threshold_min'],
  ['missingPunchWindowMin', '缺卡窗口（分）', 'missing_punch_window_min'],
  ['geofenceRadiusMeters', '围栏半径（米）', 'geofence_radius_meters'],
  ['faceScoreThreshold', '人脸阈值', 'face_score_threshold'],
  ['idempotencyWindowMin', '重试窗口（分）', 'idempotency_window_min'],
]
async function load() {
  try {
    ;[groups.value, shifts.value, fence.value] = await Promise.all([
      api<Row[]>('/settings/attendance-groups'),
      api<Row[]>('/schedule/templates'),
      api('/settings/fence'),
    ])
  } catch (e) {
    error(e)
  }
}
onMounted(load)
function editGroup(g?: Row) {
  const original = g || groups.value.find((g) => g.is_default) || {}
  const d: Row = { id: g?.id, name: g?.name || '', version: g?.version, isDefault: !!g?.is_default }
  for (const [key, , source] of fields) d[key] = original[source]
  group.value = d
}
function editShift(t: Row = {}) {
  shift.value = {
    id: t.id,
    name: t.name || '',
    start: t.start_time || '09:00',
    end: t.end_time || '18:00',
    restStart: t.break_start,
    restEnd: t.break_end,
    late: t.late_grace_min,
    early: t.early_leave_threshold_min,
  }
}
async function save(path: string, body: Row, method = 'POST') {
  await api(path, body, method)
  ElMessage.success('设置已保存')
  await load()
}
async function saveGroup() {
  const g = group.value
  if (g) await save('/settings/attendance-groups' + (g.id ? '/' + g.id : ''), g, g.id ? 'PUT' : 'POST')
}
async function saveShift() {
  const s = shift.value
  if (s) await save('/schedule/templates' + (s.id ? '?id=' + s.id : ''), s)
}
async function saveOffice() {
  if (!office.value) return
  const { office_name: name, lat, lng } = office.value
  await save('/settings/fence', { name, lat, lng }, 'PUT')
}
</script>
<template>
  <section class="panel">
    <div class="between">
      <h2>考勤组</h2>
      <button @click="editGroup()">新增考勤组</button>
    </div>
    <div v-for="g in groups" :key="g.id" class="item between">
      <div>
        {{ g.name }} {{ g.is_default ? '· 默认' : ''
        }}<small
          >宽限 {{ g.late_grace_min }} 分钟 · 早退 {{ g.early_leave_threshold_min }} 分钟 · 围栏
          {{ g.geofence_radius_meters }} 米</small
        >
      </div>
      <button @click="editGroup(g)">编辑</button>
    </div>
    <FormDialog
      v-if="group"
      :title="group.id ? '编辑考勤组' : '新增考勤组'"
      :save="saveGroup"
      submit-label="保存考勤组"
      @close="group = undefined"
    >
      <div class="form">
        <label>名称<input v-model.trim="group.name" required /></label
        ><label v-for="[key, label] in fields" :key="key"
          >{{ label
          }}<input
            v-model.number="group[key]"
            required
            type="number"
            min="0"
            :step="key === 'faceScoreThreshold' ? 0.0001 : 1" /></label
        ><label><input type="checkbox" v-model="group.isDefault" />设为默认组</label>
      </div>
    </FormDialog>
  </section>
  <section class="panel">
    <div class="between">
      <h2>班次模板</h2>
      <button @click="editShift()">新增班次</button>
    </div>
    <div class="item between" v-for="s in shifts" :key="s.id">
      <div>
        {{ s.name
        }}<small
          >{{ s.start_time.slice(0, 5) }} – {{ s.cross_day ? '次日 ' : ''
          }}{{ s.end_time.slice(0, 5) }} · {{ s.work_hours }} 小时</small
        >
      </div>
      <button @click="editShift(s)">编辑</button>
    </div>
    <FormDialog
      v-if="shift"
      :title="shift.id ? '编辑班次' : '新增班次'"
      :save="saveShift"
      submit-label="保存模板"
      @close="shift = undefined"
    >
      <div class="form">
        <label>名称<input v-model.trim="shift.name" required /></label
        ><label
          v-for="(v, k) in { start: '上班', end: '下班', restStart: '休息开始', restEnd: '休息结束' }"
          :key="k"
          >{{ v }}<input type="time" v-model="shift[k]" :required="k === 'start' || k === 'end'"
        /></label>
        <label
          >迟到宽限（分）<input
            type="number"
            min="0"
            v-model="shift.late"
            placeholder="继承考勤组" /></label
        ><label
          >早退阈值（分）<input type="number" min="0" v-model="shift.early" placeholder="继承考勤组"
        /></label>
      </div>
      <small>修改模板不会更改今天已有的排班。</small>
    </FormDialog>
  </section>
  <WifiSettings />
  <section class="panel">
    <div class="between">
      <h2>办公点围栏</h2>
      <button :disabled="!fence.id" @click="office = { ...fence }">编辑办公点</button>
    </div>
    <div v-if="fence.id" class="item">
      {{ fence.office_name }}
      <small>纬度 {{ fence.lat }} · 经度 {{ fence.lng }}</small>
    </div>
  </section>
  <FormDialog
    v-if="office"
    title="编辑办公点"
    :save="saveOffice"
    submit-label="更新办公点"
    @close="office = undefined"
  >
    <OfficeMap
      :lng="Number(office.lng)"
      :lat="Number(office.lat)"
      @pick="(point) => office && Object.assign(office, point)"
    />
    <div class="form">
      <label>办公点<input v-model.trim="office.office_name" required /></label
      ><label
        >纬度<input type="number" required min="-90" max="90" step="any" v-model="office.lat" /></label
      ><label
        >经度<input type="number" required min="-180" max="180" step="any" v-model="office.lng"
      /></label>
    </div>
  </FormDialog>
</template>
