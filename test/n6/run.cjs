// 在回环测试进程内驱动真实 HTTP、MySQL 和独立 Redis。第三方能力仅使用合成样本。
const fs = require('node:fs'),
  https = require('node:https'),
  assert = require('node:assert/strict'),
  { spawn } = require('node:child_process')
const { once } = require('node:events'),
  mysql = require('mysql2/promise'),
  Ajv = require('ajv')
const env = process.env,
  base = env.N6_BASE
assert.match(base, /^http:\/\/127\.0\.0\.1:\d+$/)
assert.match(env.N6_DATABASE, /^attendance_n6_[a-z0-9]+$/)
const eq = assert.deepEqual,
  metrics = {},
  passed = new Set(),
  tokens = {}
let db,
  redis,
  faceCalls = 0,
  timeoutReminder = false
const eventSchema = new Ajv().compile({
  type: 'object',
  required: ['employeeId', 'workDate'],
  additionalProperties: false,
  properties: {
    employeeId: { type: 'integer', minimum: 1 },
    workDate: { type: 'string', pattern: '^\\d{4}-\\d{2}-\\d{2}$' },
  },
})
const mock = https.createServer(
  { pfx: fs.readFileSync(env.N6_PFX), passphrase: env.N6_PASS },
  async (req, res) => {
    let raw = ''
    for await (const b of req) raw += b
    const p = JSON.parse(raw)
    res.setHeader('Content-Type', 'application/json')
    if (req.url === '/face') {
      faceCalls++
      eq(Object.keys(p).sort(), ['capture', 'employeeId', 'photoRef'])
      if (p.capture === 'timeout' || p.capture === Buffer.from('slow').toString('base64')) return
      return res.end(
        JSON.stringify({ livenessPassed: p.capture !== 'spoof', score: Number(p.capture) || 0.99 }),
      )
    }
    if (req.url === '/wifi')
      return res.end(
        JSON.stringify({
          verified: p.proof !== 'invalid',
          ssid: p.proof === 'trusted' ? 'Office' : 'Guest',
        }),
      )
    eq(Object.keys(p).sort(), ['detail', 'type'])
    if (timeoutReminder) {
      timeoutReminder = false
      return
    }
    res.end('{}')
  },
)
const sql = async (q, ...params) => (await db.query(q, params))[0]
const one = async (...args) => (await sql(...args))[0]
function pass(ids) {
  for (let id of ids.split(' ')) passed.add(id)
  console.log('PASS ' + ids)
}
const date = (n) => (typeof n === 'number' ? '2031-12-' + String(n).padStart(2, '0') : n)
async function at(n, time = '09:00', job = 'none') {
  const r = await fetch(base + '/n6?at=' + date(n) + 'T' + time + '&job=' + job, {
    method: 'POST',
    headers: { 'X-Run': env.N6_KEY },
  })
  eq(r.status, 200)
  const events = await r.json()
  assert(events.every((x) => eventSchema(x)))
  return events
}
async function request(
  who,
  path,
  body,
  method = body === undefined ? 'GET' : 'POST',
  expected = 200,
  code,
) {
  const t = performance.now()
  const r = await fetch(base + '/api/' + path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + (tokens[who] || '') },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(45000),
  })
  const bytes = Buffer.from(await r.arrayBuffer()),
    ms = performance.now() - t
  const data =
    bytes.length === 0
      ? null
      : r.headers.get('content-type')?.includes('spreadsheetml')
        ? bytes
        : JSON.parse(bytes)
  if (expected !== null)
    eq(r.status, expected, who + ' ' + path + ' ' + r.status + ' / ' + data?.code)
  if (code) {
    eq(data.code, code)
    assert.match(data.message, /[\u4e00-\u9fff]/)
  }
  return { data, ms, status: r.status }
}
const api = async (...args) => (await request(...args)).data
const put = (w, p, b, ...rest) => api(w, p, b, 'PUT', ...rest)
const login = async (who) => {
  const r = await api('', 'auth/login', { username: who, password: env.DEMO_PASSWORD })
  tokens[who] = r.token
  return r
}
const batch = (ids, days, shiftId = 1) =>
  api('hr', 'schedule/batch', { employeeIds: ids, workDates: days.map(date), shiftId })
const gps = { checkType: 'GPS', lat: 31.2304, lng: 121.4737 },
  wifi = { checkType: 'WIFI', wifiProof: 'trusted' }
const send = (who = 'employee', direction = 'IN', body = gps, status = 201, code) =>
  api(who, 'attendance/check-in', { direction, ...body }, 'POST', status, code)
const today = (w = 'employee') => api(w, 'attendance/today')
const errors = (n, id = 1) =>
  sql(
    'select * from disp_attendance_exception where employee_id=? and work_date=? and handled=0 order by type',
    id,
    date(n),
  )
const daily = (n, id = 1) =>
  one('select * from disp_daily_statistics where employee_id=? and work_date=?', id, date(n))
const report = (w = 'hr', m = '2031-12') => api(w, 'report/monthly?month=' + m)
const dirty = async () =>
  eq((await one("select need_recompute n from rep_monthly_report where month='2031-12'")).n, 1)
async function run() {
  db = await mysql.createConnection({
    host: '127.0.0.1',
    port: +env.DB_PORT,
    user: env.DB_USER,
    password: env.DB_PASSWORD,
    database: env.N6_DATABASE,
    dateStrings: true,
  })
  eq((await one('select database() n')).n, env.N6_DATABASE)
  eq((await one('select count(*) n from chk_attendance_record')).n, 0)
  await sql('delete from sched_schedule where employee_id between 1 and 6')
  await sql('delete from sched_swap_assignment where employee_id=1')
  mock.listen(19443, '127.0.0.1')
  await once(mock, 'listening')
  redis = spawn(
    'redis-server',
    [
      '--bind',
      '127.0.0.1',
      '--port',
      '19444',
      '--save',
      '',
      '--appendonly',
      'no',
      '--dbfilename',
      env.N6_DATABASE + '.rdb',
    ],
    { windowsHide: true, stdio: 'ignore' },
  )
  await new Promise((r) => setTimeout(r, 400))
  eq(redis.exitCode, null)
  const ctx = {
    db,
    sql,
    one,
    eq,
    assert,
    pass,
    at,
    api,
    put,
    request,
    login,
    batch,
    gps,
    wifi,
    send,
    today,
    errors,
    daily,
    report,
    dirty,
    date,
    metrics,
    base,
    tokens,
    faceCalls: () => faceCalls,
    delayReminder: () => {
      timeoutReminder = true
    },
    disconnect: async () => {
      redis.kill()
      await once(redis, 'exit')
    },
  }
  for (const part of [
    'newman',
    'identity',
    'punch',
    'disposition',
    'report',
    'browser',
    'performance',
  ])
    await require('./' + part + '.cjs')(ctx)
  const plan = fs.readFileSync('docs/03_测试计划.md', 'utf8')
  const expected = [...plan.matchAll(/^\| (S-\d+|TC-[A-Z]+-\d+) \|/gm)].map((m) => m[1])
  eq([...passed].sort(), expected.sort())
  fs.writeFileSync(
    'test/n6/results.json',
    JSON.stringify({ passed: expected, metrics }, null, 2) + '\n',
  )
}
run()
  .catch((e) => {
    console.error(e)
    process.exitCode = 1
  })
  .finally(async () => {
    redis?.kill()
    mock.closeAllConnections()
    mock.close()
    await db?.end()
  })
