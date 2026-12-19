# 本地人脸核身 · C# 类库

ASP.NET Core 10 在进程内调用 [FaceRecognitionDotNet](https://github.com/takuya-takeuchi/FaceRecognitionDotNet) 1.3.0.7、SkiaSharp 和 ONNX Runtime。原比对和单帧防伪逻辑来自历史提交 `fcb4bc4`。Windows x64 开发需 VC++ x64 运行库。Linux x64 镜像已安装 X11、OpenBLAS 与 SkiaSharp 原生依赖。请分别核对模型许可，仅使用获授权的数据。

## 档案照和现场照

v1.3 的「组织员工 → 新增员工 / 编辑」提供照片上传、更换和删除。新档案用私有卷保存，按版本授权。原目录保留给只读旧照。新上传及现场照片接受 JPEG、PNG，每张不超过 2,000,000 字节。拍前开启定位和相机位置记录，现场照需有有效 EXIF GPS，并在办公点围栏内；缺少 GPS 时只能重拍或另选方式。档案照自身的坐标不参与打卡。照片元数据和单帧防伪无法证明照片一定是实时采集。

## 准备文件

在仓库根目录运行下列 PowerShell。工作目录位于同步盘之外。下载前核对模型来源和许可，校验失败则停止。底图维护程序将受控 PNG/JPEG 放到 `PHOTO_STORE/<员工数字 ID>/<photoRef>.img`，每份最多 2,250,000 字节。仅向应用账号开放读取，禁止用户写入、链接或公开托管。不要把真实档案放在示例目录中。

```powershell
$ErrorActionPreference = 'Stop'
$local = Join-Path $env:LOCALAPPDATA ('IdeasBuild/face-demo-' + [guid]::NewGuid().ToString('N'))
$env:FACE_MODELS = Join-Path $local 'models'
$env:PHOTO_STORE = Join-Path $local 'synthetic'
New-Item -ItemType Directory -Force $env:FACE_MODELS | Out-Null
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
dotnet run -c Release --project test/face -- "$env:FACE_MODELS" "$local/grid.png" "$env:PHOTO_STORE" "$local/views.jpeg"
if ($LASTEXITCODE) { throw 'Face smoke failed' }
```

测试程序校验两张合成图的摘要，生成员工 1 的演示底图及不同角度的 capture.jpg。只在隔离演示库中使用。模型来源见 [dlib 模型包](https://github.com/ageitgey/face_recognition_models) 和 [Open Model Zoo 清单](https://github.com/openvinotoolkit/open_model_zoo/blob/master/models/public/anti-spoof-mn3/model.yml)。

## 运行与核验

1. 默认 `FACE_MODE=disabled`，无需照片或模型。仅在 Development 环境可将 `FACE_MODE=mock` 用于流程测试，模拟分数为 0.93。
2. 真实模式在 `deployments/.env` 设置 `FACE_MODE=sdk`，将上面生成的绝对目录分别填入 `FACE_MODELS` 和 `PHOTO_STORE`。Windows 路径建议使用正斜线。
3. 执行 `pwsh -File deployments/deploy.ps1 start`，或在基础 Compose 命令的 up 前加 `-f deployments/docker-compose.sdk.yml`。确认 `/actuator/health` 返回 `face: ready`。若为 unavailable，查看 app 日志和挂载权限，修正后重建应用容器。
4. 使用 employee 登录，在个人设置单独授权当前照片，用测试脚本在内存中为合成 capture.jpg 添加测试位置后提交。撤回或换照后须重新授权。仅在全新隔离样本库设置 BASE_URL、DEMO_PASSWORD、PHOTO_STORE、FACE_TEST=synthetic 后运行 `node test/face/container.mjs`，该用例会实际写入一张上班卡。
5. 禁用时改回 disabled，使用基础配置重新创建 app。比对结果为低分、无脸、多人、同图或防伪拒绝时直接拒绝。加载失败、繁忙或超时才改验定位或可信网络。

## 能力边界

[单帧防伪模型](https://docs.openvino.ai/2023.3/omz_models_model_anti_spoof_mn3.html)接收人脸区域的 RGB 张量，第 0 类须大于 0.5。另对整图缩至 32×32 后的 RGB 平均绝对差执行同图检查，差值不超过 8 时拒绝。该启发式规则可能误拒，无法覆盖翻拍、裁切、换脸或视频重放。合成样本只用于接口和模型执行验证。部署到真实考勤环境前，须另行评估采集可信度、误受误拒及隐私控制。分值换算见 [ADR-005](adr/005-face-verification-degradation.md)。
