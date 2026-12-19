const { located, sample } = require('../face/fixture.cjs')
const fs = require('node:fs')
const path = require('node:path')
module.exports = async ({
  eq,
  assert,
  api,
  request,
  sql,
  one,
  at,
  put,
  send,
  batch,
  today,
  faceCalls,
  setFace,
  gps,
  wifi,
}) => {
  const raw = located(),
    photoFile = raw.toString('base64')
  const entry = {
    name: '测试照片',
    empNo: 'PHOTO',
    departmentId: 1,
    photoFile,
    photoAction: 'REPLACE',
  }
  const created = await api('hr', 'employees', entry)
  eq([created.photoStatus, created.photoVersion], ['AVAILABLE', 1])
  const original = (await api('admin', 'employees')).find((e) => e.id === 2)
  const save = (body, ...rest) => api('hr', 'employees', { ...original, ...body }, 'POST', ...rest)
  const status = () => api('employee2', 'employees/me/face-consent')
  const consent = (photoVersion, granted, ...rest) =>
    put('employee2', 'employees/me/face-consent', { granted, photoVersion }, ...rest)
  const replace = { photoFile, photoAction: 'REPLACE' }
  eq((await status()).photoStatus, 'NONE')
  await save({ ...replace, photoFile: '' }, 422, 2004)
  await save({ ...replace, photoFile: 'YmFk', name: '不应生效' }, 422, 2004)
  const padded = Buffer.alloc(2000001)
  raw.copy(padded)
  await save({ ...replace, photoFile: padded.toString('base64') }, 413, 2005)
  eq((await one('select name from org_employee where id=2')).name, original.name)
  eq(
    (await save({ ...replace, photoFile: padded.subarray(0, 2000000).toString('base64') }))
      .photoVersion,
    1,
  )
  const get = (who, v = 1, variant = 'preview', ...rest) =>
    api(who, 'employees/2/photo?version=' + v + '&variant=' + variant, undefined, 'GET', ...rest)
  for (const variant of ['thumb', 'preview']) {
    for (const who of ['employee', 'manager']) await get(who, 1, variant, 403, 5001)
    await get('', 1, variant, 401, 1002)
    for (const who of ['employee2', 'admin', 'hr']) {
      const data = await get(who, 1, variant)
      eq(data[0], 255)
      assert(!data.includes(Buffer.from('Exif')))
    }
  }
  await put('hr', 'employees/2/photo', { photoRef: 'obsolete' }, 410, 2008)
  await consent(1, true)
  await save({ photoVersion: 1, phone: '555' })
  eq((await status()).granted, true)
  // 临时占用员工目录名，模拟存储写入失败，仅限测试脚本创建的隔离卷
  const folder = path.join(process.env.MANAGED_PHOTO_STORE, '2')
  assert.match(folder,/attendance_n6_[a-f0-9]{10}/)
  fs.renameSync(folder,folder+'.hold')
  try {
    fs.writeFileSync(folder, 'occupied')
    await save({...replace,photoVersion:1,phone:'666'},503,2006)
  } finally {
    fs.unlinkSync(folder)
    fs.renameSync(folder+'.hold',folder)
  }
  eq((await status()).granted,true)
  eq((await one('select phone from org_employee where id=2')).phone,'555')
  const race = await Promise.all(
    [1, 2].map(() =>
      request('hr', 'employees', { ...original, ...replace, photoVersion: 1 }, 'POST', null),
    ),
  )
  eq(race.map((r) => r.status).sort(), [200, 409])
  eq(race.find((r) => r.status === 409).data.code, 2002)
  eq((await status()).granted, false)
  await get('employee2', 1, 'thumb', 409, 2002)
  await consent(1, true, 409, 2002)
  const oldKey=(await one('select photo_ref from org_employee where id=2')).photo_ref
  const oldDir=path.join(folder,oldKey)
  const hold=path.join(oldDir,'hold')
  fs.writeFileSync(hold,'cleanup test')
  await consent(2, true)
  await save({ photoVersion: 2, photoAction: 'DELETE' })
  eq((await status()).photoStatus, 'NONE')
  await get('hr', 3, 'preview', 404, 2007)
  assert(fs.existsSync(oldDir))
  fs.unlinkSync(hold)
  fs.utimesSync(oldDir,new Date(0),new Date(0))
  await at(23,'17:45','photo-clean')
  assert(!fs.existsSync(oldDir))
  await save({ ...replace, photoVersion: 3 })
  eq((await status()).granted, false)
  const key = (await one('select photo_ref from org_employee where id=2')).photo_ref
  const file = path.join(process.env.MANAGED_PHOTO_STORE, '2', key, 'photo.jpg')
  const bytes = fs.readFileSync(file)
  fs.writeFileSync(file, 'invalid')
  eq((await status()).photoStatus, 'UNAVAILABLE')
  await consent(4, true, 422, 2007)
  fs.writeFileSync(file, bytes)
  await consent(4, true)
  const days = ['2032-01-10', '2032-01-11', '2032-01-12']
  await batch([2], days)
  await at(days[0])
  const capture = (image = raw, extra = {}) => ({
    checkType: 'FACE',
    photoVersion: 4,
    capture: image.toString('base64'),
    ...extra,
  })
  const face = (body, ...rest) => send('employee2', 'IN', body, ...rest)
  const before = faceCalls()
  await face(capture(Buffer.alloc(2000001)),413,2005)
  await face(capture(located(undefined,31.2304+201/111195,121.4737),{lat:gps.lat,lng:gps.lng}),403,4002)
  await face(capture(raw, { photoVersion: 2 }), 403, 4009)
  await face({ ...gps, ...capture(sample()) }, 422, 4011)
  await face(capture(Buffer.from('bad')), 422, 4013)
  for (const mutate of [
    (t) => t.writeUInt32LE(0, 84),
    (t) => t.writeUInt32LE(60, 88),
    (t) => (t[36] = 0),
    (t) => t.writeUInt32LE(91, 80),
  ])
    await face(capture(located(undefined, 31, 121, mutate)), 422, 4012)
  await face({ ...gps, ...capture(located(undefined, -31.2304, -121.4737)) }, 403, 4002)
  eq(faceCalls(), before)
  setFace('0.8499')
  await face(capture(located(undefined,31.2304+199/111195,121.4737)), 403, 4003)
  setFace('0.8501')
  const pair = await Promise.all(
    Array.from({ length: 10 }, () =>
      request('employee2', 'attendance/check-in', { ...capture(), direction: 'IN' }, 'POST', null),
    ),
  )
  eq(pair.filter((r) => r.status === 201).length, 1)
  eq(pair.filter((r) => r.data.code === 4004).length, 9)
  eq(new Set(pair.map((r) => r.data.id)).size, 1)
  eq(faceCalls(), before + 2)
  const record = (await today('employee2')).records[0]
  eq([record.locationSource, record.locationName], ['PHOTO_GPS', '上海办公区'])
  await send('employee2', 'OUT', capture(raw, { earlyOutConfirmed: true }))
  eq((await today('employee2')).records.length, 2)
  setFace('timeout')
  await at(days[1])
  const failed = await face(capture(), 422, 4010)
  const retry = { ...wifi, checkType: 'FACE', photoVersion: 4, fallbackId: failed.data.fallbackId }
  await send('employee2', 'OUT', { ...retry, earlyOutConfirmed: true }, 400, 9001)
  const result = await face(retry)
  eq(
    [result.status, result.checkType, result.locationSource, result.faceScore],
    ['DEGRADED', 'WIFI', 'TRUSTED_WIFI', null],
  )
  await at(days[2])
  await face(retry, 400, 9001)
  const next = await face(capture(), 422, 4010)
  const token = { ...retry, fallbackId: next.data.fallbackId }
  await face({...token,wifiProof:'guest'},403,4008)
  await face(token,400,9001)
  const expired=await face(capture(),422,4010)
  await at(days[2],'09:02')
  await face({...token,fallbackId:expired.data.fallbackId},400,9001)
  const second=await face(capture(),422,4010)
  token.fallbackId=second.data.fallbackId
  await consent(4, false)
  await consent(4, true)
  await face(token, 400, 9001)
  await face({ ...token, fallbackId: 'invalid' }, 400, 9001)
  await at(23, '17:45')
  console.log(
    'PASS private storage, validation, consent, version races, EXIF, threshold, fallback, duplicate submissions',
  )
}
