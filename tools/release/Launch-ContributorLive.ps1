#requires -Version 7.0
<#
.SYNOPSIS
  Explicit contributor Live Game launcher for Legend of Dragoon HD Remaster (M3-4B.1).
.DESCRIPTION
  Starts a separate contributor runtime against approved HD assets, user-local extracted NTSC-U
  retail files, and an isolated writable contributor state directory, with the loopback-only
  development bridge explicitly enabled (-Ddevbridge.enable=true).
  Ordinary Player launches (Launch-HDRelease.ps1) are untouched and keep the bridge disabled.
#>
[CmdletBinding()]
param(
  [Parameter(Mandatory)][string]$JavaHome,
  [Parameter(Mandatory)][string]$PackageRoot,
  [Parameter(Mandatory)][string]$State,
  [Parameter(Mandatory)][string]$RetailFiles,
  [string]$EngineJar,
  [string]$CorrectionsDir,
  [string]$SessionFile,
  [string]$EngineId = 'm3-4b-contributor',
  [switch]$VerifyOnly
)
$ErrorActionPreference = 'Stop'

function Get-OrdinaryPath([string]$InputPath, [bool]$Directory) {
  if ($InputPath -match '[\x00-\x1f]' -or ($InputPath -split '[\\/]') -contains '..') {
    throw "Use a path without traversal or control characters: $InputPath"
  }
  $item = Get-Item -LiteralPath $InputPath -Force
  if ($item.PSIsContainer -ne $Directory) { throw "Unexpected file type: $InputPath" }
  $full = $item.FullName
  while ($null -ne $item) {
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked paths are not supported: $($item.FullName)" }
    $item = if ($item.PSIsContainer) { $item.Parent } else { $item.Directory }
  }
  return $full
}

