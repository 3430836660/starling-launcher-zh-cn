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

  private static final class Prompt {
    final CountDownLatch done = new CountDownLatch(1);
    volatile int answer = -1;
    AlertDialog dialog;

    void finish(int value) {
      if (done.getCount() == 0) return;
      answer = value;
      done.countDown();
    }

    void show(Activity a, String title, ArrayList<ModPolicy.Choice> choices) {
      if (!open(a) || done.getCount() == 0) {
        finish(-1);
        return;
      }
      try {
        ModPolicy.Choice best = choices.get(0);
        String[] labels = new String[choices.size()];
        for (int i = 0; i < labels.length; i++) {
          ModPolicy.Choice item = choices.get(i);
          String prefix = i == 0 && item.status >= ModPolicy.PREVIOUS
              ? (item.index > 0 ? "推荐旧版  " : "推荐  ") : "";
          labels[i] = prefix + item.version + "  ·  " + item.label();
        }
        String heading = best.status >= ModPolicy.PREVIOUS ? "选择下载版本" : "暂无已确认的兼容版本";
        dialog = new AlertDialog.Builder(a)
            .setTitle(heading + " · " + title)
            .setItems(labels, (d, i) -> confirm(a, choices.get(i)))
            .setNegativeButton("取消", (d, i) -> finish(-1))
            .setOnCancelListener(d -> finish(-1)).show();
      } catch (RuntimeException e) {
        Log.w(TAG, "Cannot open version picker", e);
        finish(-1);
      }
    }

    void confirm(Activity a, ModPolicy.Choice choice) {
      if (!open(a) || done.getCount() == 0) {
        finish(-1);
        return;
      }
      if (choice.status == ModPolicy.LIVE) {
        finish(choice.index);
        return;
      }
      String why = choice.status == ModPolicy.FAILED
          ? "此文件在 Starling 0.9.3 上有编译失败记录，建议取消或改选其他版本。"
          : "暂时无法确认此文件能在 Starling 0.9.3 上使用。下载后可能仍需编译，也可能编译失败。";
      try {
        dialog = new AlertDialog.Builder(a)
            .setTitle(choice.version + " · " + choice.label())
            .setMessage(why + "\n\n更新已有模组前请先备份存档。")
            .setPositiveButton("仍要下载", (d, i) -> finish(choice.index))
            .setNegativeButton("取消", (d, i) -> finish(-1))
            .setOnCancelListener(d -> finish(-1)).show();
      } catch (RuntimeException e) {
        finish(-1);
      }
    }
  }

  // JNI contract: eligible row number, -1 cancels; -2 preserves upstream selection on bridge errors.
  public static int dispatch(String payload, int event) {
    Activity a = current.get();
    if (!open(a) || Looper.myLooper() == Looper.getMainLooper()) return -2;
    try {
      if (event != 0) {
        report(a, payload, event == 1);
        return -2;
      }
      ModPolicy policy = cached;
      if (policy == null) {
        try (InputStreamReader input = new InputStreamReader(
                 a.getAssets().open("mod-builds.txt"), StandardCharsets.US_ASCII)) {
          cached = policy = new ModPolicy(input);
        }
      }
      ArrayList<ModPolicy.Choice> choices = policy.candidates(payload);
      if (choices.isEmpty()) return -2;
      if (choices.size() == 1 && choices.get(0).status == ModPolicy.LIVE) return 0;
      String title = payload.substring(0, payload.indexOf('\n'));
      Prompt prompt = new Prompt();
      a.runOnUiThread(() -> prompt.show(a, title, choices));
      try {
        for (int i = 0; i < 120 && open(a); i++) {
          if (prompt.done.await(1, TimeUnit.SECONDS)) return prompt.answer;
        }
      } finally {
        prompt.done.countDown();
        a.runOnUiThread(() -> {
          if (prompt.dialog != null && prompt.dialog.isShowing()) prompt.dialog.dismiss();
        });
      }
      return -1;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return -1;
    } catch (Exception e) {
      Log.w(TAG, "Compatibility advice unavailable", e);
      return -2;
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
