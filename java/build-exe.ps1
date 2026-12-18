# Builds Bot.exe with its own Java inside, and Bot.zip to send to friends.
#   .\build-exe.ps1
# Result: target\exe\Bot\Bot.exe  and  target\Bot.zip
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# jpackage ships with every JDK 17+. Use the newest one installed.
$candidates = @()
foreach ($root in @("$env:ProgramFiles\Java", "$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Microsoft", "$env:LOCALAPPDATA\Programs\Java")) {
    if (Test-Path $root) { $candidates += Get-ChildItem $root -Directory | ForEach-Object { Join-Path $_.FullName 'bin\jpackage.exe' } }
}
if ($env:JAVA_HOME) { $candidates += Join-Path $env:JAVA_HOME 'bin\jpackage.exe' }
$jpackage = $candidates | Where-Object { Test-Path $_ } | Sort-Object { (Get-Item $_).LastWriteTime } -Descending | Select-Object -First 1
if (-not $jpackage) { throw 'jpackage not found. Install a JDK (17 or newer).' }
Write-Host "Using $jpackage"

# 1. Test and build the jar
.\mvnw.cmd -q package
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }

# 2. Bundle it with a trimmed Java runtime into Bot.exe
Remove-Item -Recurse -Force target\stage, target\exe, target\Bot.zip -ErrorAction SilentlyContinue
New-Item -ItemType Directory target\stage | Out-Null
Copy-Item target\chatbot.jar target\stage\
& $jpackage --type app-image --name Bot --app-version 1.0.0 `
    --input target\stage --main-jar chatbot.jar --main-class bot.Main --win-console `
    --add-modules 'java.base,java.net.http,java.sql,java.logging,jdk.crypto.ec,jdk.unsupported,jdk.charsets' `
    --java-options '--enable-native-access=ALL-UNNAMED' `
    --jlink-options '--strip-debug --no-man-pages --no-header-files --strip-native-commands --compress=zip-9' `
    --dest target\exe
if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }

# 3. Zip it for sending
# tar (built into Windows 10+) writes a standard zip; Compress-Archive on PowerShell 5.1 does not
tar -a -c -f target\Bot.zip -C target\exe Bot
if ($LASTEXITCODE -ne 0) { throw "zip failed" }
$size = [math]::Round((Get-Item target\Bot.zip).Length / 1MB, 1)
Write-Host "Done: target\Bot.zip ($size MB). Unzip, then double-click Bot\Bot.exe"
