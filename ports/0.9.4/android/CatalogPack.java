package io.github.juanluci.starling;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.*;

/** Only card captions and project details use these strings. Project objects remain owned by the catalog. */
public final class CatalogPack {
    private static final int PICK = 0x4c34;
    private static final int LIMIT = 2 * 1024 * 1024;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Activity> owner = new WeakReference<>(null);
    private static CatalogUpdate updates;
    private static volatile long lastFrame;
    private static volatile boolean showing;
    private static volatile CatalogPack active;
    private static WeakReference<TextView> chip = new WeakReference<>(null);
    private final Map<String, byte[][]> entries = new HashMap<>();
    private final Map<String, byte[][]> resources = new HashMap<>();
    private final int version;
    private final Map<String, byte[]> descriptions = new HashMap<>();

    private final Map<String, byte[]> resourceDescriptions = new HashMap<>();

    private String description() {
        return "翻译包 v" + version + "，含 " + entries.size() + " 个模组"
                + (descriptions.isEmpty() ? "" : "（含 " + descriptions.size() + " 份详情）")
                + (resources.isEmpty() ? "" : "、" + resources.size() + " 个资源包")
                + (resourceDescriptions.isEmpty() ? "" : "（含 " + resourceDescriptions.size() + " 份详情）");
    }

