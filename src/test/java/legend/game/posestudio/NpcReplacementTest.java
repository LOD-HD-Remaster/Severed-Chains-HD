package legend.game.posestudio;

import com.google.gson.Gson;
import legend.game.combat.hd.BattleCharacters;
import legend.game.combat.hd.FieldFamilyCatalog;
import legend.game.combat.hd.UrobolusFieldHdModel;
import legend.game.combat.hd.UserBattleReplacement;
import legend.game.combat.hd.UserFieldReplacement;
import legend.game.devbridge.NativeAssetIdentity;
import legend.game.npc.NpcRegistry;
import legend.game.npc.NpcResolver;
import legend.game.npc.NpcRule;
import legend.game.npc.NpcTargetSnapshot;
import legend.game.npc.UserNpcReplacement;
import legend.game.submap.feyrbrand.FeyrbrandSkin;
import legend.game.submap.fieldparty.FruegelMod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static legend.game.npc.NpcResolver.Outcome.*;
import static legend.game.npc.NpcRule.Scope.*;
import static legend.game.npc.NpcTargetSnapshot.Provenance.*;
import static org.junit.jupiter.api.Assertions.*;

class NpcReplacementTest {
  // Exact offline appearance pair from the Bale/forest study. Placement indices and scripts here are controlled fixtures.
  private static final String MODEL = "212dfd5f315dc3a7bf20519bb16f6519e98ff799f8e09a3037ff190521321d4f";
  private static final String TIM = "219e053286081147855f85bebf357173963dd433db4ced89577a15f7e9ad06b1";
  private static final String SCRIPT = "c".repeat(64);
  @TempDir Path state;

  @AfterEach void reset() { UserNpcReplacement.activate(null, false); }

  @Test void npcAttachmentMeasuresAChildInItsParentsRotatingFrame() {
    final var standing = clip(0, new short[]{0, 0, 0, 4, 3, 1}, new short[]{0, 0, 0, 14, 3, 1});
    final var turned = clip(1, new short[]{0, 0, 1024, 4, 3, 1}, new short[]{0, 0, 0, 4, 13, 1});
    final var heldOut = clip(2, new short[]{0, 0, -1024, -7, 4, 2}, new short[]{0, 0, 0, -7, -6, 2});
    final var shifted = clip(3, new short[]{0, 0, 0, 4, 3, 1}, new short[]{0, 0, 0, 18, 3, 1});
    final var fit = List.of(standing, turned);
    final var measurements = StudioNpcAttachmentEvidence.measure(0, 1, 100, fit, List.of(heldOut, shifted));

    assertEquals(2, measurements.get(0).slot());
    assertEquals(0, measurements.get(0).p90OverHeight(), 1e-12);
    assertEquals(0.04, measurements.get(1).p90OverHeight(), 1e-12);
    assertTrue(measurements.get(1).p90OverHeight() > StudioNpcAttachmentEvidence.MAX_AUTOMATIC_RESIDUAL);
    assertThrows(IllegalArgumentException.class,
      () -> StudioNpcAttachmentEvidence.measure(0, 1, 100, fit, List.of(standing)));
  }

  private static StudioNativeReference.NativeClip clip(final int slot, final short[] parent, final short[] child) {
    final var clip = new StudioNativeReference.NativeClip();
    clip.slot = slot;
    clip.partCount = 2;
    clip.poses = new short[][][]{{parent, child}};
    return clip;
  }

  private static NpcTargetSnapshot target(final Integer placed, final int index, final int cut, final int bank,
                                          final int branch, final String model, final String tim,
                                          final NpcTargetSnapshot.Provenance provenance, final boolean hd) {
    return new NpcTargetSnapshot(placed, index, 1, bank, branch, cut, placed == null ? null : 0,
      placed == null ? null : SCRIPT, model, tim, provenance, true, hd, false);
  }

  private static NpcTargetSnapshot bale(final int placed) { return target(placed, 3, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, false); }

