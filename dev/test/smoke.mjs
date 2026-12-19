import assert from 'node:assert/strict'
const base = process.env.BASE_URL || 'http://127.0.0.1:8080'
const password = process.env.DEMO_PASSWORD
assert(password, 'Set DEMO_PASSWORD for the isolated demo database')
async function call(path, token, body, expected = 200, method = body ? 'POST' : 'GET') {
  const response = await fetch(base + '/api/' + path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    body: body ? JSON.stringify(body) : undefined,
  })
  const data = response.headers.get('content-type')?.includes('spreadsheetml')
    ? Buffer.from(await response.arrayBuffer())
    : await response.text()
  assert.equal(
    response.status,
    expected,
    path + ' HTTP ' + response.status + ' ' + (expected >= 400 ? '' : String(data).slice(0, 120)),
  )
  return Buffer.isBuffer(data) ? data : data ? JSON.parse(data) : null
}
async function login(username) {
  return (await call('auth/login', '', { username, password })).token
}
const employee = await login('employee'),
  manager = await login('manager'),
  hr = await login('hr')
const today = await call('attendance/today', employee)
const month = today.workDate.slice(0, 7)
assert.equal((await call('auth/me', employee)).role, 'EMPLOYEE')
assert.equal((await call('settings/attendance-groups', employee, null, 403)).code, 5004)
assert.equal((await call('report/monthly/export?month=' + month, manager, null, 403)).code, 6001)
assert.equal(
  (await call('attendance/exceptions?month=' + month + '&deptId=2', manager, null, 403)).code,
  5001,
)
assert.equal(
  (
    await call(
      'attendance/check-in',
      employee,
      { workDate: '1999-01-01', checkType: 'GPS', direction: 'IN' },
      409,
    )
  ).code,
  4001,
)
const xlsx = await call('report/monthly/export?month=' + month, hr)
assert.equal(xlsx.subarray(0, 2).toString(), 'PK')
if (process.env.WRITE_DEMO === 'yes') {
  // 仅允许在全新演示排班中写入模拟打卡
  const token = await login('employee2')
  const day = await call('attendance/today', token)
  assert.equal(day.records.length, 0, 'Use an empty isolated demo shift')
  const punch = {
    direction: 'IN',
    checkType: 'GPS',
    lat: day.office.lat,
    lng: day.office.lng,
    workDate: day.workDate,
  }
  assert.equal((await call('attendance/check-in', token, { ...punch, lat: 0, lng: 0 }, 403)).code, 4002)
  const first = await call('attendance/check-in', token, punch, 201)
  const repeat = await call('attendance/check-in', token, punch)
  assert.equal(first.id, repeat.id)
  const conflict = await call('attendance/check-in', token, { ...punch, checkType: 'WIFI' }, 409)
  assert.equal(conflict.code, 4005)
  assert.equal(conflict.data.originalCheckTime, first.checkTime)
  const out = { ...punch, direction: 'OUT' }
  if (
    new Date(day.serverTime).toLocaleTimeString('en-GB', { timeZone: 'Asia/Shanghai' }) < day.shift.end
  )
    assert.equal((await call('attendance/check-in', token, out, 409)).code, 4006)
  await call('attendance/check-in', token, { ...out, earlyOutConfirmed: true }, 201)
  assert.equal((await call('attendance/today', token)).records.length, 2)
}
console.log('Attendance smoke passed')
