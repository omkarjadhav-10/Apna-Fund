$ErrorActionPreference = 'Stop'
if (!(Test-Path '.env')) {
    $values = foreach ($line in Get-Content '.env.example') {
        if ($line -eq 'COMPOSE_PROJECT_NAME=') {
            'COMPOSE_PROJECT_NAME=apna-' + [guid]::NewGuid().ToString('N').Substring(0, 10)
        } elseif ($line.EndsWith('_PASSWORD=')) {
            $line + [guid]::NewGuid().ToString('N')
        } else {
            $line
        }
    }
    $values | Set-Content -Encoding ascii '.env'
}

if (!(Test-Path '.local/gateway.p12')) {
    New-Item -ItemType Directory -Force '.local' | Out-Null
    $settings = Get-Content '.env' -Raw | ConvertFrom-StringData
    $env:APNA_STORE_PASS = $settings.GATEWAY_KEYSTORE_PASSWORD
    try {
        & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -alias gateway -keyalg RSA -keysize 3072 `
            -storetype PKCS12 -keystore .local/gateway.p12 -storepass:env APNA_STORE_PASS `
            -validity 365 -dname 'CN=localhost' -ext 'SAN=dns:localhost,ip:127.0.0.1,ip:10.0.2.2'
        if ($LASTEXITCODE) { throw 'Gateway key generation failed' }
        & "$env:JAVA_HOME\bin\keytool.exe" -exportcert -rfc -alias gateway -keystore .local/gateway.p12 `
            -storepass:env APNA_STORE_PASS -file .local/gateway.pem
        if ($LASTEXITCODE) { throw 'Certificate export failed' }
    } finally {
        Remove-Item Env:APNA_STORE_PASS -ErrorAction SilentlyContinue
    }
}

$settings = Get-Content '.env' -Raw | ConvertFrom-StringData
if (!$settings.IDENTITY_KEYSTORE_PASSWORD) {
    $settings.IDENTITY_KEYSTORE_PASSWORD = [guid]::NewGuid().ToString('N')
    Add-Content -Encoding ascii .env "IDENTITY_KEYSTORE_PASSWORD=$($settings.IDENTITY_KEYSTORE_PASSWORD)"
}
$env:APNA_STORE_PASS = $settings.IDENTITY_KEYSTORE_PASSWORD
try {
    foreach ($alias in 'identity-service', 'signing') {
        $store = ".local/$alias.p12"
        if (!(Test-Path $store)) {
            & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -alias $alias -keyalg RSA -keysize 3072 `
                -storetype PKCS12 -keystore $store -storepass:env APNA_STORE_PASS `
                -validity 365 -dname "CN=$alias" -ext "SAN=dns:$alias"
            if ($LASTEXITCODE) { throw "Failed to generate $alias" }
        }
        & "$env:JAVA_HOME\bin\keytool.exe" -exportcert -rfc -alias $alias -keystore $store `
            -storepass:env APNA_STORE_PASS -file ".local/$alias.pem"
        if ($LASTEXITCODE) { throw "Failed to export $alias" }
    }
} finally {
    Remove-Item Env:APNA_STORE_PASS -ErrorAction SilentlyContinue
}

foreach ($key in 'FUND_KEYSTORE_PASSWORD', 'FUND_SERVICE_TOKEN') {
    if (!$settings[$key]) {
        $settings[$key] = [guid]::NewGuid().ToString('N')
        Add-Content -Encoding ascii .env "$key=$($settings[$key])"
    }
}
$env:APNA_STORE_PASS = $settings.FUND_KEYSTORE_PASSWORD
try {
    if (!(Test-Path '.local/fund-service.p12')) {
        & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -alias fund-service -keyalg RSA -keysize 3072 `
            -storetype PKCS12 -keystore .local/fund-service.p12 -storepass:env APNA_STORE_PASS `
            -validity 365 -dname 'CN=fund-service' -ext 'SAN=dns:fund-service,ip:127.0.0.1,dns:localhost'
        if ($LASTEXITCODE) { throw 'Failed to generate Fund certificate' }
    }
    & "$env:JAVA_HOME\bin\keytool.exe" -exportcert -rfc -alias fund-service -keystore .local/fund-service.p12 `
        -storepass:env APNA_STORE_PASS -file .local/fund-service.pem
    if ($LASTEXITCODE) { throw 'Failed to export Fund certificate' }
} finally {
    Remove-Item Env:APNA_STORE_PASS -ErrorAction SilentlyContinue
}
