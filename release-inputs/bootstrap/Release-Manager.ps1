#requires -Version 7.0
[CmdletBinding()]
param(
  [Parameter(Mandatory)][ValidateSet('Setup','PlayHD','PlayNative','Verify','Repair','Uninstall','ImportSave','ExportSave')][string]$Action,
  [string]$InstallRoot = (Join-Path $env:LOCALAPPDATA 'Dart Remaster HD M3-2C'),
  [string]$Archive,
  [string]$JavaHome,
  [string]$RetailFiles,
  [string]$LocalSupport,
  [string[]]$DiscImages,
  [string]$NativeDestination,
  [string]$SaveSource,
  [string]$SaveDestination,
  [switch]$VerifyOnly
)
$ErrorActionPreference = 'Stop'
$indexPin = '15aa2f261bf0557199c4ee1f740aca1c4c387b2348f9b2df5afe65753ed7f63e'
$releaseId = 'sc-hd-m3-2c-private-v1'
$front = @('distribution-index.json','Release-Manager.ps1','README.md','Setup.cmd','Play HD.cmd','Play Native.cmd','Repair or Verify.cmd','Uninstall.cmd')

function Assert-Relative([string]$Name) {
  if (!$Name -or $Name -match '[\\:\x00-\x1f<>"?*|]' -or $Name -cne $Name.Normalize()) { throw "Unsafe member: $Name" }
  foreach ($segment in $Name.Split('/')) {
    if (!$segment -or $segment.EndsWith('.') -or $segment.EndsWith(' ') -or
        $segment -match '^(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³]|CONIN\$|CONOUT\$)(\.|$)') {
      throw "Unsafe Windows path component: $Name"
    }
  }
}

