const https = require('node:https')
const fs = require('node:fs')
const assert = require('node:assert/strict')
const { FACE_SECRET, PHOTO_STORE, FACE_CA } = process.env
const ca = fs.readFileSync(FACE_CA)
const capture = fs.readFileSync(PHOTO_STORE + '/capture.jpg').toString('base64')
const sample = { employeeId: 1, photoRef: 'demo-sample', capture }
function verify(body, token = FACE_SECRET) {
  return new Promise((resolve, reject) => {
    const req = https.request('https://127.0.0.1:' + (process.env.FACE_PORT || 19445) + '/face', {
      method: 'POST', ca, headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
      signal: AbortSignal.timeout(2500),
    }, res => {
      let text = ''
      res.on('data', chunk => text += chunk)
      res.on('end', () => resolve([res.statusCode, text ? JSON.parse(text) : null]))
    })
    req.on('error', reject)
    req.end(JSON.stringify(body))
  })
}
async function run() {
  assert.equal((await verify(sample, 'invalid'))[0], 401)
  for (const patch of [{ capture: 'bad' }, { capture: 'AQID' }, { photoRef: '../demo-sample' }])
    assert.deepEqual(await verify({ ...sample, ...patch }), [200, { livenessPassed: false }])
  assert.equal((await verify({ ...sample, employeeId: 2 }))[0], 503)
  const replay = fs.readFileSync(PHOTO_STORE + '/1/demo-sample.img').toString('base64')
  assert.deepEqual(await verify({ ...sample, capture: replay }), [200, { livenessPassed: false }])
  const other = fs.readFileSync(PHOTO_STORE + '/different.jpg').toString('base64')
  const [status, mismatch] = await verify({ ...sample, capture: other })
  assert.equal(status, 200)
  assert(mismatch.livenessPassed === false || mismatch.score < 0.85)
  const timings = []
  let score
  for (let n = 0; n < 5; n++) {
    const start = performance.now()
    const [status, result] = await verify(sample)
    assert.equal(status, 200)
    assert.deepEqual(Object.keys(result).sort(), ['livenessPassed', 'score'])
    assert.equal(result.livenessPassed, true)
    assert(result.score >= 0.85 && result.score <= 1)
    if (score !== undefined) assert.equal(result.score, score)
    score = result.score
    timings.push(Math.round(performance.now() - start))
  }
  console.log(JSON.stringify({ sdk: 'EasyAi-Face 466472b', sample: 'EG3D, two synthetic views', score, timings }))
}
run().catch(error => { console.error(error.name, error.code); process.exitCode = 1 })