  @Test void scopeSeparatesBaleFromGhostAndSameCutTwins() {
    final var bale = bale(3);
    final var ghost = target(6, 6, 624, 611, 0, MODEL, TIM, VERIFIED_RETAIL, false);
    final var offline = target(null, 3, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, false);
    final var global = NpcRule.forTarget("global", GLOBAL_APPEARANCE, bale, null, null);
    final var scene = NpcRule.forTarget("bale", SCENE, offline, null, null);
    final var placed = NpcRule.forTarget("one", PLACED_ACTOR, bale, null, null);
    assertThrows(IllegalArgumentException.class, () -> NpcRule.forTarget("offline", PLACED_ACTOR, offline, null, null));
    final var rules = List.of(global, scene, placed);
    assertEquals("one", NpcResolver.resolve(bale, rules).winner());
    assertEquals("bale", NpcResolver.resolve(bale(5), rules).winner());
    assertEquals("global", NpcResolver.resolve(ghost, rules).winner());
    assertEquals("global", NpcResolver.resolve(target(3, 3, 66, 203, 1, MODEL, TIM, VERIFIED_RETAIL, false), rules).winner());
    assertEquals("global", NpcResolver.resolve(target(3, 3, 66, 206, 0, MODEL, TIM, VERIFIED_RETAIL, false), rules).winner());
    assertEquals(NO_MATCH, NpcResolver.resolve(target(3, 3, 66, 203, 0, MODEL, "5".repeat(64), VERIFIED_RETAIL, false), rules).outcome());
  }

  @Test void supersetWinsButOverlappingIncomparableRulesFailClosed() {
    final var base = NpcRule.forTarget("base", SCENE, target(null, 3, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, false), null, null);
    final var withScene = narrow(base, "scene", NpcRule.Key.SCENE, "0");
    final var withIndex = narrow(base, "index", NpcRule.Key.MODEL_INDEX, "3");
    assertEquals("scene", NpcResolver.resolve(bale(3), List.of(withScene, base)).winner());
    final var conflict = NpcResolver.resolve(bale(3), List.of(withScene, base, withIndex));
    assertEquals(CONFLICT, conflict.outcome());
    assertEquals(List.of("base", "index", "scene"), conflict.matching());
    assertNull(conflict.winner());
    assertThrows(IllegalArgumentException.class, () -> new NpcRegistry.Revision(1, false, List.of(withScene, withIndex)));
  }

  @Test void aTimHeaderAloneDoesNotProveRetailTexture() {
    final byte[] tim = java.nio.ByteBuffer.allocate(22).order(java.nio.ByteOrder.LITTLE_ENDIAN)
      .putInt(0x10).putInt(2).putInt(14).putInt(0).putShort((short)1).putShort((short)1).array();
    assertTrue(NpcTargetSnapshot.validRetailTim(tim));
    assertFalse(NpcTargetSnapshot.validRetailTim(java.util.Arrays.copyOf(tim, 20)));
    final byte[] padded = java.util.Arrays.copyOf(tim, 28);
    padded[8] = 16;
    assertTrue(NpcTargetSnapshot.validRetailTim(padded));
    padded[27] = 1;
    assertFalse(NpcTargetSnapshot.validRetailTim(padded));
    tim[4] = 10; // CLUT flag set, but there is only one block.
    assertFalse(NpcTargetSnapshot.validRetailTim(tim));
  }

  private static NpcRule narrow(final NpcRule base, final String id, final NpcRule.Key key, final String value) {
    final var qualifiers = new TreeMap<>(base.qualifiers());
    qualifiers.put(key, value);
    return new NpcRule(id, SCENE, MODEL, TIM, qualifiers, null, null);
  }

  @Test void reservationsAndUnverifiedProvenanceOverrideEveryRule() {
    final var rule = NpcRule.forTarget("global", GLOBAL_APPEARANCE, bale(3), null, null);
    for(final var provenance : List.of(MISSING_MODEL, MISSING_TIM, EXTERNAL_TEXTURE, OVERLAY)) {
      assertEquals(INELIGIBLE, NpcResolver.resolve(target(3, 3, 66, 203, 0, MODEL, TIM, provenance, false), List.of(rule)).outcome());
    }
    assertEquals(INELIGIBLE, NpcResolver.resolve(bale(0), List.of(rule)).outcome());
    assertEquals(INELIGIBLE, NpcResolver.resolve(target(3, 16, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, false), List.of(rule)).outcome());
    assertEquals(INELIGIBLE, NpcResolver.resolve(target(3, 3, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, true), List.of(rule)).outcome());
    assertEquals(9, FieldFamilyCatalog.all().size());
    for(final var family : FieldFamilyCatalog.all()) for(final var form : family.forms()) {
      assertFalse(target(3, 3, 66, 203, 0, form.modelSha256(), TIM, VERIFIED_RETAIL, false).eligible());
      for(final String alias : form.alternateModelSha256()) assertFalse(target(3, 3, 66, 203, 0, alias, TIM, VERIFIED_RETAIL, false).eligible());
    }
    final var row = new NativeActorCatalog.Row("Offline field fixture", "Field", "model", "texture", 3, -1,
      new NativeActors.Scene("field", 1, 1, 66, -1, -1, -1), "available", 203, 0);
    assertTrue(NativeActorCatalog.npcTarget(row, MODEL, TIM).eligible());
    for(final String hash : List.of("0fc981d7da33af7e4953ca88ef937cc6c4e3c0dacf0e8303925140221dfe9317",
      "8b10b09677ed27b9ed65a0d92989ac0b40496ecb1bace57b372b82fbe4e1866e",
      "ddc09e178c39add18bac53ce04b066088aa6b459b58062c4592f5134b3013c84",
      FeyrbrandSkin.NATIVE_SHA, UrobolusFieldHdModel.FIELD_NATIVE_SHA,
      FruegelMod.ARMED_NATIVE_SHA, FruegelMod.UNARMED_NATIVE_SHA)) {
      assertFalse(target(3, 3, 66, 203, 0, hash, TIM, VERIFIED_RETAIL, false).eligible(), hash);
      assertFalse(NativeActorCatalog.npcTarget(row, hash, TIM).eligible(), hash);
    }
  }

