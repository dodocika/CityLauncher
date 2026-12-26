# Builds the APK. Usage: .\build.ps1            -> release APK in .\dist
#                        .\build.ps1 test       -> any other Gradle tasks
param([Parameter(ValueFromRemainingArguments)][string[]]$Task = @(':app:testReleaseUnitTest', ':app:assembleRelease'))
$ErrorActionPreference = 'Stop'
$dev = if ($env:CARLAUNCHER_DEV) { $env:CARLAUNCHER_DEV } else { "$HOME\AndroidDev" }
$env:JAVA_HOME = "$dev\jdk"
$env:ANDROID_HOME = "$dev\sdk"
$env:ANDROID_USER_HOME = "$dev\home"        # holds the key the APK is signed with: keep it, or updates need a reinstall
$env:GRADLE_USER_HOME = "$dev\gradle-home"
$env:CARLAUNCHER_BUILD_DIR = "$dev\build\CarLauncher"
& "$PSScriptRoot\gradlew.bat" -p $PSScriptRoot --project-cache-dir "$dev\build\CarLauncher\.gradle" "-Pkotlin.project.persistent.dir=$dev\build\CarLauncher\.kotlin" @Task
if ($LASTEXITCODE) { exit $LASTEXITCODE }
$apk = "$env:CARLAUNCHER_BUILD_DIR\app\outputs\apk\release\app-release.apk"
if (Test-Path $apk) {
    New-Item -ItemType Directory -Force "$PSScriptRoot\dist" | Out-Null
    Copy-Item $apk "$PSScriptRoot\dist\CarLauncher.apk"
    Get-Item "$PSScriptRoot\dist\CarLauncher.apk" | Select-Object FullName, Length
}