function Get-Ordinary([string]$Path, [switch]$MayBeMissing) {
  if ($Path -notmatch '^[A-Za-z]:[\\/]' -or $Path.Substring(2) -match '[:\x00-\x1f]' -or ($Path -split '[\\/]') -contains '..') {
    throw "Use an absolute local Windows path without traversal or alternate streams: $Path"
  }
  $relative = $Path.Substring(3).Replace('\','/').TrimEnd('/')
  if ($relative) { Assert-Relative $relative }
  $full = [IO.Path]::GetFullPath($Path)
  for ($at = $full; $at; $at = [IO.Path]::GetDirectoryName($at)) {
    $item = Get-Item -LiteralPath $at -Force -ErrorAction SilentlyContinue
    if ($null -ne $item) {
      if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Reparse point is outside the supported ownership contract: $at" }
      if ($at -cne $full -and !$item.PSIsContainer) { throw "Parent path is not a directory: $at" }
    } elseif ($at -ceq $full -and !$MayBeMissing) { throw "Path is missing: $full" }
  }
  return $full
}

function Assert-Separate([string]$Left, [string]$Right) {
  $a = $Left.TrimEnd('\') + '\'
  $b = $Right.TrimEnd('\') + '\'
  if ($a.StartsWith($b,[StringComparison]::OrdinalIgnoreCase) -or $b.StartsWith($a,[StringComparison]::OrdinalIgnoreCase)) {
    throw "Root overlap: $Left and $Right"
  }
}

function Get-Member([string]$Root, [string]$Relative) {
  Assert-Relative $Relative
  Get-Ordinary (Join-Path $Root $Relative) -MayBeMissing
}

function Get-Sha([string]$Path) {
  (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Test-Exact([string]$Path, $Record) {
  [IO.File]::Exists($Path) -and ([IO.FileInfo]::new($Path)).Length -eq $Record.bytes -and (Get-Sha $Path) -ceq $Record.sha256
}

function Write-Atomic([string]$Path, [byte[]]$Bytes) {
  $temp = "$Path-$([Guid]::NewGuid().ToString('N')).pending"
  $writer = [IO.File]::Open($temp, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
  try { $writer.Write($Bytes); $writer.Flush($true) } finally { $writer.Dispose() }
  [IO.File]::Move($temp, $Path, $true)
}

function Write-Record([string]$Path, $Data) {
  Write-Atomic $Path ([Text.Encoding]::UTF8.GetBytes(($Data | ConvertTo-Json -Depth 12) + "`n"))
}

function Read-Index([byte[]]$Bytes) {
  $hash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($Bytes)).ToLowerInvariant()
  if ($hash -cne $indexPin) { throw 'Untrusted distribution index. Restore the index from your approved private candidate.' }
  $value = [Text.Encoding]::UTF8.GetString($Bytes) | ConvertFrom-Json -AsHashtable
  if ($value.schema -cne 'sc-hd-content-addressed-v1' -or $value.release -cne $releaseId) { throw 'Unsupported release index.' }
  $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
  $objects = @{}
  foreach ($entry in $value.files) {
    Assert-Relative $entry.path
    if ($entry.path -imatch '^state/(corrections|corrections\.disabled)(/|$)') {
      throw 'The distribution may not claim the player corrections directory or disable marker.'
    }
    if (!$seen.Add($entry.path) -or $entry.path -cnotmatch '^(runtime|state)/.+' -or
        $entry.sha256 -cnotmatch '^[0-9a-f]{64}$' -or $entry.bytes -lt 0 -or $entry.kind -cnotin 'object','local') {
      throw "Invalid or colliding destination: $($entry.path)"
    }
    if ($entry.kind -eq 'object') {
      $key = Get-ObjectName $entry.sha256
      if ($objects.ContainsKey($key) -and $objects[$key].bytes -ne $entry.bytes) { throw "Inconsistent object size: $key" }
      $objects[$key] = $entry
    } elseif ($entry.path -cnotin 'state/gfx/intro.mp4','state/patches/replacements/chester.tim') {
      throw "Unrecognized local input: $($entry.path)"
    }
  }
  foreach ($name in $seen) {
    $parent = $name
    while (($separator = $parent.LastIndexOf('/')) -ge 0) {
      $parent = $parent.Substring(0,$separator)
      if ($seen.Contains($parent)) { throw "File/directory collision: $parent" }
    }
  }
  $lock = @($value.files | Where-Object path -CEQ 'runtime/runtime-lock.json')
  if ($lock.Count -ne 1 -or $lock[0].sha256 -cne $value.runtime_lock_sha256 -or $lock[0].kind -cne 'object') { throw 'Missing trusted runtime lock.' }
  $value.objects = $objects
  return $value
}

function Get-ObjectName([string]$Hash) { "objects/sha256/$($Hash.Substring(0,2))/$Hash" }

function Get-ZipMembers($Zip) {
  $members = [Collections.Generic.Dictionary[string,object]]::new([StringComparer]::OrdinalIgnoreCase)
  foreach ($entry in $Zip.Entries) {
    Assert-Relative $entry.FullName
    if (!$members.TryAdd($entry.FullName,$entry)) { throw "Duplicate or case-colliding ZIP member: $($entry.FullName)" }
  }
  return $members
}

function Read-ZipIndex($Members) {
  if (!$Members.ContainsKey('distribution-index.json') -or $Members['distribution-index.json'].Length -gt 1048576) {
    throw 'Missing or oversized distribution index.'
  }
  $s = $Members['distribution-index.json'].Open()
  try { $b = [IO.MemoryStream]::new(); try { $s.CopyTo($b); return ,$b.ToArray() } finally { $b.Dispose() } }
  finally { $s.Dispose() }
}

function Assert-Media($Index, $Members, [string]$Root) {
  if ($null -ne $Members) {
    if ($Members.Count -ne $Index.objects.Count + $front.Count) { throw 'ZIP member count differs from the trusted index.' }
    foreach ($member in $Members.Values) {
      $name = $member.FullName
      if ($name -cin $front) { continue }
      if (!$Index.objects.ContainsKey($name) -or $member.Length -ne $Index.objects[$name].bytes -or
          $name -cnotmatch '^objects/sha256/[a-f0-9]{2}/[a-f0-9]{64}$') { throw "Unexpected ZIP object: $name" }
    }
    return
  }
  $objectsRoot = Get-Ordinary (Join-Path $Root 'objects')
  $items = @(Get-ChildItem -LiteralPath $objectsRoot -Force -Recurse)
  $count = 0
  foreach ($item in $items) {
    [void](Get-Ordinary $item.FullName)
    if ($item.PSIsContainer) { continue }
    $name = [IO.Path]::GetRelativePath($Root,$item.FullName).Replace('\','/')
    if (!$Index.objects.ContainsKey($name) -or $item.Length -ne $Index.objects[$name].bytes -or
        $name -cnotmatch '^objects/sha256/[a-f0-9]{2}/[a-f0-9]{64}$') { throw "Unexpected unpacked object: $name" }
    $count++
  }
  if ($count -ne $Index.objects.Count) { throw 'Unpacked object count differs from the trusted index.' }
}

function Assert-Free([string]$Path, [long]$Bytes) {
  $volume = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($Path))
  if ($volume.AvailableFreeSpace -lt $Bytes) { throw "Free at least $Bytes bytes on $($volume.Name) before retrying." }
}

function Add-StageFile($Entry, [string]$Path, [string]$Media, $Members, [string]$Support) {
  if (Test-Exact $Path $Entry) { return }
  if (Test-Path -LiteralPath $Path) { throw "Staged file differs. Preserve it outside the staging directory before retrying: $Path" }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path))
  if ($Entry.kind -eq 'local') {
    if (!$Support) { throw "Select the local source installation containing $($Entry.path.Substring(6))." }
    $source = Get-Member $Support $Entry.path.Substring(6)
    if (!(Test-Exact $source $Entry)) { throw "The exact local support file is required: $source" }
    $inputStream = [IO.File]::OpenRead($source)
  } else {
    $name = Get-ObjectName $Entry.sha256
    $inputStream = if ($null -ne $Members) { $Members[$name].Open() } else { [IO.File]::OpenRead((Get-Member $Media $name)) }
  }
  $temp = "$Path-$([Guid]::NewGuid().ToString('N')).pending"
  try {
    $output = [IO.File]::Open($temp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
    try { $inputStream.CopyTo($output); $output.Flush($true) } finally { $output.Dispose() }
    if (!(Test-Exact $temp $Entry)) { throw "Object failed SHA-256 or size verification: $($Entry.path)" }
    [IO.File]::Move($temp,$Path)
  } finally {
    $inputStream.Dispose()
    if ([IO.File]::Exists($temp)) { [IO.File]::Delete($temp) }
  }
}

function Get-InstallationRecord([string]$Path) {
  if (![IO.File]::Exists($Path)) { return $null }
  $value = Get-Content -LiteralPath (Get-Ordinary $Path) -Raw | ConvertFrom-Json -AsHashtable
  if ($value.release -cne $releaseId -or $value.index -cne $indexPin) { throw "Unrecognized install receipt: $Path" }
  return $value
}

function Install-Managed($Index, [string]$Root, [string]$Control, [string]$Media, $Members, [string]$Support, $Previous) {
  $journalPath = Get-Member $Control 'pending.json'
  $journal = Get-InstallationRecord $journalPath
  $missing = [Collections.Generic.List[object]]::new()
  foreach ($entry in $Index.files) {
    $dest = Get-Member $Root $entry.path
    if (Test-Exact $dest $entry) { continue }
    if (Test-Path -LiteralPath $dest) { throw "Preserved modified or non-file destination. Move it aside explicitly to repair: $dest" }
    $missing.Add($entry)
  }
  if ($null -eq $journal) {
    $journal = @{release=$releaseId; index=$indexPin; planned=@($missing | ForEach-Object path)}
    Write-Record $journalPath $journal
  }
  $planned = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
  foreach ($path in $journal.planned) { [void]$planned.Add($path) }
  [long]$required = 0
  foreach ($entry in $missing) {
    if ($planned.Add($entry.path)) { $journal.planned += $entry.path }
    if (!(Test-Exact (Get-Member $Control ('stage/' + $entry.path)) $entry)) { $required += $entry.bytes }
  }
  if ($required -gt 0) { Assert-Free $Root ($required + 64MB) }
  Write-Record $journalPath $journal
  foreach ($entry in $missing) {
    Add-StageFile $entry (Get-Member $Control ('stage/' + $entry.path)) $Media $Members $Support
  }
  foreach ($entry in $missing) {
    $dest = Get-Member $Root $entry.path
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest))
    [IO.File]::Move((Get-Member $Control ('stage/' + $entry.path)), $dest)
  }
  foreach ($entry in $Index.files) {
    if (!(Test-Exact (Get-Member $Root $entry.path) $entry)) { throw "Destination verification failed: $($entry.path)" }
  }
  $owned = @($Index.files | Where-Object { $planned.Contains($_.path) -or ($Previous -and $_.path -cin $Previous.owned) } | ForEach-Object path)
  return $owned
}

function Get-Launcher($Index, [string]$Root) {
  $record = @($Index.files | Where-Object path -CEQ 'runtime/Launch-HDRelease.ps1')[0]
  $path = Get-Member $Root $record.path
  if (!(Test-Exact $path $record)) { throw 'The approved portable launcher is missing or changed. Run Repair.' }
  $lock = @($Index.files | Where-Object path -CEQ 'runtime/runtime-lock.json')[0]
  if (!(Test-Exact (Get-Member $Root $lock.path) $lock)) { throw 'Untrusted runtime-lock.json. Run Repair with approved media.' }
  return $path
}

function Invoke-Release($Index, [string]$Root, [string]$Jdk, [hashtable]$Mode) {
  $launcher = Get-Launcher $Index $Root
  $global:LASTEXITCODE = 0
  & $launcher -JavaHome $Jdk -State (Join-Path $Root 'state') -TrustedRuntimeLockSha256 $Index.runtime_lock_sha256 @Mode
  if ($LASTEXITCODE -ne 0) { throw "Portable launcher exited $LASTEXITCODE." }
}

function Assert-Java([string]$Jdk) {
  $release = Get-Ordinary (Join-Path $Jdk 'release')
  [void](Get-Ordinary (Join-Path $Jdk 'bin/java.exe'))
  $identity = [IO.File]::ReadAllText($release)
  if ($identity -cnotmatch '(?m)^JAVA_VERSION="25(?:[.+-][^"]*)?"\r?$' -or $identity -cnotmatch '(?m)^OS_ARCH="(?:amd64|x86_64)"\r?$') {
    throw 'Provide a Windows x64 Java 25 installation. Java is an external prerequisite.'
  }
}

function Get-DiscSelection([string[]]$Images, [string]$Destination, [string]$Root, [string[]]$ExternalRoots) {
  if ($Images.Count -ne 4 -or !$Destination) { throw 'Fresh setup requires four original NTSC-U BIN images and a new NativeDestination.' }
  $target = Get-Ordinary $Destination -MayBeMissing
  if ([IO.Directory]::Exists($target) -or [IO.File]::Exists($target)) { throw "Fresh native destination must be new: $target" }
  foreach ($external in $ExternalRoots) { if ($external) { Assert-Separate $target $external } }
  $volumes = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
  $paths = foreach ($image in $Images) {
    $path = Get-Ordinary $image
    $discRoot = [IO.Path]::GetDirectoryName($path)
    Assert-Separate $Root $discRoot
    Assert-Separate $target $discRoot
    $inputStream = [IO.File]::OpenRead($path)
    try {
      $inputStream.Position = 16 * 2352 + 24
      $header = [byte[]]::new(72)
      $inputStream.ReadExactly($header)
      $tag = [Text.Encoding]::ASCII.GetString($header,1,5)
      $system = [Text.Encoding]::ASCII.GetString($header,8,32).Trim()
      $volume = [Text.Encoding]::ASCII.GetString($header,40,32).Trim()
      if ($header[0] -ne 1 -or $tag -cne 'CD001' -or $header[6] -ne 1 -or $system -cne 'PLAYSTATION' -or
          $volume -cnotin 'SCUS94491','SCUS94584','SCUS94585','SCUS94586' -or !$volumes.Add($volume)) {
        throw "Expected four different NTSC-U discs in raw 2352-byte sector format: $path"
      }
    } finally { $inputStream.Dispose() }
    $path
  }
  Assert-Free ([IO.Path]::GetDirectoryName($target)) 5GB
  return @{ Paths=@($paths); Target=$target }
}

function Invoke-Fresh($Index, [string]$Root, [string]$Jdk, $Selection) {
  $target = $Selection.Target
  $parent = [IO.Path]::GetDirectoryName($target)
  [void][IO.Directory]::CreateDirectory($parent)
  $scratch = Get-Member $parent ('.hd-extraction-' + [Guid]::NewGuid().ToString('N'))
  [void][IO.Directory]::CreateDirectory($scratch)
  [IO.File]::WriteAllText((Join-Path $scratch '.setup-extraction-v1'),$releaseId)
  foreach ($entry in $Index.files) {
    if ($entry.path -cnotmatch '^state/(patches/|lang/|gfx/fonts/|log4j2\.xml$)') { continue }
    $inputPath = Get-Member $Root $entry.path
    if (!(Test-Exact $inputPath $entry)) { throw "Fresh setup support file changed: $inputPath" }
    $copy = Get-Member $scratch $entry.path.Substring(6)
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($copy))
    [IO.File]::Copy($inputPath,$copy,$false)
  }
  Write-Host "Fresh retail extraction in $scratch"
  Invoke-Release $Index $Root $Jdk @{ExtractionRoot=$scratch; DiscImages=$Selection.Paths} | Out-Host
  [IO.Directory]::Move($scratch,$target)
  return (Join-Path $target 'files')
}

function Remove-Managed($Index, [string]$Root, $Receipt) {
  $parents = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
  foreach ($entry in $Index.files) {
    if ($entry.path -cnotin $Receipt.owned) { continue }
    $path = Get-Member $Root $entry.path
    if (Test-Exact $path $entry) {
      [IO.File]::Delete($path)
      for ($parent=[IO.Path]::GetDirectoryName($path); $parent -ne $Root; $parent=[IO.Path]::GetDirectoryName($parent)) {
        [void]$parents.Add($parent)
      }
    } elseif (Test-Path -LiteralPath $path) { Write-Host "Preserved modified file: $path" }
  }
  foreach ($dir in ($parents | Sort-Object Length -Descending)) {
    if ([IO.Directory]::Exists($dir) -and !(@(Get-ChildItem -LiteralPath $dir -Force).Count)) { [IO.Directory]::Delete($dir) }
  }
  foreach ($name in 'runtime','state') {
    $remaining = Get-Member $Root $name
    if ([IO.Directory]::Exists($remaining)) { Write-Host "Preserved remaining user, modified or unclaimed files under $remaining" }
  }
}

function Copy-Save([string]$Root, [string]$Source, [string]$Destination, [bool]$Import) {
  if (!$Source -or !$Destination) { throw 'Supply SaveSource and SaveDestination for an explicit copy.' }
  $saves = Get-Member $Root 'state/saves'
  if ($Import) {
    $from = Get-Ordinary $Source
    $to = Get-Member $saves $Destination
    Assert-Separate $Root $from
  } else {
    $from = Get-Member $saves $Source
    $to = Get-Ordinary $Destination -MayBeMissing
    Assert-Separate $Root $to
  }
  if ([IO.Path]::GetExtension($from) -ine '.dsav' -or [IO.Path]::GetExtension($to) -ine '.dsav' -or
      ![IO.File]::Exists($from) -or (Test-Path -LiteralPath $to)) { throw 'Use an existing .dsav and a new .dsav destination. Collisions preserve both files.' }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($to))
  [IO.File]::Copy($from,$to,$false)
  if ((Get-Sha $from) -cne (Get-Sha $to)) { throw 'Save copy failed integrity verification.' }
  Write-Host "Copied save: $to"
}