  @Test void publishRollbackAndTamperChecksKeepPriorRevision() throws IOException {
    final Path directory = Files.createDirectories(this.state.resolve(NpcRegistry.DIRECTORY).resolve("test-npc"));
    final Path manifest = directory.resolve("manifest.json");
    final String contents = "{\"schema\":\"npc-dry-run-package-v1\",\"id\":\"test-npc\"}";
    Files.writeString(manifest, contents);
    final var rule = NpcRule.forTarget("rule", PLACED_ACTOR, bale(3), "test-npc", NativeAssetIdentity.hash(Files.readAllBytes(manifest)));
    NpcRegistry.publish(this.state, 0, old -> new NpcRegistry.Revision(0, false, List.of(rule)));
    assertEquals(List.of(rule), NpcRegistry.read(this.state).current().rules());
    assertThrows(IOException.class, () -> NpcRegistry.publish(this.state, 0, old -> NpcRegistry.EMPTY));
    Files.writeString(manifest, contents + '\n');
    assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
    assertThrows(IOException.class, () -> NpcRegistry.publish(this.state, 1, old -> old));
    Files.writeString(manifest, contents);
    final var rollback = NpcRegistry.rollback(this.state, 1);
    assertEquals(2, rollback.current().number());
    assertTrue(rollback.current().rules().isEmpty());
    assertEquals(List.of(rule), rollback.previous().rules());
    assertEquals(rollback, NpcRegistry.read(this.state));
    final Path registry = this.state.resolve(NpcRegistry.DIRECTORY).resolve("npc-replacements-v1.json");
    Files.writeString(registry, Files.readString(registry).replace("npc-replacements-v1", "wrong-schema"));
    UserNpcReplacement.activate(this.state, true);
    assertFalse(UserNpcReplacement.hasActiveRules());
    assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
  }

  @Test void hashValidMalformedRegistryDisablesPreviouslyActiveNpcRules() throws IOException {
    final var rule = NpcRule.forTarget("valid-rule", GLOBAL_APPEARANCE, bale(3), null, null);
    NpcRegistry.publish(this.state, 0, old -> new NpcRegistry.Revision(0, false, List.of(rule)));
    final Path file = this.state.resolve(NpcRegistry.DIRECTORY).resolve("npc-replacements-v1.json");
    final String valid = Files.readString(file);
    final var gson = new Gson();
    final String invalidId = gson.toJson(rule).replace("\"valid-rule\"", "\"BAD ID\"");
    for(final String payload : List.of("{\"current\":{\"number\":0,\"disabled\":false}}",
      "{\"current\":{\"number\":0,\"disabled\":false,\"rules\":[" + invalidId + "]}}")) {
      Files.writeString(file, valid);
      UserNpcReplacement.activate(this.state, true);
      assertTrue(UserNpcReplacement.hasActiveRules());

      Files.writeString(file, gson.toJson(Map.of("schema", "npc-replacements-v1", "payload", payload,
        "sha256", NativeAssetIdentity.hash(payload.getBytes(StandardCharsets.UTF_8)))));
      final IOException error = assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
      assertInstanceOf(RuntimeException.class, error.getCause());
      assertDoesNotThrow(() -> UserNpcReplacement.activate(this.state, true));
      assertFalse(UserNpcReplacement.hasActiveRules());
    }
  }

