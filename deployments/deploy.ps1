<#
Deployment helper for the week-01 attendance system.

Usage (from the dev repository root or any directory):
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 build
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 start
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 verify
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 status
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 stop
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 restart
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-up
  powershell -ExecutionPolicy Bypass -File deployments/deploy.ps1 infra-down

Middleware (MySQL 8, Redis 7, RabbitMQ 3) runs in Docker Compose using
deployments/docker-compose.yml. Settings are read from deployments/.env if
present; existing process environment variables take precedence.
Runtime logs and PID files are written to deployments/.run/.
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
$script:RunDir = Join-Path $script:DeployDir '.run'
$script:ComposeFile = Join-Path $script:DeployDir 'docker-compose.yml'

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

function Ensure-RunDir {
    if (-not (Test-Path -LiteralPath $script:RunDir)) {
        New-Item -ItemType Directory -Path $script:RunDir | Out-Null
    }
}

function Get-PidPath {
    param([string]$Name)
    return (Join-Path $script:RunDir ($Name + '.pid'))
}

function Get-TrackedProcess {
    param([string]$Name)
    $path = Get-PidPath $Name
    if (-not (Test-Path -LiteralPath $path)) { return $null }
    $text = Get-Content -LiteralPath $path -ErrorAction SilentlyContinue | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($text)) { return $null }
    $processId = 0
    if (-not [int]::TryParse($text.Trim(), [ref]$processId)) { return $null }
    return (Get-Process -Id $processId -ErrorAction SilentlyContinue)
}

function Save-Pid {
    param([string]$Name, [int]$ProcessId)
    Ensure-RunDir
    Set-Content -LiteralPath (Get-PidPath $Name) -Value $ProcessId -Encoding Ascii
}

function Remove-PidFile {
    param([string]$Name)
    $path = Get-PidPath $Name
    if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Force }
}

function Stop-ProcessTree {
    param([int]$ProcessId)
    $proc = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if ($null -eq $proc) { return $false }
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $taskkill = Get-Command taskkill.exe -ErrorAction SilentlyContinue
        if ($null -ne $taskkill) {
            & taskkill.exe /PID $ProcessId /T /F 2>$null | Out-Null
        } else {
            Stop-Process -Id $ProcessId -Force -ErrorAction SilentlyContinue
        }
    } finally {
        $ErrorActionPreference = $previous
    }
    Start-Sleep -Milliseconds 500
    return $true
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

function Get-HttpStatus {
    param([string]$Url, [int]$TimeoutSec = 3)
    try {
        $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec $TimeoutSec -Method Get
        return [int]$response.StatusCode
    } catch {
        return 0
    }
}

function Convert-ResponseContentToString {
    param($Content)
    if ($null -eq $Content) { return '' }
    if ($Content -is [byte[]]) { return [System.Text.Encoding]::UTF8.GetString($Content) }
    return [string]$Content
}

function Get-ComposeCommand {
    $docker = Get-Command docker.exe -ErrorAction SilentlyContinue
    if ($null -eq $docker) { $docker = Get-Command docker -ErrorAction SilentlyContinue }
    if ($null -eq $docker) {
        throw 'docker not found in PATH (Docker Desktop or Rancher Desktop with Docker Compose v2 is required).'
    }
    return $docker
}

function Invoke-Compose {
    param([string[]]$ComposeArgs)
    $docker = Get-ComposeCommand
    $arguments = @('compose', '--progress', 'quiet', '-f', $script:ComposeFile)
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
    $docker = Get-ComposeCommand
    $arguments = @('compose', '-f', $script:ComposeFile)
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

function Assert-InfraSettings {
    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'DB_USER', 'DB_PASSWORD', 'REDIS_PASSWORD', 'RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASS')) {
        [void](Get-RequiredSetting $name)
    }
}

function Start-Infra {
    Assert-InfraSettings
    if (-not (Test-Path -LiteralPath $script:ComposeFile)) {
        throw "Compose file not found: $($script:ComposeFile)"
    }
    Write-Step 'Starting middleware with docker compose (mysql, redis, rabbitmq)'
    Invoke-Compose -ComposeArgs @('up', '-d', '--wait')
    $dbPort = [int](Get-Setting 'DB_PORT' '13306')
    $redisPort = [int](Get-Setting 'REDIS_PORT' '16379')
    $amqpPort = [int](Get-Setting 'RABBITMQ_PORT' '5673')
    $mgmtPort = [int](Get-Setting 'RABBITMQ_MANAGEMENT_PORT' '15673')
    Write-Step "Middleware ready: MySQL 127.0.0.1:$dbPort, Redis 127.0.0.1:$redisPort, RabbitMQ AMQP 127.0.0.1:$amqpPort / management 127.0.0.1:$mgmtPort"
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
    Write-Step 'Stopping middleware with docker compose (volumes preserved)'
    Invoke-Compose -ComposeArgs @('down')
}

