# Build and assemble Player media

The source projection uses the accepted Player runtime revision `851583f4e2d08d0a77cba0e3882a326c2cca10f9`. Use Windows x64, JDK 25, Gradle 9.1.0 and Python 3.11 or later for the assembly tool. Keep your original game data separate. [Gradle distributions](https://gradle.org/releases/) · [Player installation](https://github.com/LOD-HD-Remaster/LOD-HD-Documentation/blob/main/PLAYER_INSTALL.md)

Build with `gradle jar` from this source. `build/libs` holds the project JAR and `build/libs/libs` holds the dependency JARs. See the [runtime record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json) for the exact accepted JAR names and SHA-256 identities. A newly built JAR can differ in ZIP metadata or content. Treat a changed hash as a development runtime. To verify the exact accepted package identities, use the accepted ZIP as the JAR source.

Use the `Player Payloads` and `Player Packaging Inputs` ZIPs with the portable assembly tool. It verifies the accepted object index, identities and support files. `--upstream` verifies both support members against the separately obtained official ZIP. The `--output` argument produces a fresh media ZIP with the same logical objects. Its container SHA can differ from the accepted ZIP. To use matching JARs from a directory, select `--runtime` and place the JAR and `lib/` files at the relative locations the runtime record specifies.

```powershell
py -3 .\tools\release\reassemble_accepted_media.py `
  --contributor 'D:\Downloads\M3-4B1_PLAYER_PAYLOADS.zip' `
  --packaging-inputs 'D:\Downloads\M3-4B1_PLAYER_PACKAGING_INPUTS.zip' `
  --accepted-player 'D:\Downloads\M3-4B2_FINAL_PLAYER_CANDIDATE.zip' `
  --upstream 'D:\Downloads\Severed_Chains_Windows_3.0.0.zip'
```

The official 3.0.0 intro and Chester support files stay user-local. Fresh compilation from this staged source is a community reproducibility objective. See [third-party source and notices](THIRD_PARTY.md) for source acquisition and companion distribution requirements.
