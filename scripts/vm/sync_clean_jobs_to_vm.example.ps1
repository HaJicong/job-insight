# Run in Windows PowerShell:
# Template for copying the clean JSONL input from Windows to the CentOS7 VM.
# Fill TODO values before running. Do not put passwords in this file.

$ErrorActionPreference = "Stop"

$LocalProjectRoot = "C:\path\to\job-insight"
$LocalCleanJsonl = Join-Path $LocalProjectRoot "data\clean\clean_jobs_mixed_20000.jsonl"
$LocalCleanCsv = Join-Path $LocalProjectRoot "data\clean\clean_jobs_mixed_20000.csv"

$VmUser = "hadoop"
$VmHost = "<VM_IP>"
$VmProjectRoot = "/home/hadoop/job-insight"
$VmCleanDir = "$VmProjectRoot/data/clean"

if (-not (Test-Path -LiteralPath $LocalCleanJsonl)) {
    throw "Missing JSONL input: $LocalCleanJsonl"
}

Write-Host "Local JSONL:"
Get-Item -LiteralPath $LocalCleanJsonl | Select-Object FullName, Length, LastWriteTime
Write-Host "Local line count:"
(Get-Content -LiteralPath $LocalCleanJsonl | Measure-Object -Line).Lines

Write-Host "Create VM target directory:"
ssh "$VmUser@$VmHost" "mkdir -p '$VmCleanDir'"

Write-Host "Copy JSONL main-chain input to VM:"
scp "$LocalCleanJsonl" "$VmUser@$VmHost`:$VmCleanDir/"

if (Test-Path -LiteralPath $LocalCleanCsv) {
    Write-Host "Optional: copy CSV for manual inspection only:"
    scp "$LocalCleanCsv" "$VmUser@$VmHost`:$VmCleanDir/"
}

Write-Host "Verify files on VM:"
ssh "$VmUser@$VmHost" "ls -lh '$VmCleanDir' && wc -l '$VmCleanDir/clean_jobs_mixed_20000.jsonl' && head -n 2 '$VmCleanDir/clean_jobs_mixed_20000.jsonl'"
