// 仅用于独立合成样本库，调用前确保当天尚无有效上班卡
import fixtures from './fixture.cjs'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
const { BASE_URL: base, DEMO_PASSWORD: password, PHOTO_STORE: photos, FACE_TEST } = process.env
assert.match(base, /^http:\/\/127\.0\.0\.1:\d+$/)
assert.equal(FACE_TEST, 'synthetic')
const health = await fetch(base + '/actuator/health').then(r => r.json())
let token = ''
async function call(path, data, status = 200, method = 'POST') {
  const r = await fetch(base + '/api/' + path, {
    method, headers: { 'Content-Type':'application/json', Authorization:'Bearer ' + token },
    body: data && JSON.stringify(data)
  })
  const json = await r.json()
  assert.equal(r.status, status, path + ' ' + r.status + ' code=' + json.code)
  return json
}
token = (await call('auth/login', {username:'employee',password})).token
const face = (file,status) => call('attendance/check-in',{
  direction:process.argv.includes('--fallback')?'OUT':'IN',earlyOutConfirmed:true,checkType:'FACE',photoVersion:1,capture:fixtures.located(readFileSync(join(photos,file))).toString('base64')
},status)
const consent = granted=>call('employees/me/face-consent',{photoVersion:1,granted},200,'PUT')
if (process.argv.includes('--disabled')) {
  assert.equal(health.face,'disabled')
  assert.equal((await call('employees/me/face-consent',null,200,'GET')).photoStatus,'AVAILABLE')
  assert.equal((await call('attendance/check-in',{direction:'OUT',checkType:'FACE',earlyOutConfirmed:true,photoVersion:1},422)).code,4014)
  token=(await call('auth/login',{username:'hr',password})).token
  const employee=(await call('employees',null,200,'GET')).find(e=>e.id===3)
  const data=await call('employees',{...employee,photoAction:'REPLACE',photoFile:readFileSync(join(photos,'1/demo-sample.img')).toString('base64')})
  assert.equal(data.photoStatus,'AVAILABLE')
  console.log('PASS disabled face, legacy read and managed upload')
} else if (process.argv.includes('--fallback')) {
  assert.equal(health.face,'unavailable')
  await consent(true)
  const failure=await face('capture.jpg',422)
  assert.equal(failure.code,4010)
  const fallbackId=failure.data.fallbackId
  const rejected=await call('attendance/check-in',{direction:'OUT',earlyOutConfirmed:true,checkType:'FACE',photoVersion:1,fallbackId,lat:0,lng:0},403)
  assert.equal(rejected.code,4002)
  console.log('PASS model unavailable, fallback checked fence')
} else if (process.argv.includes('--persist')) {
  const today=await call('attendance/today',null,200,'GET')
  assert.equal(today.records.length,1)
  assert.equal(today.records[0].checkType,'FACE')
  assert(today.records[0].faceScore>=0.85)
  console.log('PASS restored login, schedule and punch',today.records[0].id)
  token=(await call('auth/login',{username:'employee2',password})).token
  assert.equal((await call('employees/me/face-consent',null,200,'GET')).photoStatus,'AVAILABLE')
  const image=await fetch(base+'/api/employees/2/photo?version=1&variant=preview',{headers:{Authorization:'Bearer '+token}})
  assert.equal(image.status,200)
  assert((await image.arrayBuffer()).byteLength>0)
  console.log('PASS managed photo persistence')
} else {
  assert.equal(health.face,'ready')
  await consent(false)
  assert.equal((await face('capture.jpg',403)).code,4009)
  await consent(true)
  assert.equal((await face('1/demo-sample.img',403)).code,4003)
  const different=await face('different.jpg',403)
  assert.equal(different.code,4003)
  console.log('Different sample rejected',different.data.reason || 'anti-spoof')
  const success=await face('capture.jpg',201)
  assert.equal(success.status,'VALID')
  assert.equal(success.locationSource,'PHOTO_GPS')
  const today=await call('attendance/today',null,200,'GET')
  assert.equal(today.records[0].id,success.id)
  assert(today.records[0].faceScore>=0.85)
  console.log('PASS consent, replay, different, genuine',today.records[0].faceScore)
  token=(await call('auth/login',{username:'hr',password})).token
  const staff=await call('employees',null,200,'GET')
  const record=staff.find(e=>e.id===2)
  await call('employees',{...record,photoAction:'REPLACE',photoFile:readFileSync(join(photos,'1/demo-sample.img')).toString('base64')})
  token=(await call('auth/login',{username:'employee2',password})).token
  await consent(true)
  const managed=await face('capture.jpg',201)
  assert.equal(managed.locationSource,'PHOTO_GPS')
  assert(managed.faceScore>=0.85)
  console.log('PASS managed photo verification',managed.faceScore)
}