  @Test void dryRunDiscardsReceiptOnSwapAndReloadAndNativeDoesNotReadState() throws IOException {
    final var rule = NpcRule.forTarget("rule", PLACED_ACTOR, bale(3), null, null);
    NpcRegistry.publish(this.state, 0, old -> new NpcRegistry.Revision(0, false, List.of(rule)));
    UserNpcReplacement.activate(this.state.resolve("not-even-an-existing-directory"), false);
    assertFalse(UserNpcReplacement.hasActiveRules());
    UserNpcReplacement.activate(this.state, true);
    assertTrue(UserNpcReplacement.hasActiveRules());
    final Object scene = new Object();
    frame(scene, bale(3));
    assertEquals(USE_DEFAULT, NpcRegistry.lastReceipt(this.state).decision().outcome());
    UserNpcReplacement.invalidatePlacement(scene, 3);
    assertNull(NpcRegistry.lastReceipt(this.state));
    frame(scene, target(3, 4, 66, 203, 0, MODEL, TIM, VERIFIED_RETAIL, false));
    assertNull(NpcRegistry.lastReceipt(this.state));
    frame(scene, bale(3));
    assertEquals("rule", NpcRegistry.lastReceipt(this.state).decision().winner());
    UserNpcReplacement.invalidateScene(scene);
    assertNull(NpcRegistry.lastReceipt(this.state));
    frame(new Object(), bale(3));
    assertNotNull(NpcRegistry.lastReceipt(this.state));
    NpcRegistry.publish(this.state, 1, old -> new NpcRegistry.Revision(1, true, old.rules()));
    UserNpcReplacement.activate(this.state, true);
    assertFalse(UserNpcReplacement.hasActiveRules());
    assertNull(NpcRegistry.lastReceipt(this.state));
  }

  private static void frame(final Object scene, final NpcTargetSnapshot target) {
    UserNpcReplacement.beginFrame();
    UserNpcReplacement.observe(scene, target);
    UserNpcReplacement.finishFrame();
  }

  @Test void npcRegistryDoesNotChangeAnyPartySelectionPath() throws IOException {
    Files.writeString(this.state.resolve(".hd-state-v1"), "sc-hd-m3-2b");
    final Path root = Files.createDirectory(UserBattleReplacement.root(this.state));
    final var markers = new TreeMap<Path, String>();
    for(final var character : BattleCharacters.ALL) {
      assertNull(UserBattleReplacement.selected(this.state, character.id()));
      markers.put(root.resolve(UserBattleReplacement.selectionName(character.id())), "battle-" + character.id());
    }
    for(final String character : UserFieldReplacement.characters()) {
      assertNull(UserFieldReplacement.selected(this.state, character));
      markers.put(root.resolve(UserFieldReplacement.selectionName(character)), "field-" + character);
    }
    assertEquals(18, markers.size());
    for(final var marker : markers.entrySet()) Files.writeString(marker.getKey(), marker.getValue());
    final var rule = NpcRule.forTarget("rule", PLACED_ACTOR, bale(3), null, null);
    NpcRegistry.publish(this.state, 0, old -> new NpcRegistry.Revision(0, false, List.of(rule)));
    UserNpcReplacement.activate(this.state, true);
    frame(new Object(), bale(3));
    NpcRegistry.rollback(this.state, 1);
    for(final var marker : markers.entrySet()) assertEquals(marker.getValue(), Files.readString(marker.getKey()));
    try(final var entries = Files.list(root)) {
      assertEquals(markers.keySet(), new java.util.HashSet<>(entries.toList()));
    }
  }

  @Test @Tag("filesystem-privilege") void linkedNpcManifestIsRejected() throws IOException {
    final Path pkg = Files.createDirectories(this.state.resolve(NpcRegistry.DIRECTORY).resolve("test-npc"));
    final Path target = Files.writeString(this.state.resolve("manifest.json"),
      "{\"schema\":\"npc-dry-run-package-v1\",\"id\":\"test-npc\"}");
    final Path manifest = pkg.resolve("manifest.json");
    try {
      Files.createSymbolicLink(manifest, target);
    } catch(final java.nio.file.FileSystemException unavailable) {
      org.junit.jupiter.api.Assumptions.abort("Host could not create the file symlink: " + unavailable.getReason());
    }
    assertThrows(IOException.class, () -> NpcRegistry.packages(this.state));
  }

