<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/hero-dark.jpg" />
  <source media="(prefers-color-scheme: light)" srcset="assets/hero-light.jpg" />
  <img alt="LOD HD Player — The Legend of Dragoon Community Remaster" src="assets/hero-dark.jpg" width="100%" />
</picture>

<br /><br />

<a href="https://github.com/daemon2007/LOD-HD-Player/releases/latest">
  <img src="assets/btn-download-player.svg" alt="Download v0.1.5-beta" height="40" />
</a>
&nbsp;
<a href="https://daemon2007.github.io/LOD-HD-Player/">
  <img src="assets/btn-live-showcase.svg" alt="Interactive Showcase" height="40" />
</a>
&nbsp;
<a href="https://www.youtube.com/watch?v=Z8pGTjOpOmM">
  <img src="assets/btn-watch-demo.svg" alt="Watch Demo" height="40" />
</a>
&nbsp;
<a href="https://github.com/daemon2007/LOD-Studio">
  <img src="assets/btn-lod-studio.svg" alt="LOD Studio" height="40" />
</a>

<br /><br />

<sub><b>Windows 10/11 x64</b> &nbsp;·&nbsp; Built on <a href="https://github.com/Legend-of-Dragoon-Modding/Severed-Chains">Severed Chains 3.0.0</a> &nbsp;·&nbsp; <b>v0.1.5-beta</b> &nbsp;·&nbsp; <a href="LICENSE">AGPL-3.0</a></sub><br />
<sub>Unofficial, noncommercial community beta. No original PS1 game files are included — supply your own NTSC-U <i>The Legend of Dragoon</i> discs.</sub>

</div>

<br />

## Visual Comparison

