const { chromium } = require('playwright-core')
module.exports = async ({
  eq,
  assert,
  at,
  batch,
  base,
  pass,
  login,
  today,
  faceCalls,
  setFace,
  one,
  date,
}) => {
  const browser = await chromium.launch({
    executablePath:
      process.env.N6_BROWSER || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
    headless: true,
  })
  try {
    await batch([1, 4, 5, 6], [23, 24])
    await at(23)
    const page = await browser.newPage({
      viewport: { width: 1360, height: 850 },
      timezoneId: 'Asia/Shanghai',
      geolocation: { latitude: 31.2304, longitude: 121.4737 },
    })
    page.setDefaultTimeout(6500)
    const ctx = page.context()
    await ctx.grantPermissions([], { origin: base })
    await page.route('**/*', (route) => {
      const { origin, pathname } = new URL(route.request().url())
      if (origin !== base) return route.abort()
      if (pathname.startsWith('/api/')) return route.continue()
      if (pathname === '/') return route.fulfill({ path: 'frontend/dist/index.html' })
      if (/^\/assets\/[\w.-]+$/.test(pathname))
        return route.fulfill({ path: 'frontend/dist' + pathname })
      return route.abort()
    })
    await page.goto(base)
    const button = (name) => page.getByRole('button', { name, exact: true })
    for (const [who, n] of [
      ['manager', 7],
      ['hr', 9],
      ['admin', 10],
      ['employee', 6],
    ]) {
      await page.locator('input[autocomplete=username]').fill(who)
      await page.locator('input[autocomplete=current-password]').fill(process.env.DEMO_PASSWORD)
      await page.locator('form button.primary').click()
      await button('上班打卡').waitFor()
      eq(await page.locator('h1').innerText(), '今日打卡')
      eq(await page.locator('nav button').count(), n)
      if (who === 'manager') {
        await button('个人设置').click()
        await require('./password-ui.cjs')(page, button)
        pass('TC-PWD-05')
      }
      if (who === 'hr') {
        await button('组织员工').click()
        const row = page.locator('tbody tr').filter({ hasText: 'E003' })
        await row.getByRole('button', { name: '编辑' }).click()
        const picker = page.waitForEvent('filechooser')
        await button('上传照片').click()
        await (
          await picker
        ).setFiles({
          name: 'test.png',
          mimeType: 'image/png',
          buffer: require('../face/fixture.cjs').sample(),
        })
        await button('撤销更改').waitFor()
        if (process.env.N6_UI) await page.screenshot({ path: process.env.N6_UI + '-edit.png' })
        await button('保存').click()
        await row.locator('img').waitFor()
        await row.getByRole('button', { name: '编辑' }).click()
        await button('删除照片').click()
        await page.locator('.el-message-box').getByRole('button', { name: '取消' }).click()
        await page.locator('form .editor img').waitFor()
        await button('删除照片').click()
        await button('确认删除').click()
        await button('撤销更改').click()
        await page.locator('form .editor img').waitFor()
        await page.locator('form').getByRole('button', { name: '取消' }).click()
        await row.locator('img').waitFor()
      }
      if (who === 'employee') {
        await button('个人设置').click()
        await page.locator('main .photo img').waitFor()
        await button('撤回授权').waitFor()
        await button('今日打卡').click()
        await button('上班打卡').waitFor()
      }
      if (who !== 'employee') await button('退出登录').click()
    }
    pass('TC-ID-01')
    await page.setViewportSize({ width: 390, height: 844 })
    const slots = page.locator('.slot')
    assert.match(await slots.nth(0).innerText(), /09:00[\s\S]*迟到宽限 10 分钟/)
    assert.match(await slots.nth(1).innerText(), /18:00[\s\S]*早退阈值 10 分钟/)
    await button('公司 WiFi').click()
    await button('上班打卡').click()
    await button('使用 GPS').click()
    await page.getByText(/未取得定位/).waitFor()
    await ctx.grantPermissions(['geolocation'], { origin: base })
    await button('上班打卡').click()
    await slots
      .first()
      .getByText(/已打卡 09:00/)
      .waitFor()
    pass('TC-CHK-10')
    await at(23, '17:45')
    await button('下班打卡').click()
    await page.getByText(/还有 15 分钟.*本次将记为早退/).waitFor()
    await button('取消').click()
    await button('下班打卡').click()
    await button('确认下班').click()
    await slots
      .last()
      .getByText(/已打卡 17:45/)
      .waitFor()
    await page.reload()
    await slots
      .first()
      .getByText(/已打卡 09:00/)
      .waitFor()
    await slots
      .last()
      .getByText(/已打卡 17:45/)
      .waitFor()
    eq(await page.evaluate(() => document.body.scrollWidth <= innerWidth), true)
    pass('TC-CHK-13')
    await at(24)
    await page.reload()
    const before = faceCalls()
    setFace('timeout')
    await button('人脸核身').click()
    await page.getByText(/拍照前请开启 GPS/).waitFor()
    if (process.env.N6_UI) await page.screenshot({ path: process.env.N6_UI + '-face.png' })
    const simulated=page.waitForEvent('filechooser')
    await button('拍照上班打卡').click()
    await (await simulated).setFiles({name:'valid.png',mimeType:'image/png',buffer:require('../face/fixture.cjs').located()})
    await page.getByAltText('本次打卡照片预览').waitFor()
    await button('取消').click()
    eq(await page.getByAltText('本次打卡照片预览').count(),0)
    await button('GPS 定位').click()
    await button('人脸核身').click()
    const missing = page.waitForEvent('filechooser')
    await button('拍照上班打卡').click()
    await (
      await missing
    ).setFiles({
      name: 'missing.png',
      mimeType: 'image/png',
      buffer: require('../face/fixture.cjs').sample(),
    })
    await button('确认上班打卡').click()
    await page.getByText(/照片中没有位置信息/).waitFor()
    eq(faceCalls(), before)
    const chooser = page.waitForEvent('filechooser')
    await button('拍照上班打卡').click()
    await (
      await chooser
    ).setFiles({
      name: 'test.png',
      mimeType: 'image/png',
      buffer: require('../face/fixture.cjs').located(),
    })
    await button('确认上班打卡').click()
    await button('使用 GPS').click()
    await slots
      .first()
      .getByText(/已打卡 09:00/)
      .waitFor()
    eq(faceCalls(), before + 1)
    eq(
      await one(
        'select requested_type,check_type,status from chk_attendance_record where work_date=? and employee_id=1',
        date(24),
      ),
      { requested_type: 'FACE', check_type: 'GPS', status: 'DEGRADED' },
    )
    await at(23, '17:45')
  } finally {
    await browser.close()
  }
  for (const who of ['employee', 'manager', 'hr', 'admin']) await login(who)
  eq((await today()).records.length, 2)
}
