# 表单弹窗使用独立容器和数据卷，避免覆盖其他预览
param([ValidateSet('start','status','verify','stop','restart')][string]$Action='status')
$ErrorActionPreference='Stop'
$env:COMPOSE_PROJECT_NAME='attendance-dialog'
$env:APP_IMAGE='attendance-app:dialog-preview'
$env:PORT='42880'
$env:DB_PORT='42881'
$env:REDIS_PORT='42882'
$env:RABBITMQ_PORT='42883'
$env:RABBITMQ_MANAGEMENT_PORT='42884'
$env:ASPNETCORE_ENVIRONMENT='Production'
$env:OPENAPI_ENABLED='false'
$env:WIFI_PROVIDER=' '
$env:REMINDER_URL=' '
$env:WIFI_SECRET=' '
$env:HUNYUAN_KEY=' '
& (Join-Path $PSScriptRoot 'deploy.ps1') $Action
