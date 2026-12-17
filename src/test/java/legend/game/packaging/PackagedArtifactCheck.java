package legend.game.packaging;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Checks the built Player and Studio JARs ship what their own classes use. Needs no game data, so it runs in public CI.
 * <ul>
 *   <li>Every project class (legend.*, hdposestudio.*) referenced from posestudio.jar is in the packaged Studio JARs.</li>
 *   <li>No class in the Player JAR references a Studio-only class.</li>
 *   <li>A string constant naming an existing main resource (absolute "/x/y.json" or relative to the class's package)
 *   must be inside the same JAR as the class that names it. Names built at run time are not seen.</li>
 * </ul>
 * Usage: PackagedArtifactCheck &lt;playerJar&gt; &lt;studioDir&gt; &lt;mainResourcesDir&gt;
 */
public final class PackagedArtifactCheck {
  /** Class-pool entries javac leaves after inlining a compile-time constant; never loaded at run time. */
  private static final Set<String> INERT_CLASS_EDGES = Set.of(
    "legend/game/combat/hd/ImportedBattlePackageIntegrity -> legend/game/combat/hd/HdBattleFiles"
  );
  /**
   * Engine code paths Studio never calls (same list as the Studio closure check). Allowed only for engine callers:
   * a Studio, HD or TRELLIS class referencing a missing class always fails.
   */
  private static final Set<String> ALLOWED_UNUSED_ENGINE_EDGES = Set.of(
    "legend/game/unpacker/FileData -> legend/core/gte/MV",
    "legend/game/tim/Tim -> legend/core/GameEngine",
    "legend/game/tim/Tim -> legend/core/gpu/Gpu",
    "legend/core/gpu/VramTextureSingle -> legend/core/renderer/Texture",
    "legend/core/gpu/VramTextureSingle -> legend/core/renderer/TextureBuilder",
    "legend/core/gpu/VramTextureSingle -> legend/core/renderer/TextureDataFormat",
    "legend/core/gpu/VramTextureSingle -> legend/core/renderer/TextureDataType",
    "legend/core/gpu/VramTextureSingle -> legend/core/renderer/TextureInternalFormat"
  );

  private static boolean studioSide(final String internal) {
    return internal.startsWith("legend/game/posestudio/") || internal.startsWith("hdposestudio/")
      || internal.startsWith("legend/game/combat/trellis/") || internal.startsWith("legend/game/combat/hd/");
  }

  private PackagedArtifactCheck() { }

  public static void main(final String[] args) throws IOException {
    if(args.length != 3) {
      throw new IllegalArgumentException("Usage: PackagedArtifactCheck <playerJar> <studioDir> <mainResourcesDir>");
    }
    final List<String> problems = check(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
    if(!problems.isEmpty()) {
      System.err.println("PACKAGED_ARTIFACT_CHECK_FAILED (" + problems.size() + ")");
      problems.forEach(p -> System.err.println("  " + p));
      System.exit(1);
    }
    System.out.println("PACKAGED_ARTIFACT_CHECK_OK");
  }

  public static List<String> check(final Path playerJar, final Path studioDir, final Path resourcesDir) throws IOException {
    final Path studioJar = studioDir.resolve("posestudio.jar");
    final Set<String> resources = resourceUniverse(resourcesDir);
    final List<String> problems = new ArrayList<>();

    final Set<String> studioClasses = new HashSet<>();
    try(Stream<Path> s = Files.list(studioDir)) {
      for(final Path jar : s.filter(p -> p.getFileName().toString().endsWith(".jar")).toList()) {
        studioClasses.addAll(classNames(jar));
      }
    }
    problems.addAll(scan(studioJar, "Studio", studioClasses, Set.of(), resources));

    final Set<String> playerClasses = classNames(playerJar);
    final Set<String> studioOnly = new HashSet<>(classNames(studioJar));
    studioOnly.removeAll(playerClasses);
    problems.addAll(scan(playerJar, "Player", null, studioOnly, resources));
    return problems;
  }

  /** @param available classes that must contain every project reference, or null to skip that rule */
  private static List<String> scan(final Path jar, final String label, final Set<String> available, final Set<String> forbidden, final Set<String> resources) throws IOException {
    final Set<String> entries = entryNames(jar);
    final TreeSet<String> problems = new TreeSet<>();
    try(ZipFile zip = new ZipFile(jar.toFile())) {
      for(final ZipEntry entry : Collections.list(zip.entries())) {
        final String name = entry.getName();
        if(!name.endsWith(".class") || name.startsWith("META-INF/") || name.endsWith("module-info.class")) {
          continue;
        }
        final ClassModel model;
        try(var in = zip.getInputStream(entry)) {
          model = ClassFile.of().parse(in.readAllBytes());
        }
        final String self = model.thisClass().asInternalName();
        final Set<String> outers = new HashSet<>();
        model.findAttribute(java.lang.classfile.Attributes.innerClasses()).ifPresent(a -> a.classes().forEach(ic ->
          ic.outerClass().ifPresent(o -> outers.add(o.asInternalName()))));
        final Set<String> typeUses = typeUses(model);

        for(final var pe : model.constantPool()) {
          if(pe instanceof final ClassEntry ce) {
            final String ref = elementType(ce.asInternalName());
            if(ref == null || !(ref.startsWith("legend/") || ref.startsWith("hdposestudio/"))) {
              continue;
            }
            // An outer class named only by an InnerClasses entry is not loaded when the nested class is used.
            if(outers.contains(ref) && !typeUses.contains(ref)) {
              continue;
            }
            final String edge = self + " -> " + ref;
            if(INERT_CLASS_EDGES.contains(edge)) {
              continue;
            }
            if(available != null && !available.contains(ref) && (studioSide(self) || !ALLOWED_UNUSED_ENGINE_EDGES.contains(edge))) {
              problems.add(label + " JAR: class missing: " + edge);
            }
            if(forbidden.contains(ref)) {
              problems.add(label + " JAR: uses a Studio-only class: " + edge);
            }
          } else if(pe instanceof final StringEntry se) {
            final String resource = resolveResource(self, se.stringValue(), resources);
            if(resource != null && !entries.contains(resource)) {
              problems.add(label + " JAR: resource missing: " + self + " names \"" + se.stringValue() + "\" -> " + resource);
            }
          }
        }
      }
    }
    return new ArrayList<>(problems);
  }

  private static Set<String> typeUses(final ClassModel model) {
    final Set<String> uses = new HashSet<>();
    for(final var pe : model.constantPool()) {
      if(pe instanceof final java.lang.classfile.constantpool.MemberRefEntry m) {
        uses.add(m.owner().asInternalName());
      } else if(pe instanceof final java.lang.classfile.constantpool.Utf8Entry u) {
        final String s = u.stringValue();
        int i = s.indexOf('L');
        while(i >= 0) {
          final int end = s.indexOf(';', i);
          if(end < 0) {
            break;
          }
          uses.add(s.substring(i + 1, end));
          i = s.indexOf('L', end);
        }
      }
    }
    return uses;
  }

  private static String elementType(final String internal) {
    String ref = internal;
    while(ref.startsWith("[")) {
      ref = ref.substring(1);
    }
    if(ref.startsWith("L") && ref.endsWith(";")) {
      ref = ref.substring(1, ref.length() - 1);
    }
    return ref.length() <= 1 ? null : ref;
  }

  private static String resolveResource(final String self, final String value, final Set<String> resources) {
    if(value.isEmpty() || value.length() > 200 || value.endsWith("/") || value.indexOf('.') < 0) {
      return null;
    }
    final String candidate;
    if(value.startsWith("/")) {
      candidate = value.substring(1);
    } else {
      final int slash = self.lastIndexOf('/');
      candidate = (slash < 0 ? "" : self.substring(0, slash + 1)) + value;
    }
    return resources.contains(candidate) ? candidate : null;
  }

  private static Set<String> resourceUniverse(final Path dir) throws IOException {
    final Set<String> names = new HashSet<>();
    try(Stream<Path> s = Files.walk(dir)) {
      s.filter(Files::isRegularFile).forEach(p -> names.add(dir.relativize(p).toString().replace('\\', '/')));
    }
    return names;
  }

  private static Set<String> classNames(final Path jar) throws IOException {
    final Set<String> names = new HashSet<>();
    for(final String n : entryNames(jar)) {
      if(n.endsWith(".class")) {
        final String path = n.startsWith("META-INF/versions/") ? n.substring(n.indexOf('/', "META-INF/versions/".length()) + 1) : n;
        names.add(path.substring(0, path.length() - ".class".length()));
      }
    }
    return names;
  }

  private static Set<String> entryNames(final Path jar) throws IOException {
    final Set<String> names = new HashSet<>();
    try(ZipFile zip = new ZipFile(jar.toFile())) {
      zip.stream().map(ZipEntry::getName).forEach(names::add);
    }
    return names;
  }
}
