param([Parameter(Mandatory = $true)][string]$Root)

$ErrorActionPreference = 'Stop'
$shell = New-Object -ComObject WScript.Shell
$target = Join-Path $Root 'windows\start-hex-dictation.cmd'
$icon = (Join-Path $Root 'windows\hex.ico') + ',0'

$folders = @(
    [Environment]::GetFolderPath('Programs'),
    [Environment]::GetFolderPath('Desktop'),
    [Environment]::GetFolderPath('Startup')
)

foreach ($folder in $folders) {
    if ([string]::IsNullOrWhiteSpace($folder)) { continue }
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $path = Join-Path $folder 'Hex ArgoA.lnk'
    $shortcut = $shell.CreateShortcut($path)
    $shortcut.TargetPath = $target
    $shortcut.WorkingDirectory = $Root
    $shortcut.IconLocation = $icon
    $shortcut.WindowStyle = 7
    $shortcut.Description = 'Hex ArgoA'
    $shortcut.Save()
    Write-Output "Shortcut: $path"
}

$dockerExe = 'C:\Program Files\Docker\Docker\Docker Desktop.exe'
$runKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
$hasRun = (Get-ItemProperty -Path $runKey -Name 'Docker Desktop' -ErrorAction SilentlyContinue) -ne $null
$startup = [Environment]::GetFolderPath('Startup')
if (-not $hasRun -and (Test-Path $dockerExe) -and -not [string]::IsNullOrWhiteSpace($startup)) {
    $dockerShortcut = Join-Path $startup 'Docker Desktop.lnk'
    if (-not (Test-Path $dockerShortcut)) {
        New-Item -ItemType Directory -Force -Path $startup | Out-Null
        $shortcut = $shell.CreateShortcut($dockerShortcut)
        $shortcut.TargetPath = $dockerExe
        $shortcut.WindowStyle = 7
        $shortcut.Save()
        Write-Output "Docker autostart shortcut: $dockerShortcut"
    }
}
