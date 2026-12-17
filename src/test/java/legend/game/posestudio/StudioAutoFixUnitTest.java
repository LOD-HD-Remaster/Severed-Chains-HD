package legend.game.posestudio;

import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Hermetic Stage 2 unit tests for StudioAutoFix fail-closed gates, strength solver, and apply guard. */
class StudioAutoFixUnitTest {

  private static StudioAnimDiagnostics.Result cleanResult(final String fp) {
    final var r = new StudioAnimDiagnostics.Result();
    r.complete = true;
    r.analysisFingerprint = fp;
    r.shadow = new ShadowReport();
    r.shadow.coverage.add("REPLAY_EVALUATED");
    return r;
  }

  @Test
  void shadowGatesFailClosedOnEveryDisallowedState() {
    assertNull(StudioAutoFix.checkShadowGates(cleanResult("fp-1"), "fp-1"));
    assertNull(StudioAutoFix.checkShadowGates(cleanResult("fp-1"), null));

    final var noShadow = cleanResult("fp-1");
    noShadow.shadow = null;
    assertNotNull(StudioAutoFix.checkShadowGates(noShadow, "fp-1"));

    final var blankFp = cleanResult("  ");
    assertNotNull(StudioAutoFix.checkShadowGates(blankFp, null));

    final var mismatchFp = cleanResult("fp-2");
    assertNotNull(StudioAutoFix.checkShadowGates(mismatchFp, "fp-1"));

    for(final String flag : List.of("PROJECT_ONLY", "SHADOW_FAILED", "JOINT_CAPS_UNMODELED", "FOOT_PLANT_UNMODELED")) {
      final var r = cleanResult("fp-1");
      r.shadow.coverage.add(flag);
      final String reason = StudioAutoFix.checkShadowGates(r, "fp-1");
      assertNotNull(reason, "Must refuse " + flag);
      assertTrue(reason.contains(flag), reason);
    }

    final var dropped = cleanResult("fp-1");
    dropped.shadow.droppedChannels.add("ground");
    final String dropReason = StudioAutoFix.checkShadowGates(dropped, "fp-1");
    assertNotNull(dropReason);
    assertTrue(dropReason.contains("ground"), dropReason);
  }

  @Test
  void attenuatedStrengthSolverRefusesUnrepresentableTurnsAndNeverForcesFullStrength() {
    final Quaterniond qNat = new Quaterniond().identity();
    // 60 deg turn at weight 0.5 requires 120 deg authored -> representable (<= 170 deg).
    final Quaterniond qTargetOk = new Quaterniond().rotateX(StrictMath.toRadians(60.0));
    final Quaterniond qAuthOk = StudioAutoFix.solveAuthoredForWeight(qNat, qTargetOk, 0.5f);
    assertNotNull(qAuthOk);
    final Quaterniond evalOk = new Quaterniond(qNat).slerp(qAuthOk, 0.5).normalize();
    final double dot = Math.min(1.0, Math.abs(evalOk.x * qTargetOk.x + evalOk.y * qTargetOk.y + evalOk.z * qTargetOk.z + evalOk.w * qTargetOk.w));
    assertTrue(StrictMath.toDegrees(2.0 * StrictMath.acos(dot)) < 1e-4);

    // 60 deg turn at weight 0.25 requires 240 deg authored (> 170 deg) -> must refuse (return null).
    assertNull(StudioAutoFix.solveAuthoredForWeight(qNat, qTargetOk, 0.25f));
    // Zero weight -> must refuse.
    assertNull(StudioAutoFix.solveAuthoredForWeight(qNat, qTargetOk, 0f));
  }

  @Test
  void applyPlanRefusesInterveningManualEdits() {
    final var pose = new StudioPose(2);
    final var live = new StudioCorrectionLayer();
    final var kf = new StudioCorrectionLayer.CorrectiveKeyframe(1f, pose, 2);
    kf.activeJoints[0] = true;
    kf.pose.euler[0] = new float[]{10f, 0f, 0f};
    live.keyframes.add(kf);
    final String beforeId = AnalysisFingerprint.layer(live);

    final var proposed = live.copy();
    proposed.keyframes.getFirst().pose.euler[0] = new float[]{0f, 0f, 0f};
    final var res = cleanResult("fp-1");
    final var edit = new StudioAutoFix.KeyEdit(1f, "Hips", 0, "ROTATION_SPIKE", "SLERP",
      new float[]{10f, 0f, 0f}, new float[]{0f, 0f, 0f}, false);
    final var plan = new StudioAutoFix.AutoFixPlan("hash", beforeId, "fp-1", null,
      List.of(edit), List.of(), proposed, res, res, true);

    // Simulate an intervening manual edit before Apply is clicked.
    live.keyframes.getFirst().pose.euler[0][1] = 5f;
    assertFalse(StudioAutoFix.applyPlan(live, plan), "Must refuse to overwrite intervening manual edit");
    assertEquals(5f, live.keyframes.getFirst().pose.euler[0][1], 1e-6f);

    // Revert the intervening edit -> Apply succeeds.
    live.keyframes.getFirst().pose.euler[0][1] = 0f;
    assertTrue(StudioAutoFix.applyPlan(live, plan));
    assertEquals(0f, live.keyframes.getFirst().pose.euler[0][0], 1e-6f);
  }

