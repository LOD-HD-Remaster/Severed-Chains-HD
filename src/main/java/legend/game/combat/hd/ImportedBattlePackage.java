package legend.game.combat.hd;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Phase 12C: an imported-character package made by HD Pose Studio ({@code package.json} + {@code payload/} in the engine's own battle payload format), loaded only through the explicit development
 * opt-in {@code -Dimported.battle.package=<package folder>}. It is never used by default and never looked for: without the property nothing here runs.
 *
 * <p>The package is verified independently of the Studio: format and schema version, the engine baseline, every listed file's SHA-256 (no path may leave the package), and the identity chain
 * package -> payload manifest -> bind (the imported model's source hash, the replaced character's native model hash). The accepted production identity checks are untouched: a production payload is still
 * only accepted under {@code -D<name>.battle.hdAssets} with the accepted model hash. The replaced character's native model is checked again at run time against the bind's native fingerprint by
 * {@link HdBattleMod}, exactly as for production bodies. Any problem leaves the production character in place.
 */
final class ImportedBattlePackage {
  static final String PROPERTY = "imported.battle.package";

  final Path dir;
  final Path payload;
  final int charId;
  final String label;
  final String sourceSha;
  final String packageId;
  /** Folder of the package's own animation corrections, or null. Never applied automatically: the correction loader still needs its own opt-in and identity match. */
  final Path corrections;

  private ImportedBattlePackage(final Path dir, final Path payload, final int charId, final String label, final String sourceSha, final String packageId, final Path corrections) {
    this.dir = dir;
    this.payload = payload;
    this.charId = charId;
    this.label = label;
    this.sourceSha = sourceSha;
    this.packageId = packageId;
    this.corrections = corrections;
  }

  static ImportedBattlePackage fromProperty() {
    final String value = System.getProperty(PROPERTY);
    if(value == null || value.isBlank()) {
      return null;
    }
    try {
      return load(Path.of(value));
    } catch(final Exception e) {
      org.apache.logging.log4j.LogManager.getLogger(ImportedBattlePackage.class).error("Imported battle package {} rejected; production characters unchanged", value, e);
      return null;
    }
  }

  static ImportedBattlePackage load(final Path folder) throws IOException {
    final var verified = ImportedBattlePackageIntegrity.verify(folder);
    final String name = verified.character();
    final String label = Character.toUpperCase(name.charAt(0)) + name.substring(1);
    final Path root = verified.root();
    return new ImportedBattlePackage(root, root.resolve("payload"), verified.charId(), label, verified.sourceSha(), verified.packageId(),
      verified.hasCorrections() ? root.resolve("corrections") : null);
  }

  /** The body for this package: the generic rig body of the replaced character with the imported model's own identity; the native weapon stays (no imported weapon is carried). */
  RigBattleHdModel body() throws Exception {
    // The package can sit on disk for a while between opt-in and the first battle.
    final ImportedBattlePackage current = load(this.dir);
    if(current.charId != this.charId || !current.sourceSha.equals(this.sourceSha) || !current.packageId.equals(this.packageId)) {
      throw new IOException("The imported package identity changed after it was selected");
    }
    return switch(this.charId) {
      case 1 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 16, 1, 3, 7, 6, false);
      case 3 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 19, 3, 18, 9, 8, false);
      case 4 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 17, 4, -1, 6, 5, true);
      case 5 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 21, 5, 3, 7, 6, false);
      case 6 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 22, 6, 21, 7, 6, false);
      case 7 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 18, 7, 9, 6, 5, false);
      default -> throw new IOException("Unsupported character " + this.charId);
    };
  }
}
