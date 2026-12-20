// 沿用隔离库中已登录的账号及 12 日上班卡，下班方向验证即时变更
const fs = require('node:fs')
const newman = require('newman')
module.exports = async ({ base, tokens, one, api, eq, assert, request, send, wifi }) => {
  const path = 'settings/wifi'
  const list = () => api('hr', path)
  const create = (ssid, enabled = true, status = 201, code) =>
    api('hr', path, { ssid, enabled }, 'POST', status, code)
  const change = (n, patch, status = 204, code) =>
    api('admin', path + '/' + n.id, { ...n, ...patch }, 'PUT', status, code)
  const remove = (n, last = false, status = 204, code) =>
    api('hr', path + '/' + n.id + '?version=' + n.version + '&confirmLast=' + last, undefined, 'DELETE', status, code)
  const first = async () => (await list()).networks[0]
  const reject = (status = 403, code = 4008, wifiProof = 'trusted') =>
    send('employee', 'OUT', { ...wifi, wifiProof, earlyOutConfirmed: true }, status, code)
  const original = await first()
  eq(original.ssid, 'Office')
  eq(Object.keys(await list()).sort(), ['networks', 'providerConfigured'])
  eq((await list()).providerConfigured, true)
  await api('', path, undefined, 'GET', 401, 1002)
  for (const who of ['employee', 'manager']) {
    await api(who, path, undefined, 'GET', 403, 5001)
    await api(who, path, original, 'POST', 403, 5004)
    await api(who, path + '/' + original.id, original, 'PUT', 403, 5004)
    await api(who, path + '/' + original.id + '?version=1', undefined, 'DELETE', 403, 5004)
  }
  const summary = await new Promise((resolve, reject) => newman.run({
    collection: require('../Wifi.postman_collection.json'),
    environment: { values: [{key:'base', value:base}, {key:'token', value:tokens.hr}] },
    reporters: [],
  }, (e,s) => e ? reject(e) : resolve(s)))
  const results = summary.run.executions.map(({item, response}) => [item.name, response?.code])
  eq(summary.run.failures.length, 0)
  eq(results.map(r=>r[1]), [200,201,204,204])
  fs.writeFileSync('test/n6/wifi-results.json', JSON.stringify({results,failures:0},null,2)+'\n')
  console.log('PASS W02 roles and Newman WiFi CRUD')
  for (const s of [' ', ' x', 'x ', 'x\ty', 'x'.repeat(65), 42])
    await create(s, true, 422, 4015)
  await create('Office', true, 409, 4016)
  const long = '中 ' + '网'.repeat(62)
  const {id} = await create(long, false)
  await create(long, true, 409, 4016)
  await remove({id, version:1})
  const edits = await Promise.all(['hr','admin'].map(who =>
    request(who, path + '/' + original.id, {...original,ssid:'office'}, 'PUT', null)))
  eq(edits.map(e => e.status).sort(), [204,409])
  eq(edits.find(e => e.status===409).data.code, 5006)
  const audit = await one('select * from chk_wifi_audit where network_id=? order by id desc limit 1',original.id)
  assert([5,6].includes(audit.actor_id) && audit.changed_at)
  eq([audit.before_value.ssid, audit.after_value.ssid], ['Office', 'office'])
  console.log('PASS W03 validation, concurrency and audit')
  await reject()
  await remove(original,false,409,5006)
  let n = await first()
  await change(n,{enabled:false},409,4017)
  await remove(n,false,409,4017)
  await change(n,{enabled:false,confirmLast:true})
  await reject(422,4018)
  await change(await first(),{enabled:true,ssid:'Office'})
  await reject(422,4007,'timeout')
  await create('Other')
  await change(await first(),{enabled:false})
  await reject()
  await remove(await first())
  await reject()
  await remove(await first(),true)
  eq((await list()).networks,[])
  await reject(422,4018)
  await create('Office')
  const old = await send('employee','IN',wifi,200)
  eq(old.checkType,'WIFI')
  eq((await one('select wifi_ssid from chk_attendance_record where id=?',old.id)).wifi_ssid,'Office')
  console.log('PASS W04 W05 last network, immediate changes, timeout, history')
}
