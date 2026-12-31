<#
.SYNOPSIS
    Reproducible Android build of the OpenVPN 3 core (arm64-v8a).

.DESCRIPTION
    Steps:
      1. Locate the Android NDK.
      2. Install the vcpkg dependency set for the arm64-android triplet
         (skipped when already installed).
      3. Configure native/CMakeLists.txt, chain-loading the NDK toolchain
         through vcpkg's toolchain so both resolve to the same ABI.
      4. Build, producing libovpn3core.so.

    The NDK path is read from $env:ANDROID_NDK_HOME, else auto-detected under
    the standard SDK location. Nothing is written outside .native_build/.
#>
[CmdletBinding()]
param(
    [string]$Abi = "arm64-v8a",
    [ValidateSet("arm64-android","x64-android")]
    [string]$Triplet = "arm64-android",
    [string]$Platform = "28",
    [switch]$Clean
)

# Native tools (cmake/ninja) emit warnings on stderr; treating those as
# terminating errors would abort a successful build. Failure is detected via
# exit codes instead.
$ErrorActionPreference = "Continue"
$repo   = Split-Path -Parent $PSScriptRoot
$native = Join-Path $repo "native"
$nb     = Join-Path $repo ".native_build"
$deps   = Join-Path $nb "android-deps"
$vcpkgRoot = Join-Path $nb "vcpkg"
$vcpkg  = Join-Path $vcpkgRoot "vcpkg.exe"

# --- 1. NDK -------------------------------------------------------------
function Find-Ndk {
    if ($env:ANDROID_NDK_HOME -and (Test-Path (Join-Path $env:ANDROID_NDK_HOME "build\cmake\android.toolchain.cmake"))) {
        return $env:ANDROID_NDK_HOME
    }
    $local = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk"
    if (Test-Path $local) {
        $cand = Get-ChildItem $local -Directory | Sort-Object Name -Descending
        if ($cand) { return $cand[0].FullName }
    }
    return $null
}
$ndk = Find-Ndk
if (-not $ndk) {
    throw "Android NDK not found. Set ANDROID_NDK_HOME to your NDK root (the folder containing build/cmake/android.toolchain.cmake)."
}
Write-Host "NDK : $ndk"

if (-not (Test-Path $vcpkg)) { throw "vcpkg not found at $vcpkg" }

# --- 2. Build directory and dependencies --------------------------------
# vcpkg's manifest install writes into <manifest-dir>/vcpkg_installed, while
# CMake's manifest mode resolves the tree under the build directory. Both roots
# are accepted; the one that already holds the libs is handed to CMake
# explicitly, so a rebuild never re-triggers an install that cannot detect the
# NDK compiler ("unable to detect the active compiler's information").
$buildDir  = Join-Path $native "build\$Abi"
$rootBuild = Join-Path $buildDir "vcpkg_installed"
$rootDeps  = Join-Path $deps "vcpkg_installed"

function Test-DepTree([string]$root) {
    return (Test-Path (Join-Path $root "$Triplet\lib"))
}

if ($Clean) {
    foreach ($root in @($rootBuild, $rootDeps)) {
        if (Test-Path $root) { Remove-Item $root -Recurse -Force }
    }
}

if (Test-DepTree $rootBuild) {
    $installed = $rootBuild
} elseif (Test-DepTree $rootDeps) {
    $installed = $rootDeps
} else {
    $installed = $rootBuild
    Write-Host "Installing Android dependencies for $Triplet into $installed ..."
    # These triplets need the NDK to pick the Android compiler; without it
    # vcpkg fails in detect_compiler.
    $env:ANDROID_NDK_HOME = $ndk
    $env:ANDROID_NDK_ROOT = $ndk
    Push-Location $deps
    & $vcpkg install --triplet $Triplet "--x-install-root=$installed"
    Pop-Location
    if ($LASTEXITCODE -ne 0) { throw "vcpkg install failed ($LASTEXITCODE)" }
}
Write-Host "Dependencies: $installed"

# --- 3. Configure -------------------------------------------------------
$cmakeCmd = Get-Command cmake -ErrorAction SilentlyContinue
$cmake = if ($cmakeCmd) { $cmakeCmd.Source } else {
    $vcpkgCmake = Join-Path $nb "vcpkg\downloads\tools"
    if (Test-Path $vcpkgCmake) {
        $found = Get-ChildItem $vcpkgCmake -Recurse -Filter "cmake.exe" | Select-Object -First 1
        if ($found) { $found.FullName } else { throw "cmake not found" }
    } else { throw "cmake not found on PATH" }
}
# Cross-compiling to Android requires a generator that supports cross builds.
# The default host generator (Visual Studio) cannot target Android.
$ninjaCmd = Get-Command ninja -ErrorAction SilentlyContinue
$generator = if ($ninjaCmd) { "Ninja" } else { throw "ninja not found; required to cross-compile for Android" }
Write-Host "CMake: $cmake ($generator)"

$buildDir = Join-Path $native "build\$Abi"
if ($Clean -and (Test-Path $buildDir)) { Remove-Item $buildDir -Recurse -Force }
$logPath = Join-Path $buildDir "cmake-output.log"
# NOTE: PowerShell does not expand variables inside bareword tokens such as
# -DANDROID_ABI=$Abi; every -D... argument must be double-quoted or it is passed
# literally ("Invalid Android ABI: $Abi").
$cmArgs = @(
    "-G", $generator
    "-S", $native
    "-B", $buildDir
    "-DCMAKE_TOOLCHAIN_FILE=$vcpkgRoot\scripts\buildsystems\vcpkg.cmake"
    "-DVCPKG_CHAINLOAD_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake"
    "-DVCPKG_TARGET_TRIPLET=$Triplet"
    "-DVCPKG_MANIFEST_DIR=$deps"
    # Hand the already-populated tree to CMake instead of letting manifest mode
    # re-run vcpkg install against the build directory.
    "-DVCPKG_INSTALLED_DIR=$installed"
    "-DVCPKG_MANIFEST_INSTALL=OFF"
    "-DANDROID_ABI=$Abi"
    "-DANDROID_PLATFORM=android-$Platform"
    "-DCMAKE_BUILD_TYPE=Release"
)

& $cmake @cmArgs 2>&1 | Tee-Object -FilePath $logPath
if ($LASTEXITCODE -ne 0) { throw "CMake configure failed ($LASTEXITCODE); see $logPath" }

# --- 4. Build -----------------------------------------------------------
& $cmake --build $buildDir --config Release 2>&1 | Tee-Object -FilePath $logPath -Append
if ($LASTEXITCODE -ne 0) { throw "Build failed ($LASTEXITCODE); see $logPath" }

$so = Get-ChildItem $buildDir -Recurse -Filter "libovpn3core.so" -ErrorAction SilentlyContinue
if ($so) { Write-Host "Built: $($so.FullName)" } else { Write-Host "Build completed; inspect $buildDir" }