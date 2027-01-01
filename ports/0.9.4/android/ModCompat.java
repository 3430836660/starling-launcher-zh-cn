package io.github.juanluci.starling;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Called on the catalog and compile workers. Never block Android's UI thread. */
public final class ModCompat {
  private static final String TAG = "StarlingMods";
  private static volatile WeakReference<Activity> current = new WeakReference<>(null);
  private static volatile ModPolicy cached;

  public static byte[] catalog(String id, int field) {
    return CatalogPack.lookup(id, field);
  }

  public static void bind(Activity activity) {
    CatalogPack.bind(activity);
    current = new WeakReference<>(activity);
  }

  private static boolean open(Activity a) {
    return a != null && current.get() == a && !a.isFinishing() && !a.isDestroyed();
  }

  // The store lookup and the version callback run synchronously on one native
  // worker. Its Android thread ID survives JNI detach/reattach between calls.
  private static final java.util.concurrent.ConcurrentMap<Integer, Prompt> lookups =
      new java.util.concurrent.ConcurrentHashMap<>();
  private static final android.os.Handler UI = new android.os.Handler(Looper.getMainLooper());

  private static final class Prompt {
    final CountDownLatch done = new CountDownLatch(1);
    final WeakReference<Activity> owner;
    volatile int answer = -1;
    ModVersionDialog dialog; // UI thread only

    Prompt(Activity a) { owner = new WeakReference<>(a); }

    synchronized void finish(int value) {
      if (done.getCount() == 0) return;
      answer = open(owner.get()) ? value : -1;
      done.countDown();
    }

    void close() {
      finish(-1);
      UI.post(() -> {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        dialog = null;
      });
    }

    void show(String name, ArrayList<ModPolicy.Choice> choices, String error) {
      Activity a = owner.get();
      if (!open(a) || done.getCount() == 0) {
        finish(-1);
        return;
      }
      try {
        if (dialog == null) dialog = new ModVersionDialog(a, name, this::finish);
        if (error != null) dialog.unavailable(error);
        else if (choices != null) dialog.choices(name, choices);
        else dialog.loading();
        if (!dialog.isShowing()) dialog.show();
      } catch (RuntimeException ex) {
        Log.w(TAG, "Cannot open version picker", ex);
        finish(-2);
      }
    }
  }

  private static String projectName(String payload) {
    int end = payload.indexOf('\n');
    String header = end < 0 ? payload : payload.substring(0, end);
    int space = header.indexOf(' ');
    if (space < 1) return header.isEmpty() ? "Starling 0.9.4" : header;
    return CatalogPack.modTitle(header.substring(0, space), header.substring(space + 1));
  }

  private static ModPolicy policy(Activity a) {
    ModPolicy policy = cached;
    if (policy == null) {
      try (InputStreamReader input = new InputStreamReader(
               a.getAssets().open("mod-builds.txt"), StandardCharsets.US_ASCII)) {
        cached = policy = new ModPolicy(input);
      } catch (java.io.IOException e) {
        // An optional local record must never bypass explicit selection.
        Log.w(TAG, "Using live compatibility data only", e);
        policy = new ModPolicy();
      }
    }
    return policy;
  }

  // Only explicit acceptance returns a nonnegative registry row. Both -1
  // (cancelled) and -2 (bridge/data error) stop the native installer.
  public static int dispatch(String payload, int event) {
    Activity a = current.get();
    if (event == 1 || event == 2) {
      if (open(a) && Looper.myLooper() != Looper.getMainLooper()) {
        try {
          report(a, payload, event == 1);
        } catch (Exception e) {
          Log.w(TAG, "Build report unavailable", e);
        }
      }
      return -2;
    }
    int tid = android.os.Process.myTid();
    Prompt prior = lookups.remove(tid);
    if (!open(a) || Looper.myLooper() == Looper.getMainLooper()
        || (prior != null && prior.owner.get() != a)) {
      if (prior != null) prior.close();
      return -2;
    }
    String name = projectName(payload);
    if (event == 5) {
      if (prior != null) prior.close();
      Prompt loading = new Prompt(a);
      lookups.put(tid, loading);
      UI.post(() -> loading.show(name, null, null));
      return -1;
    }
    if (event == 6) {
      if (prior != null) prior.close();
      return -2;
    }
    Prompt prompt = prior != null ? prior : new Prompt(a);
    try {
      if (prompt.done.getCount() == 0) return prompt.answer;
      if (event == 4) {
        UI.post(() -> prompt.show(name, null, "当前游戏没有可下载的版本，请尝试其他模组。"));
      } else if (event == 0 || event == 3) {
        ArrayList<ModPolicy.Choice> choices = policy(a).candidates(payload, event == 3);
        if (choices.isEmpty()) return -2;
        UI.post(() -> prompt.show(name, choices, null));
      } else {
        return -2;
      }
      for (int i = 0; i < 120 && open(a); i++) {
        if (prompt.done.await(1, TimeUnit.SECONDS)) return prompt.answer;
      }
      return -1;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return -1;
    } catch (Exception e) {
      Log.w(TAG, "Version selection unavailable", e);
      return -2;
    } finally {
      prompt.close();
    }
  }

  private static JSONObject read(File file) throws Exception {
    if (file.length() > 1024 * 1024) throw new IllegalArgumentException("Large build record");
    try (FileInputStream in = new FileInputStream(file)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] block = new byte[8192];
      int n;
      while ((n = in.read(block)) != -1) {
        if (out.size() + n > 1024 * 1024) throw new IllegalArgumentException("Large build record");
        out.write(block, 0, n);
      }
      return new JSONObject(out.toString("UTF-8"));
    }
  }

  private static void report(Activity a, String payload, boolean published) throws Exception {
    Set<String> wanted = new LinkedHashSet<>(Arrays.asList(payload.split("\n")));
    Set<String> ready = new LinkedHashSet<>();
    if (published) {
      File dir = new File(a.getFilesDir(), "native-libs");
      JSONObject build = read(new File(dir, "build.json"));
      if (!ModPolicy.BUILD.equals(build.getString("build"))) return;
      JSONArray libraries = read(new File(dir, "native-mods.json")).getJSONArray("libraries");
      if (libraries.length() == 0) return;
      for (int i = 0; i < libraries.length(); i++) {
        String name = libraries.getJSONObject(i).getString("file");
        if (!name.matches("lib[A-Za-z0-9_.-]+\\.so") || new File(dir, name).length() == 0)
          return;
      }
      JSONArray mods = build.getJSONArray("mods");
      for (int i = 0; i < mods.length(); i++) {
        String id = mods.getJSONObject(i).getString("id");
        if (wanted.contains(id) &&
            new File(dir, "sunrise-native-mods/" + id + "/sunrise-mod.toml").isFile())
          ready.add(id);
      }
    }
    String message = ModPolicy.report(wanted, ready, published);
    String title = !published ? "原生模组编译未完成"
        : ready.size() == wanted.size() ? "原生模组已就绪" : "部分模组未就绪";
    a.runOnUiThread(() -> {
      if (!open(a)) return;
      try {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message)
            .setPositiveButton("查看启动器提示", null).show();
      } catch (RuntimeException e) {
        Log.w(TAG, "Result window closed", e);
      }
    });
  }
}
