package legend.game.combat.trellis;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdLightingTest {
  @AfterEach
  void clearProperties() {
    System.clearProperty("hd.lighting");
    System.clearProperty("hd.lighting.scale");
  }

  private static byte[] minimalTrls() {
    final ByteBuffer b = ByteBuffer.allocate(16 + 3 * 32 + 3 * 4).order(ByteOrder.LITTLE_ENDIAN);
    b.putInt(0x534c5254);
    b.putInt(1);
    b.putInt(3);
    b.putInt(3);
    // 3 positions (non-zero height)
    b.putFloat(0f).putFloat(0f).putFloat(0f);
    b.putFloat(1f).putFloat(0f).putFloat(0f);
    b.putFloat(0f).putFloat(1f).putFloat(0f);
    // 3 normals
    for(int i = 0; i < 3; i++) {
      b.putFloat(0f).putFloat(0f).putFloat(1f);
    }
    // 3 UVs
    for(int i = 0; i < 3; i++) {
      b.putFloat(0.5f).putFloat(0.5f);
    }
    // 3 indices
    b.putInt(0).putInt(1).putInt(2);
    return b.array();
  }

  @Test
  void defaultDecodeUsesLitFlag3AndFullVertexColour() throws Exception {
    assertTrue(HdLighting.isLit());
    assertEquals(1.0f, HdLighting.litColourScale(), 1e-6f);
    final float[] v = HdLighting.vertices(TrellisMeshData.decode(minimalTrls()));
    for(int i = 0; i < 3; i++) {
      final int o = i * 16;
      assertEquals(1.0f, v[o + 11], 1e-6f);
      assertEquals(1.0f, v[o + 12], 1e-6f);
      assertEquals(1.0f, v[o + 13], 1e-6f);
      assertEquals(1.0f, v[o + 14], 1e-6f);
      assertEquals(3.0f, v[o + 15], 1e-6f);
    }
  }

  @Test
  void unlitPropertyRestoresLegacyFlag2AndFullVertexColour() throws Exception {
    System.setProperty("hd.lighting", "unlit");
    assertFalse(HdLighting.isLit());
    final float[] v = HdLighting.vertices(TrellisMeshData.decode(minimalTrls()));
    for(int i = 0; i < 3; i++) {
      final int o = i * 16;
      assertEquals(1.0f, v[o + 11], 1e-6f);
      assertEquals(1.0f, v[o + 12], 1e-6f);
      assertEquals(1.0f, v[o + 13], 1e-6f);
      assertEquals(1.0f, v[o + 14], 1e-6f);
      assertEquals(2.0f, v[o + 15], 1e-6f);
    }
  }

  @Test
  void customScalePropertyAdjustsLitRgbAndRejectsInvalidValues() throws Exception {
    System.setProperty("hd.lighting.scale", "0.75");
    final TrellisMeshData mesh = TrellisMeshData.decode(minimalTrls());
    mesh.vertices()[11] = 0.5f;
    mesh.vertices()[14] = 0.25f;
    final float[] vertices = HdLighting.vertices(mesh);
    assertEquals(0.375f, vertices[11], 1e-6f);
    assertEquals(0.75f, vertices[12], 1e-6f);
    assertEquals(0.25f, vertices[14], 1e-6f);
    assertEquals(3.0f, vertices[15], 1e-6f);

    System.setProperty("hd.lighting.scale", "-1");
    assertEquals(1.0f, HdLighting.litColourScale(), 1e-6f);
    System.setProperty("hd.lighting.scale", "not-a-number");
    assertEquals(1.0f, HdLighting.litColourScale(), 1e-6f);
  }
}
