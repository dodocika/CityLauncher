# Builds the standalone CityLauncher Lite APK (for 2GB RAM head units).
# Usage: .\build-lite.ps1            -> release APK in .\dist\CityLauncher-Lite.apk
#        .\build-lite.ps1 test       -> any other Gradle tasks
param([Parameter(ValueFromRemainingArguments)][string[]]$Task = @(':lite:testReleaseUnitTest', ':lite:assembleRelease'))
$ErrorActionPreference = 'Stop'
$dev = if ($env:CARLAUNCHER_DEV) { $env:CARLAUNCHER_DEV } else { "$HOME\AndroidDev" }
$env:JAVA_HOME = "$dev\jdk"
$env:ANDROID_HOME = "$dev\sdk"
$env:ANDROID_USER_HOME = "$dev\home"
$env:GRADLE_USER_HOME = "$dev\gradle-home"
$env:CARLAUNCHER_BUILD_DIR = "$dev\build\CarLauncher"
& "$PSScriptRoot\gradlew.bat" -p $PSScriptRoot --project-cache-dir "$dev\build\CarLauncher\.gradle" "-Pkotlin.project.persistent.dir=$dev\build\CarLauncher\.kotlin" @Task
if ($LASTEXITCODE) { exit $LASTEXITCODE }
$apk = "$env:CARLAUNCHER_BUILD_DIR\lite\outputs\apk\release\lite-release.apk"
if (Test-Path $apk) {
    New-Item -ItemType Directory -Force "$PSScriptRoot\dist" | Out-Null
    Copy-Item $apk "$PSScriptRoot\dist\CityLauncher-Lite.apk"
    Get-Item "$PSScriptRoot\dist\CityLauncher-Lite.apk" | Select-Object FullName, Length
}
