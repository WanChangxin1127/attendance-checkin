# 在独立 PowerShell 进程中运行。仅接受本机专用空库，拒绝复用已有业务库。
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Join-Path $PSScriptRoot '../..')
if ($env:N6_DATABASE -cnotmatch '^attendance_n6_[a-z0-9]+$' -or !$env:DB_PASSWORD -or !$env:DB_USER -or !$env:DB_PORT) {
    throw 'Set N6_DATABASE, DB_USER, DB_PASSWORD and DB_PORT for a fresh local test schema.'
}
$env:MYSQL_PWD = $env:DB_PASSWORD
$count = mysql.exe '--host=127.0.0.1' "--port=$env:DB_PORT" "--user=$env:DB_USER" "--database=$env:N6_DATABASE" --batch --skip-column-names '--execute=select count(*) from information_schema.tables where table_schema=database()'
Remove-Item Env:MYSQL_PWD
if ($LASTEXITCODE -or "$count" -ne '0') { throw 'An empty test database is required.' }
if (!(Test-Path -LiteralPath 'frontend/dist/index.html')) {throw 'Build the Vue frontend first.'}
foreach ($name in 'FACE_SECRET','WIFI_SECRET','HUNYUAN_KEY','ATTENDANCE_DB_SELFTEST','SPRING_DATASOURCE_URL','REDIS_PASSWORD') {
    [Environment]::SetEnvironmentVariable($name, $null, 'Process')
}
$env:DEMO_PASSWORD = [guid]::NewGuid().ToString('N')
$env:N6_PASS = [guid]::NewGuid().ToString('N')
$env:N6_PFX = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString('N')+'.p12')
try {
    keytool.exe -genkeypair -alias local -storetype PKCS12 -keystore $env:N6_PFX -storepass:env N6_PASS -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=localhost' -ext 'SAN=ip:127.0.0.1'
    if ($LASTEXITCODE) { throw 'Test certificate creation failed.' }
    $output = Join-Path ([IO.Path]::GetTempPath()) "attendance-build-$env:N6_DATABASE"
    mvn.cmd -B -ntp "-Dbuild.output=$output" "-Djavax.net.ssl.trustStore=$env:N6_PFX" "-Djavax.net.ssl.trustStorePassword=$env:N6_PASS" '-Dtest=AcceptanceTest' test
    if ($LASTEXITCODE) { throw 'N6 regression failed.' }
} finally {
    if (Test-Path -LiteralPath $env:N6_PFX) { Remove-Item -LiteralPath $env:N6_PFX }
}
