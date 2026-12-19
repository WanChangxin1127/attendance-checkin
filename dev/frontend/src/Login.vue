<script setup lang="ts">
import { ref } from 'vue'
import { api, setSession, type Session } from './api'
import { Clock, Right, View, Hide } from '@element-plus/icons-vue'
const username = ref(''),
  password = ref(''),
  shown = ref(false),
  busy = ref(false),
  message = ref('')
async function submit() {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try {
    setSession(
      await api<Session>('/auth/login', { username: username.value, password: password.value }),
    )
  } catch (e) {
    message.value = e instanceof Error ? e.message : '登录失败，请重试'
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <main class="login">
    <section class="cover" aria-label="时序考勤">
      <div class="brand"><Clock />时序考勤</div>
      <div class="dial" aria-hidden="true">
        <svg viewBox="0 0 500 500">
          <circle
            cx="250"
            cy="250"
            r="238"
            fill="none"
            stroke="currentColor"
            stroke-width="1"
            opacity=".42"
          />
          <g v-for="n in 60" :key="n" :transform="'rotate(' + n * 6 + ' 250 250)'">
            <path
              :d="n % 5 ? 'M250 21V31' : 'M250 21V51'"
              stroke="currentColor"
              :stroke-width="n % 5 ? 1.4 : 5"
            />
          </g>
          <path
            d="M250 250 L136 181 M250 250 L396 163"
            stroke="currentColor"
            stroke-width="13"
            stroke-linecap="round"
          />
          <path d="M220 204L354 408" stroke="#411c1a" stroke-width="3" />
          <circle cx="250" cy="250" r="12" fill="#411c1a" />
        </svg>
      </div>
      <div class="cover-bottom">员工考勤管理系统</div>
    </section>
    <section class="login-body">
      <form @submit.prevent="submit">
        <div class="brand compact"><Clock />时序考勤</div>
        <h1>登录工作台</h1>
        <p class="muted">使用你的员工账号登录</p>
        <label
          >账号<input
            v-model.trim="username"
            required
            autocomplete="username"
            placeholder="请输入账号"
            autofocus
        /></label>
        <label
          >密码<span class="pwd"
            ><input
              v-model="password"
              required
              autocomplete="current-password"
              :type="shown ? 'text' : 'password'"
              placeholder="请输入密码" /><button
              type="button"
              class="icon"
              :aria-label="shown ? '隐藏密码' : '显示密码'"
              @click="shown = !shown"
            >
              <Hide v-if="shown" /><View v-else /></button></span
        ></label>
        <p role="alert" v-if="message" class="danger">{{ message }}</p>
        <button class="primary large" :disabled="busy">
          {{ busy ? '正在登录…' : '登录' }}<Right />
        </button>
      </form>
    </section>
  </main>
</template>
<style scoped>
.login {
  display: grid;
  grid-template-columns: 44% 1fr;
  min-height: 100dvh;
  background: white;
}
.cover {
  background: var(--brand);
  color: white;
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: clamp(32px, 5vw, 88px);
}
.cover .brand {
  color: white;
  font-size: 1.8rem;
}
.dial {
  position: absolute;
  width: min(110%, 76dvh);
  top: 51%;
  left: 59%;
  transform: translate(-50%, -50%);
  color: oklch(97% 0.02 68);
}
.dial svg {
  width: 100%;
  height: auto;
}
.cover-bottom {
  font-weight: 500;
  letter-spacing: 0.16em;
}
.login-body {
  display: grid;
  place-items: center;
  padding: 32px;
}
form {
  max-width: 390px;
  width: 100%;
}
h1 {
  font-size: 2rem;
  margin: 0 0 10px;
}
p {
  margin: 0 0 38px;
}
label {
  margin-top: 22px;
}
.pwd {
  position: relative;
}
.pwd button {
  position: absolute;
  right: 3px;
  top: 4px;
}
.pwd input {
  width: 100%;
}
input {
  min-height: 54px;
}
.large {
  margin-top: 32px;
  width: 100%;
  min-height: 54px;
}
.compact {
  display: none;
}
.danger {
  margin: 12px 0;
}
@media (max-width: 760px) {
  .login {
    display: block;
  }
  .cover {
    display: none;
  }
  .login-body {
    min-height: 90dvh;
  }
  .compact {
    display: flex;
    margin-bottom: 52px;
  }
}
</style>
