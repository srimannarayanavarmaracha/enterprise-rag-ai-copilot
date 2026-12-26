
[CmdletBinding()]
param(
    [switch]$Force,
    [switch]$RotateDatabaseCredentials
)

$ErrorActionPreference = "Stop"
if ($RotateDatabaseCredentials) {
    throw "Database credential rotation is disabled. Local files must not be rotated independently of PostgreSQL roles."
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$secretDirectory = Join-Path $repoRoot "secrets"

$redisPasswordPath = Join-Path $secretDirectory "redis_password.txt"
$redisAclPath = Join-Path $secretDirectory "users.acl"

$runtimePasswordPath = Join-Path $secretDirectory "db_runtime_password.txt"
$migratorPasswordPath = Join-Path $secretDirectory "db_migrator_password.txt"

New-Item -ItemType Directory -Path $secretDirectory -Force | Out-Null

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
# Required Compose secret file; external AI providers remain disabled.
$geminiPlaceholder = Join-Path $secretDirectory "gemini_api_key.txt"

if (-not (Test-Path -LiteralPath $geminiPlaceholder)) {
    [System.IO.File]::WriteAllText(
        $geminiPlaceholder, "disabled", $utf8NoBom
    )
}

function New-LocalSecret {
    param([string]$Path)

    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()

    try {
        $rng.GetBytes($bytes)
    }
    finally {
        $rng.Dispose()
    }

    $value = [Convert]::ToBase64String($bytes)
    $value = $value.TrimEnd("=").Replace("+", "-").Replace("/", "_")

    [System.IO.File]::WriteAllText($Path, $value, $utf8NoBom)
}

# Preserve existing Redis behavior. Never rotate Redis unless -Force is supplied.
$redisExists = (Test-Path $redisPasswordPath) -or (Test-Path $redisAclPath)

if ($Force) {
    New-LocalSecret -Path $redisPasswordPath

    $redisPassword = [System.IO.File]::ReadAllText($redisPasswordPath)

    $acl = @(
        "user default off"
        "user ragapp on >$redisPassword ~auth:* +ping +incr +expire +exists +set +ttl +del +eval +evalsha"
    ) -join "`n"

    [System.IO.File]::WriteAllText($redisAclPath, $acl + "`n", $utf8NoBom)

    Write-Host "Redis credentials rotated."
}
elseif (-not $redisExists) {
    New-LocalSecret -Path $redisPasswordPath

    $redisPassword = [System.IO.File]::ReadAllText($redisPasswordPath)

    $acl = @(
        "user default off"
        "user ragapp on >$redisPassword ~auth:* +ping +incr +expire +exists +set +ttl +del +eval +evalsha"
    ) -join "`n"

    [System.IO.File]::WriteAllText($redisAclPath, $acl + "`n", $utf8NoBom)

    Write-Host "Redis credentials created."
}
else {
    Write-Host "Existing Redis credentials preserved."
}

# PostgreSQL credentials are independent of Redis credentials.
$databaseSecrets = @(
    $runtimePasswordPath,
    $migratorPasswordPath
)

foreach ($path in $databaseSecrets) {
    if ((Test-Path $path) -and -not $RotateDatabaseCredentials) {
        Write-Host "Existing PostgreSQL secret preserved: $(Split-Path $path -Leaf)"
        continue
    }

    New-LocalSecret -Path $path
    Write-Host "PostgreSQL secret generated: $(Split-Path $path -Leaf)"
}

# Restrict access to the current Windows user and SYSTEM.
try {
    $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name

    & icacls $secretDirectory /inheritance:r /grant:r `
        "$($identity):(OI)(CI)F" "SYSTEM:(OI)(CI)F" /T | Out-Null

    if ($LASTEXITCODE -ne 0) {
        Write-Warning "Could not apply Windows ACLs automatically. Restrict access manually."
    }
}
catch {
    Write-Warning "Could not apply Windows ACLs automatically. Restrict access manually."
}

Write-Host "Local secret provisioning completed. Secret values were not displayed."