    static byte[] read(InputStream stream, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = stream.read(buf)) != -1) {
            if (bytes.size() + n > limit) throw new IOException("文件过大");
            bytes.write(buf, 0, n);
        }
        return bytes.toByteArray();
    }

    private static String field(JSONObject row, String key, int max) throws Exception {
        if (!row.has(key)) return "";
        if (!(row.get(key) instanceof String)) throw new IOException(key);
        String s = row.getString(key).trim();
        if (s.length() > max || s.matches("(?s).*[\\p{Cc}\\p{Cf}\\uFFFD].*"))
            throw new IOException(key);
        return s;
    }

    CatalogPack(byte[] zip) throws Exception {
        Map<String,byte[]> files = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                if (files.containsKey(name) || !(name.equals("manifest.json") || name.equals("mods.json")))
                    throw new IOException("文件结构错误");
                files.put(name, read(in, name.equals("manifest.json") ? 4096 : LIMIT));
            }
        }
        if (files.size() != 2) throw new IOException("缺少译表");
        JSONObject manifest = new JSONObject(new String(files.get("manifest.json"), StandardCharsets.UTF_8));
        version = CatalogUpdate.version(manifest.opt("version"));
        byte[] data = files.get("mods.json");
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
            hash.append(String.format(Locale.ROOT,"%02x",b & 255));
        if (!"starling-catalog-zh-v1".equals(manifest.getString("format")) ||
                version < 1 || !hash.toString().equals(manifest.getString("sha256")))
            throw new IOException("格式或校验失败");
        JSONArray rows = new JSONArray(new String(data, StandardCharsets.UTF_8));
        if (rows.length() != manifest.getInt("count") || rows.length() == 0 || rows.length() > 5000)
            throw new IOException("条目数错误");
        Set<String> projects = new HashSet<>();
        for (int i=0; i<rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String project = row.getString("id");
            String id = row.getString("mod");
            String title = field(row, "title", 100);
            String summary = field(row, "summary", 160);
            if (!project.matches("[a-zA-Z0-9]{8}") || !projects.add(project) ||
                    !id.matches("[a-z0-9_]{1,64}") ||
                    (title.isEmpty() && summary.isEmpty())) throw new IOException("条目错误");
            Object kind = row.opt("kind");
            // Details are optional for older ZIPs. Only line feeds are allowed
            // as controls. Limit individual bodies to the native scratch space.
            byte[] body = null;
            if (row.has("description")) {
                if (!(row.get("description") instanceof String)) throw new IOException("正文格式错误");
                String detail = row.getString("description").replace("\r\n","\n").trim();
                if (detail.isEmpty() || detail.indexOf('\uFFFD') >= 0)
                    throw new IOException("正文无效");
                for (int k = 0; k < detail.length();) {
                    int cp = detail.codePointAt(k);
                    k += Character.charCount(cp);
                    if ((cp != '\n' && Character.isISOControl(cp)) ||
                            Character.getType(cp) == Character.FORMAT ||
                            Character.getType(cp) == Character.SURROGATE)
                        throw new IOException("正文含控制字符");
                }
                body = detail.getBytes(StandardCharsets.UTF_8);
                if (body.length > 24576) throw new IOException("正文过长");
            }
            if ("resourcepack".equals(kind)) {
                if (body != null) resourceDescriptions.put(project, body);
                resources.put(project, new byte[][] {
                    title.getBytes(StandardCharsets.UTF_8), summary.getBytes(StandardCharsets.UTF_8)
                });
                continue;
            }
            if (kind != null && !"mod".equals(kind)) throw new IOException("未知项目类型");
            // Match Starling 0.9.3 from_v2: the first project owns a shared slot.
            if (entries.containsKey(id)) continue;
            if (body != null) descriptions.put(id,body);
            entries.put(id, new byte[][] {
                title.getBytes(StandardCharsets.UTF_8), summary.getBytes(StandardCharsets.UTF_8),
                (title.isEmpty() ? "" : title + " · 原生模组").getBytes(StandardCharsets.UTF_8)
            });
        }
    }

    private static AtomicFile storage(Activity a) {
        return new AtomicFile(new File(a.getFilesDir(), "catalog-zh.zip"));
    }

    public static void bind(Activity a) {
        updates = new CatalogUpdate();
        owner = new WeakReference<>(a);
        showing = false;
        lastFrame = 0;
        IO.execute(() -> {
            try (InputStream in = storage(a).openRead()) {
                active = new CatalogPack(read(in, LIMIT));
            } catch (FileNotFoundException missing) {
                active = null;
            } catch (Exception ex) {
                Log.w("CatalogZH", "Could not read catalog pack", ex);
            }
        });
    }

    // Called synchronously by the two UI renderers. No disk access on this path.
    static String modTitle(String id, String fallback) {
        CatalogPack pack = active;
        byte[][] row = pack == null ? null : pack.entries.get(id);
        return row == null || row[0].length == 0 ? fallback : new String(row[0], StandardCharsets.UTF_8);
    }

    static byte[] lookup(String id, int field) {
        CatalogPack pack = active;
        // Detail lookups do not signal a visible list or open the import button.
        if (field == 8) return pack == null ? null : pack.resourceDescriptions.get(id);
        if (field == 6) {
            byte[][] row = pack == null ? null : pack.resources.get(id);
            return row == null || row[0].length == 0 ? null : row[0];
        }
        if (field == 7) return pack == null ? null : pack.descriptions.get(id);
        // Fields 4/5 are Modrinth titles and summaries. The two catalogs
        // have separate lookup maps even when the ID strings happen to match.
        boolean resource = field == 4 || field == 5;
        byte[][] row = pack == null ? null : (resource ? pack.resources : pack.entries).get(id);
        if (field == 3 || field == 4 || (field == 0 && row != null)) {
            lastFrame = SystemClock.uptimeMillis();
            if (!showing) {
                showing = true;
                UI.post(CatalogPack::showButton);
            }
        }
        int column = resource ? field - 4 : field;
        return row == null || column < 0 || column >= row.length ? null : row[column];
    }

    private static void showButton() {
        Activity a = owner.get();
        if (a == null || a.isDestroyed() || a.isFinishing()) {
            showing = false;
            return;
        }
        ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null || root.getHeight() == 0) {
            showing = false;
            return;
        }
        float unit = Math.min(root.getWidth()/850f, root.getHeight()/490f);
        TextView view = new TextView(a);
        view.setText("导入翻译包");
        view.setTextColor(Color.rgb(222,214,255));
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 13 * unit);
        view.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(52,44,77));
        bg.setCornerRadius(13 * unit);
        view.setBackground(bg);
        view.setOnClickListener(v -> menu(a));
        // NativeActivity draws directly into the window surface. A non-focusable
        // popup keeps the button above it and passes all other touches through.
        PopupWindow popup = new PopupWindow(view, Math.round(108*unit), Math.round(30*unit), false);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        try {
            popup.showAtLocation(root, Gravity.TOP | Gravity.RIGHT, Math.round(22*unit), Math.round(60*unit));
        } catch (android.view.WindowManager.BadTokenException stale) {
            showing = false;
            return;
        }
        chip = new WeakReference<>(view);
        UI.postDelayed(new Runnable() {
            public void run() {
                if (chip.get() == view && owner.get() == a && !a.isDestroyed() && !a.isFinishing() &&
                        SystemClock.uptimeMillis() - lastFrame < 380) {
                    CatalogPack pack = active;
                    if (pack != null) updates.onCatalog(a, pack.version);
                    UI.postDelayed(this, 180);
                } else {
                    if (popup.isShowing()) popup.dismiss();
                    if (chip.get() == view) showing = false;
                }
            }
        }, 400);
    }

    private static void menu(Activity a) {
        CatalogPack pack = active;
        AlertDialog.Builder dialog = new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("模组与资源包列表翻译")
            .setMessage(pack == null ? "选择 Starling 列表中文翻译包（ZIP），无需解压。"
                : "已启用" + pack.description() + "。")
            .setPositiveButton("选择 ZIP", (d,w) -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try { a.startActivityForResult(intent, PICK); }
                catch (RuntimeException ex) { toast("无法打开系统文件选择器"); }
            }).setNegativeButton("取消",null);
        if (pack != null) dialog.setNeutralButton("恢复原文", (d,w) -> IO.execute(() -> {
            storage(a).delete();
            active = null;
            toast("已恢复原文");
        }));
        dialog.show();
    }

    private static void toast(String message) {
        UI.post(() -> {
            Activity a = owner.get();
            if (a != null && !a.isDestroyed())
                Toast.makeText(a,message,Toast.LENGTH_LONG).show();
        });
    }

    public static boolean result(Activity a, int request, int result, Intent intent) {
        if (request != PICK) return false;
        Uri uri = intent == null ? null : intent.getData();
        if (result != Activity.RESULT_OK || uri == null) return true;
        IO.execute(() -> {
            try {
                byte[] bytes;
                try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                    bytes = read(in, LIMIT);
                }
                CatalogPack pack = new CatalogPack(bytes);
                AtomicFile file = storage(a);
                FileOutputStream stream = file.startWrite();
                try {
                    stream.write(bytes);
                    file.finishWrite(stream);
                } catch (Exception ex) {
                    file.failWrite(stream);
                    throw ex;
                }
                active = pack;
                toast("已导入" + pack.description());
            } catch (Exception ex) {
                Log.w("CatalogZH","Import failed",ex);
                toast("导入失败，请选择有效的 Starling 模组与资源包列表翻译包");
            }
        });
        return true;
    }
}
