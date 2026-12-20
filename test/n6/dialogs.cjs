// 使用验收宿主的临时数据库，避免在日常演示库中创建测试记录
const { chromium } = require('playwright-core')
module.exports = async ({ base, at, login, eq, assert, send, one, pass }) => {
  const browser = await chromium.launch({
    executablePath: process.env.N6_BROWSER || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  })
  const desktop = { width: 1360, height: 850 }
  const page = await browser.newPage({ viewport: desktop, timezoneId: 'Asia/Shanghai' })
  page.setDefaultTimeout(6500)
  const dialog = page.getByRole('dialog')
  const button = (name, parent = page) => parent.getByRole('button', { name, exact: true })
  const field = (name) => dialog.getByLabel(name, { exact: true })
  const click = async (name, parent) => button(name, parent).click()
  const closed = () => dialog.waitFor({ state: 'hidden' })
  const open = async (name, title = name, parent) => {
    await click(name, parent)
    await page.getByRole('dialog', { name: title, exact: true }).waitFor()
    eq(await page.locator('main form').count(), 0)
  }
  const save = async (name = '保存') => {
    await click(name, dialog)
    await closed()
  }
  const signIn = async (who) => {
    const session = await login(who)
    await page.evaluate(s => sessionStorage.setItem('attendance', JSON.stringify(s)), session)
    await page.reload()
    await page.getByRole('heading', { name: '今日打卡' }).waitFor()
  }
  const screenshot = async (name) => {
    if (process.env.N6_UI) {
      await page.screenshot({ path: process.env.N6_UI + '-' + name + '.png', animations: 'disabled' })
    }
  }
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  try {
    await at(26)
    await page.clock.setFixedTime(new Date('2031-12-26T09:00:00+08:00'))
    await page.route('**/*', route => {
      const { origin, pathname } = new URL(route.request().url())
      if (origin !== base) return route.abort()
      if (pathname.startsWith('/api/')) return route.continue()
      if (pathname === '/') return route.fulfill({ path: 'frontend/dist/index.html' })
      if (/^\/assets\/[\w.-]+$/.test(pathname)) return route.fulfill({ path: 'frontend/dist' + pathname })
      return route.abort()
    })
    await page.goto(base)
    await signIn('admin')
    await click('组织员工')
    const employee = page.locator('tbody tr').filter({ hasText: 'E001' })
    await employee.waitFor()
    await open('编辑', '编辑员工', employee)
    eq(await field('姓名').inputValue(), '林知夏')
    await field('姓名').fill('未保存')
    await page.mouse.click(3, 3)
    eq(await field('姓名').inputValue(), '未保存')
    await page.keyboard.press('Shift+Tab')
    assert(await dialog.evaluate(el => el.contains(document.activeElement)))
    await page.keyboard.press('Escape')
    await closed()
    assert(await button('编辑', employee).evaluate(el => el === document.activeElement))
    await open('新增员工')
    eq(await field('姓名').inputValue(), '')
    await page.setViewportSize({ width: 360, height: 640 })
    await field('姓名').fill('弹窗验收')
    await field('工号').fill('E001')
    await click('保存', dialog)
    await dialog.getByRole('alert').waitFor()
    eq(await field('姓名').inputValue(), '弹窗验收')
    assert(await page.locator('.dialog-fields').evaluate(el => el.scrollWidth <= el.clientWidth))
    assert(await page.locator('.dialog-scroll').evaluate(el =>
      el.scrollHeight > el.clientHeight && el.getBoundingClientRect().bottom <=
      document.querySelector('.dialog-actions').getBoundingClientRect().top + 1))
    assert(await button('保存', dialog).evaluate(el => el.getBoundingClientRect().bottom <= innerHeight))
    await field('工号').fill('DLG001')
    await screenshot('mobile')
    await save()
    await page.setViewportSize(desktop)
    await page.getByText('DLG001').waitFor()
    await click('部门')
    await open('新增部门')
    await field('部门名称').fill('弹窗验收部')
    let posts = 0
    page.on('request', r => {
      if (r.method() === 'POST' && r.url().endsWith('/departments')) posts++
    })
    await dialog.locator('form').evaluate(f => { f.requestSubmit(); f.requestSubmit() })
    await closed()
    eq(posts, 1)
    await open('编辑', '编辑部门', page.locator('.item').filter({ hasText: '弹窗验收部' }))
    eq(await field('部门名称').inputValue(), '弹窗验收部')
    await click('关闭', dialog)
    await click('账号权限')
    await open('新增账号')
    await field('初始密码').waitFor()
    await click('取消', dialog)
    await open('编辑', '编辑账号', page.locator('.item').first())
    eq(await field('初始密码').count(), 0)
    await click('取消', dialog)
    pass('DLG-01 DLG-05')

    await click('考勤设置')
    await button('编辑办公点').waitFor()
    for (const [entity, label] of [['考勤组', '保存考勤组'], ['班次', '保存模板']]) {
      await open('新增' + entity)
      const name = '弹窗验收' + entity
      await field('名称').fill(name)
      await save(label)
      await open('编辑', '编辑' + entity, page.locator('.item').filter({ hasText: name }))
      eq(await field('名称').inputValue(), name)
      await screenshot(entity === '考勤组' ? 'group' : 'shift')
      await save(label)
    }
    await open('编辑办公点')
    const office = await field('办公点').inputValue()
    await field('办公点').fill('临时位置')
    await click('取消', dialog)
    await open('编辑办公点')
    eq(await field('办公点').inputValue(), office)
    await save('更新办公点')
    pass('DLG-02')

    await click('排班日历')
    await open('批量排班')
    eq(await field('排班截止日').inputValue(), '2031-12-26')
    await click('保存排班', dialog)
    await dialog.getByText('请先选择员工').waitFor()
    await field('林知夏').check()
    await dialog.getByRole('combobox', { name: '班次' }).selectOption('1')
    await save('保存排班')
    for (const mode of ['指定调班目标', '撤销指定', '指定调班目标']) {
      await open(mode)
      assert(!(await field('林知夏').isChecked()))
      await field('林知夏').check()
      await dialog.getByRole('combobox', { name: '班次' }).selectOption('2')
      await save(mode === '撤销指定' ? '确认撤销' : '确认指定')
    }
    await signIn('employee')
    await click('排班日历')
    eq(await button('批量排班').count(), 0)
    await open('申请调班')
    await field('申请原因').fill('临时调班验收')
    await save('提交申请')
    eq((await one("select count(*) n from sched_shift_swap_request where reason='临时调班验收'")).n, 1)
    pass('DLG-03')
    await at(26, '09:12')
    await send()
    await at(26, '18:00', 'scan')
    await click('异常与补卡')
    await page.getByLabel('异常类型').selectOption('LATE')
    const row = page.locator('.item').filter({ hasText: '2031-12-26' }).filter({ hasText: '迟到' })
    await open('申请补卡', '申请补卡', row)
    eq(await field('补录时间').inputValue(), '09:00')
    assert(await dialog.getByRole('combobox', { name: '方向' }).isDisabled())
    await field('原因').fill('签到记录已核实')
    await screenshot('makeup')
    await save('提交申请')
    await row.getByText('审批中').waitFor()
    eq(await page.getByLabel('异常类型').inputValue(), 'LATE')
    await page.getByText(/签到记录已核实/).waitFor()
    eq(errors, [])
    pass('DLG-04')
  } catch (e) {
    await screenshot('failure')
    console.error(await dialog.locator('[role=alert]').allTextContents(), errors)
    throw e
  } finally {
    await browser.close()
    await at(23, '17:45')
    for (const who of ['employee', 'admin']) await login(who)
  }
}
