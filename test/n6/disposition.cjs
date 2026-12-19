module.exports = async ({
  sql,
  one,
  eq,
  assert,
  pass,
  at,
  api,
  put,
  batch,
  gps,
  send,
  today,
  errors,
  daily,
  report,
  dirty,
  date,
  delayReminder,
}) => {
  const emp = 'employee',
    out = () => send(emp, 'OUT', { ...gps, earlyOutConfirmed: true })
  await batch([1], [15, 16, 17, 18, 19, 20, 21, 22])
  await batch([2], [18])
  await at(15, '09:12')
  delayReminder()
  await send()
  await at(15, '18:00', 'scan')
  eq(
    (await errors(15)).map((e) => e.detail),
    ['迟到 12 分钟'],
  )
  const msg = (await api(emp, 'messages')).filter((x) => x.body.startsWith(date(15)))
  eq(msg.length, 1)
  assert.match(msg[0].body, /请核对迟到 12 分钟/)
  const read = 'messages/' + msg[0].id + '/read'
  await put(emp, read, {})
  await put(emp, read, {})
  await put('manager', read, {}, 403, 5001)
  assert((await api(emp, 'messages')).find((m) => m.id === msg[0].id).readAt)
  pass('S-08 S-20 TC-DISP-01 TC-DISP-05 TC-DISP-11')
  await put('hr', 'employees/1/attendance-group', { groupId: 2 })
  await at(16, '09:12')
  await send()
  eq(await errors(16), [])
  eq((await daily(15)).rule_snapshot.late_grace_min, 10)
  eq((await daily(16)).rule_snapshot.late_grace_min, 15)
  assert((await errors(15)).some((x) => x.type === 'LATE'))
  await put('hr', 'employees/1/attendance-group', { groupId: null })
  pass('S-16 TC-DISP-04 TC-DISP-10')
  await at(17)
  await send()
  for (const time of ['18:00', '19:59', '20:00', '20:00']) {
    await at(17, time, 'due')
    eq(
      (await errors(17)).map((x) => x.missing_direction),
      time === '20:00' ? ['OUT'] : [],
    )
  }
  eq((await daily(17)).work_minutes, 0)
  const p = { workDate: date(17), targetTime: '18:00', reason: '缺下班卡' }
  const apply = () => api(emp, 'makeup', p)
  const reject = await apply()
  await api(emp, 'makeup', p, 'POST', 409, 5002)
  await api('manager', 'makeup/' + reject.id + '/approve', { approved: false })
  eq((await errors(17)).length, 1)
  eq((await daily(17)).work_minutes, 0)
  const approve = 'makeup/' + (await apply()).id + '/approve'
  await report()
  const responses = await Promise.all(
    ['manager', 'hr'].map((w) => api(w, approve, { approved: true }, 'POST', null)),
  )
  eq(responses.map((x) => x?.code || 0).sort(), [0, 5006])
  eq(await errors(17), [])
  eq((await daily(17)).work_minutes, 480)
  await dirty()
  pass('S-10 S-12 S-13 S-14 S-15 TC-DISP-02 TC-DISP-03 TC-DISP-12')
  await at(18, '18:00')
  await out()
  for (let i = 0; i < 2; i++) await at(18, '20:00', 'due')
  eq(
    (await errors(18)).map((x) => x.missing_direction),
    ['IN'],
  )
  eq(
    (await errors(18, 2)).map((x) => x.type),
    ['ABSENTEEISM'],
  )
  eq((await api('employee2', 'messages')).filter((x) => x.body.startsWith(date(18))).length, 1)
  eq(await errors(18, 3), [])
  pass('S-26 TC-DISP-08')
  for (const [day, end, minutes] of [
    [19, '11:30', 150],
    [20, '12:30', 180],
    [21, '18:00', 480],
    [22, '18:01', 481],
  ]) {
    await at(day)
    await send()
    await at(day, end)
    await out()
    await at(day, '20:00', 'due')
    eq((await daily(day)).work_minutes, minutes)
  }
  eq(await errors(22), [])
  eq((await api(emp, 'messages')).filter((x) => x.body.startsWith(date(22))).length, 0)
  pass('S-25 TC-DISP-07')
  await api('hr', 'schedule/templates', {
    name: '夜班含休息',
    start: '23:00',
    end: '07:00',
    restStart: '02:00',
    restEnd: '02:30',
  })
  await batch([1, 2, 3], [31], 4)
  await at(31, '23:00')
  await send()
  await send('employee2')
  await send('employee3')
  const jan = '2032-01-01'
  await at(jan, '00:05', 'close')
  eq((await one("select status from rep_monthly_report where month='2031-12'")).status, 'READY')
  await at(jan, '07:00')
  eq((await today()).workDate, date(31))
  await out()
  await dirty()
  eq((await daily(31)).work_minutes, 450)
  await at(jan, '07:01')
  eq((await today('employee3')).workDate, date(31))
  await send('employee3', 'OUT')
  eq((await daily(31, 3)).work_minutes, 451)
  await report()
  await at(jan, '08:59', 'due')
  eq(await errors(31, 2), [])
  for (let i = 0; i < 2; i++) await at(jan, '09:03', 'due')
  await dirty()
  eq(
    (await errors(31, 2)).map((e) => e.missing_direction),
    ['OUT'],
  )
  eq((await api('employee2', 'messages')).filter((x) => x.body.startsWith(date(31))).length, 1)
  eq((await report('employee', '2032-01')).rows, [])
  eq(await errors(31, 3), [])
  await api('employee3', 'attendance/today', undefined, 'GET', 404, 4001)
  pass('S-11 TC-SCH-04 TC-DISP-06 TC-DISP-09 TC-REP-04')
}
