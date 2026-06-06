# Thin wrapper over the Gradle JUnit 5 suite. The home-grown TestMain runner was
# retired once every case became a first-class @Test (W9). The mapping/contract tests
# resolve against a real client.txt and SKIP (Assumptions.abort) when none is installed;
# the build stays green either way. Run: powershell -File run-tests.ps1
$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'gradlew.bat') --offline --console=plain test
exit $LASTEXITCODE
