// 仅创建一次性回环容器，验证旧库导入、失败回滚和重启，不读取部署凭据
const { execFileSync, spawn } = require('node:child_process')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { once } = require('node:events')
const mysql = require('mysql2/promise')
const dbName = 'attendance_n6_' + randomUUID().replaceAll('-', '')
const env = {
  ...process.env, N6_DATABASE: dbName, DB_NAME: dbName, DB_HOST: '127.0.0.1', DB_USER: 'n6',
  DB_PASSWORD: randomUUID(), DEMO_PASSWORD: randomUUID(), REDIS_HOST: '127.0.0.1',
  REDIS_PASSWORD: '', BIND_ADDRESS: '127.0.0.1', PORT: '0', DB_INIT: 'never', FACE_MODE: 'disabled',
  MANAGED_PHOTO_STORE: process.cwd() + '/artifacts/' + dbName, WIFI_PROVIDER: '', REMINDER_URL: '',
}
const compose = (...args) => execFileSync('docker', ['compose', '-p', dbName, '-f', 'test/n6/compose.yml', ...args],
  {env, windowsHide:true, encoding:'utf8'}).trim()
let db, app
async function start(names, invalid = false) {
  app = spawn('dotnet', ['src/Api/bin/Release/net10.0/Attendance.Api.dll'], {
    env: {...env, WIFI_ALLOWLIST: names}, windowsHide:true,
  })
  let output = ''
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(Error(output || 'Startup timed out')), 30000)
    for (const stream of [app.stdout, app.stderr]) stream.on('data', chunk => {
      output += chunk
      const url = output.match(/Now listening on: (http:\/\/127\.0\.0\.1:\d+)/)
      if (url) {
        clearTimeout(timer)
        if (invalid) reject(Error('Invalid import succeeded'))
        else resolve(url[1])
      }
    })
    app.once('exit', code => {
      clearTimeout(timer)
      if (invalid && code && output.includes('Invalid WIFI_ALLOWLIST entry #2')) resolve()
      else reject(Error(output))
    })
  })
}
async function stop() {
  if (app && app.exitCode === null && !app.killed) {
    const done = once(app, 'exit')
    app.kill()
    await done
  }
}
async function test() {
  compose('up', '-d', '--wait')
  env.DB_PORT = compose('port', 'mysql','3306').split(':').pop()
  env.REDIS_PORT = compose('port','redis','6379').split(':').pop()
  db = await mysql.createConnection({ host:env.DB_HOST, port:+env.DB_PORT, database:dbName,
    user:env.DB_USER, password:env.DB_PASSWORD, multipleStatements:true,
    serverPublicKey:compose('exec','-T','mysql','cat','/var/lib/mysql/public_key.pem') })
  for (const file of ['schema','data']) await db.query(require('node:fs').readFileSync('src/db/'+file+'.sql','utf8'))
  await start('Office,' + 'x'.repeat(65), true)
  for (const table of ['chk_wifi_network','chk_wifi_audit'])
    assert.equal((await db.query('select count(*) n from '+table))[0][0].n, 0)
  const base = await start(' Office, Office, ,')
  const call = async (path,token,method,body,status) => {
    const r = await fetch(base+'/api/'+path, {method,headers:{'Content-Type':'application/json',
      Authorization:'Bearer '+token},body:JSON.stringify(body)})
    assert.equal(r.status,status,path+' '+r.status)
    return r.status === 204 ? null : r.json()
  }
  const {token} = await call('auth/login','','POST',{username:'hr',password:env.DEMO_PASSWORD},200)
  const path='settings/wifi'
  const result=await call(path,token,'GET',undefined,200)
  assert.equal(result.providerConfigured,false)
  assert.deepEqual(result.networks.map(n=>n.ssid),['Office'])
  const {id,version} = result.networks[0]
  await call(path+'/'+id+'?version='+version+'&confirmLast=true',token,'DELETE',undefined,204)
  await stop()
  const restarted = await start('Office')
  assert.equal((await db.query('select count(*) n from chk_wifi_network'))[0][0].n,0)
  console.log('PASS W01 invalid import rollback, deduplication, HR removal and restart')
  process.env.DEMO_PASSWORD = env.DEMO_PASSWORD
  await require('./wifi-ui.cjs')(restarted, 'artifacts/wifi-n6')
}
test().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  await stop()
  await db?.end()
  compose('down')
})
