$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$sourceDir = Join-Path $projectRoot "src"
$outputDir = Join-Path $projectRoot "out"

New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
javac -encoding UTF-8 -d $outputDir (Get-ChildItem -Path $sourceDir -Filter *.java -File | Select-Object -ExpandProperty FullName)
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$emojiSource = Join-Path $sourceDir "emoji"
$emojiOutput = Join-Path $outputDir "emoji"
New-Item -ItemType Directory -Force -Path $emojiOutput | Out-Null
Get-ChildItem -LiteralPath $emojiSource -File | Copy-Item -Destination $emojiOutput
Write-Host "Build OK. Class files: $outputDir"
