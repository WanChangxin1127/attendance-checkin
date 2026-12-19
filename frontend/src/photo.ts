// 保留拍摄原始字节，由服务端在读取 GPS 后处理方向和元数据
export function readPhoto(file: File): Promise<string> {
  if (!['image/jpeg', 'image/png'].includes(file.type) || !file.size)
    throw new Error('请选择有效的 JPEG 或 PNG 照片')
  if (file.size > 2000000) throw new Error('照片不能超过 2 MB')
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result).split(',')[1])
    reader.onerror = () => reject(new Error('照片无法读取，请重新选择'))
    reader.readAsDataURL(file)
  })
}
