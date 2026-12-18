<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/hero-dark.jpg" />
  <source media="(prefers-color-scheme: light)" srcset="assets/hero-light.jpg" />
  <img alt="LOD HD Player — The Legend of Dragoon Community Remaster" src="assets/hero-dark.jpg" width="100%" />
</picture>

<br /><br />

<a href="https://github.com/daemon2007/LOD-HD-Player/releases/latest"><img src="assets/btn-download-player.svg" alt="Download HD Player" height="40" /></a>
&nbsp;
<a href="https://daemon2007.github.io/LOD-HD-Player/"><img src="assets/btn-live-showcase.svg" alt="Interactive Showcase" height="40" /></a>
&nbsp;
<a href="https://www.youtube.com/watch?v=Z8pGTjOpOmM"><img src="assets/btn-watch-demo.svg" alt="Watch Demo" height="40" /></a>
&nbsp;
<a href="https://github.com/daemon2007/LOD-Studio"><img src="assets/btn-lod-studio.svg" alt="LOD Character Studio" height="40" /></a>

<br /><br />

<sub><b>Windows 10/11 x64</b> &nbsp;·&nbsp; Built on <a href="https://github.com/Legend-of-Dragoon-Modding/Severed-Chains">Severed Chains 3.0.0</a> &nbsp;·&nbsp; <b>v0.1.6-beta</b> &nbsp;·&nbsp; <a href="LICENSE">AGPL-3.0</a></sub><br />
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
      <h3>Recalibrated 9-Hero Roster</h3>
      <p>Updated battle and unarmed outside-battle models for <b>Dart (V3)</b>, Lavitz, Shana, Rose, Albert, Haschel, Meru, Kongol, and Miranda — with improved wrist/grip alignment, Kongol's face-weight fix, default walk/run fixes, and select story bosses.</p>
    </td>
    <td width="33.3%" valign="top">
      <h3>One-Click Native Fallback</h3>
      <p>Launch <code>Play HD.cmd</code> for the remaster or <code>Play Native.cmd</code> anytime to return to original PS1 models — sharing your saves cleanly with zero file corruption.</p>
    </td>
    <td width="33.3%" valign="top">
      <h3>Custom Weapons &amp; In-Place Updates</h3>
      <p>Use custom battle models, custom weapons, animated bows, and <code>.animcorr.json</code> fixes built in <a href="https://github.com/daemon2007/LOD-Studio">LOD Character Studio v0.4.0-beta</a>, and update in place from <code>v0.1.5-beta</code> with <code>Update.cmd</code>.</p>
    </td>
  </tr>
</table>

---

## Quick Start

