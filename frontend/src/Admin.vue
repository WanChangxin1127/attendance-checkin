<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { api, error, roleName, dateKey, type Row } from './api'
import { ElMessage } from 'element-plus'
import EmployeePhoto from './EmployeePhoto.vue'
import PhotoEditor from './PhotoEditor.vue'
import Settings from './Settings.vue'
const { page } = defineProps<{ page: string }>()
const staff = ref<Row[]>([]),
  depts = ref<Row[]>([]),
  groups = ref<Row[]>([]),
  users = ref<Row[]>([])
const tab = ref(page === 'users' ? 'users' : 'employees'),
  draft = ref<Row>()
const available = computed(() =>
  staff.value.filter((s) => !users.value.some((u) => u.employeeId === s.id)),
)
async function load() {
  if (page === 'settings') return
  try {
    ;[staff.value, depts.value, groups.value] = await Promise.all([
      api<Row[]>('/employees'),
      api<Row[]>('/departments'),
      api<Row[]>('/settings/attendance-groups'),
    ])
    if (page === 'users') users.value = await api<Row[]>('/users')
  } catch (e) {
    error(e)
  }
}
onMounted(load)
const saving = ref(false)
const editId = ref(0)
function switchTab(key: string) {
  tab.value = key
  draft.value = undefined
}
function edit(r: Row = {}) {
  editId.value++
  draft.value = {
    status: 'ACTIVE',
    role: 'EMPLOYEE',
    departmentId: depts.value[0]?.id,
    entryDate: dateKey(),
    groupId: null,
    parentId: r.parent_id ?? null,
    managerId: r.manager_id ?? null,
    ...r,
  }
}
async function submit() {
  const d = draft.value
  if (!d || saving.value || d.reading) return
  saving.value = true
  try {
    const { reading, ...payload } = d
    await api('/' + tab.value, payload)
    draft.value = undefined
    await load()
    ElMessage.success('已保存')
  } catch (e) {
    error(e)
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <Settings v-if="page === 'settings'" />
  <template v-else>
    <div class="toolbar">
      <template v-if="page === 'organization'"
        ><button
          v-for="(v, k) in { employees: '员工', departments: '部门' }"
          :key="k"
          :class="{ tab: tab === k }"
          :disabled="saving" @click="switchTab(k)"
        >
          {{ v }}
        </button></template
      >
      <button class="primary push" :disabled="saving" @click="edit()">
        新增{{ tab === 'users' ? '账号' : tab === 'employees' ? '员工' : '部门' }}
      </button>
    </div>
    <form class="panel stack" v-if="draft" @submit.prevent="submit">
      <PhotoEditor v-if="tab === 'employees'" :key="editId" :draft="draft" />
      <div class="form">
        <template v-if="tab === 'users'">
          <label
            >账号<input
              v-model.trim="draft.username"
              required
              :disabled="!!draft.id"
              autocomplete="off"
          /></label>
          <label v-if="!draft.id"
            >绑定员工<select v-model="draft.employeeId" required>
              <option v-for="e in available" :key="e.id" :value="e.id">{{ e.name }}</option>
            </select></label
          >
          <label v-if="!draft.id"
            >初始密码<input
              type="password"
              autocomplete="new-password"
              required
              minlength="10"
              v-model="draft.password"
          /></label>
          <label
            >角色<select v-model="draft.role">
              <option v-for="(v, k) in roleName" :value="k" :key="k">{{ v }}</option>
            </select></label
          >
          <label
            >账号状态<select v-model="draft.status">
              <option value="ACTIVE">启用</option>
              <option value="DISABLED">停用</option>
            </select></label
          >
        </template>
        <template v-else>
          <label
            >{{ tab === 'employees' ? '姓名' : '部门名称'
            }}<input v-model.trim="draft.name" maxlength="64" required
          /></label>
          <template v-if="tab === 'departments'"
            ><label
              >上级部门<select v-model="draft.parentId">
                <option :value="null">无</option>
                <option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</option>
              </select></label
            >
            <label
              >主管<select v-model="draft.managerId">
                <option :value="null">未指定</option>
                <option v-for="s in staff" :key="s.id" :value="s.id">{{ s.name }}</option>
              </select></label
            ></template
          >
          <template v-else>
            <label>工号<input v-model.trim="draft.empNo" maxlength="32" required /></label>
            <label
              >部门<select v-model="draft.departmentId" required>
                <option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</option>
              </select></label
            >
            <label>电话<input v-model="draft.phone" maxlength="32" /></label>
            <label v-if="!draft.id"
              >入职日期<input type="date" v-model="draft.entryDate" required
            /></label>
            <template v-else
              ><label
                >考勤组<select v-model="draft.groupId">
                  <option :value="null">跟随默认组</option>
                  <option v-for="g in groups" :value="g.id" :key="g.id">{{ g.name }}</option>
                </select></label
              >
              <label
                >在职状态<select v-model="draft.status">
                  <option value="ACTIVE">在职</option>
                  <option value="RESIGNED">离职</option>
                </select></label
              >
            </template>
          </template></template
        >
      </div>
      <div class="row">
        <button class="primary" :disabled="saving || draft.reading">保存</button
        ><button type="button" :disabled="saving" @click="draft = undefined">取消</button>
      </div>
    </form>
    <div class="panel table">
      <table v-if="tab === 'employees'">
        <thead>
          <tr>
            <th>照片</th>
            <th>工号</th>
            <th>姓名</th>
            <th>部门</th>
            <th>考勤组</th>
            <th>状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in staff" :key="r.id">
            <td>
              <EmployeePhoto
                thumb
                :employee="r.id"
                :version="r.photoVersion"
                :status="r.photoStatus"
              />
            </td>
            <td>{{ r.empNo }}</td>
            <td>{{ r.name }}</td>
            <td>{{ r.department }}</td>
            <td>{{ groups.find((g) => g.id === r.groupId)?.name || '跟随默认组' }}</td>
            <td>{{ r.status === 'ACTIVE' ? '在职' : '离职' }}</td>
            <td><button :disabled="saving" @click="edit(r)">编辑</button></td>
          </tr>
        </tbody>
      </table>
      <div v-else-if="tab === 'departments'">
        <div class="item between" v-for="d in depts" :key="d.id">
          <div>
            {{ d.name
            }}<small>主管 · {{ staff.find((e) => e.id === d.manager_id)?.name || '未指定' }}</small>
          </div>
          <button @click="edit(d)">编辑</button>
        </div>
      </div>
      <div v-else>
        <div class="item between" v-for="u in users" :key="u.id">
          <div>
            {{ u.name }} · {{ u.username
            }}<small>{{ roleName[u.role] }} · {{ u.status === 'ACTIVE' ? '启用' : '停用' }}</small>
          </div>
          <button @click="edit(u)">编辑</button>
        </div>
      </div>
    </div></template
  >
</template>