function Show-InfraStatus {
    try {
        $ids = Invoke-ComposeCapture -ComposeArgs @('ps', '-q')
    } catch {
        Write-Host ("  infra     unavailable: " + $_.Exception.Message)
        return
    }
    if ($ids.ExitCode -ne 0) {
        Write-Host '  infra     unavailable (docker engine or compose not reachable)'
        return
    }
    if ([string]::IsNullOrWhiteSpace($ids.Output)) {
        Write-Host '  infra     stopped (docker compose has no running containers)'
        return
    }
    $table = Invoke-ComposeCapture -ComposeArgs @('ps')
    Write-Host '  infra     docker compose services:'
    foreach ($line in ($table.Output -split "`r?`n")) { Write-Host ("    " + $line) }
}

function Get-FaceHealth {
    param([int]$Port)
    $curl = Get-Command curl.exe -ErrorAction SilentlyContinue
    if ($null -eq $curl) { return $null }
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $ca = Get-Setting 'FACE_CA'
        $tlsArgs = @()
        if ($ca) { $tlsArgs = @('--cacert', $ca) }
        $output = & $curl.Source @tlsArgs -fs --max-time 3 "https://127.0.0.1:$Port/health" 2>$null
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($exitCode -ne 0 -or $output -notmatch '"matcher"\s*:\s*"EasyAi-Face"') { return $null }
    return (($output | Out-String).Trim())
}

function Get-JarPath {
    $output = Get-Setting 'BUILD_OUTPUT'
    if ([string]::IsNullOrWhiteSpace($output)) {
        $output = Join-Path $script:RootDir 'target'
    } elseif (-not [IO.Path]::IsPathRooted($output)) {
        $output = Join-Path $script:RootDir $output
    }
    return (Join-Path $output 'attendance-1.0.0.jar')
}

function Get-FrontendProbeHost {
    $frontendHost = Get-Setting 'FRONTEND_HOST' '127.0.0.1'
    if ($frontendHost -eq '0.0.0.0' -or $frontendHost -eq '::') { return '127.0.0.1' }
    return $frontendHost
}

function Start-FaceService {
    $mode = (Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant()
    if ($mode -ne 'sdk') {
        Write-Step "Face service skipped (FACE_MODE=$mode)"
        return
    }
    $existing = Get-TrackedProcess 'face'
    if ($null -ne $existing) {
        Write-Step "Face service already running (PID $($existing.Id))"
        return
    }
    $java = Get-Command java -ErrorAction Stop
    foreach ($name in @('FACE_SECRET', 'PHOTO_STORE', 'FACE_MODELS', 'FACE_PFX', 'FACE_PFX_PASSWORD')) {
        [void](Get-RequiredSetting $name)
    }
    $secret = Get-RequiredSetting 'FACE_SECRET'
    if ($secret.Length -lt 32) { throw 'FACE_SECRET must be at least 32 characters.' }
    $facePort = [int](Get-Setting 'FACE_PORT' '19445')
    $faceUrl = Get-Setting 'FACE_URL' "https://127.0.0.1:$facePort/face"
    [Environment]::SetEnvironmentVariable('FACE_URL', $faceUrl, 'Process')
    if ((Get-Setting 'JAVA_TOOL_OPTIONS' '') -notmatch 'trustStore=') {
        Write-Warn 'FACE_MODE=sdk requires a JVM truststore for the face certificate. Configure JAVA_TOOL_OPTIONS with -Djavax.net.ssl.trustStore=... per docs/tech/face-service.md if not already set.'
    }
    $jar = Join-Path $script:RootDir 'src/face/target/attendance-face.jar'
    if (-not (Test-Path -LiteralPath $jar)) { throw "Face jar not found: $jar. Build with FACE_MODE=sdk first." }
    Ensure-RunDir
    Write-Step "Starting face service on 127.0.0.1:$facePort"
    $proc = Start-Process -FilePath $java.Source -ArgumentList @('-Xmx512m', '-jar', ('"' + $jar + '"')) -WorkingDirectory $script:RootDir -RedirectStandardOutput (Join-Path $script:RunDir 'face.out.log') -RedirectStandardError (Join-Path $script:RunDir 'face.err.log') -PassThru -WindowStyle Hidden
    Save-Pid 'face' $proc.Id
    $deadline = (Get-Date).AddSeconds([int](Get-Setting 'FACE_WAIT_SECONDS' '120'))
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) { throw 'Face service exited early. See deployments/.run/face.err.log' }
        $health = Get-FaceHealth -Port $facePort
        if (-not [string]::IsNullOrWhiteSpace($health)) {
            Write-Step 'Face service is healthy'
            return
        }
        Start-Sleep -Milliseconds 1000
    }
    throw "Face service did not become healthy on port $facePort in time."
}

