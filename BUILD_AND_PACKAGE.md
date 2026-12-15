# Build and assemble Player media

Use Windows x64, JDK 25, Gradle 9.1.0 and Python 3.11 or later. Leave `GITHUB_SHA` unset, as the released JAR was built, and run `gradle jar`. It writes `lod-game-snapshot.jar`, which the release names `lod-game-135fb308887790d18a326c099449dcdffb9f0e31.jar`. `build/libs` holds the game JAR and `build/libs/libs` the dependency JARs. See the [runtime dependency record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json) for the accepted JAR names and SHA-256 identities. A newly built JAR can differ in ZIP metadata or content; treat a changed hash as a development runtime.

`tools/release/build_player_v014.py` records how the release ZIP was assembled from the published v0.1.3-beta ZIP and a staged runtime. It requires a Git checkout whose HEAD names the staged JAR.
