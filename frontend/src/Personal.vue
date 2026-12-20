<script setup lang="ts">
import EmployeePhoto from './EmployeePhoto.vue'
import ChangePassword from './ChangePassword.vue'
import { onMounted, ref } from 'vue'
import { api, error, time, dateKey, type Row, type Actor } from './api'
import { ElMessageBox, ElMessage } from 'element-plus'
const { page, user } = defineProps<{ page: string; user: Actor }>()
const list = ref<Row[]>([]),
  profile = ref<Row>({}),
  number = ref(1)
async function load(n = 1) {
  try {
    if (page === 'messages') {
      list.value = await api<Row[]>('/messages?size=20&page=' + n)
      number.value = n
    } else profile.value = await api('/employees/me/face-consent')
  } catch (e) {
    error(e)
  }
}
onMounted(() => load())
async function read(r: Row) {
  try {
    await api('/messages/' + r.id + '/read', {}, 'PUT')
    await load(number.value)
  } catch (e) {
    error(e)
  }
}
async function consent() {
  try {
    const granted = !profile.value.granted
    if (granted)
      await ElMessageBox.confirm(
        '仅在考勤核身时使用当前档案照片进行活体检测和本人比对。可随时撤回，换照后必须重新授权。',
        '单独授权使用档案照片',
        { confirmButtonText: '同意授权', cancelButtonText: '取消' },
      )
    profile.value = await api(
      '/employees/me/face-consent',
      { photoVersion: profile.value.photoVersion, granted },
      'PUT',
    )
    ElMessage.success(granted ? '授权已生效' : '授权已撤回')
  } catch (e) {
    if (e instanceof Error) {
      error(e)
      await load()
    }
  }
}
</script>
<template>
  <section class="panel" v-if="page === 'messages'">
    <div v-for="r in list" :key="r.id" class="item between">
      <div>
        <small>{{ dateKey(new Date(r.createdAt)) }} · {{ time(r.createdAt) }}</small
        >{{ r.body }}
      </div>
      <button v-if="!r.readAt" @click="read(r)">标为已读</button><small v-else>已读</small>
    </div>
    <p class="empty" v-if="!list.length">本页暂无站内消息</p>
    <div class="toolbar section">
      <button :disabled="number === 1" @click="load(number - 1)">上一页</button
      ><span>第 {{ number }} 页</span
      ><button :disabled="list.length < 20" @click="load(number + 1)">下一页</button>
    </div>
  </section>
  <ChangePassword v-if="page === 'profile'" :username="user.username" />
  <section class="panel stack" v-if="page === 'profile'">
    <h2>{{ user.name }} · 人脸核身授权</h2>
    <EmployeePhoto
      v-if="profile.photoStatus"
      :employee="user.id"
      :status="profile.photoStatus"
      :version="profile.photoVersion"
    />
    <p>仅用于本人考勤比对。照片更换后需重新授权，撤回后仍可使用定位打卡。</p>
    <p class="muted">
      {{
        !profile.photoStatus
          ? '正在读取档案…'
          : profile.photoStatus === 'UNAVAILABLE'
            ? '档案照片不可用，请联系 HR 重新上传。'
            : !profile.hasPhoto
              ? '档案中还没有照片，请联系 HR 补录。'
              : profile.granted
                ? '已授权当前照片'
                : '未授权当前照片'
      }}
    </p>
    <div>
      <button v-if="profile.hasPhoto || profile.granted" @click="consent">
        {{ profile.granted ? '撤回授权' : '授权使用当前照片' }}
      </button>
    </div>
  </section>
</template>
