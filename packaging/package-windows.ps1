$ErrorActionPreference = "Stop"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjectRoot = Split-Path -Parent $ScriptDir
$WorkspaceRoot = Split-Path -Parent $ProjectRoot
$AppVersion = if ($env:APP_VERSION) { $env:APP_VERSION } else { "1.0.0" }

if (-not $env:JAVA_HOME) {
    throw "JAVA_HOME must point to JDK 21."
}

$JPackage = Join-Path $env:JAVA_HOME "bin\jpackage.exe"
if (-not (Test-Path $JPackage)) {
    throw "jpackage.exe not found at $JPackage"
}

Push-Location $ProjectRoot
try {
    $InputDir = Join-Path $ProjectRoot "gitid-ui\target\jpackage-input"
    if (Test-Path $InputDir) {
        Get-ChildItem -Path $InputDir -Filter "gitid-ui-*.jar" -ErrorAction SilentlyContinue | Remove-Item -Force
    }

    $MvnArgs = @("-DskipTests", "package")
    if ($env:GITID_UPDATE_GITEE) {
        $MvnArgs += "-Dgitid.update.gitee=$($env:GITID_UPDATE_GITEE)"
    }
    if ($env:GITID_UPDATE_GITHUB) {
        $MvnArgs += "-Dgitid.update.github=$($env:GITID_UPDATE_GITHUB)"
    }
    & .\mvnw.cmd @MvnArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Maven package build failed."
    }

    $StageDir = Join-Path $ProjectRoot "gitid-ui\target\dist\windows"
    $DistDir = if ($env:DIST_DIR) { $env:DIST_DIR } else { $WorkspaceRoot }
    $MainJarItem = Get-ChildItem -Path $InputDir -Filter "gitid-ui-*.jar" | Select-Object -First 1
    if (-not $MainJarItem) {
        throw "gitid-ui-*.jar not found in $InputDir"
    }
    $MainJar = $MainJarItem.Name

    if (Test-Path $StageDir) {
        Remove-Item -Recurse -Force $StageDir
    }
    New-Item -ItemType Directory -Force -Path $StageDir | Out-Null

    $IconFile = Join-Path $ScriptDir "icons\gitid.ico"
    $JPackageArgs = @(
        "--type", "app-image",
        "--name", "GitID Desktop",
        "--app-version", $AppVersion,
        "--vendor", "Suncall",
        "--description", "GitID Desktop - Multi-Identity Isolation & Distribution",
        "--input", $InputDir,
        "--main-jar", $MainJar,
        "--main-class", "com.suncall.gitid.ui.GitIdLauncher",
        "--dest", $StageDir,
        "--java-options", "-Dfile.encoding=UTF-8"
    )
    if (Test-Path $IconFile) {
        $JPackageArgs += @("--icon", $IconFile)
    }
    & $JPackage @JPackageArgs

    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed."
    }

    $Iscc = Get-Command "ISCC.exe" -ErrorAction SilentlyContinue
    if ($Iscc) {
        $IssPath = Join-Path $ScriptDir "gitid-installer.iss"
        & $Iscc.Source "/DAppVersion=$AppVersion" "/DAppSourceDir=$StageDir\GitID Desktop" "/DOutputDir=$DistDir" $IssPath
        if ($LASTEXITCODE -ne 0) {
            throw "Inno Setup compilation failed."
        }
        Write-Host "Windows installer created in: $DistDir"
    } else {
        Copy-Item -Recurse -Force (Join-Path $StageDir "GitID Desktop") (Join-Path $DistDir "GitID Desktop")
        Write-Warning "ISCC.exe not found in PATH; copied app-image to $DistDir\GitID Desktop"
    }
} finally {
    Pop-Location
}
