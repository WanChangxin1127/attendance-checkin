# 独立预览，固定项目名、镜像标签和回环端口，不修改默认服务与数据卷
param([ValidateSet('start','status','verify','stop','restart')][string]$Action='status')
$ErrorActionPreference='Stop'
$env:COMPOSE_PROJECT_NAME='attendance13'
$env:APP_IMAGE='attendance-app:v13-preview'
$env:PORT='18080'
$env:DB_PORT='23306'
$env:REDIS_PORT='26379'
$env:RABBITMQ_PORT='25673'
$env:RABBITMQ_MANAGEMENT_PORT='35673'
$env:ASPNETCORE_ENVIRONMENT='Production'
$env:OPENAPI_ENABLED='false'
# 预览环境不调用外部网络验证和提醒服务
$env:WIFI_PROVIDER=' '
$env:REMINDER_URL=' '
$env:WIFI_SECRET=' '
$env:HUNYUAN_KEY=' '
& (Join-Path $PSScriptRoot 'deploy.ps1') $Action