function Start-Backend {
    $existing = Get-TrackedProcess 'backend'
    if ($null -ne $existing) {
        Write-Step "Backend already running (PID $($existing.Id))"
        return
    }
    $java = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($null -eq $java) { $java = Get-Command java -ErrorAction SilentlyContinue }
    if ($null -eq $java) { throw 'java not found in PATH (JDK 21 required).' }
    $jar = Get-JarPath
    if (-not (Test-Path -LiteralPath $jar)) { throw "Jar not found: $jar. Run deploy.ps1 build first." }
    [void](Get-RequiredSetting 'DB_PASSWORD')
    $backendPort = [int](Get-Setting 'PORT' '8080')
    Ensure-RunDir
    Write-Step "Starting backend on 127.0.0.1:$backendPort"
    $proc = Start-Process -FilePath $java.Source -ArgumentList @('-Duser.timezone=UTC', '-jar', ('"' + $jar + '"')) -WorkingDirectory $script:RootDir -RedirectStandardOutput (Join-Path $script:RunDir 'backend.out.log') -RedirectStandardError (Join-Path $script:RunDir 'backend.err.log') -PassThru -WindowStyle Hidden
    Save-Pid 'backend' $proc.Id
    $healthUrl = "http://127.0.0.1:$backendPort/actuator/health"
    $deadline = (Get-Date).AddSeconds([int](Get-Setting 'BACKEND_WAIT_SECONDS' '90'))
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) { throw "Backend exited early with code $($proc.ExitCode). See deployments/.run/backend.err.log" }
        try {
            $response = Invoke-WebRequest -Uri $healthUrl -UseBasicParsing -TimeoutSec 2 -Method Get
            $body = Convert-ResponseContentToString $response.Content
            if ($response.StatusCode -eq 200 -and $body -match '"status"\s*:\s*"UP"') {
                Write-Step 'Backend is healthy'
                return
            }
        } catch { }
        Start-Sleep -Milliseconds 1000
    }
    throw "Backend did not become healthy in time: $healthUrl"
}

function Start-Frontend {
    $existing = Get-TrackedProcess 'frontend'
    if ($null -ne $existing) {
        Write-Step "Frontend already running (PID $($existing.Id))"
        return
    }
    $node = Get-Command node.exe -ErrorAction SilentlyContinue
    if ($null -eq $node) { $node = Get-Command node -ErrorAction SilentlyContinue }
    if ($null -eq $node) { throw 'node not found in PATH (Node.js 22 required).' }
    $frontendDir = Join-Path $script:RootDir 'frontend'
    $viteBin = Join-Path $frontendDir 'node_modules/vite/bin/vite.js'
    if (-not (Test-Path -LiteralPath $viteBin)) { throw 'Frontend dependencies missing. Run deploy.ps1 build first.' }
    $mode = (Get-Setting 'FRONTEND_MODE' 'preview').ToLowerInvariant()
    if ($mode -ne 'preview' -and $mode -ne 'dev') { throw "FRONTEND_MODE must be preview or dev, got: $mode" }
    if ($mode -eq 'preview' -and -not (Test-Path -LiteralPath (Join-Path $frontendDir 'dist/index.html'))) {
        throw 'Frontend dist missing. Run deploy.ps1 build first.'
    }
    $backendPort = [int](Get-Setting 'PORT' '8080')
    [Environment]::SetEnvironmentVariable('API_TARGET', "http://127.0.0.1:$backendPort", 'Process')
    $frontendHost = Get-Setting 'FRONTEND_HOST' '127.0.0.1'
    $frontendPort = [int](Get-Setting 'FRONTEND_PORT' '5173')
    $viteArgs = @(('"' + $viteBin + '"'))
    if ($mode -eq 'preview') { $viteArgs += 'preview' }
    $viteArgs += @('--host', $frontendHost, '--port', $frontendPort, '--strictPort')
    Ensure-RunDir
    Write-Step "Starting frontend ($mode) on ${frontendHost}:${frontendPort} -> API http://127.0.0.1:$backendPort"
    $proc = Start-Process -FilePath $node.Source -ArgumentList $viteArgs -WorkingDirectory $frontendDir -RedirectStandardOutput (Join-Path $script:RunDir 'frontend.out.log') -RedirectStandardError (Join-Path $script:RunDir 'frontend.err.log') -PassThru -WindowStyle Hidden
    Save-Pid 'frontend' $proc.Id
    $probeHost = Get-FrontendProbeHost
    $url = "http://${probeHost}:${frontendPort}/"
    $deadline = (Get-Date).AddSeconds([int](Get-Setting 'FRONTEND_WAIT_SECONDS' '30'))
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) { throw 'Frontend exited early. See deployments/.run/frontend.err.log' }
        if ((Get-HttpStatus -Url $url) -eq 200) {
            Write-Step "Frontend is ready: $url"
            return
        }
        Start-Sleep -Milliseconds 500
    }
    throw "Frontend did not become ready in time: $url"
}

