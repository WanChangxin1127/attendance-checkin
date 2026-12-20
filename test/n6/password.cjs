// 仅由一次性回环数据库验收程序调用，每次成功改密后用接口还原演示密码
const { randomUUID } = require('node:crypto')
module.exports = async ({ sql, one, eq, assert, pass, api, put, request, login, tokens }) => {
  const original = process.env.DEMO_PASSWORD
  const path = 'auth/password'
  const body = (newPassword, currentPassword = original) => ({ currentPassword, newPassword })
  const auth = (username, password, ...expected) =>
    api('', 'auth/login', { username, password }, 'POST', ...expected)
  const restore = async (who, password) => {
    await api(who, 'auth/me', undefined, 'GET', 401, 1002)
    await auth(who, original, 401, 1001)
    tokens[who] = (await auth(who, password)).token
    await put(who, path, body(original, password), 204)
    await login(who)
  }
  await login('employee2')
  const snapshot = async () => Promise.all([
    sql('select id,employee_id,role,status from sys_user order by id'),
    sql('select * from org_face_consent order by employee_id'),
    sql('select * from chk_attendance_record order by id'),
  ])
  const before = await snapshot()
  for (const who of ['employee', 'manager', 'hr', 'admin']) {
    const password = randomUUID()
    await login(who)
    eq(await put(who, path, body(password), 204), null)
    await restore(who, password)
  }
  await api('employee2', 'auth/me')
  eq(await snapshot(), before)
  pass('TC-PWD-01')

  const who = 'employee'
  const attempt = body(randomUUID())
  await put('', path, attempt, 401, 1002)
  await sql('update sys_user set expires_at=utc_timestamp() where id=1')
  await put(who, path, attempt, 401, 1002)
  await login(who)
  await sql("update sys_user set status='DISABLED' where id=1")
  await put(who, path, attempt, 401, 1002)
  await sql("update sys_user set status='ACTIVE' where id=1")
  for (const bad of [{ employeeId: 2 }, { username: 'hr' }, { currentPassword: 42 },
    { currentPassword: '  ' }, { currentPassword: null }])
    await put(who, path, { ...attempt, ...bad }, 400, 9001)
  await put(who, path, body(original), 400, 1007)
  const failed = await put(who, path, body(attempt.newPassword, 'wrong'), 400, 1005)
  assert(!JSON.stringify(failed).includes(attempt.newPassword) && !JSON.stringify(failed).includes('wrong'))
  await api(who, 'auth/me')
  await login(who)
  for (let i = 0; i < 5; i++) await put('employee2', path, body(randomUUID(), 'wrong'), 400, 1005)
  await put('employee2', path, attempt, 429, 1008)
  await login('employee2')
  pass('TC-PWD-02')

  for (const bad of ['', '123456789', '密'.repeat(24) + 'a'])
    await put(who, path, body(bad), 400, 1006)
  for (const valid of ['aB cdefghi', '密'.repeat(24)]) {
    await put(who, path, body(' ' + valid + ' ', ' ' + original + ' '), 204)
    if (valid.includes('B')) await auth(who, valid.toLowerCase(), 401, 1001)
    await restore(who, valid)
  }
  pass('TC-PWD-03')

  const passwords = [randomUUID(), randomUUID()]
  const results = await Promise.all(passwords.map(p => request(who, path, body(p), 'PUT', null)))
  eq(results.map(r => r.status).sort(), [204, 401])
  const won = results.findIndex(r => r.status === 204)
  await auth(who, passwords[1 - won], 401, 1001)
  await restore(who, passwords[won])
  eq((await one('select failed_attempts n from sys_user where id=1')).n, 0)
  pass('TC-PWD-04')
}
