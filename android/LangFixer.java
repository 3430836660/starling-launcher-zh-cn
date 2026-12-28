package io.github.juanluci.starling;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次性迁移：把已有 options.txt 里的 lang:en_us 改成 lang:zh_cn。
 *
 * 背景：0.9.3 把 lowbudget 里的 zh_cn.json 删了、默认语言写成 en_us。
 * so 里的默认值虽已改成 zh_cn，但只对"全新生成"的 options.txt 生效；
 * 老用户手机上已存在的 options.txt 写着 lang:en_us，覆盖安装不会重写，
 * 于是进游戏还是英文。这里在启动时主动改一次。
 *
 * 只执行一次（SharedPreferences 标记），绝不覆盖玩家之后手动选的语言。
 * 所有异常静默吞掉，绝不影响启动器运行。
 */
public final class LangFixer {
  private static final String TAG = "StarlingZHLang";
  private static final String PREF = "starling_zh_langfix";
  private static final String KEY_DONE = "done_v1";

  private LangFixer() {}

  public static void check(Context context) {
    try {
      SharedPreferences sp = context.getSharedPreferences(PREF, 0);
      if (sp.getBoolean(KEY_DONE, false))
        return;

      List<File> bases = new ArrayList<File>();

      // 共享存储目录 /sdcard/Starling（需"所有文件访问权限"）
      try {
        boolean allowed = Build.VERSION.SDK_INT >= 30
            ? Environment.isExternalStorageManager()
            : context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        if (allowed) {
          bases.add(new File(Environment.getExternalStorageDirectory(), "Starling"));
        }
      } catch (Throwable ignored) {
        // 没有权限就跳过共享目录
      }

      // app 私有 files 目录（无"所有文件访问权限"时游戏用它）
      try {
        bases.add(context.getFilesDir());
      } catch (Throwable ignored) {
        // ignore
      }

      for (File base : bases) {
        fixIn(base);
        if (base == null)
          continue;
        File profiles = new File(base, "profiles");
        File[] ps = profiles.listFiles();
        if (ps != null) {
          for (File p : ps) {
            if (p.isDirectory())
              fixIn(p);
          }
        }
      }

      sp.edit().putBoolean(KEY_DONE, true).apply();
    } catch (Throwable t) {
      Log.w(TAG, "langfix skipped: " + t);
    }
  }

  private static void fixIn(File dir) {
    try {
      if (dir == null)
        return;
      File opts = new File(dir, "options.txt");
      if (!opts.exists() || !opts.isFile())
        return;
      byte[] raw = readAll(opts);
      Charset utf8 = Charset.forName("UTF-8");
      String text = new String(raw, utf8);
      if (!text.contains("lang:en_us"))
        return;
      String patched = text.replace("lang:en_us", "lang:zh_cn");
      writeAll(opts, patched.getBytes(utf8));
      Log.i(TAG, "lang fixed: " + opts.getPath());
    } catch (Throwable ignored) {
      // 单个文件失败不影响其它
    }
  }

  private static byte[] readAll(File f) throws Exception {
    FileInputStream in = new FileInputStream(f);
    try {
      long len = f.length();
      byte[] b = new byte[(int) len];
      int off = 0, n;
      while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
      return b;
    } finally {
      in.close();
    }
  }

  private static void writeAll(File f, byte[] b) throws Exception {
    FileOutputStream out = new FileOutputStream(f, false);
    try {
      out.write(b);
    } finally {
      out.close();
    }
  }
}