1. **Download** [`LOD-HD-Player-v0.1.6-beta-win64.zip`](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.6-beta/LOD-HD-Player-v0.1.6-beta-win64.zip) (757.5 MiB) from [Releases](https://github.com/daemon2007/LOD-HD-Player/releases/latest) and extract into a writable folder.
2. **Run `Setup.cmd`** — point it to your official [Severed Chains 3.0.0](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0) folder and your 4 NTSC-U `.bin` discs (or existing extracted `files` folder).
3. **Launch `Play HD.cmd`** to play in HD, or **`Play Native.cmd`** anytime for original PS1 models.

<details>
<summary><b>Requirements, First-Launch Notes &amp; Known Limits</b></summary>
<br />

- **OS:** Windows 10 or Windows 11 (64-bit) — uses built-in Windows PowerShell (no extra PowerShell download needed).
- **Game Media:** Your own 4 NTSC-U PS1 discs (`.bin` images) or an existing Severed Chains extracted `files` folder.
- **Base Engine:** Official [Severed Chains 3.0.0 (Windows x64)](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0), unzipped into its own folder.
- **Java 25:** [Windows x64 Java 25](https://docs.aws.amazon.com/corretto/latest/corretto-25-ug/downloads-list.html) — if you already ran official Severed Chains, `Setup.cmd` automatically reuses its Java 25.
- **SmartScreen &amp; Verification:** Beta binaries are unsigned (click **More info → Run anyway** if SmartScreen prompts). Setup and each launch verify your game files (`114,307` files) before opening — leave the console window open until the title screen appears.
- **HD character lighting (development builds):** HD characters and weapons use PS1 scene lighting at full vertex colour by default. The Standard renderer uses the character's root transform for scene light direction. For comparisons, launch the JVM with `-Dhd.lighting=unlit` to restore the unlit look or `-Dhd.lighting.scale=0.75` to reduce the lit vertex colour. Valid scales are greater than `0` and at most `2`.
- **Known limits (`v0.1.6-beta`):** Kongol's stomach armor can break slightly in some battle poses and extreme poses can leave a small crease under his chin; unarmed field Miranda was not reached in live review; Dragoon Dart remains unexercised on V3; unarmed outside-battle forms for the eight non-Dart heroes now follow native animations; pose corrections saved against earlier built-in models no longer load. See [Known Limitations](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md).

</details>

<details>
<summary><b>Upgrading from an Earlier Beta (v0.1.2 – v0.1.5)</b></summary>
<br />

- **From `v0.1.5-beta`:** Run **`Update.cmd`** in your existing `%LOCALAPPDATA%\LOD HD Player` install. It downloads `v0.1.6-beta`, verifies its SHA-256, and upgrades in place while preserving your saves, settings, and user files.
- **From `v0.1.4-beta` or earlier:** Earlier versions cannot update themselves (`v0.1.4-beta` targeted the pre-move repository URL). Download [`LOD-HD-Player-v0.1.6-beta-win64.zip`](https://github.com/daemon2007/LOD-HD-Player/releases/download/v0.1.6-beta/LOD-HD-Player-v0.1.6-beta-win64.zip), extract it into a separate folder, and double-click **`Setup.cmd`** (upgrades `%LOCALAPPDATA%\LOD HD Player` in place from `v0.1.4-beta`, or installs side by side from `v0.1.3-beta` / `v0.1.2-beta` and offers to copy your saves).
- **Saved pose corrections:** Pose corrections created against earlier built-in models no longer load in `v0.1.6-beta`; re-create them on the updated models if needed. Your game saves are unaffected.

</details>

<details>
<summary><b>Verification &amp; Release Checksums (v0.1.6-beta)</b></summary>
<br />

| File | Size | SHA-256 |
| --- | ---: | --- |
| `LOD-HD-Player-v0.1.6-beta-win64.zip` | 757.5 MiB | `4717d10e50852bcc77e75c0659d0b27683e975d35d6741f47158bb649970ca6d` |
| `latest.json` | 549 B | `a1ed2e5d7c9fcd220c9ea41412f69f3038a1bd1ea99e208a6c80025d8b288312` |
| `LOD-HD-Player-v0.1.6-beta-engine-source.zip` | 2.6 MiB | `bde5cb5a05f9cc8e4e3fb2e4c24e40c072215f7fa19c163bd243f64132b5682b` |
| `LOD-HD-Player-v0.1.6-beta-third-party-source.zip` | 74.6 MiB | `c86e4bd22bc6f4958fcd9408aa65161bf5201066112b5d80a3a4974187598f8e` |
| `LOD-HD-Player-v0.1.6-beta-SHA256SUMS.txt` | 405 B | `c753fb8dcf446a24a25f4563108cc32c1b7a329361ff5466f8f985686e7e05e3` |

</details>

---

## NPC Rule Preview (development builds)

This preview resolves field NPC rules in **Play HD** without replacing any models. Native mode ignores the NPC registry. Party actors and specialized built-ins remain protected.

Create a test package at `state/user-npc-packages/<id>/manifest.json` with `{"schema":"npc-dry-run-package-v1","id":"<id>"}`. Use a lowercase package ID such as `test-villager`. No model or texture files are used; Studio pins the manifest bytes when saving a rule.

Author a rule from the live actor inspector, Native Actor Library, or Scene Explorer. Live selections with a proven placement default to **Placed actor**; offline selections default to **Scene**. Inspect all matching catalog rows before choosing **Global appearance**. Global appearance requires both the model and the verified retail texture to match.

Use **Replacements → NPCs** to inspect the winning rule and matching rules for the last recorded actor, choose **Use default**, roll back to the previous revision, or disable all NPC rules. Relaunch Play HD after editing the registry. A receipt records a dry-run decision, not an HD draw; it clears when the matching actor leaves or its appearance no longer matches. If the registry or a selected manifest fails validation, NPC dry runs are disabled without changing party replacements.

## Project Ecosystem

| Repository | Purpose | Latest |
| --- | --- | --- |
| **[LOD-HD-Player](https://github.com/daemon2007/LOD-HD-Player)** | Modified Severed Chains engine, Windows Player installer &amp; updater | [`v0.1.6-beta`](https://github.com/daemon2007/LOD-HD-Player/releases/tag/v0.1.6-beta) |
| **[LOD-Studio](https://github.com/daemon2007/LOD-Studio)** | LOD Character Studio (formerly HD Pose Studio): 9-character &amp; weapon importer, animation diagnostics &amp; Interactive Academy v27 | [`v0.4.0-beta`](https://github.com/daemon2007/LOD-Studio/releases/tag/v0.4.0-beta) |
| **[LOD-HD-Assets](https://github.com/daemon2007/LOD-HD-Assets)** | Starter packs, 9-character authoring rigs, weapons &amp; clip policy | [Releases](https://github.com/daemon2007/LOD-HD-Assets/releases) |
| **[LOD-HD-Documentation](https://github.com/daemon2007/LOD-HD-Documentation)** | Install guides, Academy onboarding, known limitations &amp; contributing | [Handbook](https://github.com/daemon2007/LOD-HD-Documentation) |

<p align="center">
  <sub>
    <a href="https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md">Install &amp; Play Guide</a> &nbsp;·&nbsp;
    <a href="https://github.com/daemon2007/LOD-HD-Documentation/blob/main/KNOWN_LIMITATIONS.md">Known Limitations</a> &nbsp;·&nbsp;
    <a href="BUILD_AND_PACKAGE.md">Build &amp; Package</a> &nbsp;·&nbsp;
    <a href="CONTRIBUTING.md">Contributing</a> &nbsp;·&nbsp;
    <a href="LICENSE">License</a> &nbsp;·&nbsp;
    <a href="CREDITS">Credits</a> &nbsp;·&nbsp;
    <a href="THIRD_PARTY.md">Third-Party Notices</a>
  </sub>
</p>
