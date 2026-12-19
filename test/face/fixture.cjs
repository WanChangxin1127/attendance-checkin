// 生成隔离测试所需的标准定位元数据，不读取设备或员工位置
const { deflateSync, crc32 } = require('node:zlib')
function chunk(type, payload) {
  const data = Buffer.concat([Buffer.from(type), payload])
  const b = Buffer.alloc(data.length + 8)
  b.writeUInt32BE(payload.length)
  data.copy(b, 4)
  b.writeUInt32BE(crc32(data), b.length - 4)
  return b
}
function sample() {
  const header = Buffer.alloc(13)
  header.writeUInt32BE(96)
  header.writeUInt32BE(96, 4)
  header[8] = 8
  header[9] = 2
  return Buffer.concat([
    Buffer.from('89504e470d0a1a0a', 'hex'),
    chunk('IHDR', header),
    chunk('IDAT', deflateSync(Buffer.alloc(96 * (96 * 3 + 1)))),
    chunk('IEND', Buffer.alloc(0)),
  ])
}
function located(image = sample(), lat = 31.2304, lng = 121.4737, mutate) {
  const t = Buffer.alloc(128)
  t.write('II')
  t.writeUInt16LE(42, 2)
  t.writeUInt32LE(8, 4)
  t.writeUInt16LE(1, 8)
  function entry(i, tag, type, count, val) {
    t.writeUInt16LE(tag, i)
    t.writeUInt16LE(type, i + 2)
    t.writeUInt32LE(count, i + 4)
    t.writeUInt32LE(val, i + 8)
  }
  entry(10, 0x8825, 4, 1, 26)
  t.writeUInt16LE(4, 26)
  entry(28, 1, 2, 2, lat < 0 ? 83 : 78)
  entry(40, 2, 5, 3, 80)
  entry(52, 3, 2, 2, lng < 0 ? 87 : 69)
  entry(64, 4, 5, 3, 104)
  for (const [pos, v] of [
    [80, Math.abs(lat)],
    [104, Math.abs(lng)],
  ]) {
    const d = Math.floor(v),
      min = (v - d) * 60,
      m = Math.floor(min)
    ;[d, 1, m, 1, Math.round((min - m) * 60 * 1000000), 1000000].forEach((x, i) =>
      t.writeUInt32LE(x, pos + i * 4),
    )
  }
  mutate?.(t)
  if (image[0] === 137)
    return Buffer.concat([image.subarray(0, 33), chunk('eXIf', t), image.subarray(33)])
  const hdr = Buffer.from('ffe10000457869660000', 'hex')
  hdr.writeUInt16BE(t.length + 8, 2)
  return Buffer.concat([image.subarray(0, 2), hdr, t, image.subarray(2)])
}
module.exports = { sample, located }
