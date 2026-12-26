# Run from repository root after infrastructure/setup.ps1 and docker compose up -d --wait postgres.
$ErrorActionPreference = 'Stop'
$container = docker compose ps -q postgres
if ($LASTEXITCODE -or !$container) { throw 'Start the local Compose postgres service first.' }
$changelog = Join-Path $PSScriptRoot 'src/main/resources/db/changelog'
$settings = @{}
foreach ($line in Get-Content .env) {
    if ($line -match '^FINANCIAL_MIGRATION_PASSWORD=(.*)') { $settings.FINANCIAL_MIGRATION_PASSWORD = $Matches[1] }
}
$previous = $env:LIQUIBASE_COMMAND_PASSWORD
try {
    $env:LIQUIBASE_COMMAND_PASSWORD = $settings.FINANCIAL_MIGRATION_PASSWORD
    docker run --rm --network "container:$container" -v "${changelog}:/liquibase/changelog:ro" `
        -e LIQUIBASE_COMMAND_PASSWORD liquibase/liquibase:4.31.1 `
        --url=jdbc:postgresql://127.0.0.1:5432/financial_db --username=financial_migration `
        --changelog-file=changelog/db.changelog-master.sql update --context-filter=local-demo
    if ($LASTEXITCODE) { throw 'Financial migration failed.' }
} finally {
    $env:LIQUIBASE_COMMAND_PASSWORD = $previous
}
