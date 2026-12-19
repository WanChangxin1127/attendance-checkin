# ADR-005：人脸核身经 ACL 接入并强制降级

- **状态**：已接受（2026-12-19）
- **背景**：人脸核身 SDK 存在超时、弱光通过率低、费用与可用性风险；隐私合规要求人脸特征不落业务库。
- **决策**：v1.1 按 FR-ORG-6、FR-CHK-4/5 核对本人对当前照片的单独授权。无授权不取底图、不调 SDK。活体失败或低分本次不通过。仅 SDK 超时或故障切换到 GPS 或可信 WiFi，通过替代校验方可记 DEGRADED。审计不含照片、视频或人脸特征。
- **代价**：降级路径可能被滥用，需审计与报表标记 `DEGRADED`；弱光环境仍需演示前补光。
- **备选与放弃理由**：SDK 直连领域层会污染模型并阻断主链路。
- **回退条件**：SDK 合约变更或合规要求收紧时，仅替换 ACL 实现，领域模型与打卡流程不变。

## 2026-12-19 · 更换识别 SDK

按用户指定使用 [FaceRecognitionDotNet](https://github.com/takuya-takeuchi/FaceRecognitionDotNet) 1.3.0.7。保留 Spring Boot、原 HTTPS 合约、单独授权、活体前置、考勤组阈值和故障降级规则。仅更换适配层，原 G1 业务需求不变。

- Windows x64 本地 .NET 服务只接受回环 HTTPS 和服务凭据。按员工和受控照片引用读取底图。独立的 anti-spoof-mn3 模型对本次采集明确通过后，才执行特征比对。眨眼、检测到人脸、比对高分均不能代替活体。拒绝或无效采集不进入备用打卡，服务不可用才走原降级路径。
- 两幅图各限一张脸。[FaceDistance](https://github.com/takuya-takeuchi/FaceRecognitionDotNet/blob/master/src/FaceRecognitionDotNet/FaceRecognition.cs) 越小越相似。项目使用单调换算 `score = max(0, 1 − distance / 4)`，使默认 0.85 对应 SDK 默认距离上限 0.60，含等号。按原始精度比较，落库四位小数。这个分数是项目刻度，不代表概率。实际使用前应以获授权的目标环境样本评估误受和误拒，再由 HR 调整阈值。
- 测试隔离活体与比对。模拟活体只在隔离测试中提供，服务本身无跳过活体的开关。测试样本、模型、证书和凭据都放在仓库外。
