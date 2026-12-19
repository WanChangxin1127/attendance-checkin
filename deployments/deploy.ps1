<#
Deployment helper for the attendance system.

Usage (from the dev repository root or any directory):
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 build
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 start
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 verify
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 status
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 stop
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 restart
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-up
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-down

The application (Vue frontend static files + ASP.NET Core 10 Minimal API, plus the
optional in-process C# library when FACE_MODE=sdk) runs as the
"app" service of deployments/docker-compose.yml; MySQL 8, Redis 7 and RabbitMQ 3
run as middleware services in the same Compose project. Settings are read from
deployments/.env if present; existing process environment variables take
precedence. Container logs are available through docker compose logs.
#>
[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('build', 'start', 'stop', 'restart', 'status', 'verify', 'infra-up', 'infra-down')]
    [string]$Action = 'status',
    [string]$EnvFile = ''
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$script:DeployDir = $PSScriptRoot
$script:RootDir = Split-Path -Parent $script:DeployDir
$script:ComposeFile = Join-Path $script:DeployDir 'docker-compose.yml'
$script:SdkComposeFile = Join-Path $script:DeployDir 'docker-compose.sdk.yml'
$script:AppImage = 'attendance-app:local'

function Write-Step {
    param([string]$Message)
    Write-Host ("[deploy] " + $Message)
}

function Write-Warn {
    param([string]$Message)
    Write-Host ("[deploy] WARN: " + $Message) -ForegroundColor Yellow
}

function Import-EnvFile {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        Write-Step "Env file not found, using process environment: $Path"
        return
    }
    $count = 0
    foreach ($raw in Get-Content -LiteralPath $Path -Encoding UTF8) {
        $line = $raw.Trim()
        if ($line.Length -eq 0 -or $line.StartsWith('#')) { continue }
        if ($line.StartsWith('export ')) { $line = $line.Substring(7).Trim() }
        $idx = $line.IndexOf('=')
        if ($idx -lt 1) { throw "Invalid env line: $raw" }
        $name = $line.Substring(0, $idx).Trim()
        $value = $line.Substring($idx + 1).Trim()
        if ($value.Length -ge 2) {
            $first = $value.Substring(0, 1)
            $last = $value.Substring($value.Length - 1, 1)
            if (($first -eq '"' -and $last -eq '"') -or ($first -eq "'" -and $last -eq "'")) {
                $value = $value.Substring(1, $value.Length - 2)
            }
        }
        if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($name, 'Process'))) {
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
        $count++
    }
    Write-Step "Loaded $count settings from $Path (process env wins)"
}

function Get-Setting {
    param([string]$Name, [string]$Default = '')
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if ([string]::IsNullOrWhiteSpace($value)) { return $Default }
    return $value
}

function Get-RequiredSetting {
    param([string]$Name)
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if ([string]::IsNullOrWhiteSpace($value)) {
        throw "Missing required setting: $Name (set it in deployments/.env or the shell)"
    }
    return $value
}

function Get-DockerCommand {
    $docker = Get-Command docker.exe -ErrorAction SilentlyContinue
    if ($null -eq $docker) { $docker = Get-Command docker -ErrorAction SilentlyContinue }
    if ($null -eq $docker) {
        throw 'docker not found in PATH (Docker Desktop or Rancher Desktop with Docker Compose v2 is required).'
    }
    return $docker
}

function Invoke-Docker {
    param([string[]]$DockerArgs)
    $docker = Get-DockerCommand
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $docker.Source @DockerArgs
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($code -ne 0) { throw "docker $($DockerArgs[0]) failed with exit code $code" }
}

