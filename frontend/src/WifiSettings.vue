<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, error, Failure } from './api'
import FormDialog from './FormDialog.vue'

interface Network {
  id: number
  ssid: string
  enabled: boolean
  version: number
}
interface WifiList {
  networks: Network[]
  providerConfigured: boolean
}
const path = '/settings/wifi'
const data = shallowRef<WifiList>()
const loading = shallowRef(false)
const working = shallowRef(false)
const draft = ref<Network>()
const count = computed(() => data.value?.networks.filter((n) => n.enabled).length ?? 0)
const busy = computed(() => loading.value || working.value)

async function load() {
  loading.value = true
  try {
    data.value = await api<WifiList>(path)
  } catch (e) {
    data.value = undefined
    error(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)

function edit(network?: Network) {
  draft.value = network ? { ...network } : { id: 0, ssid: '', enabled: true, version: 0 }
}

async function change(network: Network, action: 'save' | 'toggle' | 'delete') {
  if (busy.value) return
  working.value = true
  try {
    const { id, ssid, version } = network
    const enabled = action === 'toggle' ? !network.enabled : network.enabled
    const remove = action === 'delete'
    const last = network.enabled && count.value === 1 && (remove || !enabled)
    if (remove || last) {
      const verb = remove ? '删除' : '停用'
      const impact = last ? '这是最后一个启用的网络，操作后全公司将暂停 WiFi 打卡。' : ''
      await ElMessageBox.confirm('确定' + verb + '「' + ssid + '」吗？' + impact, verb + '公司 WiFi', {
        confirmButtonText: '确认' + verb,
        cancelButtonText: '取消',
        autofocus: false,
      })
    }
    if (remove) await api(path + '/' + id + '?version=' + version + '&confirmLast=' + last, undefined, 'DELETE')
    else if (id) await api(path + '/' + id, { ssid, enabled, version, confirmLast: last }, 'PUT')
    else await api(path, { ssid, enabled })
    ElMessage.success(remove ? '已删除公司 WiFi' : '公司 WiFi 设置已保存')
    await load()
  } catch (e) {
    if (e === 'cancel' || e === 'close') return
    if (e instanceof Failure && [4017, 5006].includes(e.code)) {
      draft.value = undefined
      await load()
    } else if (action === 'save') throw e
    error(e)
  } finally {
    working.value = false
  }
}

async function save() {
  const item = draft.value!
  const name = item.ssid
  if (!name || name.trim() !== name || /[\x00-\x1f\x7f-\x9f]/.test(name) || Array.from(name).length > 64)
    throw new Error('请输入 1 至 64 个字符，不能包含控制字符或首尾空格')
  if (data.value?.networks.some((n) => n.id !== item.id && n.ssid === name))
    throw new Error('此 WiFi 名称已存在，请检查已启用和已停用的网络')
  await change(item, 'save')
}
</script>

<template>
  <section class="panel" aria-labelledby="wifi-title" :aria-busy="busy">
    <div class="between">
      <h2 id="wifi-title">公司 WiFi</h2>
      <button :disabled="busy || !data" @click="edit()">添加 WiFi</button>
    </div>
    <template v-if="data">
      <p class="summary">全公司共用 · 已启用 {{ count }} 个网络</p>
      <p class="muted" v-if="data.providerConfigured">核验服务已配置，打卡时仍需企业终端提供网络凭据。</p>
      <p class="muted" v-else>核验服务未配置。可先维护名单，联系部署管理员接入服务后再使用 WiFi 打卡。</p>
      <div class="empty" v-if="!data.networks.length">还没有公司 WiFi，请添加办公网络名称。</div>
      <div class="item between" v-for="n in data.networks" :key="n.id">
        <div class="network"><strong>{{ n.ssid }}</strong><small>{{ n.enabled ? '已启用' : '已停用' }}</small></div>
        <div class="row actions" role="group" :aria-label="n.ssid">
          <button :disabled="busy" @click="edit(n)">编辑</button>
          <button :disabled="busy" @click="change(n, 'toggle')">{{ n.enabled ? '停用' : '启用' }}</button>
          <button :disabled="busy" @click="change(n, 'delete')">删除</button>
        </div>
      </div>
    </template>
    <p v-else-if="loading" role="status">正在加载公司 WiFi…</p>
    <div v-else class="between">未能加载公司 WiFi<button @click="load">重试</button></div>
    <FormDialog v-if="draft" compact :title="draft.id ? '编辑公司 WiFi' : '添加公司 WiFi'"
      :save="save" @close="draft = undefined">
      <label>WiFi 名称（SSID）
        <input v-model="draft.ssid" required autocomplete="off" spellcheck="false" aria-describedby="wifi-help" />
      </label>
      <small id="wifi-help">按设备显示的名称填写，区分大小写，无需输入密码。{{ draft.id ? '保存后保留当前启用状态。' : '保存后立即启用。' }}</small>
    </FormDialog>
  </section>
</template>

<style scoped>
.summary { margin: 12px 0 4px; }
.network { min-width: 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.actions { gap: 8px; flex-wrap: wrap; }
.actions button { padding-inline: 12px; }
</style>
