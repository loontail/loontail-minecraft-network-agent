# Verifies NextGen26Profile against a REAL deobfuscated calendar (26.x) client.jar. The 26.x era
# ships no client_mappings, so the offline verify-versions.ps1 can only resolve 26.x against an
# identity table (a tautology). This downloads the actual client.jar (which carries the real Mojmap
# names) and runs Nextgen26JarVerify, which reads each binding's owner class straight out of the jar
# with ASM and checks the member the profile names actually exists. No game is launched.
#
# Usage: powershell -File verify-nextgen-jar.ps1 [<version>]   (default: latest release, e.g. 26.1.2)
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

# 1. Resolve the target version (default: latest release) and its client.jar.
$manifest = Invoke-RestMethod -Uri 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
$version = if ($args.Count -ge 1) { $args[0] } else { $manifest.latest.release }
$entry = $manifest.versions | Where-Object { $_.id -eq $version } | Select-Object -First 1
if (-not $entry) { throw "version $version not found in manifest" }
$meta = Invoke-RestMethod -Uri $entry.url
if ($meta.downloads.PSObject.Properties.Name -contains 'client_mappings') {
    Write-Output "NOTE: $version ships client_mappings (obfuscated) - use verify-versions.ps1 for it."
}
$jarDir = Join-Path $root ".mappings\jars\$version"   # persistent, git-ignored cache
New-Item -ItemType Directory -Force -Path $jarDir | Out-Null
$jarPath = Join-Path $jarDir 'client.jar'
$sha = $meta.downloads.client.sha1
if (-not (Test-Path $jarPath)) {
    Write-Output "downloading $version client.jar ($([math]::Round($meta.downloads.client.size/1MB,1)) MB)..."
    Invoke-WebRequest -Uri $meta.downloads.client.url -OutFile $jarPath
}
$got = (Get-FileHash -Algorithm SHA1 $jarPath).Hash.ToLower()
if ($got -ne $sha) { throw "client.jar sha1 mismatch: $got != $sha" }

# 2. Compile main + test, then run the jar verifier.
if (Test-Path $out) { [System.IO.Directory]::Delete($out, $true) }
New-Item -ItemType Directory -Force -Path $out | Out-Null
$argfile = Join-Path $root 'build\verify-sources.txt'
Get-ChildItem -Recurse -Filter *.java -Path $src, $test |
    ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' } |
    Set-Content $argfile -Encoding ascii
& $javac --release 21 -encoding UTF-8 -cp $cp -d $out "@$argfile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

Write-Output ''
& $java -cp "$out;$cp" com.loontail.network.agent.test.Nextgen26JarVerify $jarPath
exit $LASTEXITCODE
