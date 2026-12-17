package legend.game.packaging;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Keeps the Player JAR binary-compatible with mods built against upstream Severed Chains and earlier releases.
 * The baseline lists the public API of the upstream classes as one line per class, field, method and constructor.
 * The baseline holds declared members; the check also counts inherited public/protected members, so moving a member to a
 * superclass inside the JAR passes, as it still links.
 * <p>
 * check &lt;playerJar&gt; &lt;baseline&gt; &lt;waivers&gt;: every baseline line must still exist, unless the waiver file lists
 * the exact line followed by " # reason". Additions are allowed.<br>
 * write &lt;releasedPlayerJar&gt; &lt;upstreamSourceList&gt; &lt;baseline&gt;: writes a baseline from a released JAR, limited to
 * classes whose top-level source file is in the list (paths like src/main/java/legend/core/Foo.java).
 */
public final class ApiCompatibilityCheck {
  private ApiCompatibilityCheck() { }

  public static void main(final String[] args) throws IOException {
    if(args.length == 4 && "write".equals(args[0])) {
      final Set<String> upstream = new HashSet<>();
      for(final String line : Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8)) {
        final String l = line.strip().replace('\\', '/');
        if(l.startsWith("src/main/java/") && l.endsWith(".java")) {
          upstream.add(l.substring("src/main/java/".length(), l.length() - ".java".length()));
        }
      }
      final TreeSet<String> api = surface(Path.of(args[1]), upstream, null, false);
      Files.write(Path.of(args[3]), header(api.size()).concat(String.join("\n", api)).concat("\n").getBytes(StandardCharsets.UTF_8));
      System.out.println("API_BASELINE_WRITTEN lines=" + api.size());
      return;
    }
    if(args.length == 4 && "check".equals(args[0])) {
      final List<String> missing = check(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
      if(!missing.isEmpty()) {
        System.err.println("API_COMPATIBILITY_CHECK_FAILED (" + missing.size() + " removed or changed; existing compiled mods would fail to link)");
        missing.forEach(m -> System.err.println("  " + m));
        System.err.println("If a break is intended, add the exact line plus \" # reason\" to the waiver file.");
        System.exit(1);
      }
      System.out.println("API_COMPATIBILITY_CHECK_OK");
      return;
    }
    throw new IllegalArgumentException("Usage: check <playerJar> <baseline> <waivers> | write <releasedJar> <upstreamSourceList> <baseline>");
  }

  public static List<String> check(final Path jar, final Path baseline, final Path waivers) throws IOException {
    final Set<String> waived = new HashSet<>();
    if(Files.exists(waivers)) {
      for(final String line : Files.readAllLines(waivers, StandardCharsets.UTF_8)) {
        final int hash = line.indexOf(" # ");
        if(!line.isBlank() && !line.startsWith("#")) {
          if(hash < 0) {
            throw new IllegalArgumentException("Waiver needs \" # reason\": " + line);
          }
          waived.add(line.substring(0, hash).strip());
        }
      }
    }
    final List<String> expected = Files.readAllLines(baseline, StandardCharsets.UTF_8).stream()
      .filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
    final Set<String> classes = new HashSet<>();
    for(final String line : expected) {
      classes.add(line.split("[ #]", 3)[1]);
    }
    final Set<String> current = surface(jar, null, classes, true);
    final List<String> missing = new ArrayList<>();
    for(final String line : expected) {
      if(!current.contains(line) && !waived.contains(line)) {
        missing.add(line);
      }
    }
    return missing;
  }

  /**
   * Either upstreamTopLevel (by top-level class) or exactClasses selects the classes to describe. The baseline holds declared
   * members only; the check includes inherited ones, so a member moved to a superclass in the JAR still matches.
   */
  private static TreeSet<String> surface(final Path jar, final Set<String> upstreamTopLevel, final Set<String> exactClasses, final boolean inherited) throws IOException {
    final Map<String, ClassModel> models = new HashMap<>();
    try(ZipFile zip = new ZipFile(jar.toFile())) {
      for(final ZipEntry e : java.util.Collections.list(zip.entries())) {
        if(e.getName().endsWith(".class") && !e.getName().startsWith("META-INF/")) {
          try(var in = zip.getInputStream(e)) {
            final ClassModel m = ClassFile.of().parse(in.readAllBytes());
            models.put(m.thisClass().asInternalName(), m);
          }
        }
      }
    }

    final TreeSet<String> lines = new TreeSet<>();
    for(final ClassModel m : models.values()) {
      final String name = m.thisClass().asInternalName();
      final String top = name.contains("$") ? name.substring(0, name.indexOf('$')) : name;
      final boolean selected = exactClasses != null ? exactClasses.contains(name) : upstreamTopLevel.contains(top);
      if(!selected || !visible(m)) {
        continue;
      }
      lines.add("class " + name);
      m.methods().stream().filter(mm -> mm.methodName().equalsString("<init>"))
        .filter(mm -> exposed(mm.flags().flags()))
        .forEach(mm -> lines.add("init " + name + "#" + mm.methodType().stringValue()));
      // Own and inherited members: a member that moved to a superclass still links through this class.
      final Set<String> seen = new HashSet<>();
      for(ClassModel c = m; c != null; c = inherited ? c.superclass().map(s -> models.get(s.asInternalName())).orElse(null) : null) {
        for(final var f : c.fields()) {
          if(exposed(f.flags().flags()) && !f.flags().has(AccessFlag.SYNTHETIC)) {
            final String key = "field " + name + "#" + f.fieldName().stringValue() + ":" + f.fieldType().stringValue() + (f.flags().has(AccessFlag.STATIC) ? " static" : "");
            if(seen.add(key)) {
              lines.add(key);
            }
          }
        }
        for(final var mm : c.methods()) {
          final String mn = mm.methodName().stringValue();
          if(mn.startsWith("<") || !exposed(mm.flags().flags()) || mm.flags().has(AccessFlag.SYNTHETIC) || mm.flags().has(AccessFlag.BRIDGE)) {
            continue;
          }
          final String key = "method " + name + "#" + mn + mm.methodType().stringValue() + (mm.flags().has(AccessFlag.STATIC) ? " static" : "");
          if(seen.add(key)) {
            lines.add(key);
          }
        }
      }
    }
    return lines;
  }

  private static boolean visible(final ClassModel m) {
    return m.flags().has(AccessFlag.PUBLIC) && !m.flags().has(AccessFlag.SYNTHETIC);
  }

  private static boolean exposed(final Set<AccessFlag> flags) {
    return flags.contains(AccessFlag.PUBLIC) || flags.contains(AccessFlag.PROTECTED);
  }

  private static String header(final int lines) {
    return "# Public API of the upstream Severed Chains classes in the Player JAR (" + lines + " lines).\n"
      + "# Generated by ApiCompatibilityCheck write from the released Player JAR; regenerate after a release that is allowed to break API.\n";
  }
}
