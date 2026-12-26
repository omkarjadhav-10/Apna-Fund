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
