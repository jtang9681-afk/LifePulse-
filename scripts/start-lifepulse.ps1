param(
    [string]$JavaHome8 = "D:\SoftWare\Java\jdk-1.8",
    [ValidateRange(1024, 65535)][int]$Port = 8081
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path -LiteralPath (Join-Path $JavaHome8 "bin\java.exe"))) {
    throw "JDK not found: $JavaHome8. Pass -JavaHome8 with your Java 8 installation."
}
$env:JAVA_HOME = $JavaHome8
$env:Path = "$JavaHome8\bin;$env:Path"
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    mvn '-Dmaven.compiler.source=1.8' '-Dmaven.compiler.target=1.8' '-Dlombok.version=1.18.38' `
        "-Dspring-boot.run.arguments=--server.port=$Port --spring.rabbitmq.listener.simple.auto-startup=false --spring.rabbitmq.listener.direct.auto-startup=false" `
        spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw "Backend exited with code $LASTEXITCODE" }
} finally {
    Pop-Location
}
