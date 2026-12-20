<script setup lang="ts">
import FormDialog from './FormDialog.vue'
import { computed, ref, watch } from 'vue'
import { api, dateKey, pad, error, type Actor, type Row } from './api'
import { ElMessage } from 'element-plus'
const { user } = defineProps<{ user: Actor }>()
const globalRole = ['HR_ADMIN', 'SYS_ADMIN'].includes(user.role)
const month = ref(dateKey().slice(0, 7)),
  day = ref(dateKey()),
  rows = ref<Row[]>([]),
  people = ref<Row[]>([]),
  templates = ref<Row[]>([]),
  targets = ref<Row[]>([])
const actions = {
  batch: ['批量排班', '保存排班'],
  enable: ['指定调班目标', '确认指定'],
  disable: ['撤销指定', '确认撤销'],
  apply: ['申请调班', '提交申请'],
}
type Mode = keyof typeof actions
const draft = ref<{
  mode: Mode
  day: string
  end: string
  selected: number[]
  shift?: number
  assignment?: number
  reason: string
}>()
const activePeople = computed(() => people.value.filter((p) => p.status === 'ACTIVE'))
function open(mode: Mode) {
  draft.value = {
    mode, day: day.value, end: day.value, selected: [],
    shift: templates.value[0]?.id, assignment: targets.value[0]?.id, reason: '',
  }
}
const selectedDay = computed(() => rows.value.filter((r) => r.workDate === day.value))
const days = computed(() => {
  const first = new Date(month.value + '-01T00:00:00Z')
  if (!month.value) return []
  const length = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate()
  return Array.from({ length }, (_, i) => {
    const key = month.value + '-' + pad(i + 1)
    const matched = rows.value.filter((r) => r.workDate === key)
    return {
      key,
      n: i + 1,
      offset: i === 0 ? ((first.getUTCDay() + 6) % 7) + 1 : undefined,
      label: matched.length > 1 ? matched.length + ' 人' : matched[0]?.shift.name,
    }
  })
})
async function load() {
  if (!month.value) return
  try {
    const list = await api<Row[]>('/schedule/calendar?month=' + month.value)
    rows.value = list.map((r) => ({ ...r, shift: JSON.parse(r.snapshot) }))
    ;[people.value, templates.value] = await Promise.all([
      api<Row[]>('/employees'),
      api<Row[]>('/schedule/templates'),
    ])
  } catch (e) {
    error(e)
  }
}
watch(
  month,
  () => {
    if (!day.value.startsWith(month.value)) day.value = month.value + '-01'
    load()
  },
  { immediate: true },
)
async function choices() {
  const date = day.value
  targets.value = []
  try {
    const list = await api<Row[]>('/schedule/swap-assignments?workDate=' + date)
    if (date === day.value) targets.value = list
  } catch (e) {
    error(e)
  }
}
watch(day, choices, { immediate: true })

