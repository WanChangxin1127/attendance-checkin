module.exports = async ({
  one,
  eq,
  assert,
  pass,
  at,
  api,
  put,
  batch,
  gps,
  wifi,
  send,
  today,
  errors,
  date,
  faceCalls,
  setFace,
}) => {
  const emp = 'employee'
  await at(3)
  await send(emp, 'IN', gps, 404, 4001)
  await batch([1], [3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14])
  const fence = (m) => ({ ...gps, lat: gps.lat + m / 111195 })
  eq((await send(emp, 'IN', fence(201), 403, 4002)).data.status, 'REJECTED')
  const first = await send(emp, 'IN', fence(199))
  eq(first.status, 'VALID')
  await at(3, '09:03')
  eq((await send(emp, 'IN', gps, 200)).id, first.id)
  const dup = await send(emp, 'IN', wifi, 409, 4005)
  eq(dup.data.originalCheckTime, first.checkTime)
  const view = await today()
  eq([view.workDate, view.records.length, view.records[0].id], [date(3), 1, first.id])
  eq((await at(3, '09:03')).filter((x) => x.workDate === date(3)).length, 1)
  await send(emp, 'OUT', gps, 409, 4006)
  eq((await today()).records.length, 1)
  const out = await send(emp, 'OUT', { ...gps, earlyOutConfirmed: true })
  eq((await send(emp, 'OUT', wifi, 409, 4005)).data.originalCheckTime, out.checkTime)
  eq((await today()).records.length, 2)
  pass(
    'S-02 S-04 S-07 S-21 S-22 TC-CHK-01 TC-CHK-03 TC-CHK-04 TC-CHK-05 TC-CHK-06 TC-CHK-08 TC-CHK-11',
  )
  await at(4, '09:03:30')
  const id = (await send()).id
  await at(4, '09:08:29')
  eq((await send(emp, 'IN', gps, 200)).id, id)
  await at(4, '09:08:30')
  await send(emp, 'IN', gps, 409, 4005)
  pass('TC-CHK-12')
  for (const [d, m] of [
    [5, 10],
    [6, 15],
  ]) {
    await at(d, '17:' + String(60 - m))
    const warn = await send(emp, 'OUT', gps, 409, 4006)
    eq([warn.data.minutes, warn.data.early, (await today()).records.length], [m, m === 15, 0])
    await send(emp, 'OUT', { ...gps, earlyOutConfirmed: true })
    eq(
      (await errors(d)).map((e) => e.detail),
      m === 15 ? ['早退 15 分钟'] : [],
    )
  }
  pass('S-09 TC-CHK-07')
  const consent = (photoVersion, granted, ...rest) =>
    put(emp, 'employees/me/face-consent', { granted, photoVersion }, ...rest)
  const { located, sample } = require('../face/fixture.cjs')
  const baseline = faceCalls()
  let version = 1
  const face = (value, ...rest) => {
    setFace(value)
    return send(
      emp,
      'IN',
      { checkType: 'FACE', photoVersion: version, capture: located().toString('base64') },
      ...rest,
    )
  }
  await at(7)
  await face('0.90', 403, 4009)
  eq(faceCalls() - baseline, 0)
  await consent(1, true)
  await face('spoof', 403, 4003)
  assert.match((await face('0.80', 403, 4003)).message, /相似度低于/)
  eq((await face('0.90')).status, 'VALID')
  const row = await one(
    'select * from chk_attendance_record where employee_id=1 and work_date=?',
    date(7),
  )
  eq(Number(row.face_score), 0.9)
  assert(!('capture' in row || 'photo_ref' in row))
  await at(8)
  await consent(1, false)
  await face('0.90', 403, 4009)
  eq(faceCalls() - baseline, 3)
  await send()
  await at(9)
  await consent(1, true)
  const employee = (await api('hr', 'employees')).find((e) => e.id === 1)
  await api('hr', 'employees', {
    ...employee,
    photoAction: 'REPLACE',
    photoFile: sample().toString('base64'),
  })
  version = 2
  await consent(1, true, 409, 2002)
  await face('0.90', 403, 4009)
  eq(faceCalls() - baseline, 3)
  await consent(2, true)
  eq((await face('0.85')).status, 'VALID')
  pass('S-03 S-05 S-23 TC-ORG-05 TC-ORG-06 TC-CHK-02')
  await at(10)
  const retry = { ...gps, checkType: 'FACE', photoVersion: version }
  await send(emp, 'IN', { ...retry, fallbackId: 'invalid' }, 400, 9001)
  await send(
    emp,
    'IN',
    { ...retry, capture: located(undefined, fence(201).lat).toString('base64') },
    403,
    4002,
  )
  const denied = await face('timeout', 422, 4010)
  await send(emp, 'IN', { checkType: 'FACE', photoVersion: version, fallbackId: denied.data.fallbackId, wifiProof: 'guest' }, 403, 4008)
  const fault = await face('timeout', 422, 4010)
  const fallback = await send(emp, 'IN', { ...retry, fallbackId: fault.data.fallbackId })
  eq([fallback.status, fallback.checkType], ['DEGRADED', 'GPS'])
  pass('S-06')
  await at(11)
  await send(emp, 'IN', { checkType: 'WIFI', ssid: 'Office' }, 422, 4007)
  await send(emp, 'IN', { ...wifi, wifiProof: 'guest' }, 403, 4008)
  await send(emp, 'IN', { ...wifi, wifiProof: 'invalid' }, 422, 4007)
  await send(emp, 'IN', fence(201), 403, 4002)
  await send()
  await at(12)
  eq((await send(emp, 'IN', wifi)).checkType, 'WIFI')
  pass('S-24')
}
