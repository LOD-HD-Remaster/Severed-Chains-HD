# Build and test

## Current source build (contributors)

Use Windows x64, JDK 25 and the Gradle wrapper in this repository (Gradle 9.1.0). No game data is needed for these steps. Keep your original game data separate.

```powershell
.\gradlew.bat jar
.\gradlew.bat studioUnitTest
```

- `jar` builds the project JAR into `build/libs`, with dependency JARs in `build/libs/libs`. A newly built JAR can differ in ZIP metadata from a released one, so treat it as a development build.
- `studioUnitTest` is the hermetic test tier. The ordinary `test` task runs nothing; name the tier you want.
- Tasks that read extracted game data or private model folders (asset, packaged and Junction tiers, trials) are not supported on a bare clone. The Junction tier currently has one test that needs fixtures that are not published, so it is not green here yet.
- [Player installation](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md) · [Gradle distributions](https://gradle.org/releases/)

## Historical: v0.1.0 media assembly

The text below describes the first public source projection, which is kept at the [`v0.1.0-beta` tag](https://github.com/daemon2007/LOD-HD-Player/tree/v0.1.0-beta). The projection's `release-inputs/` records and the assembly tool `tools/release/reassemble_accepted_media.py` are not in the current tree; open them at that tag.

The v0.1.0 source projection used the accepted Player runtime revision `851583f4e2d08d0a77cba0e3882a326c2cca10f9`. Use Windows x64, JDK 25, Gradle 9.1.0 and Python 3.11 or later for the assembly tool. Keep your original game data separate. [Gradle distributions](https://gradle.org/releases/) · [Player installation](https://github.com/daemon2007/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md)

Build with `gradle jar` from this source. `build/libs` holds the project JAR and `build/libs/libs` holds the dependency JARs. See the [runtime record](https://github.com/daemon2007/LOD-HD-Player/blob/v0.1.0-beta/release-inputs/RUNTIME_DEPENDENCY_RECORD.json) for the exact accepted JAR names and SHA-256 identities. A newly built JAR can differ in ZIP metadata or content. Treat a changed hash as a development runtime. To verify the exact accepted package identities, use the accepted ZIP as the JAR source.

Use the `Player Payloads` and `Player Packaging Inputs` ZIPs with the portable assembly tool. It verifies the accepted object index, identities and support files. `--upstream` verifies both support members against the separately obtained official ZIP. The `--output` argument produces a fresh media ZIP with the same logical objects. Its container SHA can differ from the accepted ZIP. To use matching JARs from a directory, select `--runtime` and place the JAR and `lib/` files at the relative locations the runtime record specifies.

```powershell
py -3 .\tools\release\reassemble_accepted_media.py `
  --contributor 'D:\Downloads\M3-4B1_PLAYER_PAYLOADS.zip' `
  --packaging-inputs 'D:\Downloads\M3-4B1_PLAYER_PACKAGING_INPUTS.zip' `
  --accepted-player 'D:\Downloads\M3-4B2_FINAL_PLAYER_CANDIDATE.zip' `
  --upstream 'D:\Downloads\Severed_Chains_Windows_3.0.0.zip'
```

The official 3.0.0 intro and Chester support files stay user-local. Fresh compilation from this staged source is a community reproducibility objective. See [third-party source and notices](THIRD_PARTY.md) for source acquisition and companion distribution requirements.
