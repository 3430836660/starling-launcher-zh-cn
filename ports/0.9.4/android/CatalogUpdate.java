package io.github.juanluci.starling;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** One session per activity. The worker never retains an Activity or a selected pack. */
final class CatalogUpdate {
    private static final String BASE = "https://tailamods.cn/starling/";
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static final int MAX_BYTES = 16384;

    static final class Release {
        final int version;
        final String note;
        Release(int version, String note) {
            this.version = version;
            this.note = note;
        }

        String downloadUrl() {
            return UpdateChecker.DEFAULT_URL;
        }

        boolean shouldPrompt(int local, int shown) {
            return local > 0 && local < version && shown < version;
        }
    }

    static int version(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) return 0;
        long n = ((Number) value).longValue();
        return n > 0 && n <= Integer.MAX_VALUE ? (int) n : 0;
    }

    static Release parse(InputStream input) throws Exception {
        byte[] bytes = CatalogPack.read(input, MAX_BYTES);
        JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        int code = version(json.opt("versionCode"));
        if (code == 0 || !"starling-catalog-zh-v1".equals(json.opt("format"))) return null;
        Object note = json.opt("note");
        if (note != null && (!(note instanceof String) || ((String) note).length() > 600))
            return null;
        return new Release(code, note == null ? "" : ((String) note).trim());
    }

    private static Release fetch() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + "catalog-version.json").openConnection();
        try {
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            if (conn.getResponseCode() != 200 || conn.getContentLengthLong() > MAX_BYTES)
                return null;
            try (InputStream in = conn.getInputStream()) {
                return parse(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    private volatile Release latest;
    private volatile long nextCheck;
    private int shown;

    // Called on the UI thread only while the catalog button is visible. Re-read
    // the installed version here so a late response cannot override a new import.
    void onCatalog(Activity activity, int local) {
        if (local <= 0 || !activity.hasWindowFocus()) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextCheck) {
            nextCheck = Long.MAX_VALUE;
            latest = null;
            NETWORK.execute(() -> {
                Release found = null;
                try {
                    found = fetch();
                } catch (Exception ignored) {
                    Log.d("CatalogZH", "Catalog update check unavailable");
                } finally {
                    latest = found;
                    nextCheck = SystemClock.elapsedRealtime() + (found == null ? 60000L : 600000L);
                }
            });
            return;
        }
        Release release = latest;
        if (release == null || !release.shouldPrompt(local, shown)) return;
        String message = "当前翻译包 v" + local + "，最新版本 v" + release.version;
        if (!release.note.isEmpty()) message += "\n\n" + release.note;
        message += "\n\n请前往 QQ 频道下载新版翻译包，再回到模组或资源包页点「导入翻译包」，选择下载的 ZIP 文件，无需解压。";
        try {
            new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("模组与资源包翻译包有更新")
                .setMessage(message)
                .setPositiveButton("前往 QQ 频道", (dialog, which) -> {
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl())));
                    } catch (RuntimeException unavailable) {
                        Toast.makeText(activity, "无法打开 QQ 频道，请检查 QQ 或浏览器", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("暂不更新", null)
                .show();
            shown = release.version;
        } catch (android.view.WindowManager.BadTokenException stale) {
            // The activity closed while rendering the catalog.
        }
    }
}
