# CPU used by the OTHER emulators on this host (every qemu-system* process whose command line does not
# name the AVD passed with -Avd). Prints one integer: percent of one core (100 = one full core).
# Used by the device suite's host-load gate: when another session's emulator is busy, this instance's
# rendering gets starved and the app under test hits input ANRs (2026-12-01: three in one afternoon,
# each while a headless emulator from another session was using 1.5 cores).
# ASCII only in this file on purpose: Windows PowerShell 5 reads a BOM-less file as ANSI.
param([Parameter(Mandatory = $true)][string]$Avd)
$others = Get-CimInstance Win32_Process | Where-Object { $_.Name -like 'qemu-system*' -and $_.CommandLine -notmatch [regex]::Escape($Avd) }
if (-not $others) { Write-Output 0; exit 0 }
$ids = @($others | ForEach-Object { [uint32]$_.ProcessId })
$perf = Get-CimInstance Win32_PerfFormattedData_PerfProc_Process | Where-Object { $ids -contains $_.IDProcess }
$sum = 0
foreach ($p in $perf) { $sum += [int]$p.PercentProcessorTime }
Write-Output $sum
