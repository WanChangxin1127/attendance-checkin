<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import {
  Clock,
  Calendar,
  DocumentChecked,
  DataAnalysis,
  Bell,
  User,
  SwitchButton,
  Setting,
  OfficeBuilding,
  Checked,
  Key,
  Menu,
  Close,
} from '@element-plus/icons-vue'
import { session, api, error, roleName, setSession, type Actor } from './api'
import Login from './Login.vue'
import Today from './Today.vue'
import Schedule from './Schedule.vue'
import Requests from './Requests.vue'
import Reports from './Reports.vue'
import Personal from './Personal.vue'
import Admin from './Admin.vue'
const links = [
  { id: 'today', name: '今日打卡', icon: Clock, view: Today },
  { id: 'calendar', name: '排班日历', icon: Calendar, view: Schedule },
  { id: 'exceptions', name: '异常与补卡', icon: DocumentChecked, view: Requests },
  { id: 'report', name: '月度报表', icon: DataAnalysis, view: Reports },
  { id: 'messages', name: '站内消息', icon: Bell, view: Personal },
  { id: 'profile', name: '个人设置', icon: User, view: Personal },
  { id: 'approval', name: '审批待办', icon: Checked, view: Requests },
  { id: 'organization', name: '组织员工', icon: OfficeBuilding, view: Admin },
  { id: 'settings', name: '考勤设置', icon: Setting, view: Admin },
  { id: 'users', name: '账号权限', icon: Key, view: Admin },
]
const current = ref('today'),
  open = ref(false)
const nav = computed(() => links.filter((i) => session.value?.menus.includes(i.id)))
const selected = computed(() => nav.value.find((i) => i.id === current.value) || links[0])
function go(id: string) {
  current.value = id
  open.value = false
  window.scrollTo(0, 0)
}
watch(session, () => go('today'))
onMounted(async () => {
  if (session.value)
    try {
      session.value.user = await api<Actor>('/auth/me')
    } catch (e) {
      error(e)
    }
})
async function logout() {
  try {
    await api('/auth/logout', {})
  } finally {
    setSession(null)
  }
}
</script>
<template>
  <Login v-if="!session" />
  <div v-else class="shell">
    <header class="mobile">
      <button class="icon" aria-label="打开菜单" @click="open = true"><Menu /></button>
      <div class="brand"><Clock />时序考勤</div>
    </header>
    <button v-if="open" aria-label="关闭菜单" class="mask" @click="open = false" />
    <aside :class="{ open }">
      <div class="brand">
        <Clock />时序考勤<button class="mobile icon" aria-label="关闭" @click="open = false">
          <Close />
        </button>
      </div>
      <nav>
        <template v-for="link in nav" :key="link.id"
          ><hr v-if="link.id === 'approval' || link.id === 'messages'" />
          <button
            :class="{ active: selected.id === link.id }"
            :aria-current="selected.id === link.id ? 'page' : undefined"
            @click="go(link.id)"
          >
            <component :is="link.icon" />{{ link.name }}
          </button></template
        >
      </nav>
      <footer>
        <strong>{{ session.user.name.slice(-2) }}</strong>
        <div>
          {{ session.user.name }}<small>{{ roleName[session.user.role] }}</small>
        </div>
        <button class="icon" title="退出登录" aria-label="退出登录" @click="logout">
          <SwitchButton />
        </button>
      </footer>
    </aside>
    <main class="workspace">
      <div class="title">
        <h1>{{ selected.name }}</h1>
        <button class="quiet" @click="go('messages')"><Bell />消息</button>
      </div>
      <component
        :is="selected.view"
        :key="selected.id"
        :page="selected.id"
        :user="session.user"
        @navigate="go"
      />
    </main>
  </div>
</template>
