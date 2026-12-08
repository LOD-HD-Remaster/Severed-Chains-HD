package legend.game.combat.hd;

import legend.game.release.ReleaseRuntime;
import legend.game.release.UserAnimationCorrections;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * A verified imported-character package made by HD Pose Studio. Release launches supply the explicit Dart selection.
 *
 * <p>The package is verified independently of the Studio: format and schema version, the engine baseline, every listed file's SHA-256 (no path may leave the package), and the identity chain
 * package -> payload manifest -> bind (the imported model's source hash, the replaced character's native model hash). The accepted production identity checks are untouched: a production payload is still
 * only accepted under {@code -D<name>.battle.hdAssets} with the accepted model hash. The replaced character's native model is checked again at run time against the bind's native fingerprint by
 * {@link HdBattleMod}, exactly as for production bodies. Any problem leaves the production character in place.
 */
final class ImportedBattlePackage {
  static final String PROPERTY = ImportedBattlePackageIntegrity.OPT_IN_PROPERTY;

  final Path dir;
  final Path payload;
  final int charId;
  final String label;
  final String sourceSha;
  final String packageId;
  private final String manifestSha256;
  private final boolean userSelected;
  /** Optional correction folder. The selected Dart path passes its verified contents to the body-specific loader. */
  final Path corrections;

  private ImportedBattlePackage(final Path dir, final int charId, final String label, final String sourceSha, final String packageId,
                                final Path corrections, final String manifestSha256, final boolean userSelected) {
    this.dir = dir;
    this.payload = dir.resolve("payload");
    this.charId = charId;
    this.label = label;
    this.sourceSha = sourceSha;
    this.packageId = packageId;
    this.corrections = corrections;
    this.manifestSha256 = manifestSha256;
    this.userSelected = userSelected;
  }

  static ImportedBattlePackage forLaunch() {
    final var selected = ReleaseRuntime.battleReplacement();
    if(selected != null) {
      return fromVerified(selected, true);
    }
    return ReleaseRuntime.developmentBattleImportAllowed() ? fromProperty() : null;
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
    if(verified.isField()) {
      throw new IOException("Expected a battle package, not a field package");
    }
    return fromVerified(verified, false);
  }

  private static ImportedBattlePackage fromVerified(final ImportedBattlePackageIntegrity.Verified verified, final boolean userSelected) {
    if(verified.isField()) {
      throw new IllegalArgumentException("Expected a battle package, not a field package");
    }
    final String name = verified.character();
    final String label = Character.toUpperCase(name.charAt(0)) + name.substring(1);
    final Path root = verified.root();
    return new ImportedBattlePackage(root, verified.charId(), label, verified.sourceSha(), verified.packageId(),
      verified.hasCorrections() ? root.resolve("corrections") : null, verified.manifestSha256(), userSelected);
  }

  /** The body for this package: the generic rig body of the replaced character with the imported model's own identity; the native weapon stays (no imported weapon is carried). */
  RigBattleHdModel body() throws Exception {
    // The package can sit on disk for a while between opt-in and the first battle.
    final var current = this.userSelected ? UserBattleReplacement.verify(this.dir.getParent(), this.packageId) : ImportedBattlePackageIntegrity.verify(this.dir);
    if(!current.manifestSha256().equals(this.manifestSha256)) {
      throw new IOException("The imported package identity changed after it was selected");
    }
    return switch(this.charId) {
      case 0 -> new RigBattleHdModel(this.payload, null, this.label, this.sourceSha, 17, 0, 14, 6, 5, false, this.packageId,
        this.userSelected ? UserAnimationCorrections.packaged(current) : List.of());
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