function Assert-Disjoint([string]$Left, [string]$Right) {
  $a = $Left.TrimEnd('\') + '\'
  $b = $Right.TrimEnd('\') + '\'
  if ($a.StartsWith($b, [StringComparison]::OrdinalIgnoreCase) -or $b.StartsWith($a, [StringComparison]::OrdinalIgnoreCase)) {
    throw "Contributor roots overlap: $Left and $Right"
  }
}

function Write-ClasspathJar([string]$Path, [string[]]$Urls) {
  $remaining = 'Class-Path: ' + ($Urls -join ' ')
  $lines = [Collections.Generic.List[string]]::new()
  $lines.Add('Manifest-Version: 1.0')
  while ($remaining.Length -gt 70) {
    $lines.Add($remaining.Substring(0, 70))
    $remaining = ' ' + $remaining.Substring(70)
  }
  $lines.Add($remaining)
  $manifest = [Text.Encoding]::ASCII.GetBytes(($lines -join "`r`n") + "`r`n`r`n")
  $file = [IO.File]::Open($Path, [IO.FileMode]::CreateNew, [IO.FileAccess]::ReadWrite)
  try {
    $zip = [IO.Compression.ZipArchive]::new($file, [IO.Compression.ZipArchiveMode]::Create, $true)
    try {
      $stream = $zip.CreateEntry('META-INF/MANIFEST.MF').Open()
      try { $stream.Write($manifest) } finally { $stream.Dispose() }
    } finally { $zip.Dispose() }
  } finally { $file.Dispose() }
}

function Protect-Arg([string]$Value) {
  if ($Value -match '[^\x20-\x7e]') { throw "A launcher argument did not encode as ASCII: $Value" }
  return '"' + $Value.Replace('\', '\\').Replace('"', '\"') + '"'
}

function Encode-Path([string]$Value) {
  return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Value))
}

try {
  if (!$IsWindows -or ![Environment]::Is64BitProcess) { throw 'Use a Windows x64 PowerShell 7 process.' }
  Write-Host 'Preparing the contributor runtime...'
  $root = Get-OrdinaryPath $PackageRoot $true
  $stateRoot = Get-OrdinaryPath $State $true
  $javaRoot = Get-OrdinaryPath $JavaHome $true
  $filesRoot = Get-OrdinaryPath $RetailFiles $true
  if ([IO.Path]::GetFileName($filesRoot) -cne 'files') { throw 'Select the extracted directory named files.' }
  $sourceRoot = [IO.Path]::GetDirectoryName($filesRoot)
  Assert-Disjoint $root $stateRoot
  Assert-Disjoint $stateRoot $javaRoot
  Assert-Disjoint $root $sourceRoot
  Assert-Disjoint $stateRoot $sourceRoot

  $java = Get-OrdinaryPath (Join-Path $javaRoot 'bin/java.exe') $false
  $javaRelease = Get-OrdinaryPath (Join-Path $javaRoot 'release') $false
  $javaIdentity = Get-Content -LiteralPath $javaRelease -Raw
  if ($javaIdentity -cnotmatch '(?m)^JAVA_VERSION="25(?:[.+-][^"]*)?"\r?$' -or $javaIdentity -cnotmatch '(?m)^OS_ARCH="(?:amd64|x86_64)"\r?$') {
    throw "Choose a Windows x64 Java 25 installation: $javaRoot"
  }

  $marker = Get-OrdinaryPath (Join-Path $stateRoot '.hd-state-v1') $false
  if ([IO.File]::ReadAllText($marker).Trim() -cne 'sc-hd-m3-2b') { throw "Wrong state directory (missing sc-hd-m3-2b marker): $stateRoot" }
  foreach ($name in 'files', 'isos') {
    if (Test-Path -LiteralPath (Join-Path $stateRoot $name)) { throw "Move $name outside the contributor state directory before launching." }
  }

  $urls = [Collections.Generic.List[string]]::new()
  if ($EngineJar) {
    $engPath = Get-OrdinaryPath $EngineJar $false
    $urls.Add([Uri]::new($engPath).AbsoluteUri)
  } else {
    $defaultEng = @(Get-ChildItem -LiteralPath $root -Filter 'lod-game-*.jar' -File | Sort-Object Name)
    if ($defaultEng.Count -ne 1) { throw "Expected exactly one lod-game-*.jar in $root, or pass -EngineJar." }
    $urls.Add([Uri]::new((Get-OrdinaryPath $defaultEng[0].FullName $false)).AbsoluteUri)
  }
  $libDir = Get-OrdinaryPath (Join-Path $root 'lib') $true
  foreach ($jar in (Get-ChildItem -LiteralPath $libDir -Filter '*.jar' -File | Sort-Object Name)) {
    $urls.Add([Uri]::new((Get-OrdinaryPath $jar.FullName $false)).AbsoluteUri)
  }

  $scratch = Join-Path $stateRoot '.launch'
  if (!(Test-Path -LiteralPath $scratch)) { [void][IO.Directory]::CreateDirectory($scratch) }
  $scratch = Get-OrdinaryPath $scratch $true
  $sessionOut = if ($SessionFile) { $SessionFile } else { Join-Path $scratch 'live-session.json' }
  $sessionParent = [IO.Path]::GetDirectoryName($sessionOut)
  if ($sessionParent -and !(Test-Path -LiteralPath $sessionParent)) { [void][IO.Directory]::CreateDirectory($sessionParent) }
  Assert-Disjoint $sessionParent $sourceRoot

  $corrProps = [Collections.Generic.List[string]]::new()
  if ($CorrectionsDir) {
    $corrRoot = Get-OrdinaryPath $CorrectionsDir $true
    $corrProps.Add("-Drelease.correctionsDir=$corrRoot")
  }

  $lockPath = Join-Path $scratch 'contributor-session.lock'
  if (Test-Path -LiteralPath $lockPath) { [void](Get-OrdinaryPath $lockPath $false) }
  try {
    $session = [IO.File]::Open($lockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  } catch {
    $cause = $_.Exception.GetBaseException()
    if ($cause -is [IO.IOException] -and ($cause.HResult -band 0xffff) -in 32,33) {
      throw 'Another contributor game session may still be running. Close that game and its launcher, then try again.'
    }
    throw
  }
  try {
    $temp = Join-Path $scratch 'tmp'
    if (!(Test-Path -LiteralPath $temp)) { [void][IO.Directory]::CreateDirectory($temp) }
    $temp = Get-OrdinaryPath $temp $true
    $nonce = [Guid]::NewGuid().ToString('N')
    $classpath = ".launch/classpath-$nonce.jar"
    $argfile = ".launch/java-$nonce.args"
    $classpathPath = Join-Path $stateRoot $classpath
    $argfilePath = Join-Path $stateRoot $argfile
    try {
      Write-ClasspathJar $classpathPath $urls.ToArray()
      $arguments = [Collections.Generic.List[string]]::new()
      foreach ($a in @(
        '--add-opens=java.base/java.util=ALL-UNNAMED',
        '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED',
        '--enable-native-access=ALL-UNNAMED',
        '-Xmx3g',
        '-Djava.io.tmpdir=.launch/tmp',
        '-Ddevbridge.enable=true',
        "-Ddevbridge.sessionFile=$sessionOut",
        "-Ddevbridge.engineId=$EngineId"
      )) { $arguments.Add($a) }
      foreach ($cp in $corrProps) { $arguments.Add($cp) }
      foreach ($a in @(
        '-cp', $classpath,
        'legend.game.release.ReleaseRuntime',
        (Encode-Path $root),
        (Encode-Path $stateRoot),
        (Encode-Path $filesRoot),
        'hd'
      )) { $arguments.Add($a) }
      if ($VerifyOnly) { $arguments.Add('--verify-only') }

      $argstream = [IO.File]::Open($argfilePath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
      try {
        $encoded = [Text.Encoding]::ASCII.GetBytes((($arguments | ForEach-Object { Protect-Arg $_ }) -join "`n") + "`n")
        $argstream.Write($encoded)
      } finally { $argstream.Dispose() }

      Write-Host "Contributor Live Game session file: $sessionOut"
      if ($corrProps.Count -gt 0) {
        Write-Host "Correction discovery: configured corrections directory ($corrRoot). Validation and replay are performed by the game."
      }

      $start = [Diagnostics.ProcessStartInfo]::new($java)
      $start.UseShellExecute = $false
      $start.WorkingDirectory = $stateRoot
      foreach ($key in 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH') { [void]$start.Environment.Remove($key) }
      $start.Environment['TEMP'] = $temp
      $start.Environment['TMP'] = $temp
      $start.ArgumentList.Add('@' + $argfile)
      $process = [Diagnostics.Process]::Start($start)
      try { $process.WaitForExit(); $exitCode = $process.ExitCode } finally { $process.Dispose() }
      if ($exitCode -ne 0) { throw "Java exited $exitCode. Review the preflight message or debug.log in $stateRoot." }
    } finally {
      if ([IO.File]::Exists($argfilePath)) { [IO.File]::Delete($argfilePath) }
      if ([IO.File]::Exists($classpathPath)) { [IO.File]::Delete($classpathPath) }
    }
  } finally { $session.Dispose() }
} catch {
  [Console]::Error.WriteLine("LOD HD Contributor Live launcher failure: $($_.Exception.Message)")
  exit 2
}
