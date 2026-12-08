# HD Pose Studio v0.3-beta companion game runtime

This Windows x64 package is the game that HD Pose Studio v0.3 works with. It plays the packages and corrections you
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
- For HD: an installed **LOD HD Player v0.1.0-beta**. See below. Without it you can still play Native.

## HD needs Player v0.1.0-beta, not a later version

The companion reads HD character assets from your installed Player and accepts only the **v0.1.0-beta** files.
Player v0.1.1-beta and v0.1.2-beta use different asset files, so Setup refuses them. This is expected: keep the
newer Player for playing, and install v0.1.0-beta as well for the companion.

1. Download `M3-4B2_FINAL_PLAYER_CANDIDATE.zip` from
   <https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/tag/v0.1.0-beta>.
2. Install it by its own README. That installer needs **PowerShell 7**.
3. By default it installs to `%LOCALAPPDATA%\Dart Remaster HD M3-2C`, separate from a newer Player.
4. When the companion's Setup asks, give it that installation's `runtime` folder. Type your real folder in place of
   `%LOCALAPPDATA%`: `%LOCALAPPDATA%\Dart Remaster HD M3-2C\runtime`.

The HD assets stay in that folder. Keep it installed while you use the companion.

## Install

Unzip into a temporary folder and run `Setup.cmd`. It installs to `%LOCALAPPDATA%\LOD HD Studio Companion`.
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
(`%LOCALAPPDATA%\LOD HD Studio Companion\state`) when you activate a package.

Before you export corrections, choose **File → Set Game Corrections Folder…** in Studio and select a `corrections`
folder inside that `state` folder (create it if needed). Otherwise the Package list stays empty.

To connect Studio to a running game, start `Live Game.cmd`. In Studio set View to **Advanced**, open the **Live Game**
tab and expand **Live Game diagnostics**. Paste this into the **Session file (optional)** box, press Enter, then choose
**Connect** (the downloaded Studio does not find the game by itself):

```
%LOCALAPPDATA%\LOD HD Studio Companion\state\.launch\live-session.json
```

Type your real folder in place of `%LOCALAPPDATA%`. The bridge listens on this computer only. Keep the session file
private.

Saves are separate from your Player. Copy one across with the command below. Write the destination with a forward
slash; a backslash is refused.

```powershell
.\Release-Manager.ps1 -Action ImportSave -SaveSource "C:\path\to\save.dsav" -SaveDestination "My Campaign/save.dsav"
```
