# 对独立容器和授权合成样本执行新旧底图比对、升级与重建验证
param([Parameter(Mandatory)][string]$Models, [Parameter(Mandatory)][string]$Synthetic, [string]$Image='attendance-app:v13-check')
$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '../..')
$env:COMPOSE_PROJECT_NAME='attendance_photo_'+[Guid]::NewGuid().ToString('N').Substring(0,10)
$env:APP_IMAGE=$Image
$env:FACE_MODELS=(Resolve-Path -LiteralPath $Models).Path.Replace('\','/')
$env:PHOTO_STORE=(Resolve-Path -LiteralPath $Synthetic).Path.Replace('\','/')
$env:FACE_MODE='sdk'
$env:FACE_TEST='synthetic'
$env:OPENAPI_ENABLED='true'
$env:ASPNETCORE_ENVIRONMENT='Production'
$env:DB_USER='attendance'
$env:RABBITMQ_DEFAULT_USER='attendance'
foreach ($key in 'DB_PASSWORD','DEMO_PASSWORD','MYSQL_ROOT_PASSWORD','REDIS_PASSWORD','RABBITMQ_DEFAULT_PASS') {
    [Environment]::SetEnvironmentVariable($key,[guid]::NewGuid().ToString('N'))
}
foreach ($key in 'PORT','DB_PORT','REDIS_PORT','RABBITMQ_PORT','RABBITMQ_MANAGEMENT_PORT') {
    [Environment]::SetEnvironmentVariable($key,'0')
}
$stack=@('compose','-p',$env:COMPOSE_PROJECT_NAME,'-f','deployments/docker-compose.yml','-f','deployments/docker-compose.sdk.yml')
function Invoke-PhotoStack {
    docker @stack @args
    if ($LASTEXITCODE) { throw 'Isolated Compose operation failed' }
}
function Invoke-SdkCase {
    $env:BASE_URL='http://'+(Invoke-PhotoStack port app 8080).Trim()
    node test/face/container.mjs @args
    if ($LASTEXITCODE) {throw 'SDK assertion failed'}
}
try {
    Invoke-PhotoStack up -d --wait --no-build mysql redis rabbitmq
    # 仅在本次随机空库上模拟旧版结构，迁移前后保留样本员工和授权
    Invoke-PhotoStack exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql "$MYSQL_DATABASE" -e "ALTER TABLE org_employee DROP COLUMN photo_origin; ALTER TABLE chk_attendance_record DROP COLUMN location_name, DROP COLUMN location_source;"'
    Invoke-PhotoStack cp src/db/migrations/1.3-photo.sql mysql:/tmp/attendance-v13.sql
    foreach ($attempt in 1..2) {
        Invoke-PhotoStack exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql "$MYSQL_DATABASE" < /tmp/attendance-v13.sql'
    }
    Invoke-PhotoStack up -d --wait --no-build app
    Invoke-SdkCase
    $spec=Invoke-RestMethod "$env:BASE_URL/v3/api-docs"
    $ops=@($spec.paths.PSObject.Properties | ForEach-Object { $_.Value.PSObject.Properties.Name } | Where-Object {$_ -in 'get','post','put','delete','patch'})
    Write-Host "OpenAPI operations: $($ops.Count)"
    # 停写后在测试库内备份，再恢复到隔离的新库并核对行数和版本
    Invoke-PhotoStack stop app
    Invoke-PhotoStack exec -T mysql sh -ec 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysqldump -uroot --single-transaction --no-tablespaces --set-gtid-purged=OFF attendance > /tmp/photo-check.sql; mysql -uroot -e "CREATE DATABASE restore_check"; mysql -uroot restore_check < /tmp/photo-check.sql; mysql -uroot -N -e "SELECT COUNT(*) FROM restore_check.chk_attendance_record WHERE location_source IS NOT NULL; SELECT COUNT(*) FROM restore_check.org_employee WHERE photo_origin IS NOT NULL"'
    $restored=Invoke-PhotoStack exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "SELECT COUNT(*) FROM restore_check.org_employee e JOIN restore_check.org_face_consent c ON c.employee_id=e.id AND e.photo_version=c.photo_version AND c.revoked_at IS NULL JOIN restore_check.chk_attendance_record p ON p.employee_id=e.id WHERE p.location_source IS NOT NULL"'
    if ([int]$restored -ne 2) {throw 'Restore mismatch'}
    # 只在随机测试项目中复制独立快照，原卷保持不变
    $volume=$env:COMPOSE_PROJECT_NAME+'_managed_photos'
    $copy=$env:COMPOSE_PROJECT_NAME+'_restore_check'
    docker volume create $copy | Out-Null
    if($LASTEXITCODE){throw 'Cannot prepare snapshot volume'}
    try {
        docker run --rm --user 0 --entrypoint sh -v "${volume}:/source:ro" -v "${copy}:/restore" $Image -ec 'cp -a /source/. /restore/; cd /source; find . -type f -exec sha256sum {} + >/tmp/check; test -s /tmp/check; cd /restore; sha256sum --status -c /tmp/check'
        if($LASTEXITCODE){throw 'Photo restore mismatch'}
        Write-Host 'PASS backup and isolated restore of attendance facts, authorization versions and photo files'
    } finally { docker volume rm $copy | Out-Null }
    Invoke-PhotoStack up -d --wait --force-recreate --no-deps --no-build app
    Invoke-SdkCase --persist
    $env:FACE_MODELS=$env:PHOTO_STORE
    Invoke-PhotoStack up -d --wait --force-recreate --no-deps --no-build app
    Invoke-SdkCase --fallback
    $env:FACE_MODE='disabled'
    $stack[-1]='deployments/docker-compose.legacy.yml'
    Invoke-PhotoStack up -d --wait --force-recreate --no-deps --no-build app
    Invoke-SdkCase --disabled
} finally {
    # 只释放这个一次性项目创建的测试卷
    if ($env:COMPOSE_PROJECT_NAME -match '^attendance_photo_[a-f0-9]{10}$') { Invoke-PhotoStack down -v }
}
