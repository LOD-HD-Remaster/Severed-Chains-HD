# Dart Remaster HD Beta · Private Windows qualification candidate

This is an unofficial, noncommercial modification for Severed Chains. Keep this candidate and its corresponding source review archive private.

## What you need

- Windows x64, [PowerShell 7 x64](https://learn.microsoft.com/powershell/scripting/install/installing-powershell-on-windows), and a Windows x64 Java 25 installation. None is bundled. Ordinary setup uses a folder you can write to without elevation.
- Your original NTSC-U game media, or an existing qualified extracted version-5 `files` folder. Fresh setup takes four raw 2352-byte-sector BIN images, one per disc. It reads the images in place and creates a separate local extraction. Keep the original installation and discs outside the new install folder.
- The official [Severed Chains 3.0.0 Windows x64 ZIP](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0) supplies the required `gfx/intro.mp4` and `patches/replacements/chester.tim`. Unpack that ZIP in its own folder and give setup that folder as `-LocalSupport`, or select it when prompted. Setup verifies and copies both files by their expected relative paths. Keep the HD installation and any new native extraction outside the support folder.

## Setup and play

Extract the candidate into a download folder separate from the install folder. Run `Setup.cmd`, then `Play HD.cmd` or `Play Native.cmd`. The default install directory is per-user under `%LOCALAPPDATA%`. Use the same `-InstallRoot` with every command if you select a different folder. Retain the download or the archive for repairs. Each play verifies the full native profile before enabling the game. `Play Native.cmd` uses zero HD properties.

To stream the objects from the ZIP, extract only the command files and `Release-Manager.ps1` to the download folder, then pass the full archive path to `Setup.cmd -Archive <path>` or to the PowerShell manager. Keep source and output roots disjoint.

For fresh extraction, use PowerShell 7 from the download folder. Change the example paths to your own. Quote paths that contain spaces.

```powershell
.\Release-Manager.ps1 -Action Setup -JavaHome 'D:\Java\jdk25' `
  -LocalSupport 'D:\Local Severed Chains' -NativeDestination 'D:\Dart Retail Data' `
  -DiscImages @('D:\Discs\disc1.bin','D:\Discs\disc2.bin','D:\Discs\disc3.bin','D:\Discs\disc4.bin')
```

Fresh extraction requires at least 5 GiB free at the destination volume after allowing for the package and hydrated files. Budget about 7.3 GiB if the HD ZIP, installation and fresh extraction share a volume and you stream the objects from the ZIP. Existing-data intake needs the ZIP and approximately 2 GiB for hydration. Keep extra space for external prerequisites, player data and logs. Use shorter absolute paths if Windows rejects the selected locations.

## Use a battle animation correction

1. Download a compatible `.animcorr.json` or export one from HD Pose Studio.
2. Create `state/corrections` inside your install folder and place the file there. You can also use a single character subfolder, such as `state/corrections/albert`. The folder supports up to 512 correction files of up to 1 MiB each.
3. Run `Play HD.cmd`. The launcher reports how many files it discovered. The game logs whether a correction passed validation when its HD battle body loads and whether the matching animation applied it.

Restart Play HD after adding, replacing or moving corrections. The game matches corrections by character, calibrated HD body and decoded native animation. Additions that share the same native animation share its correction. When two compatible files target the same animation, the game uses the production animation for that scope. Move the extra file outside `state/corrections` and restart. Other compatible corrections can still apply.

To disable all user corrections, close the game and rename `state/corrections` to `state/corrections.disabled` (or create an empty file named `state/corrections.disabled` beside `state/corrections`), then restart Play HD. Rename the folder back (or remove the empty marker file) and restart to re-enable them. Play Native ignores user corrections.

## Verify, repair and remove

`Repair or Verify.cmd` verifies the active installation and the native-data profile without starting gameplay. For repair, run the manager with `-Action Repair` and the original archive or the extracted download. Repair restores missing managed files. If it reports a changed file, move that file aside yourself before retrying. The installer preserves modified or unknown files. If setup is interrupted, rerun Setup against the same install folder and media. Failed fresh extractions stay in the displayed scratch directory for diagnosis. Choose a new native destination for a subsequent fresh setup.

`Uninstall.cmd` removes only unchanged files recorded as owned by the installer. Saves, configuration, mods, user corrections, modified files, logs, external extracted data, Java and original media remain available. The local control folder may remain for recovery. For a new release installed alongside an older one, copy compatible corrections into the new installation's `state/corrections` directory.

Copy saves explicitly using `-Action ImportSave` or `-Action ExportSave`. For import, give `-SaveSource` a full path to an external `.dsav` and `-SaveDestination` a relative campaign path such as `My Campaign/start.dsav`. For export, pass that relative path as `-SaveSource` and a new full `.dsav` path as `-SaveDestination`. Existing destinations are preserved.

Diagnostics stay local. Report the release ID, scenario and steps to the HD project maintainer after reviewing your logs for private information. Read `runtime/notices` in the installed files for upstream license and attribution texts and the embedded third-party notices collected from the runtime dependencies.
