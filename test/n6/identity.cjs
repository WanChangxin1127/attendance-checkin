module.exports = async ({
  sql,
  one,
  eq,
  assert,
  pass,
  at,
  api,
  put,
  login,
  batch,
  today,
  date,
}) => {
  await at(1)
  for (const [i, name] of ['employee', 'manager', 'hr', 'admin'].entries()) {
    const { menus } = await login(name)
    eq(
      [menus[0], menus.includes('approval'), menus.includes('settings'), menus.includes('users')],
      ['today', i >= 1, i >= 2, i === 3],
    )
    eq((await api(name, 'employees')).length, [1, 3, 6, 6][i])
  }
  await login('employee2')
  await login('employee3')
  const user = (status) => api('admin', 'users', { id: 3, employeeId: 3, role: 'EMPLOYEE', status })
  await user('DISABLED')
  const auth = (password, http, code) =>
    api('', 'auth/login', { username: 'employee3', password }, 'POST', http, code)
  await auth(process.env.DEMO_PASSWORD, 403, 1003)
  await api('employee3', 'auth/me', undefined, 'GET', 401, 1002)
  await user('ACTIVE')
  for (let i = 0; i < 4; i++) await auth('wrong', 401, 1001)
  await auth('wrong', 423, 1004)
  await auth(process.env.DEMO_PASSWORD, 423, 1004)
  const secs = (
    await one(
      'select timestampdiff(second,utc_timestamp(),locked_until) n from sys_user where id=3',
    )
  ).n
  assert(secs >= 898 && secs <= 900)
  await sql('update sys_user set locked_until=utc_timestamp()-interval 1 second where id=3')
  await login('employee3')
  const msg = (await api('employee', 'messages'))[0]
  for (const w of ['employee2', 'manager', 'hr']) {
    await put(
      w,
      'employees/me/face-consent',
      { granted: true, photoVersion: 1, employeeId: 1 },
      400,
      9001,
    )
    eq(
      (await api(w, 'messages')).some((x) => x.id === msg.id),
      false,
    )
    await put(w, 'messages/' + msg.id + '/read', {}, 403, 5001)
  }
  pass('TC-ID-02 TC-ID-03 TC-ID-04')
  await api('hr', 'employees', { name: '重复', empNo: 'E001', departmentId: 1 }, 'POST', 409, 2003)
  await api('hr', 'departments', { id: 2, name: '人力资源部', parentId: 1 })
  await api('hr', 'departments', { id: 1, name: '研发', parentId: 2 }, 'POST', 400, 9001)
  await api('hr', 'employees', { name: '离职人员', empNo: 'E007', departmentId: 1 })
  await api('hr', 'employees', {
    id: 7,
    name: '离职人员',
    empNo: 'E007',
    departmentId: 1,
    status: 'RESIGNED',
  })
  eq(await batch([7], [1]), { count: 0, failed: [7] })
  const shift = {
    name: '早班',
    start: '09:00',
    end: '18:00',
    late: 10,
    early: 10,
    restStart: '12:00',
    restEnd: '13:00',
  }
  await api('hr', 'schedule/templates', shift)
  await batch([1], [1, 2], 3)
  eq((await today()).shift.start.slice(0, 5), '09:00')
  await api('hr', 'schedule/templates?id=3', { ...shift, start: '10:00' })
  await api('hr', 'schedule/templates?id=3', { ...shift, restEnd: '19:00' }, 'POST', 400, 9001)
  eq((await today()).shift.start.slice(0, 5), '09:00')
  await at(2)
  eq((await today()).shift.start.slice(0, 5), '10:00')
  await batch([1], [2])
  const row = await one(
    'select count(*) over() n,json_length(audit) a from sched_schedule where employee_id=1 and work_date=?',
    date(2),
  )
  eq(row.n, 1)
  assert(row.a >= 3)
  const v = await today()
  eq([v.lateGraceMin, v.radius, v.earlyLeaveThresholdMin], [10, 200, 10])
  pass('S-01 TC-ORG-01 TC-ORG-02 TC-ORG-03 TC-ORG-04 TC-SCH-02 TC-SCH-05')
  const p = 'schedule/swap-assignments',
    target = { employeeId: 1, workDate: date(2), toShiftId: 2, enabled: true }
  await put('manager', p, { ...target, employeeId: 3 }, 403, 3001)
  await put('hr', p, { ...target, employeeId: 3 })
  await put('manager', p, target)
  const candidates = await api('employee', p + '?workDate=' + date(2))
  eq(
    candidates.map((t) => t.toShiftId),
    [2],
  )
  const swap = { workDate: date(2), assignmentId: candidates[0].id, toShiftId: 2, reason: '测试' }
  await api('employee', 'schedule/swap', { ...swap, toShiftId: 3 }, 'POST', 403, 3004)
  const { id } = await api('employee', 'schedule/swap', swap)
  await put('manager', p, { ...target, enabled: false })
  const approve = 'schedule/swap/' + id + '/approve'
  await api('manager', approve, { approved: true }, 'POST', 403, 3004)
  eq((await today()).shift.start.slice(0, 5), '09:00')
  await put('manager', p, target)
  await api('manager', approve, { approved: true })
  eq((await today()).shift.start.slice(0, 5), '23:00')
  eq(
    (
      await one(
        "select count(*) n from sched_schedule where employee_id=1 and work_date=? and source='SWAP'",
        date(2),
      )
    ).n,
    1,
  )
  eq(
    (await at(2, '09:00', 'changes')).filter((e) => e.employeeId === 1 && e.workDate === date(2))
      .length,
    1,
  )
  pass('TC-SCH-03 TC-SCH-06 TC-SCH-07 S-27')
  await api('employee', 'attendance/exceptions?month=2031-12&deptId=0', undefined, 'GET', 403, 5001)
  pass('S-19')
}