async function save() {
  const d = draft.value
  if (!d) return
  if (d.mode === 'apply') {
    const target = targets.value.find((t) => t.id === d.assignment)
    if (!target) throw new Error('请选择指定班次')
    await api('/schedule/swap', {
      workDate: d.day, assignmentId: target.id, toShiftId: target.toShiftId, reason: d.reason,
    })
    ElMessage.success('调班申请已提交')
    return
  }
  if (!d.selected.length) throw new Error('请先选择员工')
  if (d.mode === 'batch') {
    const dates = []
    for (let dt = Date.parse(d.day); dt <= Date.parse(d.end) && dates.length <= 31; dt += 86400000)
      dates.push(new Date(dt).toISOString().slice(0, 10))
    if (!dates.length || dates.length > 31) throw new Error('请选择 1 至 31 天的日期范围')
    const r = await api('/schedule/batch', {
      employeeIds: d.selected, workDates: dates, shiftId: d.shift,
    })
    ElMessage.success('已排班 ' + r.count + ' 条，跳过 ' + r.failed.length + ' 名非在职员工')
  } else {
    for (const id of d.selected)
      await api('/schedule/swap-assignments', {
        employeeId: id, workDate: d.day, toShiftId: d.shift, enabled: d.mode === 'enable',
      }, 'PUT')
    ElMessage.success('指定范围已更新')
  }
  await Promise.all([load(), choices()])
}
</script>
<template>
  <section class="panel">
    <div class="toolbar">
      <input v-model="month" type="month" aria-label="排班月份" /><button
        @click="
          month = dateKey().slice(0, 7);
          day = dateKey()
        "
      >
        今天</button
      ><span class="muted">选择日期查看班次</span>
    </div>
    <div class="grid">
      <small v-for="name in '一二三四五六日'" :key="name">{{ name }}</small>
      <button
        v-for="d in days"
        :key="d.key"
        :style="{ gridColumnStart: d.offset }"
        :class="{ tab: d.key === day }"
        @click="day = d.key"
      >
        {{ d.n }}<span>{{ d.label }}</span>
      </button>
    </div>
    <hr />
    <h2>{{ day }} · 排班明细</h2>
    <div class="between item" v-for="r in selectedDay" :key="r.id">
      <span>{{ r.employee }}</span
      ><span>{{ r.shift.name }}　{{ r.shift.start.slice(0, 5) }} – {{ r.shift.end.slice(0, 5) }}</span>
    </div>
    <p class="empty" v-if="!selectedDay.length">这天还没有排班</p>
  </section>
  <section class="panel stack">
    <div class="toolbar">
      <button class="primary" :disabled="!targets.length" @click="open('apply')">申请调班</button>
      <button v-if="globalRole" :disabled="!templates.length" @click="open('batch')">批量排班</button>
      <template v-if="user.role !== 'EMPLOYEE'">
        <button :disabled="!templates.length" @click="open('enable')">指定调班目标</button>
        <button :disabled="!templates.length" @click="open('disable')">撤销指定</button>
      </template>
    </div>
    <p v-if="!targets.length" class="muted">当天没有指定的可调班次，请联系主管或 HR。</p>
  </section>
  <FormDialog
    v-if="draft"
    :title="actions[draft.mode][0]"
    :submit-label="actions[draft.mode][1]"
    :compact="draft.mode === 'apply'"
    :save="save"
    @close="draft = undefined"
  >
    <p>{{ draft.mode === 'batch' ? '排班开始日' : '排班日期' }} · {{ draft.day }}</p>
    <template v-if="draft.mode === 'apply'">
      <label>指定班次
        <select v-model="draft.assignment" required>
          <option v-for="t in targets" :key="t.id" :value="t.id">{{ t.name }}</option>
        </select>
      </label>
      <label>申请原因<input v-model.trim="draft.reason" required maxlength="255" /></label>
    </template>
    <template v-else>
      <div class="form">
        <label>班次
          <select v-model="draft.shift" required>
            <option v-for="t in templates" :key="t.id" :value="t.id">{{ t.name }}</option>
          </select>
        </label>
        <label v-if="draft.mode === 'batch'">排班截止日
          <input type="date" v-model="draft.end" :min="draft.day" required />
        </label>
      </div>
      <div role="group" aria-label="选择员工">
        <strong>选择员工</strong> <small>已选 {{ draft.selected.length }} 人</small>
        <div class="row people">
          <label v-for="p in activePeople" :key="p.id">
            <input type="checkbox" v-model="draft.selected" :value="p.id" />{{ p.name }}
          </label>
        </div>
      </div>
    </template>
  </FormDialog>
</template>
<style scoped>
.grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 5px;
  text-align: center;
}
.grid button {
  display: grid;
  align-content: start;
  gap: 2px;
  padding: 10px 2px;
  min-height: 76px;
}
.grid span {
  font-size: 0.8rem;
  overflow-wrap: anywhere;
}
.people {
  flex-wrap: wrap;
}
.grid small {
  padding: 6px 0;
}
@media (max-width: 530px) {
  .grid {
    gap: 2px;
  }
  .grid button {
    font-size: 0.9rem;
    min-height: 62px;
  }
  .grid span {
    font-size: 0.7rem;
  }
}
</style>
