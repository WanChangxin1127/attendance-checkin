<script setup lang="ts">
import { ref, watch, computed, nextTick } from 'vue'
import FormDialog from './FormDialog.vue'
import { ElMessage } from 'element-plus'
import { api, dateKey, error, statusName, time, type Row, type Actor } from './api'
const { user, page } = defineProps<{ user: Actor; page: string }>()
const approval = page === 'approval'
const month = ref(dateKey().slice(0, 7)),
  exceptions = ref<Row[]>([]),
  requests = ref<Row[]>([]),
  type = ref(''),
  chosen = ref<Row>(),
  reason = ref(''),
  target = ref('09:00'),
  direction = ref('IN'),
  filter = ref('')
const visible = computed(() =>
  exceptions.value.filter((x) => !filter.value || x.employee.includes(filter.value)),
)
async function load() {
  try {
    const [m, s] = await Promise.all([api<Row[]>('/makeup'), api<Row[]>('/schedule/swap')])
    requests.value = [
      ...m.map<Row>((r) => ({ ...r, kind: 'makeup' })),
      ...s.map<Row>((r) => ({ ...r, kind: 'schedule/swap' })),
    ].filter((r) => (approval ? r.status === 'PENDING' : r.employee_id === user.id))
    if (!approval && month.value)
      exceptions.value = await api<Row[]>(
        '/attendance/exceptions?month=' + month.value + (type.value ? '&type=' + type.value : ''),
      )
  } catch (e) {
    error(e)
  }
}
watch([month, type], load, { immediate: true })
function choose(x: Row) {
  chosen.value = x
  direction.value = x.missing_direction || (x.type === 'EARLY_LEAVE' ? 'OUT' : 'IN')
  target.value = direction.value === 'IN' ? '09:00' : '18:00'
  reason.value = ''
}
async function apply() {
  const x = chosen.value
  if (!x) return
  await api('/makeup', {
    workDate: x.work_date,
    exceptionId: x.id,
    direction: direction.value,
    targetTime: target.value,
    reason: reason.value,
  })
  ElMessage.success('补卡申请已提交')
  await load()
  chosen.value = undefined
  await nextTick()
  historyTitle.value?.focus({ preventScroll: true })
}
const historyTitle = ref<HTMLElement>()
async function submit(path: string, p: Row, method = 'POST') {
  try {
    await api(path, p, method)
    ElMessage.success('操作已完成')
    await load()
  } catch (e) {
    error(e)
  }
}
</script>
<template>
  <section v-if="!approval" class="panel">
    <div class="toolbar">
      <input v-model="month" aria-label="月份" type="month" /><select
        v-model="type"
        aria-label="异常类型"
      >
        <option value="">全部异常</option>
        <option value="LATE">迟到</option>
        <option value="EARLY_LEAVE">早退</option>
        <option value="MISSING_PUNCH">缺卡</option>
        <option value="ABSENTEEISM">旷工</option></select
      ><input
        v-if="user.role !== 'EMPLOYEE'"
        v-model="filter"
        placeholder="按姓名筛选"
        aria-label="员工姓名"
      />
    </div>
    <div v-for="x in visible" :key="x.id" class="item">
      <div class="between">
        <div>
          <h3 :class="x.handled ? 'muted' : 'danger'">{{ x.detail }}</h3>
          <small>{{ x.employee }} · {{ x.work_date }}</small>
        </div>
        <span class="tag" v-if="x.handled || x.pending">{{ x.handled ? '已处理' : '审批中' }}</span>
        <div v-else class="row">
          <button v-if="x.employee_id === user.id" @click="choose(x)">申请补卡</button
          ><button
            v-if="['HR_ADMIN', 'SYS_ADMIN'].includes(user.role)"
            @click="submit('/attendance/exceptions/' + x.id + '/waive', {}, 'PUT')"
          >
            豁免
          </button>
        </div>
      </div>
    </div>
    <p v-if="!visible.length" class="empty">所选范围内没有考勤异常</p>
  </section>
  <FormDialog
    v-if="chosen"
    title="申请补卡"
    compact
    :save="apply"
    submit-label="提交申请"
    @close="chosen = undefined"
  >
    <p>{{ chosen.work_date }} · {{ chosen.detail }}</p>
    <label>方向
      <select v-model="direction" :disabled="chosen.type !== 'ABSENTEEISM'">
        <option value="IN">上班</option>
        <option value="OUT">下班</option>
      </select>
    </label>
    <label>补录时间<input type="time" v-model="target" required /></label>
    <label>原因<input v-model.trim="reason" required maxlength="255" /></label>
  </FormDialog>
  <section class="panel">
    <h2 ref="historyTitle" tabindex="-1">{{ approval ? '待审批申请' : '我的申请' }} · {{ requests.length }}</h2>
    <div class="item between" v-for="r in requests" :key="r.kind + r.id">
      <div>
        <h3>
          {{ r.employee }} ·
          {{ r.kind === 'makeup' ? '补卡 ' + time(r.target_time) : '调班至 ' + r.target }}
        </h3>
        <small>{{ r.work_date }} · {{ r.reason }}</small>
      </div>
      <div v-if="approval" class="row">
        <button @click="submit('/' + r.kind + '/' + r.id + '/approve', { approved: false })">
          驳回</button
        ><button
          class="primary"
          @click="submit('/' + r.kind + '/' + r.id + '/approve', { approved: true })"
        >
          批准
        </button>
      </div>
      <span v-else class="tag">{{ statusName[r.status] }}</span>
    </div>
    <p v-if="!requests.length" class="empty">
      {{ approval ? '没有待审批的申请' : '暂时没有补卡或调班申请' }}
    </p>
  </section>
</template>