$zip = $null
$mediaStream = $null
$lock = $null
try {
  if (!$IsWindows -or [Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64' -or ![Environment]::Is64BitProcess) {
    throw 'Use Windows x64 and a 64-bit PowerShell 7 installation.'
  }
  $media = Get-Ordinary $PSScriptRoot
  $root = Get-Ordinary $InstallRoot -MayBeMissing
  Assert-Separate $root $media
  $control = Get-Member $root '.hd-control'
  $indexPath = Get-Member $control 'distribution-index.json'
  $activePath = Get-Member $control 'active.json'
  $journalPath = Get-Member $control 'pending.json'
  $marker = Get-Member $control 'identity'
  $members = $null
  if ($Action -in 'Setup','Repair') {
    $archivePath = ''
    if ($Archive) {
      $archivePath = Get-Ordinary $Archive
      Assert-Separate $root $archivePath
      $mediaStream = [IO.File]::OpenRead($archivePath)
      $zip = [IO.Compression.ZipArchive]::new($mediaStream,[IO.Compression.ZipArchiveMode]::Read,$false)
      $members = Get-ZipMembers $zip
      $indexBytes = Read-ZipIndex $members
    } else { $indexBytes = [IO.File]::ReadAllBytes((Get-Member $media 'distribution-index.json')) }
    $index = Read-Index $indexBytes
    Assert-Media $index $members $media

    # Resolve prerequisites read-only before the installer claims any paths.
    $receipt = Get-InstallationRecord $activePath
    $preflightReceipt = $receipt | ConvertTo-Json -Compress -Depth 12
    if ($Action -eq 'Repair' -and !$receipt) { throw 'Run Setup to resume an incomplete installation.' }
    if (!$JavaHome) { $JavaHome = if ($receipt) { $receipt.java } else { $env:JAVA_HOME } }
    if (!$JavaHome) { $JavaHome = Read-Host 'Full path to a Windows x64 Java 25 installation' }
    $jdk = Get-Ordinary $JavaHome
    Assert-Separate $root $jdk
    Assert-Java $jdk
    if (!$LocalSupport -and !$receipt) { $LocalSupport = Read-Host 'Full path to your local installation supplying the two support files' }
    $support = if ($LocalSupport) { Get-Ordinary $LocalSupport } else { '' }
    if ($support) {
      Assert-Separate $root $support
      if (![IO.Directory]::Exists($support)) { throw 'Select the local support installation directory.' }
    }
    if ($DiscImages -and $RetailFiles) { throw 'Choose either existing retail data or four original images.' }
    if (!$DiscImages -and !$RetailFiles -and $receipt) { $RetailFiles = $receipt.native }
    if (!$DiscImages -and !$RetailFiles) { $RetailFiles = Read-Host 'Full path to the existing version-5 NTSC-U files folder' }
    if ($DiscImages) {
      $selection = Get-DiscSelection $DiscImages $NativeDestination $root @($root,$jdk,$media,$support,$archivePath)
    } else {
      $RetailFiles = Get-Ordinary $RetailFiles
      Assert-Separate $root ([IO.Path]::GetDirectoryName($RetailFiles))
      if (![IO.Directory]::Exists($RetailFiles) -or [IO.Path]::GetFileName($RetailFiles) -cne 'files') {
        throw 'Select the extracted directory named files.'
      }
      $version = Get-Ordinary (Join-Path $RetailFiles 'version')
      if ([IO.File]::ReadAllText($version).Trim() -cne '5') { throw 'An extraction version-5 files folder is required.' }
    }
    foreach ($entry in $index.files) {
      if ($entry.kind -cne 'local') { continue }
      $installed = Get-Member $root $entry.path
      $staged = Get-Member $control ('stage/' + $entry.path)
      if ((Test-Exact $installed $entry) -or (Test-Exact $staged $entry)) { continue }
      if (!$support) { throw "Select the local source installation containing $($entry.path.Substring(6))." }
      $source = Get-Member $support $entry.path.Substring(6)
      if (!(Test-Exact $source $entry)) { throw "The exact local support file is required: $source" }
    }
    if (![IO.File]::Exists($marker)) {
      if ([IO.Directory]::Exists($root) -and @(Get-ChildItem -LiteralPath $root -Force).Count -ne 0) { throw 'Select a new or empty installation directory.' }
      [void][IO.Directory]::CreateDirectory($control)
      $first = [IO.File]::Open($marker,[IO.FileMode]::CreateNew)
      try { $first.Write([Text.Encoding]::ASCII.GetBytes($releaseId)); $first.Flush($true) } finally { $first.Dispose() }
    }
  } else {
    $index = Read-Index ([IO.File]::ReadAllBytes((Get-Ordinary $indexPath)))
  }
  if ([IO.File]::ReadAllText((Get-Ordinary $marker)) -cne $releaseId) { throw 'Wrong installation identity.' }
  $lock = [IO.File]::Open((Get-Member $control 'operation.lock'),[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
  $receipt = Get-InstallationRecord $activePath
  if ($Action -notin 'Setup','Repair' -and !$receipt) { throw 'Installation is incomplete. Rerun Setup with approved media.' }

  switch ($Action) {
    { $_ -in 'Setup','Repair' } {
      if (($receipt | ConvertTo-Json -Compress -Depth 12) -cne $preflightReceipt) { throw 'Installation changed during preflight. Retry the operation.' }
      Write-Atomic $indexPath $indexBytes
      $owned = @(Install-Managed $index $root $control $media $members $support $receipt)
      if ($DiscImages) {
        $RetailFiles = Invoke-Fresh $index $root $jdk $selection
      } else {
        Invoke-Release $index $root $jdk @{RetailFiles=$RetailFiles; VerifyOnly=$true}
      }
      Write-Record $activePath @{release=$releaseId;index=$indexPin;owned=$owned;java=$jdk;native=$RetailFiles}
      if ([IO.File]::Exists($journalPath)) { [IO.File]::Delete($journalPath) }
      Write-Host "Active private release: $root"
      break
    }
    { $_ -in 'PlayHD','PlayNative','Verify' } {
      $jdk = Get-Ordinary $receipt.java
      $native = Get-Ordinary $receipt.native
      Assert-Separate $root $jdk
      Assert-Separate $root ([IO.Path]::GetDirectoryName($native))
      $mode = @{RetailFiles=$native; VerifyOnly=($VerifyOnly -or $Action -eq 'Verify'); Native=($Action -eq 'PlayNative')}
      Invoke-Release $index $root $jdk $mode
      break
    }
    'Uninstall' {
      if ([IO.File]::Exists($journalPath)) { throw 'Finish the pending setup or repair before uninstalling.' }
      Remove-Managed $index $root $receipt
      [IO.File]::Delete($activePath)
      Write-Host 'Removed verified managed files. External prerequisites and player-owned data were preserved.'
    }
    'ImportSave' { Copy-Save $root $SaveSource $SaveDestination $true }
    'ExportSave' { Copy-Save $root $SaveSource $SaveDestination $false }
  }
} catch {
  [Console]::Error.WriteLine("Dart Remaster private release: $($_.Exception.Message)")
  exit 2
} finally {
  if ($lock) { $lock.Dispose() }
  if ($zip) { $zip.Dispose() }
  if ($mediaStream) { $mediaStream.Dispose() }
}
