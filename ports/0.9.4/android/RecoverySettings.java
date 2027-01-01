package io.github.juanluci.starling;

import android.util.AtomicFile;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Edit switches only. Never use a report to construct a path or delete a package. */
final class RecoverySettings {
    static final String MOD = "模组", PACK = "资源包", SHADER = "光影";
    private static final int MAX = 512 * 1024;

    static final class Item {
        final String kind, name;
        final Config file;
        Item(String kind, String name, Config file) {
            this.kind = kind;
            this.name = name;
            this.file = file;
        }
        public String toString() { return kind + " · " + name; }
    }

    static String read(File path, int limit) throws Exception {
        if (Files.isSymbolicLink(path.toPath())) throw new IOException("link");
        if (!path.exists()) return "";
        if (!path.isFile() || path.length() > limit) throw new IOException("size");
        try (InputStream in = new FileInputStream(path)) {
            byte[] data = CatalogPack.read(in, limit);
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        }
    }

    static File instance(File root) throws Exception {
        String data = read(new File(root, "android-launcher.json"), MAX);
        long id = data.isEmpty() ? 0 : new JSONObject(data).optLong("profile", 0);
        if (id < 0 || id > 4294967295L) throw new IOException("profile");
        File home = id == 0 ? root : new File(root, "profiles/profile-" + id);
        File expected = id == 0 ? root.getCanonicalFile() : new File(root.getCanonicalFile(), "profiles/profile-" + id);
        if (Files.isSymbolicLink(root.toPath()) || !home.getCanonicalFile().equals(expected))
            throw new IOException("profile link");
        return expected;
    }

    static void save(File target, String text) throws IOException {
        AtomicFile file = new AtomicFile(target);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (IOException ex) {
            file.failWrite(stream);
            throw ex;
        }
    }

