<script setup lang="ts">
import { onMounted, onUnmounted, shallowRef } from 'vue'
import { ElDialog } from 'element-plus'
import { Close } from '@element-plus/icons-vue'
import 'element-plus/es/components/dialog/style/css'

const props = defineProps<{
  title: string
  save: () => Promise<void>
  submitLabel?: string
  disabled?: boolean
  compact?: boolean
}>()
const emit = defineEmits<{ close: [] }>()
const saving = shallowRef(false)
const message = shallowRef('')
const trigger = document.activeElement
const background = document.getElementById('app')

// 点击遮罩时保留当前输入焦点，不干扰照片删除等二次确认框
function keepFocus(event: MouseEvent) {
  if (event.target instanceof Element && event.target.matches('.form-overlay .el-overlay-dialog'))
    event.preventDefault()
}
onMounted(() => {
  if (background) background.inert = true
  document.addEventListener('mousedown', keepFocus)
})

function cancel() {
  if (!saving.value) emit('close')
}
function clearTextError(event: Event) {
  // 复选框由 change 同步选中值，避免在 input 阶段用旧值重新渲染
  if (event instanceof InputEvent) message.value = ''
}
async function submit() {
  if (saving.value || props.disabled) return
  saving.value = true
  message.value = ''
  try {
    await props.save()
    emit('close')
  } catch (e) {
    message.value = e instanceof Error ? e.message : '操作未完成，请重试'
  } finally {
    saving.value = false
  }
}
onUnmounted(() => {
  document.removeEventListener('mousedown', keepFocus)
  if (background) background.inert = false
  if (trigger instanceof HTMLElement && trigger.isConnected) trigger.focus({ preventScroll: true })
})
</script>

<template>
  <ElDialog
    :model-value="true"
    :title="title"
    :width="compact ? 'min(460px, 94vw)' : 'min(660px, 94vw)'"
    append-to-body
    align-center
    class="form-dialog"
    modal-class="form-overlay"
    :show-close="false"
    :close-on-click-modal="false"
    :before-close="cancel"
  >
    <template #header>
      <div class="between">
        <h2>{{ title }}</h2>
        <button type="button" class="icon" aria-label="关闭" :disabled="saving" @click="cancel">
          <Close />
        </button>
      </div>
    </template>
    <form class="dialog-form" @submit.prevent="submit" @input="clearTextError" @change="message = ''">
      <div class="dialog-scroll">
        <fieldset class="dialog-fields stack" :disabled="saving">
          <slot />
        </fieldset>
      </div>
      <div class="dialog-actions">
        <p v-if="message" role="alert" class="danger">{{ message }}</p>
        <div class="row">
          <button type="button" :disabled="saving" @click="cancel">取消</button>
          <button class="primary" :disabled="saving || disabled">
            {{ saving ? '提交中…' : submitLabel || '保存' }}
          </button>
        </div>
      </div>
    </form>
  </ElDialog>
</template>

<style>
.el-dialog.form-dialog {
  --el-dialog-padding-primary: 0px;
  --el-dialog-border-radius: 14px;
  --el-dialog-box-shadow: 0 16px 56px #0002;
  --el-dialog-bg-color: #fff;
  --inset: clamp(16px, 4vw, 26px);
  display: flex;
  flex-direction: column;
  max-height: 94dvh;
  overflow: hidden;
}
.form-dialog .el-dialog__header {
  padding: 12px var(--inset);
  border-bottom: 1px solid var(--line);
  color: var(--ink);
}
.form-dialog .el-dialog__body,
.dialog-form {
  display: flex;
  flex-direction: column;
  min-height: 0;
  color: var(--ink);
  font-size: 1rem;
  line-height: 1.6;
}
.dialog-scroll {
  overflow: auto;
  scroll-padding-block: 14px;
  overscroll-behavior: contain;
  min-height: 0;
}
.dialog-fields {
  padding: 22px var(--inset);
  margin: 0;
  border: 0;
}
.dialog-fields label,
.dialog-fields .form {
  min-width: 0;
  overflow-wrap: anywhere;
}
.dialog-actions {
  flex: none;
  border-top: 1px solid var(--line);
  padding: 14px var(--inset);
}
.dialog-actions .row {
  justify-content: flex-end;
  gap: 10px;
}
.dialog-actions p {
  font-size: 0.9rem;
  margin-bottom: 10px;
  overflow-wrap: anywhere;
}
</style>
