const Zip = require('adm-zip')
function sheet(bytes, assert) {
  const zip = new Zip(bytes)
  const xml = zip.readAsText('xl/worksheets/sheet1.xml').replace(/(<\/?)x:/g, '$1')
  for (const label of [
    '工号',
    '姓名',
    '部门',
    '出勤天数',
    '工时（分钟）',
    '迟到次数',
    '早退次数',
    '缺卡次数',
    '旷工天数',
    '异常总数',
  ])
    assert(xml.includes(label))
  assert(!/<f[\s>]/.test(xml))
  assert(xml.includes('E2"'))
  const rows = xml.match(/<row\b/g).length - 1
  const nums = xml.match(/<c r="[D-J]\d+"[^>]*t="n"[^>]*><v>\d+(?:\.\d+)?<\/v>/g) || []
  assert.equal(nums.length, rows * 7)
  return rows
}
module.exports = async ({ sql, one, eq, assert, pass, api, errors, report, dirty }) => {
  const url = 'report/monthly',
    m = '?month=2031-12',
    xlsx = url + '/export' + m
  const r = await report()
  const row = r.rows.find((x) => x.id === 1)
  const daily = await one(
    "select sum(work_days) days,sum(work_minutes) mins from disp_daily_statistics where employee_id=1 and work_date between '2031-12-01' and '2031-12-31'",
  )
  const count = await one(
    "select count(*) n from disp_attendance_exception where employee_id=1 and handled=0 and work_date between '2031-12-01' and '2031-12-31'",
  )
  eq([row.workDays, row.workMinutes, row.exceptionCount], [+daily.days, +daily.mins, count.n])
  await api('manager', url + m + '&deptId=0', undefined, 'GET', 403, 6001)
  pass('S-17 TC-REP-01 TC-REP-02')
  await api('hr', 'attendance/exceptions/' + (await errors(19))[0].id + '/waive', {}, 'PUT')
  await dirty()
  await sql('rename table rep_report_detail to n6_offline_detail')
  try {
    await api('hr', xlsx, undefined, 'GET', 503, 6007)
    await dirty()
  } finally {
    await sql('rename table n6_offline_detail to rep_report_detail')
  }
  eq(sheet(await api('hr', xlsx), assert), r.rows.length)
  eq((await report()).rows.find((x) => x.id === 1).exceptionCount, count.n - 1)
  pass('S-28 TC-REP-06')
  await api('admin', 'users', { id: 3, employeeId: 3, role: 'SUPERVISOR', status: 'ACTIVE' })
  await api('hr', 'employees', {
    id: 1,
    empNo: 'E001',
    name: '林知夏',
    departmentId: 2,
    status: 'ACTIVE',
  })
  await dirty()
  await api('manager', xlsx, undefined, 'GET', 403, 6001)
  assert(!(await report('manager')).rows.some((x) => x.id === 1))
  const { token } = await api('', 'auth/login', {
    username: 'employee3',
    password: process.env.DEMO_PASSWORD,
  })
  const moved = await fetch(process.env.N6_BASE + '/api/' + url + m, {
    headers: { Authorization: 'Bearer ' + token },
  }).then((r) => r.json())
  const newRow = moved.rows.find((x) => x.id === 1)
  eq([newRow.department, newRow.workMinutes], ['人力资源部', +daily.mins])
  eq(sheet(await api('hr', xlsx), assert), r.rows.length)
  pass('TC-REP-05 TC-REP-07')
}
module.exports.sheet = sheet
