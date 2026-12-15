# LOD HD Player (`v0.1.5-beta`)

> **Unofficial, noncommercial community beta** built on [Severed Chains](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains).  
> No original PS1 game files are included — you supply your own original NTSC-U *The Legend of Dragoon* discs.

Play *The Legend of Dragoon* on Windows (64-bit) with HD character models and weapons for all **9 playable characters** across supported overworld scenes and normal battles, plus HD **Urobolus**, **cloaked Lloyd**, **Feyrbrand**, **Hoax Kongol**, and **Emperor Doel**, built-in **V3 Dart**, community animation fixes (`state/corrections`), and one-click **Play Native** fallback.

[![Watch the Legend of Dragoon HD Remaster Community Beta Demo](https://img.youtube.com/vi/5W-QCHCp_OE/maxresdefault.jpg)](https://youtu.be/5W-QCHCp_OE)

---

## What You Need Before Starting

1. **Windows 10/11 (64-bit)** — uses built-in Windows PowerShell (no extra PowerShell download needed).
2. **Your own 4 NTSC-U PS1 discs** (`.bin` images) — *or* an existing Severed Chains extracted `files` folder.
3. **Official [Severed Chains 3.0.0 (Windows x64)](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0)** — unzip it into its own folder.
4. **[Java 25 (Windows x64)](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html)** — if you already ran official Severed Chains, Setup can automatically reuse its Java 25.

---

## Quick Start (4 Steps)

1. **Download the Player:** Get [**`LOD-HD-Player-v0.1.5-beta-win64.zip`**](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.5-beta/LOD-HD-Player-v0.1.5-beta-win64.zip) (`538.0 MiB`) from the **[Latest Release (`v0.1.5-beta`)](https://github.com/daemon2007/LOD-HD-Player/releases/tag/v0.1.5-beta)**. *(This is the only file you need to play.)*
2. **Unzip** it into a normal writable folder (for example, `C:\Games\LOD-HD-Player-Setup`) — separate from your Severed Chains 3.0.0 folder.
3. **Double-click `Setup.cmd`** and follow the prompts to point to your Severed Chains folder, Java 25, and discs (or existing `files` folder).
   - *Upgrading from `v0.1.3-beta` or `v0.1.2-beta`?* Setup installs cleanly into `%LOCALAPPDATA%\LOD HD Player` alongside your old install and offers to copy your saves (`Y`).
4. **Play:** Open `%LOCALAPPDATA%\LOD HD Player` (or your chosen install folder) and double-click **`Play HD.cmd`** — or **`Play Native.cmd`** anytime to switch back to original PS1 models.

> **Good to know on first launch:**
> - **Windows SmartScreen:** Beta files are not yet code-signed. If Windows shows *"Windows protected your PC"*, click **More info → Run anyway**.
> - **File check takes a few minutes:** Setup and each launch verify your game files before the game window opens. Leave the console window open until the title screen appears.

---

## Guides & Related Repositories

- **Full Guides:** [Install & Play Guide](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md) · [Install Community Animation Fixes](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_CORRECTION_ACTIVATION_GUIDE.md) · [Known Limitations](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md) · [Release Notes](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/RELEASE_NOTES.md)
- **Want to Import Custom 3D Models or Edit Animations?** [LOD Character Studio (`v0.3.2-beta`)](https://github.com/daemon2007/LOD-Studio/releases/tag/v0.3.2-beta) · [Studio Companion Engine Source (`studio-v0.3.2-beta-live-engine`)](https://github.com/daemon2007/LOD-HD-Player/tree/studio-v0.3.2-beta-live-engine) · [Contributor Assets (`v0.1.0-beta`)](https://github.com/daemon2007/LOD-HD-Assets/releases/tag/v0.1.0-beta)
- **Developers:** [Build & Package Guide](BUILD_AND_PACKAGE.md) · [Contributing](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/CONTRIBUTING.md)
- **Licensing & Notices:** [License](LICENSE) · [Credits](CREDITS) · [Third-Party Notices](THIRD_PARTY.md) · [Runtime Dependency Record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json)
