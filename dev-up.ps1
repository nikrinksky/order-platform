# dev-up.ps1
# Starts the local stack with Docker Compose and waits until it is actually ready. The compose
# exit code is propagated, so a failed build or a container that cannot start stops the script
# instead of printing "ready" over a broken environment.

$ErrorActionPreference = "Stop"

function Invoke-Compose {
    param([string[]]$Arguments)
    if ($script:ComposeV2) {
        & docker compose @Arguments
    } else {
        & docker-compose @Arguments
    }
}

function Get-DotEnvValue {
    param([string]$Path, [string]$Key)
    foreach ($line in Get-Content -LiteralPath $Path) {
        if ($line -match "^\s*$([regex]::Escape($Key))\s*=\s*(.*)$") {
            $value = $Matches[1].Trim()
            if ($value.Length -ge 2 -and ($value.StartsWith('"') -or $value.StartsWith("'"))) {
                $value = $value.Substring(1, $value.Length - 2)
            }
            return $value
        }
    }
    return $null
}

Write-Host "Starting Order Platform..." -ForegroundColor Cyan

# "docker --version" succeeds even while the daemon is down, so ask the daemon itself.
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host "Docker is not running. Start Docker Desktop and try again." -ForegroundColor Red
    exit 1
}

& docker compose version *> $null
$script:ComposeV2 = ($LASTEXITCODE -eq 0)
if (-not $script:ComposeV2) {
    & docker-compose version *> $null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Docker Compose is not installed (neither 'docker compose' nor 'docker-compose')." -ForegroundColor Red
        exit 1
    }
}

# auth-service declares jwt.secret as ${JWT_SECRET} with no default and refuses to start without
# it; the failure otherwise shows up much later as a 401 on login with no reason in the response.
$envFile = Join-Path $PSScriptRoot ".env"
if (-not (Test-Path -LiteralPath $envFile)) {
    Write-Host ".env not found: it holds JWT_SECRET, without which auth-service does not start." -ForegroundColor Red
    Write-Host "Create it from the template and fill in the values:" -ForegroundColor Yellow
    Write-Host "  Copy-Item .env.example .env" -ForegroundColor Yellow
    exit 1
}

$jwtSecret = $env:JWT_SECRET
if (-not $jwtSecret) { $jwtSecret = Get-DotEnvValue -Path $envFile -Key "JWT_SECRET" }
if (-not $jwtSecret) {
    Write-Host "JWT_SECRET is empty. Set it in .env or in the environment." -ForegroundColor Red
    exit 1
}
if ($jwtSecret.Length -lt 32) {
    Write-Host "JWT_SECRET is shorter than 32 characters; auth-service will reject it." -ForegroundColor Red
    exit 1
}

Write-Host "Starting infrastructure with Docker Compose..." -ForegroundColor Yellow
Invoke-Compose -Arguments @("--profile", "dev", "up", "-d")
if ($LASTEXITCODE -ne 0) {
    Write-Host "docker compose up failed (exit code $LASTEXITCODE). See the output above." -ForegroundColor Red
    exit $LASTEXITCODE
}

# Wait for real readiness instead of a fixed pause: a container without a healthcheck counts as
# started once it runs, one with a healthcheck must report "healthy".
$timeoutSeconds = 180
Write-Host "Waiting for containers to become healthy (timeout: ${timeoutSeconds}s)..." -ForegroundColor Yellow
$deadline = (Get-Date).AddSeconds($timeoutSeconds)
while ($true) {
    $ids = @(Invoke-Compose -Arguments @("--profile", "dev", "ps", "-q") | Where-Object { $_ })
    if ($ids.Count -eq 0) {
        Write-Host "No containers found for this project." -ForegroundColor Red
        exit 1
    }

    $states = @(& docker inspect --format "{{.Name}}={{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}" @ids 2>$null)
    $notReady = @()
    $failed = @()
    foreach ($entry in $states) {
        $name, $state = $entry -split "=", 2
        switch ($state) {
            "healthy" { }
            "running" { }
            "exited" { $failed += "$name ($state)" }
            "dead" { $failed += "$name ($state)" }
            default { $notReady += "$name ($state)" }
        }
    }

    if ($failed.Count -gt 0) {
        Write-Host "Containers failed to start: $($failed -join ', ')" -ForegroundColor Red
        Write-Host "Inspect the logs with: docker compose logs <service>" -ForegroundColor Yellow
        exit 1
    }
    if ($notReady.Count -eq 0) { break }

    if ((Get-Date) -gt $deadline) {
        Write-Host "Timed out waiting for: $($notReady -join ', ')" -ForegroundColor Red
        Write-Host "Inspect the logs with: docker compose logs <service>" -ForegroundColor Yellow
        exit 1
    }
    Start-Sleep -Seconds 3
}

Write-Host ""
Write-Host "Infrastructure is ready!" -ForegroundColor Green
Write-Host ""
Write-Host "Access Points:" -ForegroundColor Cyan
Write-Host "  Auth Service (Docker): http://localhost:8090"
Write-Host "  PostgreSQL: localhost:5432 (platform/dev123)"
Write-Host "  MongoDB: localhost:27017 (admin/dev123)"
Write-Host "  Redis: localhost:6379"
Write-Host ""
Write-Host "Development Tools:" -ForegroundColor Cyan
Write-Host "  pgAdmin: http://localhost:5050 (admin@orderplatform.com/admin)"
Write-Host "  mongo-express: http://localhost:8087 (admin/admin)"
Write-Host "  redis-commander: http://localhost:8088"
Write-Host ""
Write-Host "Swagger Documentation:" -ForegroundColor Yellow
Write-Host "  http://localhost:8090/swagger-ui.html"
Write-Host "  http://localhost:8090/api-docs"
Write-Host ""
Write-Host "API Gateway: http://localhost:8080" -ForegroundColor Cyan
Write-Host ""
Write-Host "To stop: ./dev-down.ps1" -ForegroundColor Yellow

# Show running containers
Write-Host ""
Write-Host "Running containers:" -ForegroundColor Cyan
Invoke-Compose -Arguments @("--profile", "dev", "ps")