package io.github.juanluci.starling;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * 启动时检测汉化新版本。所有异常都静默吞掉，绝不影响启动器正常运行。
 */
public final class UpdateChecker {
  private static final String TAG = "StarlingZHUpdate";

  /** 当前内置汉化版本码（每次发布递增） */
  public static final int LOCAL_VERSION = 35;
  /** 版本信息 JSON 的正式地址 */
  public static final String VERSION_URL = "https://tailamods.cn/starling/version.json";
  /** 兜底跳转链接（version.json 里没带 url 时使用） */
  public static final String DEFAULT_URL = "https://pd.qq.com/s/ggff4k4xun?b=9";

  private UpdateChecker() {}

  public static void check(final Activity activity) {
    // 每次进入启动器都会检测并弹窗（不再做进程内去重，也不做 30 分钟缓存）
    new Thread(new Runnable() {
      @Override
      public void run() {
        HttpURLConnection conn = null;
        try {
          conn = (HttpURLConnection) new URL(VERSION_URL).openConnection();
          conn.setConnectTimeout(5000);
          conn.setReadTimeout(5000);
          conn.setRequestMethod("GET");
          conn.setDoInput(true);
          if (conn.getResponseCode() != HttpURLConnection.HTTP_OK)
            return;

          InputStream in = conn.getInputStream();
          BufferedReader reader =
              new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
          StringBuilder sb = new StringBuilder();
          String line;
          while ((line = reader.readLine()) != null) sb.append(line);
          reader.close();
          in.close();

          JSONObject obj = new JSONObject(sb.toString());
          final int remote = obj.optInt("versionCode", 0);
          if (remote <= LOCAL_VERSION)
            return;
          final String note = obj.optString("note", "发布了一个新汉化版本");
          final String url = obj.optString("url", DEFAULT_URL);

          activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
              showDialog(activity, remote, note, url);
            }
          });
        } catch (Throwable t) {
          // 网络不可用 / JSON 解析失败：静默跳过，绝不影响启动
          Log.w(TAG, "update check skipped: " + t);
        } finally {
          if (conn != null)
            conn.disconnect();
        }
      }
    }, "starling-zh-update").start();
  }

  private static void showDialog(
      final Activity activity, final int remote, final String note, final String url) {
    if (activity == null || activity.isFinishing())
      return;
    try {
      String msg = "当前汉化 v" + LOCAL_VERSION + "，最新汉化 v" + remote + "\n\n" + note;
      new AlertDialog.Builder(activity, 0x10302d1)
          .setTitle("发现新汉化版本")
          .setMessage(msg)
          .setCancelable(true)
          .setPositiveButton("点击前往qq频道更新",
              new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                  try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(intent);
                  } catch (Throwable t) {
                    Log.w(TAG, "open link failed: " + t);
                  }
                }
              })
          .setNegativeButton("暂不更新",
              new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                  dialog.dismiss(); // 仅关闭本次弹窗，下次进入启动器仍会提示
                }
              })
          .show();
    } catch (Throwable t) {
      Log.w(TAG, "show dialog failed: " + t);
    }
  }
}
