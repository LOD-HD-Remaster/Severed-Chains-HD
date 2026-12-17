# Player third-party source and notices

The accepted archive contains the project engine and its pinned dependency classpath. Java 25 is separately supplied by the player. Use the [runtime dependency record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json) to match version, JAR SHA-256, native members, embedded notices and exact Maven coordinates. Keep the [upstream license](LICENSE), [credits](CREDITS) and accompanying [dependency notices](release-inputs/jar-notices).

Use the source in this repository at the pinned runtime checkpoint with the shipped build and packaging instructions. For dependencies, retrieve the recorded version from the named upstream or the corresponding Maven coordinates. Check that source archives include the native code and build inputs used in the accepted Windows x64 binaries. The dependency record includes Maven source candidates and the actual FFmpeg configuration from the accepted native binaries.

For FFmpeg use both the [Bytedeco 1.5.13 presets and build scripts](https://github.com/bytedeco/javacpp-presets/tree/1.5.13/ffmpeg) and the matching [FFmpeg release source](https://ffmpeg.org/releases/). Satisfy the source, notices and replacement or relinking requirements applicable to the exact native build and linked components. The exact corresponding-source and notice bundle for the Player native classpath remains a publication hold. [FFmpeg legal guidance](https://ffmpeg.org/legal.html)

The official game-support objects are local prerequisites. Obtain them from [the official Severed Chains 3.0.0 distribution](https://github.com/Legend-of-Dragoon-Modding/Severed-Chains/releases/tag/release-3.0.0). Original PS1 resources and player saves are supplied locally.
