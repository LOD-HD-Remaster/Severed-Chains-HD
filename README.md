<div align="center">

# ⚔️ LOD HD Player (`v0.1.5-beta`)

**Play *The Legend of Dragoon* on Windows with HD character models, weapons, and one-click Native PS1 fallback.**

[![Download Latest Player](https://img.shields.io/badge/Download-LOD%20HD%20Player%20v0.1.5--beta-c81e1e?style=for-the-badge&logo=windows&logoColor=white)](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.5-beta/LOD-HD-Player-v0.1.5-beta-win64.zip)
[![Watch Video](https://img.shields.io/badge/YouTube-LOD%20Studio%20%2B%20HD%20Play-FF0000?style=for-the-badge&logo=youtube&logoColor=white)](https://www.youtube.com/watch?v=Z8pGTjOpOmM)
[![LOD Character Studio](https://img.shields.io/badge/Modding-LOD%20Studio%20v0.3.3--beta-6d28d9?style=for-the-badge)](https://github.com/daemon2007/LOD-Studio/releases/latest)

![Latest Release](https://img.shields.io/github/v/release/daemon2007/LOD-HD-Player?style=flat-square&color=c81e1e)
![Windows x64](https://img.shields.io/badge/Platform-Windows%2010%2F11%20x64-0078D6?style=flat-square)
![Built on Severed Chains](https://img.shields.io/badge/Built%20on-Severed%20Chains%203.0.0-16a34a?style=flat-square)

</div>

> [!NOTE]
> **Unofficial, noncommercial community beta.** No original PS1 game files are included — you supply your own original NTSC-U *The Legend of Dragoon* discs.

---

## ✅ What You Need Before Starting

1. **Windows 10/11 (64-bit)** — uses built-in Windows PowerShell (no extra PowerShell download needed).
2. **Your own 4 NTSC-U PS1 discs** (`.bin` images) — *or* an existing Severed Chains extracted `files` folder.
3. **Official [Severed Chains 3.0.0 (Windows x64)](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0)** — unzip it into its own folder.
4. **[Java 25 (Windows x64)](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html)** — if you already ran official Severed Chains, Setup can automatically reuse its Java 25.

---

## 🚀 Quick Start (4 Steps)

1. **Download the Player:** Get [**`LOD-HD-Player-v0.1.5-beta-win64.zip`**](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.5-beta/LOD-HD-Player-v0.1.5-beta-win64.zip) (`538.0 MiB`) from the **[Latest Release (`v0.1.5-beta`)](https://github.com/daemon2007/LOD-HD-Player/releases/tag/v0.1.5-beta)**. Studio and the contributor archives are optional.
2. **Unzip** it into a normal writable folder (for example, `C:\Games\LOD-HD-Player-Setup`) — separate from your Severed Chains 3.0.0 folder.
3. **Double-click `Setup.cmd`** and follow the prompts to point to your Severed Chains folder, Java 25, and discs (or existing `files` folder).
   - *Upgrading from an earlier version?* Setup installs cleanly into `%LOCALAPPDATA%\LOD HD Player` and offers to copy your saves (`Y`).
4. **Play:** Open `%LOCALAPPDATA%\LOD HD Player` (or your chosen install folder) and double-click **`Play HD.cmd`** — or **`Play Native.cmd`** anytime to switch back to original PS1 models.

> [!TIP]
> - **Check your download.** The beta is unsigned. Compare your ZIP with the [published SHA-256 checksums](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.5-beta/LOD-HD-Player-v0.1.5-beta-SHA256SUMS.txt) before running Setup. If the hash differs, stop.
> - **First launch takes a few minutes:** Setup and each launch verify your game files before the game window opens — leave the console window open until the title screen appears.

---

### ✨ Highlights
- **All 9 playable characters in HD** (including built-in **V3 Dart**) across supported overworld scenes and normal battles.
- **HD Bosses & Story Characters:** Urobolus, cloaked Lloyd, Feyrbrand, Hoax Kongol, and Emperor Doel.
- **Community Animation Fixes & Safe Rollback:** Drop `.animcorr.json` fixes into `state/corrections`, or launch **`Play Native.cmd`** anytime for original PS1 models.

## 🎬 Video Showcase

<table>
  <tr>
    <td align="center" width="50%">
      <a href="https://www.youtube.com/watch?v=Z8pGTjOpOmM">
        <img src="https://img.youtube.com/vi/Z8pGTjOpOmM/maxresdefault.jpg" alt="LOD Studio + HD Play (Beta)" width="100%" />
      </a>
      <br />
      <strong><a href="https://www.youtube.com/watch?v=Z8pGTjOpOmM">▶ LOD Studio + HD Play (Beta)</a></strong>
    </td>
    <td align="center" width="50%">
      <a href="https://youtu.be/5W-QCHCp_OE">
        <img src="https://img.youtube.com/vi/5W-QCHCp_OE/maxresdefault.jpg" alt="HD Character Integration Demo" width="100%" />
      </a>
      <br />
      <strong><a href="https://youtu.be/5W-QCHCp_OE">▶ HD Character Integration Demo</a></strong>
    </td>
  </tr>
</table>

---

## 📖 Guides & Related Repositories

- **Full Guides:** [Install & Play Guide](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md) · [Install Community Animation Fixes](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_CORRECTION_ACTIVATION_GUIDE.md) · [Known Limitations](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md) · [Release Notes](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/RELEASE_NOTES.md)
- **Want to Import Custom 3D Models or Edit Animations?** [LOD Character Studio (`v0.3.3-beta`)](https://github.com/daemon2007/LOD-Studio/releases/tag/v0.3.3-beta) · [Contributor Assets (`v0.1.0-beta`)](https://github.com/daemon2007/LOD-HD-Assets/releases/tag/v0.1.0-beta)
- **Developers:** [Build & Package Guide](BUILD_AND_PACKAGE.md) · [Contributing](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/CONTRIBUTING.md)
- **Licensing & Notices:** [License](LICENSE) · [Credits](CREDITS) · [Third-Party Notices](THIRD_PARTY.md) · [Runtime Dependency Record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json)
