// 仅供专用空白预览库验证，避免修改在用的配置
const assert = require('node:assert/strict')
const { execFileSync } = require('node:child_process')
const { setTimeout: delay } = require('node:timers/promises')
const fs = require('node:fs')
const base = 'http://127.0.0.1:38080'
const path = '/api/settings/wifi'
const ssid = 'Preview-' + require('node:crypto').randomUUID()
async function call(route, token, method='GET', data, status=200) {
  const response = await fetch(base+route, {method, headers:{
    'Content-Type':'application/json', Authorization:'Bearer '+token,
  },body:JSON.stringify(data)})
  assert.equal(response.status,status,route+' '+response.status)
  return status===204 ? null : response.json()
}
async function login(username) {
  return (await call('/api/auth/login','','POST',{username,password:process.env.DEMO_PASSWORD})).token
}
async function run() {
  assert(process.env.DEMO_PASSWORD && process.env.N7_OUTPUT)
  assert.equal((await call('/actuator/health')).status,'UP')
  const {paths} = await call('/v3/api-docs')
  assert(paths[path].get && paths[path].post && paths[path+'/{id}'].put && paths[path+'/{id}'].delete)
  const hr = await login('hr'), admin = await login('admin'), emp = await login('employee')
  const before = await call(path,hr)
  assert(!before.providerConfigured && before.networks.length===0)
  await call(path,emp,'GET',undefined,403)
  const {id} = await call(path,hr,'POST',{ssid,enabled:true},201)
  const denied = await call('/api/attendance/check-in',emp,'POST',{direction:'IN',checkType:'WIFI',wifiProof:'preview'},422)
  assert.equal(denied.code,4007)
  assert.equal((await call('/api/attendance/today',emp)).records.length,0)
  execFileSync('docker',['restart','attendance15-app'],{windowsHide:true})
  for (let i=0;i<60;i++) {
    await delay(1000)
    if (await fetch(base+'/actuator/health').then(r=>r.ok).catch(()=>false)) break
  }
  const [network] = (await call(path,admin)).networks
  assert.equal(network.id,id)
  assert.equal(network.ssid,ssid)
  await call(path+'/'+id+'?version='+network.version+'&confirmLast=true',admin,'DELETE',undefined,204)
  console.log('PASS OpenAPI, roles, service unavailable, no punch, restart persistence')
  fs.mkdirSync(process.env.N7_OUTPUT,{recursive:true})
  await require('../n6/wifi-ui.cjs')(base,process.env.N7_OUTPUT+'/wifi',process.env.N7_OUTPUT)
  assert.equal((await call(path,admin)).networks.length,0)
}
run().catch(e=>{console.error(e);process.exitCode=1})
