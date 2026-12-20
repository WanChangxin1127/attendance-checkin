const newman = require('newman'),
  fs = require('node:fs')
module.exports = async ({ base, at, sql, eq, assert }) => {
  const c = require('../Attendance-Week01.postman_collection.json')
  const list = c.item.flatMap((g) => g.item)
  const byName = new Map(list.map((item) => [item.name, item]))
  const { sample, located } = require('../face/fixture.cjs')
  await at('2031-11-01', '09:12')
  await sql(
    "insert into sched_schedule(employee_id,shift_id,work_date,source,shift_snapshot,end_at_utc) values(1,1,'2031-11-01','BATCH',JSON_OBJECT('name','标准日班','start','09:00','end','18:00','restStart','12:00','restEnd','13:00'),'2031-11-01 10:00:00')",
  )
  // 复用原集合，按权限切换三个身份，在内存中关联主键。
  const order = [
    'employee',
    '当前用户',
    '本人照片授权',
    '今日班次',
    '上班打卡',
    'hr',
    '批量排班',
    'manager',
    '指定调班目标',
    'employee',
    '调班候选',
    '排班日历',
    '调班申请',
    '站内消息',
    '标记已读',
    '异常列表',
    '补卡申请',
    'manager',
    '审批调班',
    '审批补卡',
    'hr',
    '考勤组',
    '新增考勤组',
    '修改考勤组',
    '员工换组',
    '查询月报',
    '导出月报',
    '员工列表',
    '保存员工',
    '照片预览',
    '旧照片引用已停用',
    'employee',
    '当前照片状态',
    '现场照缺定位',
    '现场照定位核身',
    '修改本人密码',
  ]
  const tests = {
    登录: 'pm.expect(r.role).to.equal("ROLE");pm.expect(r.token).to.be.a("string")',
    当前用户: 'pm.expect(r.username).to.equal("employee")',
    本人照片授权: 'pm.expect(Number(r.granted)).to.equal(1)',
    今日班次: 'pm.expect(r.workDate).to.equal("2031-11-01")',
    上班打卡: 'pm.expect(r.status).to.equal("VALID")',
    调班候选: 'pm.expect(r[0].toShiftId).to.equal(2);pm.environment.set("assignment_id",r[0].id)',
    排班日历: 'pm.expect(r.every(x=>x.employeeId===1)).to.equal(true)',
    批量排班: 'pm.expect(r.count).to.equal(1)',
    调班申请: 'pm.expect(r.id).to.be.above(0);pm.environment.set("swap_id",r.id)',
    站内消息: 'pm.expect(r[0].body).to.include("迟到");pm.environment.set("message_id",r[0].id)',
    异常列表: 'pm.expect(r[0].type).to.equal("LATE")',
    补卡申请: 'pm.expect(r.id).to.be.above(0);pm.environment.set("makeup_id",r.id)',
    考勤组: 'pm.expect(r[0].id).to.equal(1)',
    查询月报: 'pm.expect(r.status).to.equal("READY");pm.expect(r.rows.length).to.equal(1)',
  }
  const extras = {
    员工列表: 'pm.expect(pm.response.json()).to.be.an("array")',
    保存员工: 'pm.expect(pm.response.json().photoVersion).to.equal(1)',
    照片预览:
      'pm.expect(pm.response.headers.get("Content-Type")).to.include("image/jpeg");pm.expect(pm.response.headers.get("Cache-Control")).to.include("no-store")',
    旧照片引用已停用: 'pm.expect(pm.response.json().code).to.equal(2008)',
    当前照片状态: 'pm.expect(pm.response.json().photoStatus).to.equal("AVAILABLE")',
    现场照缺定位: 'pm.expect(pm.response.json().code).to.equal(4011)',
    现场照定位核身: 'pm.expect(pm.response.json().locationSource).to.equal("PHOTO_GPS")',
  }
  let role
  const items = order.map((x) => {
    const i = ['hr', 'manager', 'employee'].includes(x) ? '登录' : x,
      item = structuredClone(byName.get(i))
    if (i === '登录') {
      role = { employee: 'EMPLOYEE', hr: 'HR_ADMIN', manager: 'SUPERVISOR' }[x]
      item.request.body.raw = item.request.body.raw.replace('{{username}}', x)
    }
    if (i === '调班申请')
      item.request.body.raw = item.request.body.raw.replace(
        '"assignmentId": 1',
        '"assignmentId": {{assignment_id}}',
      )
    const check =
      extras[i] ||
      (tests[i]
        ? 'const r=pm.response.json();pm.expect(r.code).to.equal(undefined);' +
          tests[i].replace('ROLE', role)
        : i === '导出月报'
          ? 'pm.expect(pm.response.headers.get("Content-Type")).to.include("spreadsheetml")'
          : 'pm.expect(pm.response.text()).to.equal("")')
    item.event[0].script.exec.push(
      'pm.test("状态、角色和响应契约",()=>{pm.response.to.have.status(' +
        ({ 修改本人密码: 204, 上班打卡: 201, 旧照片引用已停用: 410, 现场照缺定位: 422, 现场照定位核身: 201 }[i] ||
          200) +
        ');' +
        check +
        '})',
    )
    return item
  })
  const env = {
    base_url: base,
    profile_image: sample().toString('base64'),
    located_image: located().toString('base64'),
    password: process.env.DEMO_PASSWORD,
    new_password: require('node:crypto').randomUUID(),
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
  const login = await fetch(base + '/api/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'employee', password: env.new_password }),
  })
  eq(login.status, 200)
  const restored = await fetch(base + '/api/auth/password', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + (await login.json()).token },
    body: JSON.stringify({ currentPassword: env.new_password, newPassword: env.password }),
  })
  eq(restored.status, 204)
  await sql('update org_employee set attendance_group_id=null where id=1')
  await sql('update org_face_consent set revoked_at=utc_timestamp() where employee_id=1')
  console.log('PASS Newman 27 endpoints + retired PUT')
}
