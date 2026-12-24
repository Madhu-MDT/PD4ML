param(
    [string]$InputHtml = "samples/test-page.html",
    [string]$OutputPdf = "output/rendered.pdf",
    [string]$PageSize = "A4",
    [int]$Width = 1024,
    [string]$Margins = "15,15,15,15",
    [string[]]$Css = @(),
    [switch]$Landscape,
    [switch]$Images
)

$ErrorActionPreference = "Stop"

$jdkBin = "C:\Users\deepi\AppData\Local\Programs\Microsoft\jdk-17.0.10.7-hotspot\bin"
$javac = Join-Path $jdkBin "javac.exe"
$java = Join-Path $jdkBin "java.exe"

if (-not (Test-Path $javac)) {
    $javac = "javac"
    $java = "java"
}

$classesDir = "build/classes"
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null

& $javac -cp "lib/pd4ml-4.2.0.jar" -d $classesDir "src/main/java/com/example/pd4ml/Pd4mlRendererApp.java"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$appArgs = @(
    "--input", $InputHtml,
    "--output", $OutputPdf,
    "--page-size", $PageSize,
    "--width", $Width,
    "--margins", $Margins
)
if ($Landscape) { $appArgs += "--landscape" }
if ($Images) { $appArgs += "--images" }
foreach ($c in $Css) {
    if ($c) { $appArgs += @("--css", $c) }
}

& $java -cp "$classesDir;lib/pd4ml-4.2.0.jar" com.example.pd4ml.Pd4mlRendererApp @appArgs
exit $LASTEXITCODE
