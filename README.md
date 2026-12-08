# Severed Chains HD

> **Unofficial, noncommercial community beta** built on [Severed Chains](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains).  
> Players supply their own original NTSC-U *The Legend of Dragoon* discs; no original PS1 assets are included.

Play *The Legend of Dragoon* on Windows with HD character models and weapons for all **9 playable characters** across supported overworld scenes and normal battles, with ordinary **Play HD** user-correction support (`state/corrections`) and one-click **Play Native** fallback.

[![Watch the Legend of Dragoon HD Remaster Community Beta Demo](https://img.youtube.com/vi/5W-QCHCp_OE/maxresdefault.jpg)](https://youtu.be/5W-QCHCp_OE)

## Quick Start for Players

1. Download **LOD HD Player v0.1.2-beta** (`LOD-HD-Player-v0.1.2-beta-win64.zip`, `438.3 MiB`) from **[Releases](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/releases/tag/v0.1.2-beta)**.
2. Extract into a writable folder and double-click **`Setup.cmd`** (runs on built-in Windows PowerShell 5.1) with Windows x64 Java 25, official Severed Chains 3.0.0 support files, and your 4 original NTSC-U `.bin` discs (or a verified version-5 extraction). Install alongside any existing `v0.1.0-beta` folder and transfer saves explicitly via `Release-Manager.ps1 -Action ImportSave`.
3. Launch **`Play HD.cmd`** to play in HD, or **`Play Native.cmd`** anytime to return to native PS1 models.

- **Full Player Guides:** [Install & Play](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md) · [Install Community Animation Fixes](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/PLAYER_CORRECTION_ACTIVATION_GUIDE.md) · [Known Limitations](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md)
- **Want to Edit Animations or Inspect Native Actors?** [HD Pose Studio (`v0.3-beta`)](https://github.com/LOD-HD-Remaster/HD-Pose-Studio/releases/tag/v0.3-beta) · [Studio Companion Engine Source (`studio-v0.3-beta-live-engine`)](https://github.com/LOD-HD-Remaster/Severed-Chains-HD/tree/studio-v0.3-beta-live-engine) · [Contributor Assets](https://github.com/LOD-HD-Remaster/LOD-HD-Assets) (note: standalone Player `v0.1.2-beta` is distinct from the Studio `v0.3-beta` companion, whose HD mode needs the `v0.1.0-beta` Player assets)
- **Developers:** [Build & Package Guide](BUILD_AND_PACKAGE.md) · [Contributing](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/CONTRIBUTING.md)
- **Licensing & Notices:** [License](LICENSE) · [Credits](CREDITS) · [Third-Party Notices](THIRD_PARTY.md) · [Runtime Dependency Record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json)
