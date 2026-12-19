<script setup lang="ts">
import { onMounted, onUnmounted, ref, watchEffect } from 'vue'
import { User } from '@element-plus/icons-vue'
import { api } from './api'

const props = defineProps<{
  employee: number
  version: number
  status: string
  thumb?: boolean
  preview?: string
}>()
const source = ref(''),
  failed = ref(false),
  visible = ref(false)
const host = ref<HTMLElement>()
onMounted(() => {
  if (!props.thumb || !window.IntersectionObserver) {
    visible.value = true
    return
  }
  const observer = new IntersectionObserver(([entry]) => {
    if (entry?.isIntersecting) {
      visible.value = true
      observer.disconnect()
    }
  })
  if (host.value) observer.observe(host.value)
  stop = () => observer.disconnect()
})
let stop: () => void = () => {}
onUnmounted(() => stop())
watchEffect((cleanup) => {
  source.value = ''
  failed.value = false
  const controller = new AbortController()
  let url = ''
  cleanup(() => {
    controller.abort()
    if (url) URL.revokeObjectURL(url)
  })
  if (props.preview || !visible.value || props.status !== 'AVAILABLE') return
  const variant = props.thumb ? 'thumb' : 'preview'
  api<Blob>(
    '/employees/' + props.employee + '/photo?variant=' + variant + '&version=' + props.version,
    undefined,
    'GET',
    controller.signal,
  )
    .then((blob) => {
      if (controller.signal.aborted) return
      url = URL.createObjectURL(blob)
      source.value = url
    })
    .catch(() => {
      if (!controller.signal.aborted) failed.value = true
    })
})
</script>

<template>
  <span ref="host" class="photo" :class="{ thumb }">
    <img
      v-if="(preview || source) && !failed"
      :src="preview || source"
      alt="员工档案照片"
      @error="failed = true"
    />
    <span v-else-if="failed || status === 'UNAVAILABLE'" role="status">不可用</span>
    <User v-else aria-label="暂无档案照片" />
  </span>
</template>

<style scoped>
.photo {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 112px;
  height: 128px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 10px;
  overflow: hidden;
  color: var(--muted);
  vertical-align: middle;
  font-size: 14px;
}
.photo.thumb {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  font-size: 12px;
}
.photo img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  min-height: 0;
  min-width: 0;
}
.thumb img {
  object-fit: cover;
}
.photo svg {
  width: 46%;
  height: 46%;
}
</style>
