package legend.game.npc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/** One atomic document contains both the active and previous configurations. Package pins are checked on load and publish. */
public final class NpcRegistry {
  public static final String DIRECTORY = "user-npc-packages";
  private static final String REGISTRY = "npc-replacements-v1.json";
  private static final String RECEIPT = "last-dry-run-v1.json";
  private static final String SCHEMA = "npc-replacements-v1";
  private static final int MAX_BYTES = 1_048_576;
  private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
  public static final Revision EMPTY = new Revision(0, false, List.of());

  public record Revision(long number, boolean disabled, List<NpcRule> rules) {
    public Revision {
      rules = List.copyOf(rules);
      final var ids = new HashSet<String>();
      if(number < 0 || rules.size() > 512 || !rules.stream().allMatch(rule -> ids.add(rule.id()))) {
        throw new IllegalArgumentException("Invalid NPC registry revision or duplicate rule ID");
      }
      for(int i = 0; i < rules.size(); i++) {
        for(int j = i + 1; j < rules.size(); j++) {
          if(rules.get(i).overlapsIncomparably(rules.get(j))) {
            throw new IllegalArgumentException("Conflicting NPC rules: " + rules.get(i).id() + ", " + rules.get(j).id());
          }
        }
      }
    }

    public List<NpcRule> activeRules() { return this.disabled ? List.of() : this.rules; }
  }

  public record History(Revision current, Revision previous) {
    public History { Objects.requireNonNull(current); }
  }
  private record Envelope(String schema, String sha256, String payload) { }
  private record Manifest(String schema, String id) { }
  public record Package(String id, String sha256) { }
  public record Receipt(String recordedAt, String revisionPin, NpcTargetSnapshot target, NpcResolver.Decision decision) { }

  private NpcRegistry() { }

  public static History read(final Path state) throws IOException {
    return read(state, true);
  }

  private static History read(final Path state, final boolean verifyCurrentPackages) throws IOException {
    final Path root = root(state, false);
    final byte[] bytes = root == null ? null : optionalFile(root.resolve(REGISTRY));
    if(bytes == null) return new History(EMPTY, null);
    final Envelope envelope = parse(bytes, Envelope.class);
    if(!SCHEMA.equals(envelope.schema()) || envelope.payload() == null || !sha(envelope.payload()).equals(envelope.sha256())) {
      throw new IOException("NPC registry integrity check failed");
    }
    final History history = parse(envelope.payload().getBytes(StandardCharsets.UTF_8), History.class);
    if(verifyCurrentPackages) verify(root, history.current());
    return history;
  }

  public static History publish(final Path state, final long expected, final UnaryOperator<Revision> edit) throws IOException {
    return update(state, expected, history -> edit.apply(history.current()));
  }

  public static History rollback(final Path state, final long expected) throws IOException {
    return update(state, expected, History::previous);
  }

  private static synchronized History update(final Path state, final long expected, final java.util.function.Function<History, Revision> edit) throws IOException {
    final Path root = root(state, true);
    final Path lock = root.resolve(".registry.lock");
    ordinaryIfPresent(lock, false);
    try(final var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        final var ignored = channel.lock()) {
      final var old = read(state, false);
      if(old.current().number() != expected) throw new IOException("NPC registry changed; refresh before editing");
      final Revision requested = edit.apply(old);
      if(requested == null) throw new IOException("No previous NPC revision to restore");
      final var current = new Revision(Math.incrementExact(expected), requested.disabled(), requested.rules());
      verify(root, current);
      final var next = new History(current, old.current());
      final String payload = JSON.toJson(next);
      write(root.resolve(REGISTRY), JSON.toJson(new Envelope(SCHEMA, sha(payload), payload)));
      return next;
    }
  }

  public static List<Package> packages(final Path state) throws IOException {
    final Path root = root(state, false);
    if(root == null) return List.of();
    try(final var paths = Files.list(root)) {
      final var packages = new java.util.ArrayList<Package>();
      for(final Path entry : paths.sorted().toList()) {
        final String id = entry.getFileName().toString();
        if(NpcRule.id(id)) packages.add(verifyPackage(root, id));
      }
      return List.copyOf(packages);
    }
  }

  private static Package verifyPackage(final Path root, final String id) throws IOException {
    if(!NpcRule.id(id)) throw new IOException("Invalid NPC package ID");
    final Path dir = root.resolve(id);
    ordinary(dir, true);
    final byte[] bytes = readFile(dir.resolve("manifest.json"));
    final Manifest manifest = parse(bytes, Manifest.class);
    if(!"npc-dry-run-package-v1".equals(manifest.schema()) || !id.equals(manifest.id())) throw new IOException("Invalid NPC dry-run package manifest: " + id);
    return new Package(id, hash(bytes));
  }

  private static void verify(final Path root, final Revision revision) throws IOException {
    final var pins = new java.util.HashMap<String, String>();
    for(final var rule : revision.activeRules()) {
      if(rule.packageId() != null) {
        if(!pins.containsKey(rule.packageId())) pins.put(rule.packageId(), verifyPackage(root, rule.packageId()).sha256());
        if(!rule.packageSha().equals(pins.get(rule.packageId()))) throw new IOException("NPC package changed: " + rule.packageId());
      }
    }
  }

