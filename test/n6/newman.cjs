const newman = require('newman'),
  fs = require('node:fs')
module.exports = async ({ base, at, sql, eq, assert }) => {
  const c = require('../Attendance-Week01.postman_collection.json')
  const list = c.item.flatMap((g) => g.item)
  eq(list.length, 22)
  await at('2031-11-01', '09:12')
  await sql(
    "insert into sched_schedule(employee_id,shift_id,work_date,source,shift_snapshot,end_at_utc) values(1,1,'2031-11-01','BATCH',JSON_OBJECT('name','标准日班','start','09:00','end','18:00','restStart','12:00','restEnd','13:00'),'2031-11-01 10:00:00')",
  )
  // 复用原集合，按权限切换三个身份，在内存中关联主键。
  const order = [
    'employee',
    1,
    2,
    3,
    4,
    'hr',
    8,
    'manager',
    5,
    'employee',
    6,
    7,
    9,
    11,
    12,
    13,
    14,
    'manager',
    10,
    15,
    'hr',
    16,
    17,
    18,
    19,
    20,
    21,
  ]
  const tests = {
    0: 'pm.expect(r.role).to.equal("ROLE");pm.expect(r.token).to.be.a("string")',
    1: 'pm.expect(r.username).to.equal("employee")',
    2: 'pm.expect(Number(r.granted)).to.equal(1)',
    3: 'pm.expect(r.workDate).to.equal("2031-11-01")',
    4: 'pm.expect(r.status).to.equal("VALID")',
    6: 'pm.expect(r[0].toShiftId).to.equal(2);pm.environment.set("assignment_id",r[0].id)',
    7: 'pm.expect(r.every(x=>x.employeeId===1)).to.equal(true)',
    8: 'pm.expect(r.count).to.equal(1)',
    9: 'pm.expect(r.id).to.be.above(0);pm.environment.set("swap_id",r.id)',
    11: 'pm.expect(r[0].body).to.include("迟到");pm.environment.set("message_id",r[0].id)',
    13: 'pm.expect(r[0].type).to.equal("LATE")',
    14: 'pm.expect(r.id).to.be.above(0);pm.environment.set("makeup_id",r.id)',
    16: 'pm.expect(r[0].id).to.equal(1)',
    20: 'pm.expect(r.status).to.equal("READY");pm.expect(r.rows.length).to.equal(1)',
  }
  let role
  const items = order.map((x) => {
    const i = typeof x === 'string' ? 0 : x,
      item = structuredClone(list[i])
    if (i === 0) {
      role = { employee: 'EMPLOYEE', hr: 'HR_ADMIN', manager: 'SUPERVISOR' }[x]
      item.request.body.raw = item.request.body.raw.replace('{{username}}', x)
    }
    if (i === 9)
      item.request.body.raw = item.request.body.raw.replace(
        '"assignmentId": 1',
        '"assignmentId": {{assignment_id}}',
      )
    const check = tests[i]
      ? 'const r=pm.response.json();pm.expect(r.code).to.equal(undefined);' +
        tests[i].replace('ROLE', role)
      : i === 21
        ? 'pm.expect(pm.response.headers.get("Content-Type")).to.include("spreadsheetml")'
        : 'pm.expect(pm.response.text()).to.equal("")'
    item.event[0].script.exec.push(
      'pm.test("状态、角色和响应契约",()=>{pm.response.to.have.status(' +
        (i === 4 ? 201 : 200) +
        ');' +
        check +
        '})',
    )
    return item
  })
  const env = {
    base_url: base,
    password: process.env.DEMO_PASSWORD,
    month: '2031-11',
    work_date: '2031-11-01',
    swap_date: '2031-11-02',
    employee_id: '1',
    group_id: '2',
  }
  const summary = await new Promise((resolve, reject) =>
    newman.run(
      {
        collection: { ...c, item: items },
        environment: {
          values: Object.entries(env).map(([key, value]) => ({ key, value, enabled: true })),
        },
        reporters: [],
      },
      (e, s) => (e ? reject(e) : resolve(s)),
    ),
  )
  const results = summary.run.executions.map(({ item, response, assertions }) => ({
    name: item.name,
    method: item.request.method,
    path: item.request.url.getPath(),
    http: response?.code,
    ms: response?.responseTime,
    checks: assertions?.length,
    failed: assertions?.filter((a) => a.error).length,
  }))
  // 只导出白名单字段，原始 Newman 结果包含本机口令和会话。
  fs.writeFileSync(
    'test/n6/newman-results.json',
    JSON.stringify({ requests: results, failures: summary.run.failures.length }, null, 2) + '\n',
  )
  for (const f of summary.run.failures) console.error(f.source.name, f.error.test, f.error.name)
  eq(summary.run.failures.length, 0)
  eq(results.length, order.length)
  assert(results.every((r) => r.checks >= 2))
  await sql('update org_employee set attendance_group_id=null where id=1')
  await sql('update org_face_consent set revoked_at=utc_timestamp() where employee_id=1')
  console.log('PASS Newman 22 endpoints')
}
