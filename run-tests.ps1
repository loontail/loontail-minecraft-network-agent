# Offline test runner for the agent. Compiles src/main/java + src/test/java with the
# vendored gson/asm, then runs the dependency-free TestMain. The mapping-level tests
# resolve every binding against a real client.txt; this script locates an installed
# baseline version and passes it via -Dloontail.gameDir (those tests SKIP if none).
# No Minecraft is launched. Run: powershell -File run-tests.ps1
$ErrorActionPreference = 'Stop'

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
$res   = Join-Path $root 'src\main\resources'
$libs  = Join-Path $root 'libs'
$cp    = (Join-Path $libs 'gson-2.11.0.jar') + ';' + (Join-Path $libs 'asm-9.10.1.jar')
$out   = Join-Path $root 'build\test-classes-offline'

if (Test-Path $out) { [System.IO.Directory]::Delete($out, $true) }
New-Item -ItemType Directory -Force -Path $out | Out-Null

# 1. Compile main + test together (javac argfiles need forward slashes).
$argfile = Join-Path $root 'build\test-sources-offline.txt'
Get-ChildItem -Recurse -Filter *.java -Path $src, $test |
    ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' } |
    Set-Content $argfile -Encoding ascii
& $javac --release 21 -encoding UTF-8 -cp $cp -d $out "@$argfile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

# 2. Locate a real game dir with the baseline client.txt (for the mapping-level tests).
$gameDir = $null
$dotMinecraft = Join-Path $root '..\.minecraft'
if (Test-Path $dotMinecraft) {
    Get-ChildItem -Directory $dotMinecraft | ForEach-Object {
        if (Test-Path (Join-Path $_.FullName 'versions\1.21.4\client.txt')) { $gameDir = $_.FullName }
    }
}

# 3. Run. Resources are on the classpath so Lang can load lang files.
$runCp = "$out;$res;$cp"
$javaArgs = @('-cp', $runCp, "-Dloontail.repoRoot=$root")
if ($gameDir) {
    $javaArgs += "-Dloontail.gameDir=$gameDir"
    Write-Output "Using mappings baseline at: $gameDir"
} else {
    Write-Output "No local 1.21.4 client.txt found - mapping-level tests will SKIP."
}
$javaArgs += 'com.loontail.network.agent.test.TestMain'
& $java @javaArgs
exit $LASTEXITCODE
