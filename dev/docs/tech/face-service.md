# FaceRecognitionDotNet 本地核身服务

适用 Windows x64、.NET 10 SDK、VC++ x64 运行库。Java 继续核对当前照片版本和本人授权，持有服务密钥。浏览器只能访问考勤后端。[识别库](https://github.com/takuya-takeuchi/FaceRecognitionDotNet)按 MIT 分发，模型分别遵循各自许可。仅做非商业本机演示。

## 准备文件

在项目根目录运行下列 PowerShell。工作目录位于同步盘之外。下载前核对模型来源和许可，校验失败则停止。底图维护程序将受控 PNG/JPEG 放到 `PHOTO_STORE/<员工数字 ID>/<photoRef>.img`，每份最多 2,250,000 字节。仅向服务账号开放读取，禁止用户写入、链接或公开托管。不要把真实档案放在示例目录中。

```powershell
$ErrorActionPreference = 'Stop'
$local = Join-Path $env:LOCALAPPDATA 'IdeasBuild/face-demo'
$env:FACE_MODELS = Join-Path $local 'models'
$env:PHOTO_STORE = Join-Path $local 'synthetic'
New-Item -ItemType Directory -Force $env:FACE_MODELS, $env:PHOTO_STORE | Out-Null
$base = 'https://raw.githubusercontent.com/ageitgey/face_recognition_models/master/face_recognition_models/models'
$files = @{
  'dlib_face_recognition_resnet_model_v1.dat'='55533B28A95800A551BA546BA62FE69625C7E95A7061C338ADFFEAD08719DA30'
  'mmod_human_face_detector.dat'='4CB19393E2FBAF2B1609A9319AD5386618C886A6234EC1B971F3E87C85D87FE6'
  'shape_predictor_5_face_landmarks.dat'='C4B1E9804792707D3A405C2C16A80A20269E6675021F64A41D30FFFAFBC41888'
  'shape_predictor_68_face_landmarks.dat'='FBDC2CB80EB9AA7A758672CBFDDA32BA6300EFE9B6E6C7A299FF7E736B11B92F'
}
foreach ($name in $files.Keys) {
  $target = Join-Path $env:FACE_MODELS $name
  Invoke-WebRequest "$base/$name" -OutFile $target
  if ((Get-FileHash $target).Hash -ne $files[$name]) { throw $name }
}
$onnx = Join-Path $env:FACE_MODELS 'anti-spoof-mn3.onnx'
Invoke-WebRequest 'https://storage.openvinotoolkit.org/repositories/open_model_zoo/public/2022.1/anti-spoof-mn3/anti-spoof-mn3.onnx' -OutFile $onnx
if ((Get-FileHash $onnx -Algorithm SHA384).Hash -ne '6de4534964b723397b3e8c995cadcf43bc007cc2f9930b95ae25f76adccece5d1d4d058d0b15117b9e4a9f758424f92a') { throw 'Model mismatch' }
Invoke-WebRequest 'https://raw.githubusercontent.com/NVlabs/stylegan/master/stylegan-teaser.png' -OutFile "$local/grid.png"
Invoke-WebRequest 'https://raw.githubusercontent.com/NVlabs/eg3d/main/docs/teaser.jpeg' -OutFile "$local/views.jpeg"
dotnet run -c Release --project dev/test/face -- "$env:FACE_MODELS" "$local/grid.png" "$env:PHOTO_STORE" "$local/views.jpeg"
if ($LASTEXITCODE) { throw 'Face smoke failed' }
```

测试程序校验两张合成图的摘要，生成员工 1 的演示底图及不同角度的 capture.jpg。只在隔离演示库中使用。模型来源见 [dlib 模型包](https://github.com/ageitgey/face_recognition_models) 和 [Open Model Zoo 清单](https://github.com/openvinotoolkit/open_model_zoo/blob/master/models/public/anti-spoof-mn3/model.yml)。

## 启动与回滚

1. 为 127.0.0.1 配置含 IP SAN 的 TLS 服务证书。将 PFX 路径、口令分别注入 FACE_PFX、FACE_PFX_PASSWORD，公钥证书 PEM 路径注入 FACE_CA。仅在本次 Java 进程的信任库中信任签发方。勿关闭 TLS 校验。通过密钥管理器为服务和 Java 注入相同的随机 FACE_SECRET（至少 32 字符）。不要把私钥交给浏览器。
2. 执行 `dotnet run -c Release --project dev/src/face`。服务仅监听 127.0.0.1，默认端口 19445，可设 FACE_PORT。GET /health 返回模型名。运行 `node dev/test/face/https.cjs` 验证默认端口，需继承 FACE_CA、FACE_SECRET、PHOTO_STORE。
3. Java 进程设置 `FACE_MODE=sdk`、`FACE_URL=https://127.0.0.1:19445/face`。本地登录 employee，在个人资料授权当前档案照片，选择人脸核身，使用合成 capture.jpg。撤回或换照后必须重新授权。禁用时设置 `FACE_MODE=disabled` 并重启后端，再停止适配服务。原有 GPS 和可信 WiFi 仍单独校验。
4. POST /face 仅接受 Bearer 鉴权。请求为 employeeId、photoRef、capture（Base64）。单张 JPEG 或 PNG、每边 64–8192 像素且总像素不超过 1600 万，正向图像。无效采集、无脸、多人、防伪拒绝或底图重复返回 HTTP 200 和 livenessPassed=false。通过后另返 score，由 Java 判断考勤组阈值。认证失败 401，模型忙或档案不可用 503。请求无落盘、无原图日志。

## 能力边界

[单帧防伪模型](https://docs.openvino.ai/2023.3/omz_models_model_anti_spoof_mn3.html)接收人脸区域的 RGB 张量，第 0 类须大于 0.5。另对整图缩至 32×32 后的 RGB 平均绝对差执行同图检查，差值不超过 8 时拒绝。该启发式规则可能误拒，无法覆盖翻拍、裁切、换脸或视频重放。合成样本只用于接口和模型执行验证。部署到真实考勤环境前，须另行评估采集可信度、误受误拒及隐私控制。分值换算见 [ADR-005](adr/005-face-verification-degradation.md)。
