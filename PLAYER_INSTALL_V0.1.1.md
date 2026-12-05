# Install LOD HD Player v0.1.1-beta

1. On Windows x64, extract the Player ZIP into a folder you can write to.
2. Extract the official Severed Chains 3.0.0 Windows x64 ZIP to a separate folder. Have your existing version-5 retail `files` folder or all four original NTSC-U BIN images ready. [Severed Chains 3.0.0](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0)
3. Run `Setup.cmd`, select the Severed Chains support folder and choose your game resources. If prompted, select a Windows x64 Java 25 installation. [Java 25 downloads](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html)
4. Run `Play HD.cmd` or `Play Native.cmd` from the Player download folder.

Keep v0.1.0-beta installed. If it already uses the default install folder, set a separate install folder with the command below before running setup. Use the same -InstallRoot when launching from the new download folder. Close the game before transferring saves. Keep your original saves as a backup and import a copy into the new install.

## Advanced command-line use

From Windows PowerShell in the extracted v0.1.1-beta download folder, set the paths for your own installation. Use the same install root for setup, maintenance and save transfer.

```powershell
.\Setup.cmd -InstallRoot 'D:\LOD HD Player 011' -LocalSupport 'D:\Severed Chains' `
  -JavaHome 'D:\Java\jdk25' -DiscFolder 'D:\Discs' -NativeDestination 'D:\LOD Retail Data'
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass `
  -File '.\Release-Manager.ps1' -InstallRoot 'D:\LOD HD Player 011' -Action ImportSave `
  -SaveSource 'D:\Old Player\state\saves\My Campaign\start.dsav' -SaveDestination 'My Campaign/start.dsav'
```

To use an existing extraction instead, replace -DiscFolder and -NativeDestination with -RetailFiles and the full path to its files folder. For a side-by-side install, launch with .\Play HD.cmd -InstallRoot or .\Play Native.cmd -InstallRoot and the same new folder.

Fresh setup reads all four raw 2352-byte-sector BINs in place. Use a separate new folder for the extracted data. Save import preserves an existing destination. Keep the Player ZIP available for repair. The included README documents space requirements and repair, verification and uninstall.

## Four-disc setup in v0.1.0-beta

The original beta's interactive `Setup.cmd` asks for an existing extracted `files` folder. To start with four original disc images on that version, use the release manager's four-disc setup example in PowerShell 7. Set `-NativeDestination` to a new folder separate from the HD install, official support files and disc images. This correction follows checkpoint `7592d1a74`.