  public static String revisionPin(final Revision revision) { return sha(JSON.toJson(revision)); }

  static void record(final Path state, final Receipt receipt) throws IOException {
    final Path root = root(state, false);
    if(root != null) write(root.resolve(RECEIPT), JSON.toJson(receipt));
  }

  static void clearReceipt(final Path state) throws IOException {
    final Path root = root(state, false);
    if(root != null && ordinaryIfPresent(root.resolve(RECEIPT), false)) Files.delete(root.resolve(RECEIPT));
  }

  public static Receipt lastReceipt(final Path state) throws IOException {
    final Path root = root(state, false);
    final byte[] bytes = root == null ? null : optionalFile(root.resolve(RECEIPT));
    return bytes == null ? null : parse(bytes, Receipt.class);
  }

  private static Path root(final Path state, final boolean create) throws IOException {
    final Path actual = state.toAbsolutePath();
    if(!actual.equals(actual.normalize())) throw new IOException("Noncanonical NPC state path");
    for(Path part = actual; part != null; part = part.getParent()) ordinary(part, true);
    final Path root = actual.resolve(DIRECTORY);
    if(!ordinaryIfPresent(root, true)) {
      if(!create) return null;
      try {
        Files.createDirectory(root);
      } catch(final java.nio.file.FileAlreadyExistsException concurrentCreator) {
        ordinary(root, true);
      }
    }
    return root;
  }

  private static boolean ordinaryIfPresent(final Path path, final boolean directory) throws IOException {
    try {
      ordinary(path, directory);
      return true;
    } catch(final NoSuchFileException absent) {
      return false;
    }
  }

  private static void ordinary(final Path path, final boolean directory) throws IOException {
    final var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if(!(directory ? attrs.isDirectory() : attrs.isRegularFile()) || attrs.isOther() || attrs.isSymbolicLink() || !path.equals(path.toRealPath())) {
      throw new IOException("NPC registry requires ordinary unlinked paths: " + path.getFileName());
    }
  }

  private static byte[] optionalFile(final Path path) throws IOException {
    return ordinaryIfPresent(path, false) ? readFile(path) : null;
  }

  private static byte[] readFile(final Path path) throws IOException {
    ordinary(path, false);
    try(final var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
      final byte[] data = stream.readNBytes(MAX_BYTES + 1);
      if(data.length > MAX_BYTES) throw new IOException("Oversize NPC metadata: " + path.getFileName());
      return data;
    }
  }

  private static <T> T parse(final byte[] bytes, final Class<T> type) throws IOException {
    final String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    try(final var reader = new JsonReader(new java.io.StringReader(text))) {
      reader.setStrictness(Strictness.STRICT);
      final JsonElement tree = element(reader, 0);
      final T value = JSON.fromJson(tree, type);
      if(reader.peek() != JsonToken.END_DOCUMENT || value == null || !tree.equals(JSON.toJsonTree(value))) {
        throw new IOException("Unexpected or missing NPC " + type.getSimpleName() + " fields");
      }
      return value;
    } catch(final JsonParseException | IllegalArgumentException | IllegalStateException e) {
      throw new IOException("Malformed NPC " + type.getSimpleName(), e);
    }
  }

  private static JsonElement element(final JsonReader reader, final int depth) throws IOException {
    if(depth > 16) throw new IOException("NPC metadata exceeds maximum nesting");
    return switch(reader.peek()) {
      case BEGIN_OBJECT -> {
        final var object = new JsonObject();
        reader.beginObject();
        while(reader.hasNext()) {
          final String name = reader.nextName();
          if(object.has(name)) throw new IOException("Duplicate NPC metadata field: " + name);
          object.add(name, element(reader, depth + 1));
        }
        reader.endObject();
        yield object;
      }
      case BEGIN_ARRAY -> {
        final var array = new JsonArray();
        reader.beginArray();
        while(reader.hasNext()) array.add(element(reader, depth + 1));
        reader.endArray();
        yield array;
      }
      case STRING -> new JsonPrimitive(reader.nextString());
      case NUMBER -> {
        final String number = reader.nextString();
        if(!number.matches("0|[1-9][0-9]{0,18}")) throw new IOException("Invalid NPC metadata integer");
        yield new JsonPrimitive(Long.parseLong(number));
      }
      case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
      case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
      default -> throw new IOException("Incomplete NPC metadata");
    };
  }

  private static String sha(final String text) { return hash(text.getBytes(StandardCharsets.UTF_8)); }

  private static String hash(final byte[] bytes) {
    try {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch(final java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void write(final Path path, final String text) throws IOException {
    ordinaryIfPresent(path, false);
    final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    if(bytes.length > MAX_BYTES) throw new IOException("Oversize NPC metadata: " + path.getFileName());
    final Path temp = Files.createTempFile(path.getParent(), ".npc-", ".tmp");
    try {
      try(final var channel = FileChannel.open(temp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
        final var buffer = java.nio.ByteBuffer.wrap(bytes);
        while(buffer.hasRemaining()) channel.write(buffer);
        channel.force(true);
      }
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}
