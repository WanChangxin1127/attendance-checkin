# EasyAi-Face 本地核身服务

考勤后端继续检查员工授权和照片版本，核身服务仅监听本机 HTTPS。运行需要 JDK 21、Maven 3.9 和受支持的 ONNX Runtime CPU 环境。识别核心取自 [EasyAi-Face 466472b](https://gitee.com/fushoujiang/easy-ai-face/tree/466472b1ffeb25b74a7002d0f602a2827430fbb1)，使用 EasyAi 1.2.92。精简后的推理源码、原版 `face.json` 和 `avgFace.png` 随服务构建，保留[上游许可](../../src/face/src/main/resources/META-INF/LICENSE-easy-ai-face.txt)和[来源声明](../../src/face/src/main/resources/META-INF/NOTICE.txt)。无需单独启动上游 Web 应用、Milvus 或对象存储。

## 准备演示环境

在项目根目录用 PowerShell 7 执行。每次使用新的隔离目录。下载的合成图仅供非商业本机测试，测试程序会校验两张源图的 SHA-256。不要在员工档案目录中运行造数。

```powershell
$ErrorActionPreference = 'Stop'
$local = Join-Path $env:LOCALAPPDATA ('IdeasBuild/face-demo-' + [guid]::NewGuid().ToString('N'))
$env:FACE_MODELS = Join-Path $local 'models'
$env:FACE_SAMPLES = Join-Path $local 'samples'
$env:PHOTO_STORE = Join-Path $local 'synthetic'
$env:FACE_FIXTURES_OUT = $env:PHOTO_STORE
New-Item -ItemType Directory -Force $env:FACE_MODELS,$env:FACE_SAMPLES | Out-Null
$onnx = Join-Path $env:FACE_MODELS 'anti-spoof-mn3.onnx'
Invoke-WebRequest 'https://storage.openvinotoolkit.org/repositories/open_model_zoo/public/2022.1/anti-spoof-mn3/anti-spoof-mn3.onnx' -OutFile $onnx
if ((Get-FileHash $onnx -Algorithm SHA384).Hash -ne '6de4534964b723397b3e8c995cadcf43bc007cc2f9930b95ae25f76adccece5d1d4d058d0b15117b9e4a9f758424f92a') { throw 'Model mismatch' }
Invoke-WebRequest 'https://raw.githubusercontent.com/NVlabs/stylegan/master/stylegan-teaser.png' -OutFile "$env:FACE_SAMPLES/grid.png"
Invoke-WebRequest 'https://raw.githubusercontent.com/NVlabs/eg3d/main/docs/teaser.jpeg' -OutFile "$env:FACE_SAMPLES/eg3d.jpeg"
mvn -f dev/src/face/pom.xml clean package
if ($LASTEXITCODE) { throw 'Face build or tests failed' }
Remove-Item Env:FACE_FIXTURES_OUT
```

`FACE_SAMPLES` 启用[离线测试](../../test/face/MatcherTest.java)。不设该变量时，只运行无外部样本的输入校验测试。仅首次造数需要 `FACE_FIXTURES_OUT`，目录已存在时拒绝写入。演示底图是 `1/demo-sample.img`，不同角度的采集图是 `capture.jpg`。

## 证书、启动和回滚

1. 准备含 IP SAN 127.0.0.1 的 PKCS12 服务证书，路径和口令分别注入 `FACE_PFX`、`FACE_PFX_PASSWORD`。为健康检查和 Node 测试设置签发方 PEM 路径 `FACE_CA`。后端 JVM 使用独立信任库，见[部署模板](../../../deployments/.env.example)。密钥与档案均放在仓库外，禁止关闭 TLS 校验。
2. 服务和后端共享随机 `FACE_SECRET`（至少 32 字符）。后端配置 `FACE_MODE=sdk`、`FACE_URL=https://127.0.0.1:19445/face`。修改 `FACE_PORT` 时同步修改 URL。服务端仅需读取 `PHOTO_STORE/<员工数字 ID>/<photoRef>.img`。禁止链接、用户写入及公开托管。
3. 按[部署脚本说明](../../../deployments/README.md)先构建再启动。单独调试可执行 `java -Xmx512m -jar dev/src/face/target/attendance-face.jar`，重新打包前停止该实例。健康检查 `GET /health` 应返回 `{"matcher":"EasyAi-Face"}`。
4. 在继承相同配置的终端执行 `node dev/test/face/https.cjs`。验证 Spring 客户端时，指定本机合成测试目录和受信任的测试证书，设置 `$env:FACE_INTEGRATION='synthetic'`，运行 `mvn -f dev/pom.xml -Dtest=FaceIntegrationTest test`。仅在隔离环境启用这些测试。
5. 员工单独授权当前照片后再选择人脸打卡。撤回或换照后必须重新授权。回滚时将 `FACE_MODE` 设为 `disabled`，重启后端并停止核身实例，仍需独立校验 GPS 或可信 WiFi。

## 接口与限制

- `POST /face` 使用 Bearer 鉴权，接收 `employeeId`、`photoRef`、`capture`（Base64）。JPEG 或 PNG，每张不超过 2,250,000 字节，边长 64–8192 像素，总像素不超过 1600 万，长宽比不超过 3:1。
- 无效图片、未检测到单人、底图回传或防伪拒绝时返回 HTTP 200 和 `livenessPassed=false`。通过防伪后返回 `livenessPassed=true` 和 `score`，由考勤后端比较组阈值。无效凭据返回 401，模型忙、档案不可读或推理故障返回 503。采集图和特征不写入文件、日志或数据库。
- 先比较 32×32 缩略图，RGB 平均绝对差不超过 8 时拒绝。独立的 [anti-spoof-mn3](https://github.com/openvinotoolkit/open_model_zoo/blob/master/models/public/anti-spoof-mn3/model.yml) 对采集人脸做单帧防伪。该模型可能放行合成图，不能证明实时采集或抵御所有翻拍、换脸与重放。
- 分数算法及适用范围见 [ADR-005](adr/005-face-verification-degradation.md)。仅验证合成样本流程，实际考勤使用前需用获授权的目标环境样本评估误受、误拒和采集可信度。
