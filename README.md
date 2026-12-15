# Severed Chains HD

> **Unofficial, noncommercial community beta** built on [Severed Chains](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains).  
> Players supply their own original NTSC-U *The Legend of Dragoon* discs; no original PS1 assets are included.

Play *The Legend of Dragoon* on Windows with HD character models and weapons for all **9 playable characters** across supported overworld scenes and normal battles, with ordinary **Play HD** user-correction support (`state/corrections`) and one-click **Play Native** fallback.

[![Watch the Legend of Dragoon HD Remaster Community Beta Demo](https://img.youtube.com/vi/5W-QCHCp_OE/maxresdefault.jpg)](https://youtu.be/5W-QCHCp_OE)

## Quick Start for Players

1. Download **LOD HD Player v0.1.4-beta** ([`LOD-HD-Player-v0.1.4-beta-win64.zip`](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/download/v0.1.4-beta/LOD-HD-Player-v0.1.4-beta-win64.zip), `538.0 MiB`) from **[v0.1.4-beta Releases](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/tag/v0.1.4-beta)**.
2. Extract into a writable folder and double-click **`Setup.cmd`** (runs on built-in Windows PowerShell 5.1) with Windows x64 **[Java 25](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html)**, official **[Severed Chains 3.0.0 (Windows x64)](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0)** support files, and your 4 original NTSC-U `.bin` discs (or a verified version-5 extraction). It installs into its own folder, side by side with `v0.1.3-beta`, and offers to copy your saves; see the [release notes](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/tag/v0.1.4-beta).
3. Launch **`Play HD.cmd`** to play in HD, or **`Play Native.cmd`** anytime to return to native PS1 models.

## Guides & Related Repositories

- **Full Player Guides:** [Install & Play](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md) · [Install Community Animation Fixes](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/PLAYER_CORRECTION_ACTIVATION_GUIDE.md) · [Known Limitations](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md)
- **Want to Edit Animations or Import a Custom Dart Model?** [HD Pose Studio (`v0.3.1-beta`)](https://github.com/LOD-HD-Remaster/HD-Pose-Studio/releases/tag/v0.3.1-beta) · [Studio Companion Engine Source (`studio-v0.3.1-beta-live-engine`)](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/tree/studio-v0.3.1-beta-live-engine) · [Contributor Assets (`v0.1.0-beta`, current)](https://github.com/LOD-HD-Remaster/LOD-HD-Assets/releases/tag/v0.1.0-beta) *(the standalone Player is separate from the Studio companion, whose HD mode uses the `v0.1.2-beta` Player assets)*
- **Developers:** [Build & Package Guide](BUILD_AND_PACKAGE.md) · [Contributing](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/CONTRIBUTING.md)
- **Licensing & Notices:** [License](LICENSE) · [Credits](CREDITS) · [Third-Party Notices](THIRD_PARTY.md) · [Runtime Dependency Record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json)
