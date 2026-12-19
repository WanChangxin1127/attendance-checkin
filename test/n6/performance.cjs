const { sheet } = require('./report.cjs')
module.exports = async ({
  eq,
  assert,
  at,
  api,
  sql,
  one,
  pass,
  batch,
  request,
  gps,
  wifi,
  today,
  date,
  metrics,
  disconnect,
}) => {
  const limit = (key, ms, max) => {
    metrics[key] = Number(ms.toFixed(1))
    console.error(key, metrics[key])
    assert(ms < max, key + ' >= ' + max)
  }
  async function p95(key, count, fn, max) {
    const t = []
    for (let i = 0; i < count; i++) t.push((await fn(i)).ms)
    t.sort((a, b) => a - b)
    limit(key, t[Math.ceil(count * 0.95) - 1], max)
  }
  await p95(
    'loginP95',
    20,
    () => request('', 'auth/login', { username: 'employee2', password: process.env.DEMO_PASSWORD }),
    300,
  )
  await p95('todayP95', 30, () => request('employee', 'attendance/today'), 100)
  await p95('exceptionsP95', 30, () => request('hr', 'attendance/exceptions?month=2031-12'), 500)
  const days = Array.from({ length: 100 }, (_, i) =>
    new Date(Date.UTC(2032, 4, i + 1)).toISOString().slice(0, 10),
  )
  for (let i = 0; i < days.length; i += 25) await batch([1], days.slice(i, i + 25))
  await p95(
    'punchP95',
    100,
    async (i) => {
      await at(days[i])
      return request('employee', 'attendance/check-in', { ...gps, direction: 'IN' }, 'POST', 201)
    },
    500,
  )
  const seed = async (from, to) => {
    for (let i = from; i < to; i += 500) {
      const data = Array.from({ length: 500 }, (_, j) => [
        i + j,
        'T' + (i + j),
        '测试员工' + (i + j),
        1,
        '2025-01-01',
      ])
      await sql('insert into org_employee(id,emp_no,name,department_id,entry_date) values ?', data)
    }
  }
  await seed(1000, 2000)
  await p95('directoryP95', 100, () => request('hr', 'employees'), 300)
  for (let i = 0; i < 2; i++) {
    const ids = Array.from({ length: 500 }, (_, j) => 1000 + i * 500 + j)
    const t = performance.now()
    const result = await batch(ids, ['2032-03-01'])
    limit('batch500Run' + (i + 1), performance.now() - t, 2000)
    eq(result.count, 500)
  }
  eq((await api('hr', 'schedule/calendar?month=2032-03')).length, 1000)
  pass('TC-SCH-01')
  const start = performance.now()
  await at('2032-03-01', '18:00', 'scan')
  limit('scan1000', performance.now() - start, 30000)
  eq(
    (await one("select count(*) n from disp_daily_statistics where work_date='2032-03-01'")).n,
    1000,
  )
  const report = await request('hr', 'report/monthly?month=2032-03')
  eq(report.data.rows.length, 1000)
  limit('report1000', report.ms, 10000)
  await seed(2000, 11000)
  await sql(
    "insert into disp_daily_statistics(employee_id,work_date,result,work_minutes,work_days,rule_snapshot) select id,'2032-04-01','NORMAL',480,1,json_object() from org_employee where id between 1000 and 10999",
  )
  await p95(
    'export10000P95',
    20,
    async () => {
      const r = await request('hr', 'report/monthly/export?month=2032-04')
      eq(sheet(r.data, assert), 10000)
      return r
    },
    3000,
  )
  pass('TC-REP-03 S-18')
  // 只中止当前测试创建的子进程，不操作开发环境的 Redis。
  for (const d of [13, 14]) {
    if (d === 14) await disconnect()
    await at(d)
    const pair = await Promise.all(
      [gps, wifi].map((v) =>
        request('employee', 'attendance/check-in', { direction: 'IN', ...v }, 'POST', null),
      ),
    )
    pair.sort((a, b) => a.status - b.status)
    eq(
      pair.map((r) => r.status),
      [201, 409],
    )
    eq(pair[1].data.code, 4005)
    eq(pair[0].data.checkTime, pair[1].data.data.originalCheckTime)
    const view = await today()
    eq(view.records.length, 1)
    eq(Date.parse(view.records[0].checkTime), Date.parse(pair[0].data.checkTime))
    eq((await at(d)).filter((x) => x.workDate === date(d)).length, 1)
    eq(
      (
        await one(
          'select count(*) n from chk_attendance_record where employee_id=1 and work_date=?',
          date(d),
        )
      ).n,
      1,
    )
  }
  pass('TC-CHK-09')
}