Explore the full **[Interactive Before / After Drag Showcase →](https://daemon2007.github.io/LOD-HD-Player/#compare)**

<table>
  <tr>
    <td width="50%">
      <a href="https://daemon2007.github.io/LOD-HD-Player/#compare">
        <img src="assets/compare-queenfury.jpg" alt="Queen Fury Party 4K Native PS1 vs HD Remaster" width="100%" />
      </a>
    </td>
    <td width="50%">
      <a href="https://daemon2007.github.io/LOD-HD-Player/#compare">
        <img src="assets/compare-albert.jpg" alt="Albert and Dart 4K Native PS1 vs HD Remaster" width="100%" />
      </a>
    </td>
  </tr>
</table>

<p align="center">
  <a href="https://www.youtube.com/watch?v=Z8pGTjOpOmM">
    <img src="assets/video-thumb.jpg" alt="Watch the Legend of Dragoon HD Remaster Showcase on YouTube" width="100%" />
  </a>
</p>

---

## Highlights

<table>
  <tr>
    <td width="33.3%" valign="top">
      <h3>All 9 Playable Heroes</h3>
      <p>HD character models and weapons for <b>Dart (V3)</b>, Lavitz, Shana, Rose, Albert, Haschel, Meru, Kongol, and Miranda across overworld scenes and normal battles, plus select story bosses.</p>
    </td>
    <td width="33.3%" valign="top">
      <h3>One-Click Native Fallback</h3>
      <p>Launch <code>Play HD.cmd</code> for the remaster or <code>Play Native.cmd</code> anytime to return to original PS1 models — sharing your saves cleanly with zero file corruption.</p>
    </td>
    <td width="33.3%" valign="top">
      <h3>Mod &amp; Studio Ready</h3>
      <p>Drop community <code>.animcorr.json</code> animation fixes into <code>state/corrections</code>, import custom models with <a href="https://github.com/daemon2007/LOD-Studio">LOD Studio</a>, and update in place with <code>Update.cmd</code>.</p>
    </td>
  </tr>
</table>

---

## Quick Start

1. **Download** [`LOD-HD-Player-v0.1.5-beta-win64.zip`](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.5-beta/LOD-HD-Player-v0.1.5-beta-win64.zip) (538 MiB) from [Releases](https://github.com/daemon2007/LOD-HD-Player/releases/latest) and extract into a writable folder.
2. **Run `Setup.cmd`** — point it to your official [Severed Chains 3.0.0](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0) folder and your 4 NTSC-U `.bin` discs (or existing extracted `files` folder).
3. **Launch `Play HD.cmd`** to play in HD, or **`Play Native.cmd`** anytime for original PS1 models.

<details>
<summary><b>Requirements &amp; First-Launch Notes</b></summary>
<br />

- **OS:** Windows 10 or Windows 11 (64-bit) — uses built-in Windows PowerShell (no extra PowerShell download needed).
- **Game Media:** Your own 4 NTSC-U PS1 discs (`.bin` images) or an existing Severed Chains extracted `files` folder.
- **Base Engine:** Official [Severed Chains 3.0.0 (Windows x64)](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0), unzipped into its own folder.
- **Java 25:** [Windows x64 Java 25](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html) — if you already ran official Severed Chains, `Setup.cmd` automatically reuses its Java 25.
- **SmartScreen &amp; Verification:** Beta binaries are unsigned (click **More info → Run anyway** if SmartScreen prompts). Setup and each launch verify your game files (`114,307` files) before opening — leave the console window open until the title screen appears.

</details>

<details>
<summary><b>Upgrading from an Earlier Beta (v0.1.2 – v0.1.4)</b></summary>
<br />

- **From `v0.1.4-beta`:** Extract `v0.1.5-beta` into a separate folder and double-click `Setup.cmd` once to upgrade `%LOCALAPPDATA%\LOD HD Player` in place while keeping your saves, settings, and corrections. Future releases can use `Update.cmd` directly.
- **From `v0.1.3-beta` or `v0.1.2-beta`:** Run `Setup.cmd` — it installs side by side into `%LOCALAPPDATA%\LOD HD Player`, leaves your older install untouched, and offers to copy your saves.

</details>

<details>
<summary><b>Verification &amp; Release Checksums (v0.1.5-beta)</b></summary>
<br />

| File | Size | SHA-256 |
| --- | ---: | --- |
| `LOD-HD-Player-v0.1.5-beta-win64.zip` | 538.0 MiB | `a4a61835ca31fce75ff84e8cf19433b162e52ea8cf5fdf0aa29b86a1d6c8404a` |
| `latest.json` | 512 B | `c10b301c0aa8fba101f24be32d3dd86e6a9fafbc49ad09728c799d21e1eb6df4` |
| `LOD-HD-Player-v0.1.5-beta-third-party-source.zip` | 74.6 MiB | `c86e4bd22bc6f4958fcd9408aa65161bf5201066112b5d80a3a4974187598f8e` |
| `LOD-HD-Player-v0.1.5-beta-SHA256SUMS.txt` | 298 B | `aecc7ed08261db7c6a806fdfb87546536c2220270280e776ef4beb9915356ed8` |

</details>

---

## Project Ecosystem

| Repository | Purpose | Latest |
| --- | --- | --- |
| **[LOD-HD-Player](https://github.com/daemon2007/LOD-HD-Player)** | Modified Severed Chains engine, Windows Player installer &amp; updater | [`v0.1.5-beta`](https://github.com/daemon2007/LOD-HD-Player/releases/tag/v0.1.5-beta) |
| **[LOD-Studio](https://github.com/daemon2007/LOD-Studio)** | Character importer, live animation editor &amp; Interactive Academy v26.1 | [`v0.3.3-beta`](https://github.com/daemon2007/LOD-Studio/releases/tag/v0.3.3-beta) |
| **[LOD-HD-Assets](https://github.com/daemon2007/LOD-HD-Assets)** | Starter packs, 9-character authoring rigs, weapons &amp; clip policy | [Releases](https://github.com/daemon2007/LOD-HD-Assets/releases) |
| **[LOD-HD-Documentation](https://github.com/daemon2007/LOD-HD-Documentation)** | Install guides, Academy onboarding, known limitations &amp; contributing | [Handbook](https://github.com/daemon2007/LOD-HD-Documentation) |

<p align="center">
  <sub>
    <a href="https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md">Install &amp; Play Guide</a> &nbsp;·&nbsp;
    <a href="https://github.com/daemon2007/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md">Known Limitations</a> &nbsp;·&nbsp;
    <a href="BUILD_AND_PACKAGE.md">Build &amp; Package</a> &nbsp;·&nbsp;
    <a href="LICENSE">License</a> &nbsp;·&nbsp;
    <a href="CREDITS">Credits</a> &nbsp;·&nbsp;
    <a href="THIRD_PARTY.md">Third-Party Notices</a>
  </sub>
</p>
