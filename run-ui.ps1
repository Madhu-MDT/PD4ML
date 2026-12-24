param(
    [int]$Port = 8080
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

& $javac -cp "lib/pd4ml-4.2.0.jar" -d $classesDir `
    "src/main/java/com/example/pd4ml/Pd4mlRendererApp.java" `
    "src/main/java/com/example/pd4ml/Pd4mlWebServer.java"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& $java -cp "$classesDir;lib/pd4ml-4.2.0.jar" com.example.pd4ml.Pd4mlWebServer --port $Port
