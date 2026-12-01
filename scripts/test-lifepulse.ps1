param([string]$JavaHome8 = "D:\SoftWare\Java\jdk-1.8")
$ErrorActionPreference = "Stop"
if (-not (Test-Path -LiteralPath (Join-Path $JavaHome8 "bin\java.exe"))) {
    throw "JDK not found: $JavaHome8"
}
$env:JAVA_HOME = $JavaHome8
$env:Path = "$JavaHome8\bin;$env:Path"
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    mvn test '-Dmaven.compiler.source=1.8' '-Dmaven.compiler.target=1.8' '-Dlombok.version=1.18.38' `
        '-Dspring.rabbitmq.listener.simple.auto-startup=false' `
        '-Dspring.rabbitmq.listener.direct.auto-startup=false' `
        '-Dtest=ShopTwoLevelCacheTest,AiServiceTest,AiProviderTest,AiControllerTest,LifePulseIntegrationTest'
    if ($LASTEXITCODE -ne 0) { throw "LifePulse tests failed with code $LASTEXITCODE" }
} finally {
    Pop-Location
}
