<script setup lang="ts">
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
  selected = ref<number[]>([]),
  shift = ref<number>(),
  targets = ref<Row[]>([]),
  reason = ref(''),
  assignment = ref<number>(),
  end = ref(day.value)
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
    shift.value ??= templates.value[0]?.id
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
  try {
    targets.value = await api<Row[]>('/schedule/swap-assignments?workDate=' + day.value)
    assignment.value = targets.value[0]?.id
  } catch (e) {
    error(e)
  }
}
watch(
  day,
  () => {
    end.value = day.value
    choices()
  },
  { immediate: true },
)
async function apply() {
  const target = targets.value.find((t) => t.id === assignment.value)
  if (!target) return
  try {
    await api('/schedule/swap', {
      workDate: day.value,
      assignmentId: target.id,
      toShiftId: target.toShiftId,
      reason: reason.value,
    })
    ElMessage.success('调班申请已提交')
    reason.value = ''
  } catch (e) {
    error(e)
  }
}
async function assign(mode: string) {
  try {
    if (!selected.value.length) throw new Error('请先选择员工')
    if (mode === 'batch') {
      const dates = []
      for (let dt = Date.parse(day.value); dt <= Date.parse(end.value); dt += 86400000)
        dates.push(new Date(dt).toISOString().slice(0, 10))
      if (!dates.length || dates.length > 31) throw new Error('请选择 1 至 31 天的日期范围')
      const r = await api('/schedule/batch', {
        employeeIds: selected.value,
        workDates: dates,
        shiftId: shift.value,
      })
      ElMessage.success('已排班 ' + r.count + ' 条，跳过 ' + r.failed.length + ' 名非在职员工')
    } else {
      for (const id of selected.value)
        await api(
          '/schedule/swap-assignments',
          { employeeId: id, workDate: day.value, toShiftId: shift.value, enabled: mode === 'enable' },
          'PUT',
        )
      ElMessage.success('指定范围已更新')
    }
    await Promise.all([load(), choices()])
  } catch (e) {
    error(e)
  }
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
    <h2>申请调班</h2>
    <form v-if="targets.length" class="form" @submit.prevent="apply">
      <label
        >指定班次<select v-model="assignment">
          <option v-for="t in targets" :key="t.id" :value="t.id">{{ t.name }}</option>
        </select></label
      ><label>申请原因<input v-model.trim="reason" required maxlength="255" /></label
      ><button class="primary">提交申请</button>
    </form>
    <p v-else class="muted">当天没有指定的可调班次，请联系主管或 HR。</p>
  </section>
  <section v-if="user.role !== 'EMPLOYEE'" class="panel stack">
    <h2>{{ globalRole ? '批量排班与调班指定' : '指定调班目标' }} · {{ day }}</h2>
    <div class="row people">
      <label v-for="p in people.filter((p) => p.status === 'ACTIVE')" :key="p.id"
        ><input type="checkbox" v-model="selected" :value="p.id" />{{ p.name }}</label
      >
    </div>
    <div class="form">
      <label
        >班次<select v-model="shift">
          <option v-for="t in templates" :key="t.id" :value="t.id">{{ t.name }}</option>
        </select></label
      ><label v-if="globalRole">排班截止日<input type="date" v-model="end" :min="day" /></label
      ><button v-if="globalRole" class="primary" @click="assign('batch')">保存排班</button>
    </div>
    <div class="toolbar">
      <button @click="assign('enable')">指定当日调班目标</button
      ><button @click="assign('disable')">撤销指定</button>
    </div>
  </section>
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
