# 随机项目名和端口，数据库仅保存在一次性容器的内存文件系统
param([switch]$Demo)
$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '../..')
$env:N6_DATABASE='attendance_n6_'+[guid]::NewGuid().ToString('N').Substring(0,10)
$sandbox = Join-Path ([IO.Path]::GetTempPath()) $env:N6_DATABASE
$env:MANAGED_PHOTO_STORE=Join-Path $sandbox 'managed'
if (!$Demo) {
    $env:PHOTO_STORE=Join-Path $sandbox 'legacy'
    node -e "const fs=require('node:fs'),p=process.env.PHOTO_STORE+'/1';fs.mkdirSync(p,{recursive:true});fs.writeFileSync(p+'/demo-sample.img',require('./test/face/fixture.cjs').sample())"
    if ($LASTEXITCODE) { throw 'Unable to create synthetic fixture.' }
}
$env:DB_USER='n6'
$env:DB_HOST='127.0.0.1'
$env:DB_PASSWORD=[guid]::NewGuid().ToString('N')
$env:DEMO_PASSWORD=[guid]::NewGuid().ToString('N')
$env:REDIS_HOST='127.0.0.1'
$env:REDIS_PASSWORD=$null
$env:FACE_MODE='disabled'
$env:N7_CLOCK=$null
$env:WIFI_SECRET=$null
$env:HUNYUAN_KEY=$null
$env:WIFI_PROVIDER='http://127.0.0.1:19443/wifi'
$env:WIFI_ALLOWLIST='Office'
$env:REMINDER_URL='http://127.0.0.1:19443/remind'
if ($Demo) {
    $env:N7_CLOCK='local-demo'
    $env:FACE_MODE='sdk'
    $env:REMINDER_URL=$null
    $env:WIFI_PROVIDER=$null
    if (!$env:PHOTO_STORE -or !$env:FACE_MODELS -or !$env:N7_OUTPUT) {throw 'Set PHOTO_STORE, FACE_MODELS and N7_OUTPUT to synthetic demo paths.'}
}
if (!(Test-Path 'frontend/dist/index.html') -or !(Test-Path 'test/n6/node_modules/newman')) {throw 'Build frontend and install test/n6 dependencies first.'}
$compose=@('compose','-p',$env:N6_DATABASE,'-f','test/n6/compose.yml')
try {
    docker @compose up -d --wait
    if ($LASTEXITCODE) {throw 'Test containers failed.'}
    $env:DB_PORT=((docker @compose port mysql 3306) -split ':')[-1]
    $env:REDIS_PORT=((docker @compose port redis 6379) -split ':')[-1]
    dotnet run -c Release --project test/Acceptance
    if ($LASTEXITCODE) {throw 'Acceptance failed.'}
} finally {
    docker @compose down
    if ((Split-Path -Leaf $sandbox) -match '^attendance_n6_[a-f0-9]{10}$' -and (Test-Path -LiteralPath $sandbox)) {
        $target=(Resolve-Path -LiteralPath $sandbox).Path
        if ([IO.Path]::GetDirectoryName($target) -eq [IO.Path]::GetTempPath().TrimEnd('\')) { Remove-Item -LiteralPath $target -Recurse -Force }
    }
}
