package io.github.juanluci.starling;

import android.content.Context;
import android.os.FileObserver;
import android.util.Log;
import java.io.File;

/**
 * Additional check during a fresh preparation. The kit already populates both sets.
 * Recheck after the exporter writes its stamp, while the original sound copy runs.
 */
public final class ControlPreparation {
  private static FileObserver observer;
  private ControlPreparation() {}

  public static synchronized void observe(Context activity, String reason, boolean on) {
    if (!"prepare".equals(reason))
      return;
    try {
      if (observer != null) {
        observer.stopWatching();
        observer = null;
      }
      if (!on)
        return;
      Context context = activity.getApplicationContext();
      File stage = new File(
          context.getFilesDir().getCanonicalFile(), "preparer/kit/" + ControlTextures.STAGE);
      if (!stage.equals(stage.getCanonicalFile()) || (!stage.isDirectory() && !stage.mkdirs()))
        return;
      observer =
          new FileObserver(stage.getPath(), FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
            @Override
            public void onEvent(int mask, String path) {
              if (!"sunrise-prepare.json".equals(path))
                return;
              // Do not block Android's shared observer thread or retain the Activity.
              try {
                new Thread(() -> {
                  try {
                    if (new File(stage, "sunrise-prepare.json").isFile())
                      ControlTextures.restoreAt(context, stage);
                  } catch (Exception e) {
                    Log.w(ControlTextures.TAG, "Staging directory no longer available", e);
                  }
                }, "StarlingControlCheck").start();
              } catch (RuntimeException e) {
                Log.w(ControlTextures.TAG, "Cannot start extra control check", e);
              }
            }
          };
      observer.startWatching();
    } catch (Exception e) {
      Log.w(ControlTextures.TAG, "Using the bundled preparation kit only", e);
    }
  }
}
