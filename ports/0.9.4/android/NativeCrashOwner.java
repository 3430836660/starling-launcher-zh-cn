package io.github.juanluci.starling;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.*;
import static io.github.juanluci.starling.RecoverySettings.read;

/**
 * Same tombstone fields as upstream native_tombstone.rs.
 * Read only the faulting thread's first frame. A mod appearing further down
 * the stack, in the loaded image list, or in another thread is not evidence.
 */
final class NativeCrashOwner {
    private static long integer(ByteBuffer b) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int octet = b.get() & 255;
            value |= (long)(octet & 127) << shift;
            if (octet < 128) return value;
        }
        throw new IOException("bad varint");
    }

    private static final class Fields {
        final ByteBuffer input;
        int field, count;
        long value;
        ByteBuffer payload;
        Fields(ByteBuffer input) { this.input = input; }
        boolean next() throws IOException {
            if (!input.hasRemaining() || ++count > 10000) return false;
            long key = integer(input);
            field = (int)(key >>> 3);
            if (field <= 0) throw new IOException("field");
            value = 0;
            payload = null;
            switch ((int)(key & 7)) {
                case 0: value = integer(input); break;
                case 1: input.position(input.position()+8); break;
                case 2:
                    long size = integer(input);
                    if (size < 0 || size > input.remaining()) throw new IOException("size");
                    payload = input.slice();
                    payload.limit((int)size);
                    input.position(input.position()+(int)size);
                    break;
                case 5: input.position(input.position()+4); break;
                default: throw new IOException("wire");
            }
            return true;
        }
    }

    static String find(InputStream in, File own, long start) throws Exception {
        if (in == null) return "";
        byte[] data = new byte[1024*1024];
        int end = 0;
        while (end < data.length) {
            int n = in.read(data, end, data.length-end);
            if (n <= 0) break;
            end += n;
        }
        Fields root = new Fields(ByteBuffer.wrap(data,0,end));
        long tid = 0;
        while (root.next()) {
            if (root.field == 6) tid = root.value;
            if (root.field != 16 || tid == 0 || root.payload == null) continue;
            Fields entry = new Fields(root.payload);
            long id = 0;
            ByteBuffer thread = null;
            while (entry.next()) {
                if (entry.field == 1) id = entry.value;
                if (entry.field == 2) thread = entry.payload;
            }
            if (id != tid || thread == null) continue;
            Fields frames = new Fields(thread);
            while (frames.next()) {
                if (frames.field != 4 || frames.payload == null) continue;
                Fields pc = new Fields(frames.payload);
                while (pc.next()) {
                    if (pc.field != 6 || pc.payload == null || pc.payload.remaining() > 1024) continue;
                    String path = StandardCharsets.UTF_8.newDecoder().decode(pc.payload).toString();
                    File dir = new File(own, "native-libs");
                    File index = new File(dir, "native-mods.json");
                    if (index.lastModified() > start) return "";
                    JSONArray libs = new JSONObject(read(index, 524288)).getJSONArray("libraries");
                    String match = "";
                    for (int i=0; i<libs.length(); i++) {
                        JSONObject row = libs.getJSONObject(i);
                        String name = row.getString("file");
                        if (!name.matches("lib[A-Za-z0-9_.-]+\\.so")) continue;
                        File library = new File(dir, name);
                        if (!path.equals(library.getPath()) && !path.equals(library.getCanonicalPath())) continue;
                        if (!match.isEmpty() || !library.isFile() || library.lastModified() > start) return "";
                        match = row.getString("mod");
                    }
                    return match.matches("[a-z0-9_-]{1,128}") ? match : "";
                }
                return "";
            }
            return "";
        }
        return "";
    }
}
