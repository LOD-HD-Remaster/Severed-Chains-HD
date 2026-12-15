#requires -Version 5.1
[CmdletBinding()]
param(
  [Parameter(Mandatory)][ValidateSet('Setup','Upgrade','Update','PlayHD','PlayNative','Verify','Repair','Uninstall','ImportSave','ExportSave')][string]$Action,
  [string]$InstallRoot = (Join-Path $env:LOCALAPPDATA 'LOD HD Player'),
  [string]$Archive,
  [string]$JavaHome,
  [string]$RetailFiles,
  [string]$LocalSupport,
  [string[]]$DiscImages,
  [string]$DiscFolder,
  [string]$NativeDestination,
  [string]$SaveSource,
  [string]$SaveDestination,
  [string]$ManifestUrl,
  [string]$LocalManifest,
  [IO.FileStream]$OperationLock,
  [switch]$VerifyOnly
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$indexPin = '5d6e73daa242b9ae108ad58e26d1b0bdb0968a0b751e8cc222e305358284906d'
$releaseId = 'sc-hd-player-v0.1.4-beta'
$front = @('distribution-index.json','Release-Manager.ps1','README.md','Setup.cmd','Play HD.cmd','Play Native.cmd','Repair or Verify.cmd','Uninstall.cmd','Update.cmd')
$installedFront = @($front | Where-Object { $_ -cnotin 'distribution-index.json','README.md' })
$discVolumes = @('SCUS94491','SCUS94584','SCUS94585','SCUS94586')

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
  $sha = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = [IO.File]::OpenRead($Path)
    try { return [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-','').ToLowerInvariant() }
    finally { $stream.Dispose() }
  } finally { $sha.Dispose() }
}

function Test-Exact([string]$Path, $Record) {
  [IO.File]::Exists($Path) -and ([IO.FileInfo]::new($Path)).Length -eq $Record.bytes -and (Get-Sha $Path) -ceq $Record.sha256
}

function Write-Atomic([string]$Path, [byte[]]$Bytes) {
  $temp = "$Path-$([Guid]::NewGuid().ToString('N')).pending"
  $writer = [IO.File]::Open($temp, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
  try {
    try { $writer.Write($Bytes, 0, $Bytes.Length); $writer.Flush($true) } finally { $writer.Dispose() }
    if ([IO.File]::Exists($Path)) { [IO.File]::Replace($temp, $Path, [NullString]::Value) }
    else { [IO.File]::Move($temp, $Path) }
  } finally {
    if ([IO.File]::Exists($temp)) { [IO.File]::Delete($temp) }
  }
}

function Write-Record([string]$Path, $Data) {
  Write-Atomic $Path ($utf8.GetBytes(($Data | ConvertTo-Json -Depth 12) + "`n"))
}

function Read-Index([byte[]]$Bytes, [string]$ExpectedPin = $indexPin, [string]$ExpectedRelease = $releaseId) {
  $sha = [Security.Cryptography.SHA256]::Create()
  try { $hash = [BitConverter]::ToString($sha.ComputeHash($Bytes)).Replace('-','').ToLowerInvariant() }
  finally { $sha.Dispose() }
  if ($hash -cne $ExpectedPin) { throw 'Untrusted distribution index. Restore it from the matching Player download.' }
  $value = $utf8.GetString($Bytes) | ConvertFrom-Json
  if ($value.schema -cne 'sc-hd-content-addressed-v1' -or $value.release -cne $ExpectedRelease) { throw 'Unsupported release index.' }
  $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
  $objects = @{}
  foreach ($entry in $value.files) {
    Assert-Relative $entry.path
    if ($entry.path -imatch '^state/(corrections|corrections\.disabled|user-packages)(/|$)') {
      throw 'The distribution may not claim player corrections or replacement packages.'
    }
    if (!$seen.Add($entry.path) -or !(Test-ManagedPath $entry.path) -or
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
  $value | Add-Member -NotePropertyName objects -NotePropertyValue $objects
  return $value
}

function Get-ObjectName([string]$Hash) { "objects/sha256/$($Hash.Substring(0,2))/$Hash" }

function Get-ZipMembers($Zip) {
  $members = [Collections.Generic.Dictionary[string,object]]::new([StringComparer]::OrdinalIgnoreCase)
  foreach ($entry in $Zip.Entries) {
    Assert-Relative $entry.FullName
    if ($members.ContainsKey($entry.FullName)) { throw "Duplicate or case-colliding ZIP member: $($entry.FullName)" }
    $members.Add($entry.FullName,$entry)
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
    $prefix = $Root.TrimEnd('\') + '\'
    if (!$item.FullName.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw "Media path escaped its root: $($item.FullName)" }
    $name = $item.FullName.Substring($prefix.Length).Replace('\','/')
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
  $value = [IO.File]::ReadAllText((Get-Ordinary $Path), $utf8) | ConvertFrom-Json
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

function Read-DiscVolume([string]$Path) {
  $stream = [IO.File]::OpenRead($Path)
  try {
    $stream.Position = 16 * 2352 + 24
    $header = [byte[]]::new(72)
    $offset = 0
    while ($offset -lt $header.Length) {
      $count = $stream.Read($header, $offset, $header.Length - $offset)
      if ($count -eq 0) { return }
      $offset += $count
    }
    if ($header[0] -eq 1 -and $header[6] -eq 1 -and [Text.Encoding]::ASCII.GetString($header,1,5) -ceq 'CD001' -and
        [Text.Encoding]::ASCII.GetString($header,8,32).Trim() -ceq 'PLAYSTATION') {
      return [Text.Encoding]::ASCII.GetString($header,40,32).Trim()
    }
  } finally { $stream.Dispose() }
}

function Find-DiscImages([string]$Folder) {
  $folderPath = Get-Ordinary $Folder
  if (![IO.Directory]::Exists($folderPath)) { throw 'Select a folder containing your original BIN disc images.' }
  $found = @{}
  foreach ($file in Get-ChildItem -LiteralPath $folderPath -File -Filter '*.bin') {
    $path = Get-Ordinary $file.FullName
    $volume = Read-DiscVolume $path
    if ($volume -cnotin $discVolumes) { continue }
    if ($found.ContainsKey($volume)) { throw "More than one BIN represents $volume. Choose a folder with one copy per disc." }
    $found.Add($volume, $path)
  }
  $missing = @($discVolumes | Where-Object { !$found.ContainsKey($_) })
  if ($missing.Count) { throw "Missing NTSC-U disc images: $($missing -join ', '). Select a folder containing all four original BINs." }
  foreach ($volume in $discVolumes) { $found[$volume] }
}

function Read-RequiredPath([string]$Prompt) {
  $value = (Read-Host $Prompt).Trim().Trim('"')
  if (!$value) { throw 'Setup cancelled before installation.' }
  return $value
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
    $volume = Read-DiscVolume $path
    if ($volume -cnotin $discVolumes -or !$volumes.Add($volume)) {
      throw "Expected four different NTSC-U discs in raw 2352-byte sector format: $path"
    }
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

function Initialize-PlayerSetup($receipt, [string]$root, [string]$media, [string]$archivePath) {
    $selection = $null
    if (!$LocalSupport -and !$receipt) { $LocalSupport = Read-RequiredPath 'Folder containing Severed Chains 3.0.0' }
    $support = if ($LocalSupport) { Get-Ordinary $LocalSupport } else { '' }
    if ($support) {
      Assert-Separate $root $support
      if (![IO.Directory]::Exists($support)) { throw 'Select the local support installation directory.' }
    }
    if (!$JavaHome -and $receipt) { $JavaHome = $receipt.java }
    if (!$JavaHome) {
      $javaCandidates = @()
      if ($support) { $javaCandidates += (Join-Path $support 'jdk25') }
      if ($env:JAVA_HOME) { $javaCandidates += $env:JAVA_HOME }
      foreach ($candidate in $javaCandidates) {
        try {
          $checked = Get-Ordinary $candidate
          Assert-Separate $root $checked
          Assert-Java $checked
          $JavaHome = $checked
          break
        } catch { Write-Host "Java 25 is unavailable at $candidate." }
      }
    }
    if (!$JavaHome) { $JavaHome = Read-RequiredPath 'Folder containing Windows x64 Java 25' }
    $jdk = Get-Ordinary $JavaHome
    Assert-Separate $root $jdk
    Assert-Java $jdk
    if ($DiscFolder) {
      if ($DiscImages -or $RetailFiles) { throw 'Use DiscFolder, DiscImages, or RetailFiles by itself.' }
      $DiscImages = @(Find-DiscImages $DiscFolder)
      if (!$NativeDestination) { $NativeDestination = "$root Retail Data" }
    }
    if ($DiscImages -and $RetailFiles) { throw 'Choose either existing retail data or four original images.' }
    if (!$DiscImages -and !$RetailFiles -and $receipt) { $RetailFiles = $receipt.native }
    if (!$DiscImages -and !$RetailFiles) {
      $suggestedFiles = if ($support) { Join-Path $support 'files' }
      $hasExtracted = $suggestedFiles -and [IO.File]::Exists((Join-Path $suggestedFiles 'version')) -and
          [IO.File]::ReadAllText((Get-Ordinary (Join-Path $suggestedFiles 'version'))).Trim() -ceq '5'
      $prompt = 'Choose 1 for an existing files folder, 2 for four BIN images, or Enter to cancel'
      if ($hasExtracted) { $prompt = "Choose 1 to use $suggestedFiles, 2 for four BIN images, 3 to enter another files folder, or Enter to cancel" }
      switch (Read-Host $prompt) {
        '1' { $RetailFiles = if ($hasExtracted) { $suggestedFiles } else { Read-RequiredPath 'Existing NTSC-U files folder' } }
        '2' {
          $DiscImages = @(Find-DiscImages (Read-RequiredPath 'Folder containing the four original BIN images'))
          if (!$NativeDestination) {
            $defaultDestination = "$root Retail Data"
            $entered = (Read-Host "New extraction folder, Enter for $defaultDestination").Trim().Trim('"')
            $NativeDestination = if ($entered) { $entered } else { $defaultDestination }
          }
        }
        '3' { $RetailFiles = Read-RequiredPath 'Existing NTSC-U files folder' }
        default { throw 'Setup cancelled before installation.' }
      }
    }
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
    return @{ Jdk=$jdk; Retail=$RetailFiles; Support=$support; Discs=$selection }
}

# Player v0.1.4+ managed upgrade and recovery
function Read-Active([string]$Path) {
  if (![IO.File]::Exists($Path)) { return $null }
  $record = [IO.File]::ReadAllText($Path,$utf8) | ConvertFrom-Json
  if ($record.release -cnotmatch '^sc-hd-player-v[0-9]+\.[0-9]+\.[0-9]+-beta$' -or
      $record.index -cnotmatch '^[0-9a-f]{64}$' -or !$record.java -or !$record.native -or
      $null -eq $record.owned) { throw 'Unrecognized install receipt.' }
  return $record
}

function Read-ActiveIndex($Record, [string]$Control) {
  $path = Get-Member $Control ("media/$($Record.index)/distribution-index.json")
  if (![IO.File]::Exists($path)) { $path = Get-Member $Control 'distribution-index.json' }
  $old = Read-Index ([IO.File]::ReadAllBytes((Get-Ordinary $path))) $Record.index $Record.release
  $rows = @{}
  foreach ($row in $old.files) { $rows.Add($row.path,$row) }
  $owned = @{}
  foreach ($name in $Record.owned) {
    if ($name -isnot [string] -or !$rows.ContainsKey($name) -or $rows[$name].path -cne $name -or $owned.ContainsKey($name)) {
      throw 'Invalid ownership in the install receipt.'
    }
    $owned.Add($name,$rows[$name])
  }
  return @{ Index=$old; Owned=$owned }
}

function Stage-InstalledManager([string]$Control, [byte[]]$IndexBytes) {
  $cache = Get-Member $Control "media/$indexPin"
  [void][IO.Directory]::CreateDirectory($cache)
  Write-Atomic (Get-Member $cache 'distribution-index.json') $IndexBytes
  Write-Atomic (Get-Member $cache 'Release-Manager.ps1') ([IO.File]::ReadAllBytes($PSCommandPath))
}

function Assert-Destinations($Index, [string]$Root) {
  foreach ($entry in $Index.files) {
    if (!(Test-Exact (Get-Member $Root $entry.path) $entry)) { throw "Destination verification failed: $($entry.path)" }
  }
}

function Assert-NoPendingSetup([string]$Control) {
  if ([IO.File]::Exists((Get-Member $Control 'pending.json'))) {
    throw 'Finish the pending setup or repair using the previous Player media before updating.'
  }
}

function Open-Operation([string]$Control) {
  try {
    return [IO.File]::Open((Get-Member $Control 'operation.lock'),[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
  } catch [IO.IOException] { throw 'Close the game and any other Player operation before retrying.' }
}

function Open-GameGuard([string]$Root) {
  $session = Get-Member $Root 'state/.launch/session.lock'
  if ([IO.File]::Exists($session)) {
    try { return [IO.File]::Open($session,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::None) }
    catch [IO.IOException] { throw 'The game is running. Close it before upgrading the Player.' }
  }
}

function Get-SaveFiles([string]$Folder, [string]$Prefix = '') {
  if (![IO.Directory]::Exists($Folder)) { return }
  foreach ($item in (Get-ChildItem -LiteralPath $Folder -Force)) {
    $path = Get-Ordinary $item.FullName
    $rel = $Prefix + $item.Name
    if ($item.PSIsContainer) { Get-SaveFiles $path ($rel + '/') }
    else { [pscustomobject]@{ source=$path; path=$rel; bytes=$item.Length } }
  }
}

function Copy-SaveFiles($Files, [string]$Target) {
  foreach ($file in $Files) {
    $dest = Get-Member $Target $file.path
    if (Test-Path -LiteralPath $dest) {
      if ([IO.File]::Exists($dest) -and (Get-Sha $dest) -ceq (Get-Sha $file.source)) { continue }
      throw "Save conflict: $dest"
    }
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest))
    Write-Atomic $dest ([IO.File]::ReadAllBytes($file.source))
    if ((Get-Sha $dest) -cne (Get-Sha $file.source)) { throw "Save copy failed: $dest" }
  }
}

function Import-LegacySaves([string]$Root, [string]$Control) {
  $choice = Get-Member $Control 'legacy-save-copy.json'
  $answer = $null
  if ([IO.File]::Exists($choice)) {
    $answer = [IO.File]::ReadAllText($choice,$utf8) | ConvertFrom-Json
    if ($answer.complete -or !$answer.copy) { return }
  }
  foreach ($folder in 'LOD HD Player Beta 0.1.3','LOD HD Player Beta 0.1.2','LOD HD Player Beta') {
    if ($answer -and $answer.folder -cne $folder) { continue }
    $legacy = Get-Ordinary (Join-Path $env:LOCALAPPDATA $folder) -MayBeMissing
    if ($Root -ieq $legacy) { continue }
    $files = @(Get-SaveFiles (Get-Member $legacy 'state/saves') | Where-Object path -Like '*.dsav')
    if (!$files.Count) { continue }
    if (!$answer) {
      $answer = @{ folder=$folder; copy=((Read-Host "Copy saves from $legacy? [Y/N]").Trim() -ieq 'Y') }
      Write-Record $choice $answer
      if (!$answer.copy) { break }
    }
    Copy-SaveFiles $files (Get-Member $Root 'state/saves')
    Write-Record $choice @{ folder=$folder; copy=$true; complete=$true }
    Write-Host "Copied saves from: $legacy"
    break
  }
}

function Move-FileTo([string]$Source, [string]$Destination) {
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Destination))
  [IO.File]::Move($Source,$Destination)
}

function Remove-ControlTree([string]$Path) {
  if (![IO.Directory]::Exists($Path)) { return }
  foreach ($child in (Get-ChildItem -LiteralPath (Get-Ordinary $Path) -Force)) {
    $ordinary = Get-Ordinary $child.FullName
    if ($child.PSIsContainer) { Remove-ControlTree $ordinary }
    else { [IO.File]::Delete($ordinary) }
  }
  [IO.Directory]::Delete($Path)
}

function Clear-UpgradeScratch([string]$Control, [string]$Name) {
  $parent = Get-Member $Control $Name
  if (![IO.Directory]::Exists($parent)) { return }
  foreach ($dir in (Get-ChildItem -LiteralPath $parent -Directory -Force)) {
    if ($dir.Name -cmatch '^[0-9a-f]{32}$') { Remove-ControlTree (Get-Member $parent $dir.Name) }
  }
  Remove-EmptyDirectory $parent
}

function Remove-EmptyDirectory([string]$Path) {
  if ([IO.Directory]::Exists($Path) -and !(Get-ChildItem -LiteralPath $Path -Force | Select-Object -First 1)) {
    [IO.Directory]::Delete($Path)
  }
}

function Complete-Upgrade([string]$Root, [string]$Control, $Active) {
  $journal = Get-Member $Control 'upgrade-v1.json'
  if (![IO.File]::Exists($journal)) { return }
  $plan = [IO.File]::ReadAllText($journal,$utf8) | ConvertFrom-Json
  if ($plan.id -cnotmatch '^[0-9a-f]{32}$' -or
      $plan.from -cnotmatch '^[0-9a-f]{64}$' -or $plan.to -cnotmatch '^[0-9a-f]{64}$' -or
      !$Active -or $Active.index -cnotin $plan.from,$plan.to) { throw 'Unrecognized upgrade journal.' }
  $tx = Get-Member $Control "upgrade-work/$($plan.id)"
  $committed = $Active.index -ceq $plan.to
  foreach ($op in $plan.ops) {
    if (!(Test-ManagedPath $op.path)) { throw 'Unsafe upgrade journal path.' }
    $backup = Get-Member $tx ('rollback/' + $op.path)
    if ($committed) {
      if ($op.preserve) {
        $saved = Get-Member $Control ("preserved/$($plan.id)/" + $op.path)
        if ([IO.File]::Exists($backup)) { Move-FileTo $backup $saved }
        if ([IO.File]::Exists($saved)) { Write-Host "Preserved modified file: $saved" }
      }
      continue
    }
    if ($plan.reverted) { continue }
    $dest = Get-Member $Root $op.path
    $staged = Get-Member $tx ('stage/' + $op.path)
    # A missing staged file shows that the atomic move installed the new file.
    # A backup shows that the original move took place.
    $hasBackup = [IO.File]::Exists($backup)
    if (($hasBackup -or (!$op.before -and $op.after -and ![IO.File]::Exists($staged))) -and [IO.File]::Exists($dest)) {
      if (Test-Exact $dest $op.after) { [IO.File]::Delete($dest) }
      else {
        $saved = Get-Member $Control ("preserved/$($plan.id)/failed-upgrade/" + $op.path)
        Move-FileTo $dest $saved
        Write-Host "Preserved unexpected file during rollback: $saved"
      }
    }
    if ($hasBackup) {
      if (!(Test-Exact $backup $op.before)) { throw "Rollback snapshot failed verification: $backup" }
      Move-FileTo $backup $dest
    }
  }
  if (!$committed -and !$plan.reverted) {
    foreach ($relative in ($plan.new_dirs | Sort-Object Length -Descending)) {
      if ($relative -cnotmatch '^(runtime|state)(?:/.+)?$' -or
          ($relative -cne 'runtime' -and $relative -cne 'state' -and !(Test-ManagedPath $relative))) { throw 'Unsafe upgrade journal directory.' }
      Remove-EmptyDirectory (Get-Member $Root $relative)
    }
    $plan.reverted = $true
    Write-Record $journal $plan
    Write-Host 'Rolled back interrupted or failed Player upgrade.'
  }
  Remove-ControlTree $tx
  Remove-EmptyDirectory ([IO.Path]::GetDirectoryName($tx))
  [IO.File]::Delete($journal)
}

function Install-Upgrade($Index, [byte[]]$IndexBytes, [string]$Root, [string]$Control,
                         [string]$Media, $Members, $Previous, $Old, [string]$Jdk, [string]$Native) {
  $marker = Get-Member $Control 'upgrade-v1.json'
  $active = Get-Member $Control 'active.json'
  $rows = @{}
  $owned = [Collections.Generic.List[string]]::new()
  $ops = [Collections.Generic.List[object]]::new()
  $newDirs = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
  [long]$required = 0
  foreach ($row in $Index.files) {
    $rows.Add($row.path,$row)
    $dest = Get-Member $Root $row.path
    $oldRow = $Old.Owned[$row.path]
    if ($oldRow) { $owned.Add($row.path) }
    if (Test-Exact $dest $row) { continue }
    # Packaged state files are verified at every launch, so they follow the same rule as runtime files:
    # the release's bytes are installed and an edited copy is preserved. Player data is never an index row.
    if ([IO.Directory]::Exists($dest) -or ([IO.File]::Exists($dest) -and !$oldRow)) {
      throw "Unowned destination conflicts with the new release: $dest"
    }
    $before = $null
    $preserve = $false
    if ([IO.File]::Exists($dest)) {
      $before = @{bytes=([IO.FileInfo]::new($dest)).Length; sha256=(Get-Sha $dest)}
      $preserve = $before.sha256 -cne $oldRow.sha256 -or $before.bytes -ne $oldRow.bytes
    }
    if (!$oldRow) { $owned.Add($row.path) }
    for ($parent = [IO.Path]::GetDirectoryName($dest); ![IO.Directory]::Exists($parent); $parent = [IO.Path]::GetDirectoryName($parent)) {
      [void]$newDirs.Add($parent.Substring($Root.Length + 1).Replace('\','/'))
    }
    $ops.Add(@{path=$row.path;before=$before;after=$row;preserve=$preserve})
    $required += $row.bytes
  }
  foreach ($oldRow in $Old.Owned.Values) {
    if ($rows.ContainsKey($oldRow.path) -or $oldRow.path.StartsWith('state/')) { continue }
    $dest = Get-Member $Root $oldRow.path
    if ([IO.Directory]::Exists($dest)) { throw "Owned file was replaced with a directory: $dest" }
    if (![IO.File]::Exists($dest)) { continue }
    $before = @{bytes=([IO.FileInfo]::new($dest)).Length; sha256=(Get-Sha $dest)}
    $ops.Add(@{path=$oldRow.path;before=$before;after=$null;preserve=($before.sha256 -cne $oldRow.sha256 -or $before.bytes -ne $oldRow.bytes)})
  }
  $saveBackup = Get-Member $Control 'saves-before-first-upgrade'
  $saves = @()
  if (![IO.Directory]::Exists($saveBackup)) {
    $saves = @(Get-SaveFiles (Get-Member $Root 'state/saves'))
    foreach ($save in $saves) { $required += $save.bytes }
  }
  Assert-Free $Root ($required + 64MB)
  $id = [Guid]::NewGuid().ToString('N')
  $tx = Get-Member $Control "upgrade-work/$id"
  [void][IO.Directory]::CreateDirectory($tx)
  try {
    foreach ($op in $ops) {
      if ($op.after) { Add-StageFile $op.after (Get-Member $tx ('stage/' + $op.path)) $Media $Members '' }
    }
    if (![IO.Directory]::Exists($saveBackup)) {
      $scratch = Get-Member $tx 'save-backup'
      [void][IO.Directory]::CreateDirectory($scratch)
      Copy-SaveFiles $saves $scratch
      [IO.Directory]::Move($scratch,$saveBackup)
      Write-Host "Backed up saves: $saveBackup"
    }
    Stage-InstalledManager $Control $IndexBytes
    Write-Record $marker @{id=$id;from=$Previous.index;to=$indexPin;ops=$ops.ToArray();new_dirs=@($newDirs);reverted=$false}
    foreach ($op in $ops) {
      $dest = Get-Member $Root $op.path
      if ($op.before) {
        if (!(Test-Exact $dest $op.before)) { throw "Destination changed during staging: $dest" }
        Move-FileTo $dest (Get-Member $tx ('rollback/' + $op.path))
      } elseif (Test-Path -LiteralPath $dest) { throw "Destination appeared during staging: $dest" }
      if ($op.after) { Move-FileTo (Get-Member $tx ('stage/' + $op.path)) $dest }
    }
    Assert-Destinations $Index $Root
    Write-Record $active @{release=$releaseId;index=$indexPin;owned=$owned.ToArray();java=$Jdk;native=$Native}
  } finally {
    if ([IO.File]::Exists($marker)) { Complete-Upgrade $Root $Control (Read-Active $active) }
    else {
      Remove-ControlTree $tx
      Remove-EmptyDirectory ([IO.Path]::GetDirectoryName($tx))
    }
  }
  Write-Host "Player upgraded at: $Root"
}

$repository = 'https://github.com/LOD-HD-Remaster/Severed-Chains-HD'
# GitHub leaves prereleases out of /releases/latest, so discovery reads the pinned repository's release list.
# Only a validated tag name is taken from that list; every download address is built from the pinned repository.
$releaseList = 'https://api.github.com/repos/LOD-HD-Remaster/Severed-Chains-HD/releases?per_page=100'

function Get-ReleaseVersion([string]$Id) {
  if ($Id -cnotmatch '^sc-hd-player-v([0-9]+\.[0-9]+\.[0-9]+)-beta$') { throw "Unknown Player release: $Id" }
  return [version]$Matches[1]
}

function Assert-ManifestUrl([string]$Url) {
  if ($Url -cnotmatch ('^' + [regex]::Escape($repository) + '/releases/download/v[0-9]+\.[0-9]+\.[0-9]+-beta/latest\.json$')) {
    throw 'Manifest URL must point to latest.json in the pinned LOD HD Player GitHub repository.'
  }
}

function Select-ManifestUrl([byte[]]$Bytes) {
  $releases = $utf8.GetString($Bytes) | ConvertFrom-Json
  $best = $null
  $url = $null
  foreach ($release in @($releases)) {
    if ($release.draft -or $release.tag_name -isnot [string] -or $release.tag_name -cnotmatch '^v([0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6})-beta$') { continue }
    $version = [version]$Matches[1]
    if (@($release.assets | Where-Object { $_.name -ceq 'latest.json' }).Count -eq 0) { continue }
    if ($null -eq $best -or $version -gt $best) {
      $best = $version
      $url = "$repository/releases/download/$($release.tag_name)/latest.json"
    }
  }
  return $url
}

function Read-UpdateManifest([byte[]]$Bytes) {
  if ($Bytes.Length -gt 64KB) { throw 'Update manifest is too large.' }
  $value = $utf8.GetString($Bytes) | ConvertFrom-Json
  if ($value.schema_version -isnot [int] -or $value.schema_version -ne 1 -or
      $value.version -cnotmatch '^[0-9]+\.[0-9]+\.[0-9]+-beta$' -or
      $value.release_id -cne "sc-hd-player-v$($value.version)" -or
      $value.tag -cne "v$($value.version)" -or
      $value.asset_name -cne "LOD-HD-Player-$($value.tag)-win64.zip" -or
      $value.sha256 -cnotmatch '^[0-9a-f]{64}$' -or
      ($value.bytes -isnot [int] -and $value.bytes -isnot [long]) -or $value.bytes -le 0 -or
      $value.summary -isnot [string] -or $value.summary.Length -gt 4096) { throw 'Invalid Player update manifest.' }
  $url = "$repository/releases/download/$($value.tag)/$($value.asset_name)"
  if ($value.download_url -cne $url) { throw 'ZIP download URL is outside the pinned Player release or does not match the asset.' }
  return $value
}

function Receive-ReleaseFile([string]$Url, [string]$Asset, [IO.Stream]$Output, [long]$Limit) {
  [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
  $uri = [uri]$Url
  for ($hop = 0; $hop -lt 6; $hop++) {
    $request = [Net.HttpWebRequest]::CreateHttp($uri)
    $request.AllowAutoRedirect = $false
    $request.Timeout = 15000
    $request.ReadWriteTimeout = 30000
    $request.UserAgent = 'LOD-HD-Player'
    $response = $request.GetResponse()
    try {
      if ([int]$response.StatusCode -in 301,302,303,307,308) {
        if (!$response.Headers['Location']) { throw 'Release server returned an empty redirect.' }
        $next = [uri]::new($uri,$response.Headers['Location'])
        $pinnedPath = '/LOD-HD-Remaster/Severed-Chains-HD/releases/download/v[0-9]+\.[0-9]+\.[0-9]+-beta/' + [regex]::Escape($Asset)
        $cdn = $uri.Host -ceq 'github.com' -and $uri.AbsolutePath -cmatch ('^' + $pinnedPath + '$') -and
            $next.Host -cin 'release-assets.githubusercontent.com','objects.githubusercontent.com'
        if ($next.Scheme -cne 'https' -or !$next.IsDefaultPort -or $next.UserInfo -or $next.Fragment -or !$cdn) {
          throw 'Release server redirected outside the pinned GitHub asset endpoints.'
        }
        $uri = $next
        continue
      }
      if ([int]$response.StatusCode -ne 200 -or $response.ContentLength -gt $Limit) { throw 'Unexpected release asset response.' }
      $incoming = $response.GetResponseStream()
      try {
        $buffer = [byte[]]::new(128KB)
        [long]$received = 0
        while (($count = $incoming.Read($buffer,0,$buffer.Length)) -gt 0) {
          $received += $count
          if ($received -gt $Limit) { throw 'Received more bytes than expected for the release asset.' }
          $Output.Write($buffer,0,$count)
        }
      } finally { $incoming.Dispose() }
      return
    } finally { $response.Dispose() }
  }
  throw 'Release server returned too many redirects.'
}

function Read-VerifiedBootstrap([string]$ArchivePath, $Manifest, [string]$Target) {
  $zipBytes = [IO.File]::OpenRead($ArchivePath)
  $bundle = $null
  try {
    $bundle = [IO.Compression.ZipArchive]::new($zipBytes,[IO.Compression.ZipArchiveMode]::Read,$true)
    $entries = Get-ZipMembers $bundle
    if (!$entries.ContainsKey('Release-Manager.ps1') -or $entries['Release-Manager.ps1'].Length -gt 512KB) {
      throw 'The ZIP must contain a bounded Release-Manager.ps1.'
    }
    $stream = $entries['Release-Manager.ps1'].Open()
    $buffer = [IO.MemoryStream]::new()
    try { $stream.CopyTo($buffer); $bootstrap = $buffer.ToArray() }
    finally { $buffer.Dispose(); $stream.Dispose() }
    $source = $utf8.GetString($bootstrap)
    $pins = [regex]::Matches($source, '(?m)^\$indexPin = ''([0-9a-f]{64})''\r?$')
    $releases = [regex]::Matches($source, '(?m)^\$releaseId = ''([^'']+)''\r?$')
    if ($pins.Count -ne 1 -or $releases.Count -ne 1 -or $releases[0].Groups[1].Value -cne $Manifest.release_id) {
      throw 'The ZIP manager does not pin the requested Player release.'
    }
    $tokens = $null
    $errors = $null
    [void][Management.Automation.Language.Parser]::ParseInput($source,[ref]$tokens,[ref]$errors)
    if ($errors.Count) { throw 'The ZIP manager is not valid Windows PowerShell.' }
    $trusted = Read-Index (Read-ZipIndex $entries) $pins[0].Groups[1].Value $Manifest.release_id
    Assert-Media $trusted $entries ''
    Write-Atomic $Target $bootstrap
  } finally {
    if ($bundle) { $bundle.Dispose() }
    $zipBytes.Dispose()
  }
}

function Invoke-PlayerUpdate([string]$Root, [string]$Control, $Receipt, [string]$Url, [string]$Fixture) {
  if ($Url -and $Fixture) { throw 'Use ManifestUrl or LocalManifest by itself.' }
  if ($Url) { Assert-ManifestUrl $Url }
  if ($Fixture) {
    $localPath = Get-Ordinary $Fixture -MayBeMissing
    Assert-Separate $Root $localPath
    if (![IO.File]::Exists($localPath)) {
      Write-Host 'Update manifest is unavailable. The current Player is unchanged.'
      return
    }
    if (([IO.FileInfo]::new($localPath)).Length -gt 64KB) { throw 'Update manifest is too large.' }
    $manifest = Read-UpdateManifest ([IO.File]::ReadAllBytes($localPath))
  } else {
    $data = [IO.MemoryStream]::new()
    try {
      try {
        if (!$Url) {
          $list = [IO.MemoryStream]::new()
          try {
            Receive-ReleaseFile $releaseList 'releases' $list 4MB
            $Url = Select-ManifestUrl $list.ToArray()
          } finally { $list.Dispose() }
          if (!$Url) {
            Write-Host 'No published Player release offers an update manifest. The current Player is unchanged.'
            return
          }
          Assert-ManifestUrl $Url
        }
        Receive-ReleaseFile $Url 'latest.json' $data 64KB
      }
      catch [Net.WebException] {
        if ($_.Exception.Response) { $_.Exception.Response.Dispose() }
        Write-Host 'Could not reach the Player update manifest. The current Player is unchanged.'
        return
      }
      catch [IO.IOException] {
        Write-Host 'Could not read the Player update manifest. The current Player is unchanged.'
        return
      }
      $manifest = Read-UpdateManifest $data.ToArray()
    } finally { $data.Dispose() }
  }
  if ($Receipt.release -ceq $manifest.release_id) { Write-Host 'Already up to date'; return }
  $current = Get-ReleaseVersion $Receipt.release
  if ((Get-ReleaseVersion $manifest.release_id) -le $current) { throw 'The manifest does not offer a newer Player release.' }
  Write-Host "Current version: $current-beta"
  Write-Host "New version: $($manifest.version)"
  Write-Host "ZIP size: $($manifest.bytes) bytes"
  Write-Host $manifest.summary
  if ((Read-Host 'Update now? [Y/N]').Trim() -ine 'Y') { Write-Host 'Update cancelled.'; return }
  $guard = Open-GameGuard $Root
  if ($guard) { $guard.Dispose() }
  Assert-Free $Root ($manifest.bytes + 64MB)
  $scratch = Get-Member $Control ('downloads/' + [Guid]::NewGuid().ToString('N'))
  [void][IO.Directory]::CreateDirectory($scratch)
  $pinnedZip = $null
  try {
    $archive = Get-Member $scratch $manifest.asset_name
    if ($Fixture) {
      $source = Get-Member ([IO.Path]::GetDirectoryName($localPath)) $manifest.asset_name
      if (!(Test-Exact $source $manifest)) { throw 'Player ZIP failed size or SHA-256 verification.' }
      [IO.File]::Copy($source,$archive,$false)
    } else {
      $download = [IO.File]::Open($archive,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
      try { Receive-ReleaseFile $manifest.download_url $manifest.asset_name $download $manifest.bytes; $download.Flush($true) }
      finally { $download.Dispose() }
    }
    $pinnedZip = [IO.File]::OpenRead($archive)
    if (!(Test-Exact $archive $manifest)) { throw 'Player ZIP failed size or SHA-256 verification.' }
    $newManager = Get-Member $scratch 'Release-Manager.ps1'
    Read-VerifiedBootstrap $archive $manifest $newManager
    # The new manager runs under the same operation lock. It verifies its own index
    # pin again and handles all writes to the managed installation.
    $global:LASTEXITCODE = 0
    & $newManager -Action Upgrade -InstallRoot $Root -Archive $archive -OperationLock $lock
    if ($LASTEXITCODE -ne 0) { throw "The new Player installer exited $LASTEXITCODE." }
  } finally {
    if ($pinnedZip) { $pinnedZip.Dispose() }
    Remove-ControlTree $scratch
    Remove-EmptyDirectory ([IO.Path]::GetDirectoryName($scratch))
  }
  Clear-UpgradeScratch $Control 'downloads'
}

function Test-ManagedPath([string]$Path) {
  $Path -cmatch '^runtime/.+' -or $Path -cin $installedFront -or
    ($Path -cmatch '^state/.+' -and $Path -inotmatch '^state/(config\.conf|saves|mods|corrections|corrections\.disabled|user-packages|\.launch)(/|$)')
}

$zip = $null
$mediaStream = $null
$lock = $null
$guard = $null
try {
  if ([Environment]::OSVersion.Platform -ne 'Win32NT' -or
      [Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64' -or ![Environment]::Is64BitProcess) {
    throw 'Use 64-bit Windows PowerShell on Windows x64.'
  }
  $media = Get-Ordinary $PSScriptRoot
  $root = Get-Ordinary $InstallRoot -MayBeMissing
  $control = Get-Member $root '.hd-control'
  $activePath = Get-Member $control 'active.json'
  $journalPath = Get-Member $control 'pending.json'
  $marker = Get-Member $control 'identity'
  $uninstalledIdentity = 'sc-hd-player-uninstalled-v1'
  $operationPath = Get-Member $control 'operation.lock'
  $members = $null
  $applying = $Action -in 'Setup','Repair','Upgrade'
  if ($applying -or $Action -eq 'Update') {
    foreach ($oldFolder in 'LOD HD Player Beta 0.1.3','LOD HD Player Beta 0.1.2','LOD HD Player Beta') {
      Assert-Separate $root ([IO.Path]::GetFullPath((Join-Path $env:LOCALAPPDATA $oldFolder)))
    }
  }

  $archivePath = ''
  $cached = $media -ieq (Get-Member $control "media/$indexPin")
  if ($OperationLock) {
    $downloads = Get-Member $control 'downloads'
    if (!$OperationLock.CanWrite -or $OperationLock.Name -ine $operationPath -or $Action -ne 'Upgrade' -or
        [IO.Path]::GetDirectoryName($media) -ine $downloads -or [IO.Path]::GetFileName($media) -cnotmatch '^[0-9a-f]{32}$') {
      throw 'Invalid internal update staging or operation lock.'
    }
  } elseif (!$cached) {
    Assert-Separate $root $media
  }
  if ($applying) {
    if ($Archive) {
      $archivePath = Get-Ordinary $Archive
      if ($OperationLock) {
        if ([IO.Path]::GetDirectoryName($archivePath) -ine $media) { throw 'The updater archive escaped staging.' }
      } else { Assert-Separate $root $archivePath }
      $mediaStream = [IO.File]::OpenRead($archivePath)
      $zip = [IO.Compression.ZipArchive]::new($mediaStream,[IO.Compression.ZipArchiveMode]::Read,$true)
      $members = Get-ZipMembers $zip
      $indexBytes = Read-ZipIndex $members
    } else { $indexBytes = [IO.File]::ReadAllBytes((Get-Member $media 'distribution-index.json')) }
    $index = Read-Index $indexBytes
    Assert-Media $index $members $media
  }

  if (![IO.File]::Exists($marker)) {
    if ($Action -ne 'Setup') { throw 'Installation is incomplete. Run Setup with approved media.' }
    if ([IO.Directory]::Exists($root) -and @(Get-ChildItem -LiteralPath $root -Force).Count -ne 0) {
      throw 'Select a new or empty installation directory.'
    }
    $selection = Initialize-PlayerSetup $null $root $media $archivePath
    [void][IO.Directory]::CreateDirectory($control)
    $first = [IO.File]::Open($marker,[IO.FileMode]::CreateNew)
    try {
      $identity = [Text.Encoding]::ASCII.GetBytes($releaseId)
      $first.Write($identity,0,$identity.Length)
      $first.Flush($true)
    } finally { $first.Dispose() }
  }
  $identity = [IO.File]::ReadAllText($marker)
  if ($identity -cne $uninstalledIdentity) { [void](Get-ReleaseVersion $identity) }
  $lock = if ($OperationLock) { $OperationLock } else { Open-Operation $control }
  $receipt = Read-Active $activePath
  if (!$receipt -and $identity -cnotin $releaseId,$uninstalledIdentity) { throw 'Resume Setup with the original Player media.' }
  if ($receipt) {
    $prior = Read-ActiveIndex $receipt $control
    if ([IO.File]::Exists((Get-Member $control 'upgrade-v1.json'))) {
      $guard = Open-GameGuard $root
      Complete-Upgrade $root $control $receipt
      if (!$OperationLock) { Clear-UpgradeScratch $control 'downloads' }
      if ($guard) { $guard.Dispose(); $guard = $null }
    }
  } elseif ($Action -ne 'Setup') { throw 'Installation is incomplete. Rerun Setup with approved media.' }

  if (!$applying -and $receipt.index -cne $indexPin) {
    $forward = Get-Member $control ("media/$($receipt.index)/Release-Manager.ps1")
    if (![IO.File]::Exists($forward)) { throw 'Run this action with the media for the active Player release.' }
    $lock.Dispose()
    $lock = $null
    $PSBoundParameters['InstallRoot'] = $root
    & $forward @PSBoundParameters
    exit $LASTEXITCODE
  }

  switch ($Action) {
    { $_ -in 'Setup','Upgrade','Repair' } {
      $upgrading = $receipt -and $receipt.index -cne $indexPin
      if ($upgrading) {
        Assert-NoPendingSetup $control
        if ($Action -eq 'Repair' -or (Get-ReleaseVersion $releaseId) -le (Get-ReleaseVersion $receipt.release)) {
          throw 'Use matching media to repair, or a newer Player release to upgrade.'
        }
        if ($DiscImages -or $DiscFolder -or $NativeDestination) { throw 'Use existing retail data for a managed upgrade.' }
        $guard = Open-GameGuard $root
        Clear-UpgradeScratch $control 'upgrade-work'
      } elseif ($Action -eq 'Upgrade') { throw 'Upgrade requires an existing older Player install.' }
      if (!$selection) { $selection = Initialize-PlayerSetup $receipt $root $media $archivePath }
      if ($upgrading) {
        Install-Upgrade $index $indexBytes $root $control $media $members $receipt $prior $selection.Jdk $selection.Retail
        break
      }

      if (!$receipt -and $identity -ceq $uninstalledIdentity) {
        Write-Atomic $marker ([Text.Encoding]::ASCII.GetBytes($releaseId))
      }
      $owned = @(Install-Managed $index $root $control $media $members $selection.Support $receipt)
      if ($selection.Discs) {
        $selection.Retail = Invoke-Fresh $index $root $selection.Jdk $selection.Discs
      } else {
        Invoke-Release $index $root $selection.Jdk @{RetailFiles=$selection.Retail; VerifyOnly=$true}
      }
      if (!$receipt) { Import-LegacySaves $root $control }
      if (!$cached) { Stage-InstalledManager $control $indexBytes }
      Write-Record $activePath @{release=$releaseId;index=$indexPin;owned=$owned;java=$selection.Jdk;native=$selection.Retail}
      if ([IO.File]::Exists($journalPath)) { [IO.File]::Delete($journalPath) }
      Write-Host "Player installed at: $root"
      break
    }
    { $_ -in 'PlayHD','PlayNative','Verify' } {
      $jdk = Get-Ordinary $receipt.java
      $native = Get-Ordinary $receipt.native
      Assert-Separate $root $jdk
      Assert-Separate $root ([IO.Path]::GetDirectoryName($native))
      if ($Action -eq 'Verify') { Assert-Destinations $prior.Index $root }
      $mode = @{RetailFiles=$native; VerifyOnly=($VerifyOnly -or $Action -eq 'Verify'); Native=($Action -eq 'PlayNative')}
      Invoke-Release $prior.Index $root $jdk $mode
      break
    }
    'Update' {
      Assert-NoPendingSetup $control
      Invoke-PlayerUpdate $root $control $receipt $ManifestUrl $LocalManifest
    }
    'Uninstall' {
      if ([IO.File]::Exists($journalPath)) { throw 'Finish the pending setup or repair before uninstalling.' }
      Remove-Managed $prior.Index $root $receipt
      Write-Atomic $marker ([Text.Encoding]::ASCII.GetBytes($uninstalledIdentity))
      [IO.File]::Delete($activePath)
      Write-Host 'Removed verified managed files. External prerequisites and player-owned data were preserved.'
    }
    'ImportSave' { Copy-Save $root $SaveSource $SaveDestination $true }
    'ExportSave' { Copy-Save $root $SaveSource $SaveDestination $false }
  }
  exit 0
} catch {
  [Console]::Error.WriteLine("LOD HD Player: $($_.Exception.Message)")
  exit 2
} finally {
  if ($guard) { $guard.Dispose() }
  if ($lock -and !$OperationLock) { $lock.Dispose() }
  if ($zip) { $zip.Dispose() }
  if ($mediaStream) { $mediaStream.Dispose() }
}