  private legend.game.npc.NpcAnalysisProfile profile() {
    final var drivers = new TreeMap<String, Integer>();
    for(final String role : new java.util.TreeSet<>(legend.game.npc.NpcAnalysisProfile.ROLES)) {
      drivers.put(role, drivers.size());
    }
    final var jointDrivers = java.util.stream.IntStream.range(0, 45).mapToObj(index -> index % 15).toList();
    return new legend.game.npc.NpcAnalysisProfile(legend.game.npc.NpcAnalysisProfile.VERSION, MODEL, MODEL, 15, MODEL, MODEL, 0,
      legend.game.npc.NpcAnalysisProfile.Disposition.MANUALLY_CONFIRMED, drivers, List.of(), jointDrivers);
  }

  @Test void analysisPackagePinsAreSharedByStudioAndPlayer() throws IOException {
    final byte[] glb = {1, 2, 3};
    final var pkg = NpcRegistry.installAnalysis(this.state, "analysis", this.profile(), glb);
    final Path dir = this.state.resolve(NpcRegistry.DIRECTORY).resolve(pkg.id());
    final Path source = dir.resolve("source.glb");
    assertEquals(this.profile(), NpcRegistry.packages(this.state).getFirst().profile());
    assertThrows(IOException.class, () -> NpcRegistry.installAnalysis(this.state, pkg.id(), this.profile(), glb));
    final var rule = NpcRule.forTarget("rule", PLACED_ACTOR, bale(3), pkg.id(), pkg.sha256());
    NpcRegistry.publish(this.state, 0, old -> new NpcRegistry.Revision(0, false, List.of(rule)));
    final var target = bale(3);
    final var preview = NpcResolver.resolve(target, NpcRegistry.read(this.state).current().activeRules());
    UserNpcReplacement.activate(this.state, true);
    frame(new Object(), target);
    assertEquals(preview, NpcRegistry.lastReceipt(this.state).decision());
    assertEquals(NpcResolver.Outcome.DRY_RUN_MATCH, preview.outcome());
    assertEquals(target, NpcRegistry.lastReceipt(this.state).target());

    Files.write(source, new byte[] {4, 5, 6});
    assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
    UserNpcReplacement.activate(this.state, false);
    assertFalse(UserNpcReplacement.hasActiveRules());
    UserNpcReplacement.activate(this.state, true);
    assertFalse(UserNpcReplacement.hasActiveRules());
    Files.delete(source);
    assertThrows(IOException.class, () -> NpcRegistry.packages(this.state));
    Files.write(source, glb);
    Files.writeString(dir.resolve("unlisted.json"), "{}");
    assertThrows(IOException.class, () -> NpcRegistry.packages(this.state));
    Files.delete(dir.resolve("unlisted.json"));
    Files.writeString(dir.resolve("profile.json"), "{}");
    assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
  }

  @Test @Tag("filesystem-privilege") void linkedNpcPayloadIsRejectedEvenWithThePinnedBytes() throws IOException {
    final byte[] glb = {1, 2, 3};
    final var pkg = NpcRegistry.installAnalysis(this.state, "analysis", this.profile(), glb);
    final Path payload = this.state.resolve(NpcRegistry.DIRECTORY).resolve(pkg.id()).resolve("source.glb");
    final Path target = Files.write(this.state.resolve("source.glb"), glb);
    Files.delete(payload);
    try {
      Files.createSymbolicLink(payload, target);
    } catch(final java.nio.file.FileSystemException unavailable) {
      org.junit.jupiter.api.Assumptions.abort("Host could not create the file symlink: " + unavailable.getReason());
    }
    assertThrows(IOException.class, () -> NpcRegistry.packages(this.state));
  }

  @Test @Tag("filesystem-junction") void linkedNpcRootAndLinkedPackageAreRejected() throws Exception {
    final Path destination = Files.createDirectory(this.state.resolve("destination"));
    final Path root = this.state.resolve(NpcRegistry.DIRECTORY);
    link(root, destination);
    assertThrows(IOException.class, () -> NpcRegistry.read(this.state));
    Files.delete(root);
    Files.createDirectory(root);
    link(root.resolve("test-npc"), destination);
    assertThrows(IOException.class, () -> NpcRegistry.packages(this.state));
    Files.delete(root.resolve("test-npc"));
  }

  private static void link(final Path link, final Path destination) throws Exception {
    if(System.getProperty("os.name").startsWith("Windows")) {
      final var process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), destination.toString())
        .redirectErrorStream(true).start();
      final String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
      assertEquals(0, process.waitFor(), output);
    } else Files.createSymbolicLink(link, destination);
  }
}
