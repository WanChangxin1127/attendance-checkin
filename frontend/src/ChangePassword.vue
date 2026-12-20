<script setup lang="ts">
import FormDialog from './FormDialog.vue'
import { shallowRef, useTemplateRef } from 'vue'
import { ElMessage } from 'element-plus'
import { api, Failure, session, setSession } from './api'

defineProps<{ username: string }>()
const editing = shallowRef(false)
const current = useTemplateRef('current')
const next = useTemplateRef('next')
const confirmation = useTemplateRef('confirmation')

// 与服务端 Trim 的 Unicode 空白范围保持一致，保留中间空格
function clean(value: string) {
  return value.replace(/^\p{White_Space}+|\p{White_Space}+$/gu, '')
}
function invalid(message: string, field: HTMLInputElement | null) {
  field?.focus()
  throw new Error(message)
}
async function save() {
  if (!current.value || !next.value || !confirmation.value) return
  const currentPassword = clean(current.value.value)
  const newPassword = clean(next.value.value)
  if (!currentPassword) return invalid('请输入当前密码', current.value)
  if (newPassword.length < 10) return invalid('新密码至少需要 10 个字符', next.value)
  if (new TextEncoder().encode(newPassword).length > 72)
    return invalid('新密码超过 72 字节，请缩短后重试', next.value)
  if (newPassword === currentPassword) return invalid('新密码不能与当前密码相同', next.value)
  if (newPassword !== clean(confirmation.value.value))
    return invalid('两次输入的新密码不一致', confirmation.value)

  const active = session.value
  try {
    await api('/auth/password', { currentPassword, newPassword }, 'PUT')
    if (session.value === active) {
      setSession(null)
      ElMessage.success('密码已修改，请使用新密码重新登录')
    }
  } catch (e) {
    if (e instanceof Failure && e.code === 1002) ElMessage.error(e.message)
    else if (e instanceof Failure && e.code === 1005) invalid(e.message, current.value)
    else throw e instanceof Failure ? e : new Error('未收到保存结果，请检查网络后重新登录确认')
  }
}
</script>

<template>
  <section class="panel stack" aria-labelledby="account-title">
    <div class="between">
      <div>
        <h2 id="account-title">账号安全</h2>
        <p class="muted account">登录账号 {{ username }}</p>
      </div>
      <button @click="editing = true">修改密码</button>
    </div>
    <FormDialog v-if="editing" compact title="修改密码" submit-label="保存密码"
      :save="save" @close="editing = false">
      <input type="hidden" autocomplete="username" :value="username" />
      <label>当前密码
        <input ref="current" type="password" autocomplete="current-password" required />
      </label>
      <label>新密码
        <input ref="next" type="password" autocomplete="new-password" required aria-describedby="password-rule" />
      </label>
      <small id="password-rule" class="muted rule">至少 10 个字符，最多 72 字节。首尾空格会被忽略。</small>
      <label>确认新密码
        <input ref="confirmation" type="password" autocomplete="new-password" required />
      </label>
      <p class="muted">保存后将退出登录，请用新密码重新登录。</p>
    </FormDialog>
  </section>
</template>

<style scoped>
.rule {
  margin-top: -12px;
}
.account {
  overflow-wrap: anywhere;
}
</style>