    // Write beside the original. Reject stale snapshots, including during undo.
    private static void replace(File file, String old, String updated) throws Exception {
        File parent = file.getParentFile();
        if (!parent.getCanonicalFile().equals(parent.getAbsoluteFile())) throw new IOException("link");
        byte[] bytes = updated.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX) throw new IOException("size");
        File tmp = File.createTempFile(".starling-", ".tmp", parent);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!read(file, MAX).equals(old)) throw new IOException("changed");
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                       StandardCopyOption.REPLACE_EXISTING);
        } finally {
            tmp.delete();
        }
    }

    private static final class Config {
        final File file;
        final String original, kind;
        String written;
        Config(File root, String name, String kind) throws Exception {
            this.kind = kind;
            file = new File(root, name);
            original = read(file, MAX);
        }

        Config(File root, String name, String saved, String updated) {
            file = new File(root, name);
            kind = "";
            original = saved;
            written = updated;
        }

        String edit(Set<String> targets) throws Exception {
            StringBuilder result = new StringBuilder();
            String newline = original.contains("\r\n") ? "\r\n" : "\n";
            Set<String> remaining = new LinkedHashSet<>(targets);
            for (String part : original.split("(?<=\n)")) {
                int colon = part.indexOf(':');
                String k = colon < 0 ? "" : part.substring(0, colon).trim();
                String v = part.substring(colon + 1).trim();
                String end = part.endsWith("\r\n") ? "\r\n" : part.endsWith("\n") ? "\n" : "";
                if (kind.equals(MOD) && k.startsWith("mod.") && targets.contains(k.substring(4))) {
                    part = k + ":false" + end;
                    remaining.remove(k.substring(4));
                } else if (kind.equals(PACK) && k.equals("resourcePacks")) {
                    JSONArray list = new JSONArray(v);
                    for (int i = list.length() - 1; i >= 0; i--) {
                        String key = list.getString(i);
                        if (key.startsWith("file/") && targets.contains(key.substring(5))) list.remove(i);
                    }
                    part = k + ":" + list.toString().replace("\\/", "/") + end;
                } else if (kind.equals(SHADER)) {
                    if (k.equals("pickedShaderPack")) part = k + ":" + end;
                    if (k.equals("shaders")) part = "shaders:off" + end;
                }
                result.append(part);
            }
            if (kind.equals(MOD)) {
                for (String id : remaining) {
                    if (result.length() > 0 && result.charAt(result.length()-1) != '\n') result.append(newline);
                    result.append("mod.").append(id).append(":false").append(newline);
                }
            }
            return result.toString();
        }
    }

    final List<Item> active = new ArrayList<>();
    final File home, own;
    final List<Config> changed = new ArrayList<>();
    boolean incomplete;

    RecoverySettings(File home, File own) {
        this.home = home;
        this.own = own;
        for (String kind : Arrays.asList(MOD, PACK, SHADER)) {
            try { scan(kind); } catch (Exception ex) { incomplete = true; }
        }
    }

    boolean sameSelection(RecoverySettings other) {
        if (incomplete != other.incomplete || active.size() != other.active.size()) return false;
        Set<Config> checked = new HashSet<>();
        for (int i = 0; i < active.size(); i++) {
            Item a = active.get(i), b = other.active.get(i);
            if (!a.kind.equals(b.kind) || !a.name.equals(b.name)) return false;
            if (checked.add(a.file) && !a.file.original.equals(b.file.original)) return false;
        }
        return true;
    }

    private void scan(String kind) throws Exception {
        Config f = new Config(home, kind.equals(MOD) ? "sunrise-mods.txt" :
            kind.equals(PACK) ? "options.txt" : "sunrise-graphics.txt", kind);
        Set<String> names = new LinkedHashSet<>(), off = new HashSet<>();
        String shader = "";
        for (String line : f.original.split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String k = line.substring(0, colon).trim(), v = line.substring(colon+1).trim();
            if (kind.equals(MOD) && k.startsWith("mod.")) {
                if ("true".equals(v)) names.add(k.substring(4));
                if ("false".equals(v)) off.add(k.substring(4));
            } else if (kind.equals(PACK) && k.equals("resourcePacks")) {
                names.clear();
                JSONArray packs = new JSONArray(v);
                for (int i=0; i<packs.length(); i++) {
                    String key = packs.getString(i);
                    if (key.startsWith("file/")) names.add(key.substring(5));
                }
            } else if (kind.equals(SHADER)) {
                if ("pickedShaderPack".equals(k) ||
                    ("shaders".equals(k) && shader.isEmpty() && !"off".equals(v))) shader = v;
            }
        }
        if (!shader.isEmpty()) names.add(shader);
        if (kind.equals(MOD)) {
            // Installed native builds may be on by default without a mod.<id>:true line.
            File dir = new File(own, "native-libs");
            if (new File(dir, "native-mods.json").isFile()) {
                try {
                    JSONObject build = new JSONObject(read(new File(dir, "build.json"), MAX));
                    if (ModPolicy.BUILD.equals(build.optString("build"))) {
                        JSONArray mods = build.getJSONArray("mods");
                        for (int i=0; i<mods.length(); i++) {
                            String id = mods.getJSONObject(i).getString("id");
                            if (id.matches("[a-z0-9_-]{1,128}") &&
                                new File(dir, "sunrise-native-mods/" + id + "/sunrise-mod.toml").isFile())
                                names.add(id);
                        }
                    }
                } catch (Exception ex) { incomplete = true; }
            }
            names.removeAll(off);
        }
        for (String n : names) {
            if (n.length() > 255 || n.isEmpty() || n.matches("(?s).*[\\p{Cc}\\p{Cf}/\\\\].*") ||
                (kind.equals(MOD) && !n.matches("[A-Za-z0-9_.-]{1,128}"))) {
                incomplete = true;
                continue;
            }
            active.add(new Item(kind, n, f));
        }
    }

    // A rotation or a killed dialog must not cause a second round of automatic edits.
    String resume(String key) throws Exception {
        File copy = new File(own, "recovery-last-backup.json");
        if (!copy.isFile()) return null;
        JSONObject doc = new JSONObject(read(copy, 12*1024*1024));
        if (!key.equals(doc.optString("session")) || !home.getCanonicalPath().equals(doc.optString("home"))) return null;
        JSONObject before = doc.getJSONObject("before"), after = doc.getJSONObject("after");
        boolean partial = false;
        for (String name : Arrays.asList("sunrise-mods.txt", "options.txt", "sunrise-graphics.txt")) {
            if (!before.has(name)) continue;
            String saved = before.getString(name), updated = after.getString(name);
            if (!updated.equals(read(new File(home,name), MAX)) || saved.equals(updated)) {
                partial = true;
                continue;
            }
            Config f = new Config(home, name, saved, updated);
            changed.add(f);
        }
        if (changed.isEmpty()) return null;
        return partial ? "上次恢复未全部完成，请检查已安装页面的开关。" :
               "上次恢复已停用以下项目\n" + doc.getString("selection");
    }

    void disable(String key, Collection<Item> selected) throws Exception {
        Map<Config,Set<String>> edits = new LinkedHashMap<>();
        for (Item item : selected) edits.computeIfAbsent(item.file, v -> new LinkedHashSet<>()).add(item.name);
        JSONObject before = new JSONObject(), after = new JSONObject();
        StringBuilder labels = new StringBuilder();
        for (Item item : selected) {
            if (labels.length() > 350) { labels.append("…"); break; }
            labels.append(item).append("\n");
        }
        for (Config f : edits.keySet()) {
            before.put(f.file.getName(), f.original);
            String next = f.edit(edits.get(f));
            if (next.equals(f.original)) throw new IOException("no change");
            after.put(f.file.getName(), next);
        }
        JSONObject backup = new JSONObject().put("home", home.getCanonicalPath())
            .put("session", key).put("selection", labels.toString().trim())
            .put("before", before).put("after", after);
        File copy = new File(own, "recovery-last-backup.json");
        String data = backup.toString();
        save(copy, data);
        if (!data.equals(read(copy, 12 * 1024 * 1024))) throw new IOException("backup");
        for (Config f : edits.keySet()) {
            String next = after.getString(f.file.getName());
            replace(f.file, f.original, next);
            f.written = next;
            changed.add(f);
        }
    }

    boolean undo() {
        for (Iterator<Config> it = changed.iterator(); it.hasNext();) {
            Config f = it.next();
            try { replace(f.file, f.written, f.original); it.remove(); }
            catch (Exception ignored) { /* Never overwrite newer player settings. */ }
        }
        return changed.isEmpty();
    }
}
