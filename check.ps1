$ErrorActionPreference = 'Stop'
# Direct JVM runner avoids Gradle's Windows Unicode-path test-worker issue.
$projectRoot = $PSScriptRoot
$cacheRoot = Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1'
$jarPaths = @(
    (Get-ChildItem (Join-Path $cacheRoot 'net.sourceforge.jexcelapi\jxl\2.6.12') -Recurse -Filter 'jxl-2.6.12.jar' | Select-Object -First 1).FullName,
    (Get-ChildItem (Join-Path $cacheRoot 'junit\junit\4.13.2') -Recurse -Filter 'junit-4.13.2.jar' | Select-Object -First 1).FullName,
    (Get-ChildItem (Join-Path $cacheRoot 'org.hamcrest\hamcrest-core\1.3') -Recurse -Filter 'hamcrest-core-1.3.jar' | Select-Object -First 1).FullName
)
$classesDir = Join-Path $projectRoot 'build\self-check'
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null
$sources = @('Product.java','ExcelImporter.java','ScannerFrame.java','ScanMode.java') | ForEach-Object { Join-Path $projectRoot "app\src\main\java\com\daohuo\app\$_" }
$tests = Get-ChildItem (Join-Path $projectRoot 'app\src\test\java\com\daohuo\app') -Filter '*.java' | Select-Object -ExpandProperty FullName
& javac -encoding UTF-8 --release 17 -cp ($jarPaths -join ';') -d $classesDir @sources @tests
if ($LASTEXITCODE -ne 0) { throw 'Self-check compilation failed' }
& java -cp ((@($classesDir)+$jarPaths) -join ';') org.junit.runner.JUnitCore com.daohuo.app.ExcelImporterTest com.daohuo.app.ScannerFrameTest
if ($LASTEXITCODE -ne 0) { throw 'Self-check failed' }
