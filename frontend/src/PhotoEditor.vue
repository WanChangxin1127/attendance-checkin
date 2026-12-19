<script setup lang="ts">
import { ref, computed, onUnmounted } from 'vue'
import { ElMessageBox } from 'element-plus'
import EmployeePhoto from './EmployeePhoto.vue'
import { readPhoto } from './photo'
import { error, type Row } from './api'

const { draft } = defineProps<{ draft: Row }>()
const input = ref<HTMLInputElement>()
const preview = ref('')
const existing = computed(() => draft.photoStatus && draft.photoStatus !== 'NONE')
let generation = 0
function clear() {
  generation++
  if (preview.value) URL.revokeObjectURL(preview.value)
  preview.value = ''
}
onUnmounted(clear)
function reset() {
  clear()
  draft.photoAction = 'KEEP'
  delete draft.photoFile
}
async function choose() {
  const file = input.value?.files?.[0]
  if (!file) return
  if (input.value) input.value.value = ''
  const current = ++generation
  const target = draft
  target.reading = true
  try {
    const data = await readPhoto(file)
    const img = new Image()
    img.src = 'data:' + file.type + ';base64,' + data
    await img.decode()
    if (generation !== current) return
    clear()
    preview.value = URL.createObjectURL(file)
    target.photoAction = 'REPLACE'
    target.photoFile = data
  } catch (e) {
    if (generation === current)
      error(e instanceof DOMException ? new Error('照片无法读取，请重新选择') : e)
  } finally {
    target.reading = false
  }
}
async function remove() {
  try {
    await ElMessageBox.confirm(
      '保存后将删除当前照片，并撤销该照片的人脸核身授权。',
      '删除档案照片？',
      { confirmButtonText: '确认删除', cancelButtonText: '取消' },
    )
    reset()
    draft.photoAction = 'DELETE'
  } catch {
    /* 取消时保留原图 */
  }
}
</script>

<template>
  <div class="editor">
    <EmployeePhoto
      :employee="draft.id || 0"
      :version="draft.photoVersion || 0"
      :status="draft.photoAction === 'DELETE' ? 'NONE' : draft.photoStatus || 'NONE'"
      :preview="preview"
    />
    <div>
      <strong>档案照片</strong>
      <small>请使用清晰的单人正面照，JPEG 或 PNG，最大 2 MB。</small>
      <small v-if="draft.photoAction === 'DELETE'" role="status"
        >保存后将删除照片并撤销授权。</small
      >
      <small v-else-if="preview" role="status">保存后需员工本人授权才能用于考勤。</small>
      <small v-else-if="draft.photoStatus === 'UNAVAILABLE'">原照片不可用，请重新上传。</small>
      <div class="row">
        <input ref="input" type="file" hidden accept="image/jpeg,image/png" @change="choose" />
        <button type="button" :disabled="draft.reading" @click="input?.click()">
          {{ preview || existing ? '更换照片' : '上传照片' }}
        </button>
        <button
          v-if="draft.photoAction && draft.photoAction !== 'KEEP'"
          type="button"
          @click="reset"
        >
          撤销更改
        </button>
        <button v-else-if="existing" type="button" class="quiet danger" @click="remove">
          删除照片
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.editor {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 18px;
  padding-bottom: 18px;
  border-bottom: 1px solid var(--line);
}
.editor > div {
  flex: 1 1 240px;
}
.editor .row {
  margin-top: 10px;
  flex-wrap: wrap;
}
</style>
