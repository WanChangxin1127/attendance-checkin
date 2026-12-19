<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { Download } from '@element-plus/icons-vue'
import { api, dateKey, error, type Actor, type Row } from './api'
const { user } = defineProps<{ user: Actor }>()
const month = ref(dateKey().slice(0, 7)),
  dept = ref(''),
  rows = ref<Row[]>([]),
  departments = ref<Row[]>([]),
  group = ref(false),
  busy = ref(false)
const hr = ['HR_ADMIN', 'SYS_ADMIN'].includes(user.role)
const params = computed(() => '?month=' + month.value + (dept.value ? '&deptId=' + dept.value : ''))
const columns: Record<string, string> = {
  workDays: '出勤天数',
  workMinutes: '工时（分钟）',
  lateTimes: '迟到',
  earlyTimes: '早退',
  missingTimes: '缺卡',
  absentDays: '旷工天数',
  exceptionCount: '异常合计',
}
const display = computed(() => {
  if (!group.value) return rows.value
  const totals = new Map<string, Row>()
  for (const r of rows.value) {
    const x = totals.get(r.department) || { department: r.department, id: r.department }
    for (const key in columns) x[key] = (x[key] || 0) + r[key]
    totals.set(r.department, x)
  }
  return [...totals.values()]
})
watch(
  params,
  async (p, _, cleanup) => {
    if (!month.value) return
    const c = new AbortController()
    cleanup(() => c.abort())
    rows.value = []
    busy.value = true
    try {
      const result = await api('/report/monthly' + p, undefined, 'GET', c.signal)
      rows.value = result.rows
      if (hr) departments.value = await api<Row[]>('/departments')
    } catch (e) {
      error(e)
    } finally {
      if (!c.signal.aborted) busy.value = false
    }
  },
  { immediate: true },
)
async function download() {
  try {
    const file = await api<Blob>('/report/monthly/export' + params.value)
    const a = document.createElement('a')
    a.href = URL.createObjectURL(file)
    a.download = '考勤明细-' + month.value + '.xlsx'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 1000)
  } catch (e) {
    error(e)
  }
}
</script>
<template>
  <section class="panel">
    <div class="toolbar">
      <input type="month" aria-label="月份" v-model="month" /><select
        v-if="hr"
        aria-label="部门"
        v-model="dept"
      >
        <option value="">全部部门</option>
        <option v-for="d in departments" :key="d.id" :value="d.id">{{ d.name }}</option></select
      ><label v-if="user.role !== 'EMPLOYEE'"><input type="checkbox" v-model="group" />按部门汇总</label
      ><button class="primary push" v-if="hr" :disabled="busy || !month" @click="download">
        <Download />导出明细
      </button>
    </div>
    <div class="table">
      <table>
        <thead>
          <tr>
            <th v-if="!group">员工</th>
            <th>部门</th>
            <th v-for="(v, k) in columns" :key="k">{{ v }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in display" :key="r.id">
            <td v-if="!group">{{ r.name }}</td>
            <td>{{ r.department }}</td>
            <td v-for="(_, k) in columns" :key="k">{{ r[k] }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <p class="empty" v-if="!rows.length">{{ busy ? '正在刷新报表…' : '本月还没有可汇总的记录' }}</p>
    <p class="muted section">工时已扣除实际重叠的休息时间。跨夜班次计入起始月份。</p>
  </section>
</template>
