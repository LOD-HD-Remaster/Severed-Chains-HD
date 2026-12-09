# HD Pose Studio v0.3.1-beta companion game runtime

This Windows x64 package is the game that HD Pose Studio v0.3.1 works with. It plays the packages and corrections you
make in Studio. It is separate from the LOD HD Player and never changes it.

## Limits of this beta

- Replacement packages are for **Dart only**.
- Studio does not find a running game by itself; connect it by hand (see "Use with Studio").
- A packaged end-to-end run covered one Dart field form, with no battle, live preview editing or visual assessment.
  Battle gameplay was not rerun. See the release notes for the full list.

## You need

- Windows x64 and a Java 25 installation.
- Your own extracted NTSC-U `files` folder, or your four original disc images.
- The extracted official Severed Chains 3.0.0 Windows x64 folder (two support files are copied from it).
- For HD: an installed **LOD HD Player v0.1.2-beta**. See below. Without it you can still play Native.

## HD uses the current Player, v0.1.2-beta

The companion reads HD character assets from your installed Player. Install the Player first:

1. Download it from <https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/tag/v0.1.2-beta> and run its
   `Setup.cmd`. By default it installs to `%LOCALAPPDATA%\LOD HD Player Beta`.
2. When the companion's Setup finds the Player there, press Enter to use it. If you installed it elsewhere, type that
   installation's `runtime` folder.

The HD assets stay in the Player's folder. Keep it installed while you use the companion. Assets from older Players
are not accepted, and you do not need an older Player.

## Upgrading from the v0.3 companion

Close the old game and run the new `Setup.cmd`. This companion installs **beside** the old one, into
`%LOCALAPPDATA%\LOD HD Studio Companion 0.3.1`, and copies your saves, corrections, packages and settings across. It
only reads the old installation, so the old one keeps working until you remove it with its own `Uninstall.cmd`.

If you installed v0.3 somewhere else, name it: `.\Setup.cmd -UpgradeFrom "D:\your\old companion"`. To start empty,
use `.\Setup.cmd -NoUpgrade`.

Then, in Studio, point to the new folder: the Package tab's `state` folder, **File → Set Game Corrections Folder…**,
and the Live Game session file (see "Use with Studio").

## Install

Unzip into a temporary folder and run `Setup.cmd`. It installs to `%LOCALAPPDATA%\LOD HD Studio Companion 0.3.1`.
Keep the unzipped folder: the commands below are in it.

| Command | Does |
|---|---|
| `Play HD.cmd` | Plays with HD assets, your active replacement packages and corrections |
| `Play Native.cmd` | Plays the original models |
| `Live Game.cmd` | Same as Play HD, with the local-only bridge that Studio connects to |
| `Repair or Verify.cmd` | Checks the installed files |
| `Uninstall.cmd` | Removes installed files and keeps your saves, packages and corrections |

To restore missing files run `Setup.cmd` again. A file you changed is never overwritten; move it aside first.

## Use with Studio

In Studio's Package tab choose the `state` folder of this installation
(`%LOCALAPPDATA%\LOD HD Studio Companion 0.3.1\state`) when you activate a package.

Before you export corrections, choose **File → Set Game Corrections Folder…** in Studio and select a `corrections`
folder inside that `state` folder (create it if needed). Otherwise the Package list stays empty.

To connect Studio to a running game, start `Live Game.cmd`. In Studio set View to **Advanced**, open the **Live Game**
tab and expand **Live Game diagnostics**. Paste this into the **Session file (optional)** box, press Enter, then choose
**Connect** (the downloaded Studio does not find the game by itself):

```
%LOCALAPPDATA%\LOD HD Studio Companion 0.3.1\state\.launch\live-session.json
```

Type your real folder in place of `%LOCALAPPDATA%`. The bridge listens on this computer only. Keep the session file
private.

Saves are separate from your Player. Copy one across with the command below. Write the destination with a forward
slash; a backslash is refused.

```powershell
.\Release-Manager.ps1 -Action ImportSave -SaveSource "C:\path\to\save.dsav" -SaveDestination "My Campaign/save.dsav"
```