function Invoke-Build {
    $mvn = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($null -eq $mvn) { $mvn = Get-Command mvn -ErrorAction SilentlyContinue }
    if ($null -eq $mvn) { throw 'Maven (mvn) not found in PATH.' }
    $npm = Get-Command npm.cmd -ErrorAction SilentlyContinue
    if ($null -eq $npm) { $npm = Get-Command npm -ErrorAction SilentlyContinue }
    if ($null -eq $npm) { throw 'npm not found in PATH.' }
    $output = Get-Setting 'BUILD_OUTPUT'
    if ([string]::IsNullOrWhiteSpace($output)) {
        $output = Join-Path $script:RootDir 'target'
    } elseif (-not [IO.Path]::IsPathRooted($output)) {
        $output = Join-Path $script:RootDir $output
    }
    $frontendDir = Join-Path $script:RootDir 'frontend'
    Write-Step "Building backend into $output"
    & $mvn.Source -B -ntp -f (Join-Path $script:RootDir 'pom.xml') "-Dbuild.output=$output" clean package '-DskipTests'
    if ($LASTEXITCODE -ne 0) { throw "Backend build failed with exit code $LASTEXITCODE" }
    if ((Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant() -eq 'sdk') {
        Write-Step 'Building EasyAi-Face service'
        & $mvn.Source -B -ntp -f (Join-Path $script:RootDir 'src/face/pom.xml') clean package
        if ($LASTEXITCODE -ne 0) { throw "Face build failed with exit code $LASTEXITCODE" }
    }
    Write-Step 'Installing frontend dependencies'
    & $npm.Source --prefix $frontendDir install
    if ($LASTEXITCODE -ne 0) { throw "Frontend install failed with exit code $LASTEXITCODE" }
    Write-Step 'Building frontend'
    & $npm.Source --prefix $frontendDir run build
    if ($LASTEXITCODE -ne 0) { throw "Frontend build failed with exit code $LASTEXITCODE" }
    Write-Step "Build finished. Jar: $(Get-JarPath)"
}

function Invoke-Start {
    Start-Infra
    Start-FaceService
    Start-Backend
    Start-Frontend
    Write-Step 'Deployment started. Run deploy.ps1 verify to check all services.'
}

function Invoke-Stop {
    foreach ($name in @('frontend', 'backend', 'face')) {
        $proc = Get-TrackedProcess $name
        if ($null -eq $proc) {
            Remove-PidFile $name
            Write-Step "$name is not running"
            continue
        }
        Write-Step "Stopping $name (PID $($proc.Id))"
        [void](Stop-ProcessTree -ProcessId $proc.Id)
        Remove-PidFile $name
    }
    Stop-Infra
}

function Invoke-Status {
    $backendPort = [int](Get-Setting 'PORT' '8080')
    $probeHost = Get-FrontendProbeHost
    $frontendPort = [int](Get-Setting 'FRONTEND_PORT' '5173')
    $faceMode = (Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant()
    $facePort = [int](Get-Setting 'FACE_PORT' '19445')
    Write-Step "Root: $($script:RootDir)"
    foreach ($name in @('face', 'backend', 'frontend')) {
        $proc = Get-TrackedProcess $name
        if ($null -eq $proc) {
            Write-Host ("  {0,-9} stopped" -f $name)
        } else {
            Write-Host ("  {0,-9} running (PID {1})" -f $name, $proc.Id)
        }
    }
    $backendStatus = Get-HttpStatus -Url "http://127.0.0.1:$backendPort/actuator/health"
    Write-Host ("  backend   http://127.0.0.1:{0}/actuator/health -> HTTP {1}" -f $backendPort, $backendStatus)
    $frontendStatus = Get-HttpStatus -Url "http://${probeHost}:${frontendPort}/"
    Write-Host ("  frontend  http://{0}:{1}/ -> HTTP {2}" -f $probeHost, $frontendPort, $frontendStatus)
    Write-Host ("  face      mode={0} port={1}" -f $faceMode, $facePort)
    if ($faceMode -eq 'sdk') {
        $health = Get-FaceHealth -Port $facePort
        if ([string]::IsNullOrWhiteSpace($health)) {
            Write-Host '  face      health unreachable'
        } else {
            Write-Host ("  face      health {0}" -f $health)
        }
    }
    Show-InfraStatus
}

function Test-MySqlCompose {
    param([string]$DbHost, [int]$Port)
    try {
        if (-not (Test-TcpPort -ComputerName $DbHost -Port $Port)) { return $false }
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
    $backendPort = [int](Get-Setting 'PORT' '8080')
    $probeHost = Get-FrontendProbeHost
    $frontendPort = [int](Get-Setting 'FRONTEND_PORT' '5173')
    $dbHost = Get-Setting 'DB_HOST' '127.0.0.1'
    $dbPort = [int](Get-Setting 'DB_PORT' '13306')
    $redisPassword = Get-Setting 'REDIS_PASSWORD'
    $amqpPort = [int](Get-Setting 'RABBITMQ_PORT' '5673')
    $mgmtPort = [int](Get-Setting 'RABBITMQ_MANAGEMENT_PORT' '15673')
    $faceMode = (Get-Setting 'FACE_MODE' 'disabled').ToLowerInvariant()
    $facePort = [int](Get-Setting 'FACE_PORT' '19445')
    $failed = 0

    Write-Step 'Verifying deployment'

    $backendOk = $false
    try {
        $response = Invoke-WebRequest -Uri "http://127.0.0.1:$backendPort/actuator/health" -UseBasicParsing -TimeoutSec 3 -Method Get
        $body = Convert-ResponseContentToString $response.Content
        $backendOk = ($response.StatusCode -eq 200 -and $body -match '"status"\s*:\s*"UP"')
    } catch {
        $backendOk = $false
    }
    if ($backendOk) {
        Write-Host '  [PASS] backend health is UP'
    } else {
        Write-Host '  [FAIL] backend health is not UP'
        $failed++
    }

    if ((Get-HttpStatus -Url "http://${probeHost}:${frontendPort}/") -eq 200) {
        Write-Host '  [PASS] frontend is reachable'
    } else {
        Write-Host '  [FAIL] frontend is not reachable'
        $failed++
    }

    if (Test-MySqlCompose -DbHost $dbHost -Port $dbPort) {
        Write-Host ("  [PASS] MySQL compose service is running and {0}:{1} is reachable" -f $dbHost, $dbPort)
    } else {
        Write-Host ("  [FAIL] MySQL compose service check failed ({0}:{1})" -f $dbHost, $dbPort)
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
        $health = Get-FaceHealth -Port $facePort
        if ([string]::IsNullOrWhiteSpace($health)) {
            Write-Host ("  [FAIL] face service health on port {0}" -f $facePort)
            $failed++
        } else {
            Write-Host ("  [PASS] face service health: {0}" -f $health)
        }
    } else {
        Write-Host ("  [SKIP] face service (FACE_MODE={0})" -f $faceMode)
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
    'start'      { Invoke-Start }
    'stop'       { Invoke-Stop }
    'restart'    { Invoke-Stop; Invoke-Start }
    'status'     { Invoke-Status }
    'verify'     { Invoke-Verify }
    'infra-up'   { Start-Infra }
    'infra-down' { Stop-Infra }
}
