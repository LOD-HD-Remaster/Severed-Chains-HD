# Release and replay-audit runners

Two PowerShell runners (Windows PowerShell 5.1 or later, JDK 25). Neither runs on a bare clone: both need
your own extracted retail game files, which are not part of this repository. For the public hermetic checks
see [CONTRIBUTING.md](../../CONTRIBUTING.md).

## Run-ReleaseTests.ps1

Runs `releaseInfrastructureTest` with its six `-Dm32b.*` inputs.

| Property | Runner parameter | What it is |
|---|---|---|
| `m32b.package` | `-Build` (`<Build>\runtime`) | Runtime folder of a staged Player test build (`tools/release/stage_player_v016.py`). |
| `m32b.state` | `-Build` (`<Build>\state`) | State folder of the same staged build. |
| `m32b.retail` | `-RetailFiles` | Your extracted retail `files` folder. Its Dart combat model must match the hash pinned in `RetailNativeProfile`; the runner checks this first. |
| `m32b.java` | `-JavaHome` or `JAVA_HOME` | JDK 25 folder. |
| `m32b.development` | `-DevelopmentFiles` | Read-only extracted `files` folder of an existing installation. Never written. |
| `m32b.runtimeLock` | derived | SHA-256 of `<Build>\runtime\runtime-lock.json`. |

```powershell
.\tools\release\Run-ReleaseTests.ps1 -Build <staged build> -RetailFiles <retail files> -DevelopmentFiles <installation files>
```

Output: pass, fail and skip lines from the log and `EXIT=<code>`. The log defaults to `build\release-tests.log`.
Gradle runs `--offline` unless you pass `-Online`.

## Run-ReplayAudit.ps1

Compiles `tools/posestudio/EngineReplayAudit.java` and replays calibrated clips through the engine, reporting
matrix and root-travel differences. Compile the tree first (`gradlew jar poseStudioJar poseStudioLibs compileTestJava`).

| Input | Runner parameter | What it is |
|---|---|---|
| Retail files | `-RetailFiles` | Same extraction and pin check as above. |
| Models | `-ModelsRoot` | Folder of character model families (`STUDIO_PARITY_MODELS`). |
| Clips | `-Clips` | One or more calibrated `*.anim.json` files. |
| JDK | `-JavaHome` or `JAVA_HOME` | JDK 25 folder. |

```powershell
.\tools\release\Run-ReplayAudit.ps1 -RetailFiles <retail files> -ModelsRoot <models> -Clips <clip1>,<clip2>
```

Work files and the log go to `build\replay-audit` (change with `-OutDir`). The commit recorded with the result is
`git rev-parse HEAD` unless you pass `-EngineHead`. The exit code is the audit's.
