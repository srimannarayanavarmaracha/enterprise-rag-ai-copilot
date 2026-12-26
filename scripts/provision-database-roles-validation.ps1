$ErrorActionPreference = "Stop"

# Fixed allowlisted disposable validation target.
$container = "rag-role-validation-v2"
$database = "role_validation_v2"
$expectedImage = "pgvector/pgvector:pg16"

$repoRoot = Split-Path -Parent $PSScriptRoot
$sqlFile = Join-Path $PSScriptRoot "provision-database-roles.sql"
$runtimeFile = Join-Path $repoRoot "secrets\db_runtime_password.txt"
$migratorFile = Join-Path $repoRoot "secrets\db_migrator_password.txt"

$confirmationPhrase = "PROVISION role_validation_v2 ONLY"

foreach ($file in @($sqlFile, $runtimeFile, $migratorFile)) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        throw "Required file missing: $([System.IO.Path]::GetFileName($file))"
    }
}

$containerInfo = & docker inspect --format '{{.Name}}|{{.State.Status}}|{{.Config.Image}}' $container
if ($LASTEXITCODE -ne 0) {
    throw "Allowlisted validation container does not exist."
}

$expectedContainerInfo = "/$container|running|$expectedImage"
if ($containerInfo -cne $expectedContainerInfo) {
    throw "Container identity mismatch. Refusing to execute."
}

$dbIdentity = & docker exec $container psql -X -A -t `
    -U postgres -d $database `
    -v ON_ERROR_STOP=1 `
    -c "SELECT current_database() || '|' || current_user;"

if ($LASTEXITCODE -ne 0 -or $dbIdentity.Trim() -cne "$database|postgres") {
    throw "Database identity verification failed."
}

Write-Host ""
Write-Host "FIXED DISPOSABLE TARGET:"
Write-Host "Container: $container"
Write-Host "Database:  $database"
Write-Host "Image:     $expectedImage"
Write-Host ""
Write-Host "This operation creates roles and transfers ownership in this disposable database only."
Write-Host "It does not target the persistent ragcopilot database."
Write-Host ""

$confirmation = Read-Host "Type exactly: $confirmationPhrase"

if ($confirmation -cne $confirmationPhrase) {
    throw "Confirmation mismatch. Nothing executed."
}

$runtimeStage = "/tmp/rag_runtime_password_validation"
$migratorStage = "/tmp/rag_migrator_password_validation"
$sqlStage = "/tmp/provision_database_roles_validation.sql"

try {
    & docker cp $runtimeFile "${container}:${runtimeStage}"
    if ($LASTEXITCODE -ne 0) {
        throw "Runtime credential staging failed."
    }

    & docker cp $migratorFile "${container}:${migratorStage}"
    if ($LASTEXITCODE -ne 0) {
        throw "Migrator credential staging failed."
    }

    & docker cp $sqlFile "${container}:${sqlStage}"
    if ($LASTEXITCODE -ne 0) {
        throw "SQL staging failed."
    }

    $bootstrap = @"
set -eu

cleanup() {
    rm -f "$runtimeStage" "$migratorStage" "$sqlStage"
}
trap cleanup EXIT HUP INT TERM

chmod 600 "$runtimeStage" "$migratorStage"

export RAG_TARGET_DATABASE='$database'
export RAG_RUNTIME_PASSWORD=`$(cat "$runtimeStage")
export RAG_MIGRATOR_PASSWORD=`$(cat "$migratorStage")

psql -X -v ON_ERROR_STOP=1 -U postgres -d '$database' -f '$sqlStage'
"@

    $bootstrap | & docker exec -i $container sh -s

    if ($LASTEXITCODE -ne 0) {
        throw "Provisioning failed. PostgreSQL returned a nonzero exit code."
    }

    Write-Host "Disposable database provisioning completed successfully."
}
finally {
    & docker exec $container sh -c "rm -f $runtimeStage $migratorStage $sqlStage" 2>$null | Out-Null
}
