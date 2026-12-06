# LOD HD Player v0.1.2-beta corresponding source

Engine base: 851583f4e2d08d0a77cba0e3882a326c2cca10f9.
Installer baseline: a4f98b376ac85fa3c099e4049a2f40697a6c51eb.
Source remediation checkpoint: 0eafd12c5d1b088d2a317c4bcac1feda38d530d4.
Shipped Engine JAR SHA-256: 790b4b62ab1f1be9e63522fb14a5565f766b5db925dd6bee1c8bf7395430ea62.

The original qualified JAR was updated with three class files compiled from ExportProductionPreview.java using Java 25. Other JAR members retain their original contents. The Gradle dartFieldAssetRoot option is used only by the developer field review task. Use Windows x64 Java 25 and Gradle 9.1.0 for development. Original game media and extracted retail assets are supplied by the user.

Final distribution projection Engine JAR SHA-256: `7310f6bb916d204242d71c11e9ff034965b8c33f9555180617ae65390368a44a`. The JAR's release catalog was regenerated to pin the sanitized metadata. ReleaseRuntime was recompiled with the corresponding Dart manifest pin. The geometry, textures, weights and animation payloads are unchanged.

Release `v0.1.2-beta` final Engine JAR SHA-256: `2d15f03e9b717922c9d47657e59a2435591fa5a7201ea2c3ee647a746f4005ea`. Updated `release-catalog-v1.json` for the four repaired weapon attachment manifests (`p197`, `p201`, `p205`, `p209`) and aligned `v0.1.2-beta` release metadata while preserving the immutable `v0.1.1-beta` tag.
