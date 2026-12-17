package legend.game.npc;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import legend.game.submap.RetailSubmap;
import legend.game.submap.SubmapObject210;
import legend.game.types.Model124;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Release-only diagnostic state. This class never changes the actor or renderer. */
public final class UserNpcReplacement {
  private static final Logger LOGGER = LogManager.getLogger(UserNpcReplacement.class);
  private static volatile Session session;

  private static final class Session {
    final Path state;
    final NpcRegistry.Revision revision;
    final String pin;
    final Map<String, List<NpcRule>> byModel;
    final IdentityHashMap<SubmapObject210, Boolean> nativeDraws = new IdentityHashMap<>();
    final IdentityHashMap<Model124, Boolean> hdDraws = new IdentityHashMap<>();
    NpcRegistry.Receipt published;
    NpcRegistry.Receipt candidate;
    Object scene;

    Session(final Path state, final NpcRegistry.Revision revision) {
      this.state = state;
      this.revision = revision;
      this.pin = NpcRegistry.revisionPin(revision);
      this.byModel = revision.activeRules().stream().collect(java.util.stream.Collectors.groupingBy(NpcRule::modelSha));
    }
  }

  private UserNpcReplacement() { }

  public static void activate(final Path state, final boolean hd) {
    session = null;
    if(!hd) return;
    try {
      final var revision = NpcRegistry.read(state).current();
      NpcRegistry.clearReceipt(state);
      if(!revision.activeRules().isEmpty()) session = new Session(state, revision);
    } catch(final IOException e) {
      LOGGER.warn("NPC overrides disabled: {}", e.getMessage());
    }
  }

  public static boolean hasActiveRules() { return session != null; }

  public static void beginFrame() {
    final var active = session;
    if(active != null) {
      active.candidate = null;
      active.nativeDraws.clear();
      active.hdDraws.clear();
    }
  }

  public static void fieldRendered(final RetailSubmap scene, final SubmapObject210 actor, final boolean nativeDraw) {
    final var active = session;
    if(active == null || !active.byModel.containsKey(actor.model_00.nativeModelSha256)) return;
    if(active.scene != scene) {
      invalidate(active);
      active.nativeDraws.clear();
      active.scene = scene;
    }
    active.nativeDraws.put(actor, nativeDraw);
  }

  public static void submitHd(final Model124 model) {
    final var active = session;
    if(active != null && active.byModel.containsKey(model.nativeModelSha256)) active.hdDraws.put(model, Boolean.TRUE);
  }

  public static void invalidatePlacement(final Object scene, final int placed) {
    final var active = session;
    if(active == null || active.scene != scene) return;
    if(active.candidate != null && active.candidate.target().sobjIndex_130() == placed) active.candidate = null;
    if(active.published != null && active.published.target().sobjIndex_130() == placed) invalidate(active);
  }

  public static void invalidateScene(final Object scene) {
    final var active = session;
    if(active == null || active.scene != scene) return;
    active.candidate = null;
    active.scene = null;
    invalidate(active);
  }

  public static void observe(final Object scene, final NpcTargetSnapshot target) {
    final var active = session;
    if(active == null) return;
    if(active.scene != scene) {
      invalidate(active);
      active.scene = scene;
    }
    if(target == null || target.sobjIndex_130() == null) return;
    final var decision = NpcResolver.resolve(target, active.byModel.getOrDefault(target.model_sha256(), List.of()));
    if(decision.matching().isEmpty()) return;
    if(active.candidate == null || target.sobjIndex_130() < active.candidate.target().sobjIndex_130()) {
      active.candidate = new NpcRegistry.Receipt(Instant.now().toString(), active.pin, target, decision);
    }
  }

  public static void finishFrame() {
    final var active = session;
    if(active == null) return;
    if(active.scene instanceof final RetailSubmap retail) {
      active.nativeDraws.forEach((actor, drawn) -> observe(retail, retail.npcTarget(actor, drawn, active.hdDraws.containsKey(actor.model_00))));
    }
    final var next = active.candidate;
    final var previous = active.published;
    if(next == null) {
      if(previous != null) invalidate(active);
    } else if(previous == null || !next.target().equals(previous.target()) || !next.decision().equals(previous.decision())) {
      try {
        NpcRegistry.record(active.state, next);
        active.published = next;
      } catch(final IOException e) {
        LOGGER.warn("NPC dry-run receipt could not be written; disabling NPC dry runs", e);
        invalidate(active);
        session = null;
      }
    }
  }

  private static void invalidate(final Session active) {
    if(active.published == null) return;
    try {
      NpcRegistry.clearReceipt(active.state);
    } catch(final IOException e) {
      LOGGER.warn("NPC dry-run receipt could not be invalidated", e);
    }
    active.published = null;
  }
}