function Get-ComposeFileArgs {
    $files = @('-f', $script:ComposeFile)
    if ((Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant() -eq 'sdk') {
        if (-not (Test-Path -LiteralPath $script:SdkComposeFile)) {
            throw "Compose overlay for FACE_MODE=sdk not found: $($script:SdkComposeFile)"
        }
        $files += @('-f', $script:SdkComposeFile)
    } elseif (Get-Setting 'PHOTO_STORE' '') {
        $files += @('-f', (Join-Path $script:DeployDir 'docker-compose.legacy.yml'))
    }
    return $files
}

function Invoke-Compose {
    param([string[]]$ComposeArgs)
    $docker = Get-DockerCommand
    $arguments = @('compose', '--progress', 'quiet') + (Get-ComposeFileArgs)
    if (Test-Path -LiteralPath $script:EnvFile) { $arguments += @('--env-file', $script:EnvFile) }
    $arguments += $ComposeArgs
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $docker.Source @arguments
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($code -ne 0) { throw "docker compose $($ComposeArgs -join ' ') failed with exit code $code" }
}

function Invoke-ComposeCapture {
    param([string[]]$ComposeArgs)
    $docker = Get-DockerCommand
    $arguments = @('compose') + (Get-ComposeFileArgs)
    if (Test-Path -LiteralPath $script:EnvFile) { $arguments += @('--env-file', $script:EnvFile) }
    $arguments += $ComposeArgs
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $docker.Source @arguments 2>$null
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    return [pscustomobject]@{
        ExitCode = $code
        Output = (($output | Out-String).Trim())
    }
}

function Test-TcpPort {
    param(
        [string]$ComputerName = '127.0.0.1',
        [int]$Port,
        [int]$TimeoutMs = 500
    )
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $async = $client.BeginConnect($ComputerName, $Port, $null, $null)
        if (-not $async.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) { return $false }
        $client.EndConnect($async)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Get-HttpResponse {
    param([string]$Url, [int]$TimeoutSec = 3)
    try {
        return Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec $TimeoutSec -Method Get
    } catch {
        return $null
    }
}

function Get-HttpStatus {
    param([string]$Url, [int]$TimeoutSec = 3)
    $response = Get-HttpResponse -Url $Url -TimeoutSec $TimeoutSec
    if ($null -eq $response) { return 0 }
    return [int]$response.StatusCode
}

function Convert-ResponseContentToString {
    param($Content)
    if ($null -eq $Content) { return '' }
    if ($Content -is [byte[]]) { return [System.Text.Encoding]::UTF8.GetString($Content) }
    return [string]$Content
}

function Assert-InfraSettings {
    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'DB_USER', 'DB_PASSWORD', 'REDIS_PASSWORD', 'RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASS')) {
        [void](Get-RequiredSetting $name)
    }
}

