# Build the companion runtime

Use Windows x64, JDK 25, Gradle 9.1.0 and Python 3.11 or later. Set `GITHUB_SHA` to `adc90f9914df1a34def04e94530b1ed5233d4602` and run `gradle jar`. Assemble the download with `tools/release/build_companion_runtime.py` (`--help` lists its inputs: the JAR, a runtime folder with the locked libraries and the published v0.1.2-beta Player ZIP). See the [dependency record](release-inputs/RUNTIME_DEPENDENCY_RECORD.json). A newly built JAR can differ in ZIP metadata.
