import { ref } from 'vue'
import { ElMessage } from 'element-plus'
export interface Actor {
  id: number
  name: string
  departmentId: number
  role: 'EMPLOYEE' | 'SUPERVISOR' | 'HR_ADMIN' | 'SYS_ADMIN'
  username: string
}
export interface Session {
  token: string
  user: Actor
  menus: string[]
}
export type Row = Record<string, any>
export const session = ref<Session | null>(
  JSON.parse(sessionStorage.getItem('attendance') || 'null'),
)
export function setSession(value: Session | null) {
  session.value = value
  if (value) sessionStorage.setItem('attendance', JSON.stringify(value))
  else sessionStorage.removeItem('attendance')
}
export class Failure extends Error {
  constructor(
    public code: number,
    public data: Row,
    message: string,
  ) {
    super(message)
  }
}
export async function api<T = Row>(
  path: string,
  body?: unknown,
  method = body === undefined ? 'GET' : 'POST',
  signal?: AbortSignal,
): Promise<T> {
  const response = await fetch('/api' + path, {
    method,
    signal,
    headers: {
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + (session.value?.token || ''),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (response.ok && /spreadsheetml|^image\//.test(response.headers.get('Content-Type') || ''))
    return (await response.blob()) as T
  const raw = await response.text()
  let data
  try {
    data = raw ? JSON.parse(raw) : null
  } catch {
    throw new Error('无法读取服务响应')
  }
  if (!response.ok) {
    if (data?.code === 1002) setSession(null)
    throw new Failure(data?.code, data?.data || {}, data?.message || '服务暂时不可用，请重试')
  }
  return data as T
}
export function error(e: unknown) {
  if (e instanceof DOMException && e.name === 'AbortError') return
  ElMessage.error(e instanceof Error ? e.message : '操作未完成，请重试')
}
export const dateKey = (date: Date | number = new Date()) =>
  new Date(date).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
export function time(value: string | number) {
  return new Date(value).toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    timeZone: 'Asia/Shanghai',
  })
}
export const roleName: Record<string, string> = {
  EMPLOYEE: '员工',
  SUPERVISOR: '部门主管',
  HR_ADMIN: '考勤管理员',
  SYS_ADMIN: '系统管理员',
}
export const statusName: Record<string, string> = {
  PENDING: '待审批',
  APPROVED: '已通过',
  REJECTED: '已驳回',
}
export const pad = (n: number) => String(n).padStart(2, '0')
