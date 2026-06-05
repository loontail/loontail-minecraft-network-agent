# DEPRECATED — offline fallback only; does NOT produce the shipped jar.
#
# The shipped artifact is built exclusively by `.\gradlew.bat shadowJar`, which
# applies relocation (gson→com.loontail.network.agent.shaded.gson,
# asm→…shaded.asm) and reproducible-archive settings. This script does NOT
# relocate, so its output differs structurally from the Gradle jar and must not
# be distributed as the agent. Use it only when Gradle is unavailable (no
# network to fetch the wrapper, no cached distribution).
#
# CI parity job compares the Gradle jar entry list against
# docs/build/jar-entries.golden.txt; this script is NOT part of that gate.
#
# Original usage: powershell -File build-agent.ps1
$ErrorActionPreference = 'Stop'

# Resolve the JDK (21+): JAVA_HOME, then PATH, then a known install as a last resort.
$jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { $env:JAVA_HOME }
    elseif (Get-Command javac -ErrorAction SilentlyContinue) { Split-Path (Split-Path (Get-Command javac).Source) }
    elseif (Test-Path 'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot\bin\javac.exe') {
        'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot'
    } else { throw 'No JDK found: set JAVA_HOME or put javac on PATH (JDK 21+ required).' }
$javac = Join-Path $jdk 'bin\javac.exe'
$jar   = Join-Path $jdk 'bin\jar.exe'

$root    = $PSScriptRoot
$src     = Join-Path $root 'src\main\java'
$res     = Join-Path $root 'src\main\resources'
$libs    = Join-Path $root 'libs'
$gson    = Join-Path $libs 'gson-2.11.0.jar'
$asm     = Join-Path $libs 'asm-9.10.1.jar'
$cp      = "$gson;$asm"
$classes = Join-Path $root 'build\agent-classes'
$stage   = Join-Path $root 'build\agent-stage'
$outDir  = Join-Path $root 'build\libs'
$agentVersion = ((Get-Content (Join-Path $root 'gradle.properties') |
    Where-Object { $_ -match '^\s*agent_version\s*=' }) -replace '^\s*agent_version\s*=\s*', '').Trim()
if (-not $agentVersion) { $agentVersion = '0.0.0' }
$outJar  = Join-Path $outDir "loontail-minecraft-network-agent-$agentVersion.jar"

function Reset-Dir($path) {
    if (Test-Path $path) { [System.IO.Directory]::Delete($path, $true) }
    New-Item -ItemType Directory -Force -Path $path | Out-Null
}

Reset-Dir $classes
Reset-Dir $stage
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

# 1. Compile.
$argfile = Join-Path $root 'build\sources.txt'
# javac argfiles treat backslash as an escape character; use forward slashes.
Get-ChildItem -Recurse -Filter *.java $src | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' } |
    Set-Content $argfile -Encoding ascii
& $javac --release 21 -encoding UTF-8 -Xlint:all -cp $cp -d $classes "@$argfile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

# 2. Stage own classes + resources.
Copy-Item -Recurse -Force (Join-Path $classes '*') $stage
Copy-Item -Recurse -Force (Join-Path $res '*') $stage

# 3. Merge vendored dependency class trees (gson + asm), without their META-INF.
Push-Location $stage
try {
    & $jar --extract --file $gson
    & $jar --extract --file $asm
} finally { Pop-Location }
$depMeta = Join-Path $stage 'META-INF'
if (Test-Path $depMeta) { [System.IO.Directory]::Delete($depMeta, $true) }
Get-ChildItem -Recurse -Filter module-info.class $stage | ForEach-Object {
    [System.IO.File]::Delete($_.FullName)
}

# 4. Manifest + jar (Java Agent contract: premain/agentmain, self-contained cp).
$manifest = Join-Path $root 'build\agent-manifest.mf'
@"
Manifest-Version: 1.0
Premain-Class: com.loontail.network.agent.LoontailNetworkAgent
Can-Redefine-Classes: false
Can-Retransform-Classes: false
Implementation-Title: Loontail Minecraft Network Agent
Implementation-Version: $agentVersion

"@ | Set-Content $manifest -Encoding ascii

& $jar --create --file $outJar --manifest $manifest -C $stage .
if ($LASTEXITCODE -ne 0) { throw "jar failed ($LASTEXITCODE)" }

Write-Output ("Built: " + $outJar)
Write-Output ("Size: " + [math]::Round((Get-Item $outJar).Length / 1MB, 2) + " MB")