function Assert-SdkSettings {
    if ((Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant() -ne 'sdk') { return }
    foreach ($name in @('FACE_MODELS', 'PHOTO_STORE')) { [void](Get-RequiredSetting $name) }
}

function Invoke-Build {
    $dockerfile = Join-Path $script:RootDir 'Dockerfile'
    if (-not (Test-Path -LiteralPath $dockerfile)) { throw "Dockerfile not found: $dockerfile" }
    Write-Step "Building image $($script:AppImage) (Vue + .NET 10 + C# face library)"
    Invoke-Compose -ComposeArgs @('build', 'app')
    Write-Step "Image built: $($script:AppImage)"
}

function Show-MiddlewareAddresses {
    $dbPort = [int](Get-Setting 'DB_PORT' '13306')
    $redisPort = [int](Get-Setting 'REDIS_PORT' '16379')
    $amqpPort = [int](Get-Setting 'RABBITMQ_PORT' '5673')
    $mgmtPort = [int](Get-Setting 'RABBITMQ_MANAGEMENT_PORT' '15673')
    Write-Step "Middleware: MySQL 127.0.0.1:$dbPort, Redis 127.0.0.1:$redisPort, RabbitMQ AMQP 127.0.0.1:$amqpPort / management 127.0.0.1:$mgmtPort"
}

function Start-Stack {
    Assert-InfraSettings
    Assert-SdkSettings
    if (-not (Test-Path -LiteralPath $script:ComposeFile)) {
        throw "Compose file not found: $($script:ComposeFile)"
    }
    Write-Step 'Starting application stack with docker compose (app, mysql, redis, rabbitmq)'
    Invoke-Compose -ComposeArgs @('up', '-d', '--build', '--wait')
    $port = [int](Get-Setting 'PORT' '8080')
    Write-Step "Application ready: http://127.0.0.1:$port/ (UI and /api on the same port)"
    Show-MiddlewareAddresses

    Write-Step 'Run deploy.ps1 verify to check all services.'
}

function Start-Infra {
    Assert-InfraSettings
    if (-not (Test-Path -LiteralPath $script:ComposeFile)) {
        throw "Compose file not found: $($script:ComposeFile)"
    }
    Write-Step 'Starting middleware only with docker compose (mysql, redis, rabbitmq)'
    Invoke-Compose -ComposeArgs @('up', '-d', '--wait', 'mysql', 'redis', 'rabbitmq')
    Show-MiddlewareAddresses
}

function Stop-Stack {
    if (-not (Test-Path -LiteralPath $script:ComposeFile)) { return }
    try {
        $probe = Invoke-ComposeCapture -ComposeArgs @('ps', '-q')
        if ($probe.ExitCode -ne 0) {
            Write-Warn 'Docker compose is unavailable; skipped stack stop.'
            return
        }
    } catch {
        Write-Warn 'Docker compose is unavailable; skipped stack stop.'
        return
    }
    Write-Step 'Stopping application and middleware with docker compose (volumes preserved)'
    Invoke-Compose -ComposeArgs @('down')
}

function Stop-Infra {
    if (-not (Test-Path -LiteralPath $script:ComposeFile)) { return }
    try {
        $probe = Invoke-ComposeCapture -ComposeArgs @('ps', '-q')
        if ($probe.ExitCode -ne 0) {
            Write-Warn 'Docker compose is unavailable; skipped middleware stop.'
            return
        }
    } catch {
        Write-Warn 'Docker compose is unavailable; skipped middleware stop.'
        return
    }
    Write-Step 'Stopping middleware containers with docker compose (volumes preserved)'
    Invoke-Compose -ComposeArgs @('stop', 'mysql', 'redis', 'rabbitmq')
}

function Show-ComposeStatus {
    try {
        $ids = Invoke-ComposeCapture -ComposeArgs @('ps', '-q')
    } catch {
        Write-Host ("  stack     unavailable: " + $_.Exception.Message)
        return
    }
    if ($ids.ExitCode -ne 0) {
        Write-Host '  stack     unavailable (docker engine or compose not reachable)'
        return
    }
    if ([string]::IsNullOrWhiteSpace($ids.Output)) {
        Write-Host '  stack     stopped (docker compose has no running containers)'
        return
    }
    $table = Invoke-ComposeCapture -ComposeArgs @('ps')
    Write-Host '  stack     docker compose services:'
    foreach ($line in ($table.Output -split "`r?`n")) { Write-Host ("    " + $line) }
}

function Invoke-Status {
    $port = [int](Get-Setting 'PORT' '8080')
    $faceMode = (Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant()
    Write-Step "Root: $($script:RootDir)"
    $pageStatus = Get-HttpStatus -Url "http://127.0.0.1:$port/"
    $healthStatus = Get-HttpStatus -Url "http://127.0.0.1:$port/actuator/health"
    Write-Host ("  app       http://127.0.0.1:{0}/ -> HTTP {1}" -f $port, $pageStatus)
    Write-Host ("  health    http://127.0.0.1:{0}/actuator/health -> HTTP {1}" -f $port, $healthStatus)
    Write-Host ("  face      mode={0}" -f $faceMode)
    Show-ComposeStatus
}

function Test-MySqlCompose {
    param([int]$Port)
    try {
        if (-not (Test-TcpPort -ComputerName '127.0.0.1' -Port $Port)) { return $false }
        $ids = Invoke-ComposeCapture -ComposeArgs @('ps', '-q', 'mysql')
        return ($ids.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($ids.Output))
    } catch {
        return $false
    }
}

function Test-RedisCompose {
    param([string]$Password)
    try {
        $result = Invoke-ComposeCapture -ComposeArgs @('exec', '-T', 'redis', 'redis-cli', '--no-auth-warning', '-a', $Password, 'ping')
        if ($result.ExitCode -ne 0) { return $false }
        return ($result.Output.ToUpperInvariant().Contains('PONG'))
    } catch {
        return $false
    }
}

function Test-RabbitMqCompose {
    param([int]$AmqpPort, [int]$ManagementPort)
    try {
        if (-not (Test-TcpPort -ComputerName '127.0.0.1' -Port $AmqpPort)) { return $false }
        if (-not (Test-TcpPort -ComputerName '127.0.0.1' -Port $ManagementPort)) { return $false }
        $result = Invoke-ComposeCapture -ComposeArgs @('exec', '-T', 'rabbitmq', 'rabbitmq-diagnostics', '-q', 'ping')
        return ($result.ExitCode -eq 0)
    } catch {
        return $false
    }
}

function Invoke-Verify {
    $port = [int](Get-Setting 'PORT' '8080')
    $dbPort = [int](Get-Setting 'DB_PORT' '13306')
    $redisPassword = Get-Setting 'REDIS_PASSWORD'
    $amqpPort = [int](Get-Setting 'RABBITMQ_PORT' '5673')
    $mgmtPort = [int](Get-Setting 'RABBITMQ_MANAGEMENT_PORT' '15673')
    $faceMode = (Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant()
    $failed = 0

    Write-Step 'Verifying deployment'

    $healthOk = $false
    $health = Get-HttpResponse -Url "http://127.0.0.1:$port/actuator/health"
    if ($null -ne $health) {
        $body = Convert-ResponseContentToString $health.Content
        $healthOk = ($health.StatusCode -eq 200 -and $body -match '"status"\s*:\s*"UP"')
    }
    if ($healthOk) {
        Write-Host '  [PASS] app health is UP'
    } else {
        Write-Host '  [FAIL] app health is not UP'
        $failed++
    }

    $pageOk = $false
    $page = Get-HttpResponse -Url "http://127.0.0.1:$port/"
    if ($null -ne $page -and $page.StatusCode -eq 200) {
        $html = Convert-ResponseContentToString $page.Content
        $pageOk = ($html -match 'id="app"')
    }
    if ($pageOk) {
        Write-Host '  [PASS] frontend page is served by the app container'
    } else {
        Write-Host '  [FAIL] frontend page is not served by the app container'
        $failed++
    }

    if (Test-MySqlCompose -Port $dbPort) {
        Write-Host ("  [PASS] MySQL compose service is running and 127.0.0.1:{0} is reachable" -f $dbPort)
    } else {
        Write-Host ("  [FAIL] MySQL compose service check failed (127.0.0.1:{0})" -f $dbPort)
        $failed++
    }

    if (Test-RedisCompose -Password $redisPassword) {
        Write-Host '  [PASS] Redis PING returned PONG'
    } else {
        Write-Host '  [FAIL] Redis PING check failed'
        $failed++
    }

    if (Test-RabbitMqCompose -AmqpPort $amqpPort -ManagementPort $mgmtPort) {
        Write-Host ("  [PASS] RabbitMQ is healthy (AMQP 127.0.0.1:{0}, management 127.0.0.1:{1})" -f $amqpPort, $mgmtPort)
    } else {
        Write-Host ("  [FAIL] RabbitMQ health check failed (AMQP port {0}, management port {1})" -f $amqpPort, $mgmtPort)
        $failed++
    }

    if ($faceMode -eq 'sdk') {
        if (!$healthOk -or ($body | ConvertFrom-Json).face -ne "ready") {
            Write-Host "  [FAIL] FaceRecognitionDotNet unavailable"
            $failed++
        } else { Write-Host "  [PASS] FaceRecognitionDotNet loaded" }
    } else {
        Write-Host ("  [SKIP] face verification (FACE_MODE={0})" -f $faceMode)
    }

    if ($failed -gt 0) {
        Write-Host ("[deploy] Verify failed: {0} check(s) failed" -f $failed)
        exit 1
    }
    Write-Host '[deploy] Verify passed'
}

if ([string]::IsNullOrWhiteSpace($EnvFile)) { $EnvFile = Join-Path $script:DeployDir '.env' }
$script:EnvFile = $EnvFile
Import-EnvFile -Path $EnvFile

switch ($Action) {
    'build'      { Invoke-Build }
    'start'      { Start-Stack }
    'stop'       { Stop-Stack }
    'restart'    { Stop-Stack; Start-Stack }
    'status'     { Invoke-Status }
    'verify'     { Invoke-Verify }
    'infra-up'   { Start-Infra }
    'infra-down' { Stop-Infra }
}