  @Test
  void verifiedBodyJointAllowlistCoversExactlyFifteenParityJoints() {
    assertEquals(15, StudioAutoFix.VERIFIED_BODY_JOINTS.size());
    assertTrue(StudioAutoFix.VERIFIED_BODY_JOINTS.containsAll(List.of(
      "Hips", "Spine", "Spine1",
      "LeftArm", "RightArm", "LeftForeArm", "RightForeArm", "LeftHand", "RightHand",
      "LeftUpLeg", "RightUpLeg", "LeftLeg", "RightLeg", "LeftFoot", "RightFoot"
    )));
  }

  @Test
  void invarianceCheckRejectsUnexpectedWeaponAndSubframeShifts() {
    final String[] joints = {"Hips", "RightArm"};
    final StudioAnimDiagnostics.PoseSource base = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "base"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        out.euler[0] = new float[]{0, 0, 0};
        out.euler[1] = new float[]{0, 0, 0};
        out.rootOffset = new float[]{0, 0, 0};
        out.ground = false;
        out.weaponVisible = true;
        out.weaponPos = new float[]{0.1f, 0.2f, 0.3f};
        out.weaponEuler = new float[]{0, 0, 0};
      }
    };
    // Identical source passes.
    assertNull(StudioAutoFix.checkInvariance(joints, base, base, List.of()));

    // Subframe-only joint shift at key=0.25 must be caught and rejected (M3).
    final StudioAnimDiagnostics.PoseSource subframeShift = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "sub"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        if(Math.abs(key - 0.25f) < 1e-4f) out.euler[1][0] = 5f;
      }
    };
    final String subErr = StudioAutoFix.checkInvariance(joints, base, subframeShift, List.of());
    assertNotNull(subErr);
    assertTrue(subErr.contains("RightArm") && subErr.contains("0.25"), subErr);

    // Weapon position shift at key=1.5 must be caught and rejected (M3).
    final StudioAnimDiagnostics.PoseSource weaponPosShift = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "wpos"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        if(Math.abs(key - 1.5f) < 1e-4f) out.weaponPos[0] += 0.01f;
      }
    };
    final String wPosErr = StudioAutoFix.checkInvariance(joints, base, weaponPosShift, List.of());
    assertNotNull(wPosErr);
    assertTrue(wPosErr.contains("Weapon position"), wPosErr);

    // Weapon visibility flip must be caught and rejected (M3).
    final StudioAnimDiagnostics.PoseSource weaponVisShift = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "wvis"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        if(Math.abs(key - 1.0f) < 1e-4f) out.weaponVisible = false;
      }
    };
    final String wVisErr = StudioAutoFix.checkInvariance(joints, base, weaponVisShift, List.of());
    assertNotNull(wVisErr);
    assertTrue(wVisErr.contains("Weapon visibility"), wVisErr);

    // A weapon value that becomes non-finite after the fix is rejected, not skipped (Stage 2 follow-up).
    final StudioAnimDiagnostics.PoseSource weaponPosNaN = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "wnan"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        if(Math.abs(key - 0.5f) < 1e-4f) out.weaponPos[1] = Float.NaN;
      }
    };
    final String wNanErr = StudioAutoFix.checkInvariance(joints, base, weaponPosNaN, List.of());
    assertNotNull(wNanErr);
    assertTrue(wNanErr.contains("Weapon position became non-finite"), wNanErr);

    final StudioAnimDiagnostics.PoseSource weaponRotNaN = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "wrnan"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        if(Math.abs(key - 1.25f) < 1e-4f) out.weaponEuler[2] = Float.POSITIVE_INFINITY;
      }
    };
    final String wRotErr = StudioAutoFix.checkInvariance(joints, base, weaponRotNaN, List.of());
    assertNotNull(wRotErr);
    assertTrue(wRotErr.contains("Weapon rotation became non-finite"), wRotErr);

    // A weapon channel that was already non-finite before the fix is not a regression introduced by it.
    final StudioAnimDiagnostics.PoseSource nanBase = new StudioAnimDiagnostics.PoseSource() {
      public String mode() { return "battle-replay"; }
      public String layerIdentity() { return "nanbase"; }
      public int keyCount() { return 3; }
      public float fps() { return 15f; }
      public void sample(float key, StudioPose out) {
        base.sample(key, out);
        out.weaponPos[1] = Float.NaN;
      }
    };
    assertNull(StudioAutoFix.checkInvariance(joints, nanBase, nanBase, List.of()));
  }
}
