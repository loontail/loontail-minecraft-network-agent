# Offline cross-version compatibility check. For every release after the baseline,
# downloads only that version's client.txt (Mojang mappings — no game install) and
# runs VersionVerify, which resolves the profile's bindings/hooks against it. Prints,
# per version, which feature groups bind (the predicted capability report) — so we can
# see exactly where a newer version drifts, without launching Minecraft.
# Run: powershell -File verify-versions.ps1
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

# Resolve the JDK (21+): JAVA_HOME, then PATH, then a known install as a last resort.
$jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { $env:JAVA_HOME }
    elseif (Get-Command javac -ErrorAction SilentlyContinue) { Split-Path (Split-Path (Get-Command javac).Source) }
    elseif (Test-Path 'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot\bin\javac.exe') {
        'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot'
    } else { throw 'No JDK found: set JAVA_HOME or put javac on PATH (JDK 21+ required).' }
$javac = Join-Path $jdk 'bin\javac.exe'
$java  = Join-Path $jdk 'bin\java.exe'
$root  = $PSScriptRoot
$src   = Join-Path $root 'src\main\java'
$test  = Join-Path $root 'src\test\java'
$libs  = Join-Path $root 'libs'
$cp    = (Join-Path $libs 'gson-2.11.0.jar') + ';' + (Join-Path $libs 'asm-9.10.1.jar')
$out   = Join-Path $root 'build\test-classes-verify'
$verifyDir = Join-Path $root '.mappings'   # persistent, git-ignored mapping cache

# 1. Compile main + test.
if (Test-Path $out) { [System.IO.Directory]::Delete($out, $true) }
New-Item -ItemType Directory -Force -Path $out | Out-Null
$argfile = Join-Path $root 'build\test-sources-verify.txt'
Get-ChildItem -Recurse -Filter *.java -Path $src, $test |
    ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' } |
    Set-Content $argfile -Encoding ascii
& $javac --release 21 -encoding UTF-8 -cp $cp -d $out "@$argfile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

# 2. Determine the target versions: every release newer than the baseline + baseline.
$baseline = '1.21.4'
$manifest = Invoke-RestMethod -Uri 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
$releases = $manifest.versions | Where-Object { $_.type -eq 'release' }
$targets = @()
foreach ($v in $releases) {
    if ($v.id -eq $baseline) { break }
    $targets += $v
}
[array]::Reverse($targets)               # oldest-first for a readable report
$targets += ($releases | Where-Object { $_.id -eq $baseline })   # baseline last as sanity

# 3. Download each version's client.txt into the gameDir layout (cached).
foreach ($v in $targets) {
    $dir = Join-Path $verifyDir "versions\$($v.id)"
    $clientTxt = Join-Path $dir 'client.txt'
    if (Test-Path $clientTxt) { continue }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $meta = Invoke-RestMethod -Uri $v.url
    $mapUrl = $meta.downloads.client_mappings.url
    if (-not $mapUrl) { Write-Output "  ($($v.id)) no client_mappings - skipping"; continue }
    Write-Output "downloading client.txt for $($v.id)..."
    Invoke-WebRequest -Uri $mapUrl -OutFile $clientTxt
}

# 4. Run the verifier across all versions in one JVM.
$ids = $targets | ForEach-Object { $_.id }
Write-Output ''
& $java -cp "$out;$cp" "-Dloontail.repoRoot=$root" com.loontail.network.agent.test.VersionVerify $verifyDir @ids
