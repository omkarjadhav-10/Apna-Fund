# Run from the repository root after infrastructure/setup.ps1.
$ErrorActionPreference = 'Stop'
if (!(Select-String -Path .env -Pattern '^FINANCIAL_BOOTSTRAP_TOKEN=.+' -Quiet)) {
    Add-Content -Encoding ascii .env ("FINANCIAL_BOOTSTRAP_TOKEN=" + [guid]::NewGuid().ToString('N'))
}
$settings = @{}
foreach ($line in Get-Content .env) {
    if ($line -match '^FINANCIAL_KEYSTORE_PASSWORD=(.*)') { $settings.FINANCIAL_KEYSTORE_PASSWORD = $Matches[1] }
}
if (!$settings.FINANCIAL_KEYSTORE_PASSWORD) {
    $settings.FINANCIAL_KEYSTORE_PASSWORD = [guid]::NewGuid().ToString('N')
    Add-Content -Encoding ascii .env "FINANCIAL_KEYSTORE_PASSWORD=$($settings.FINANCIAL_KEYSTORE_PASSWORD)"
}
$previous = $env:APNA_STORE_PASS
try {
    $env:APNA_STORE_PASS = $settings.FINANCIAL_KEYSTORE_PASSWORD
    if (!(Test-Path '.local/financial.p12')) {
        & "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -alias financial -keyalg RSA -keysize 3072 `
            -storetype PKCS12 -keystore .local/financial.p12 -storepass:env APNA_STORE_PASS `
            -validity 365 -dname 'CN=financial-service' -ext 'SAN=dns:financial-service'
        if ($LASTEXITCODE) { throw 'Failed to generate Financial certificate' }
    }
    & "$env:JAVA_HOME/bin/keytool.exe" -exportcert -rfc -alias financial -keystore .local/financial.p12 `
        -storepass:env APNA_STORE_PASS -file .local/financial.pem
    if ($LASTEXITCODE) { throw 'Failed to export Financial certificate' }
} finally {
    $env:APNA_STORE_PASS = $previous
}
