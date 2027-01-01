package io.github.juanluci.starling;

import android.app.*;
import android.content.Intent;
import android.os.Process;
import android.util.Log;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import static io.github.juanluci.starling.RecoverySettings.*;

/** Runs in :launcher before its normal startup decision, not on imports or requested restarts. */
public final class CrashRecovery {
    public interface Route { void finishRecovery(boolean toLauncher); }

    private static final String TAG = "StarlingRecovery";
    private static final String RUN = "recovery-run.json";
    private static final String SEEN = "recovery-handled";
    private static final String SESSION = "performance/current-session.json";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static java.lang.ref.WeakReference<Activity> pending = new java.lang.ref.WeakReference<>(null);

    private final Activity activity;
    private final File root, own;
    private RecoverySettings settings;
    private CrashEvidence evidence;
    private String message;
    private boolean busy;
    private boolean bound;

    private CrashRecovery(Activity a, File root) {
        this.activity = a;
        this.root = root;
        this.own = a.getFilesDir();
    }

    // The engine assigns current-session.json only for a game, not for the launcher UI.
    // Bind its later report to this process and instance before crossing into native code.
    public static void record(Activity a, File root) {
        try {
            JSONObject run = new JSONObject().put("pid", Process.myPid())
                    .put("time", System.currentTimeMillis()).put("home", instance(root).getCanonicalPath());
            save(new File(a.getFilesDir(), RUN), run.toString());
        } catch (Exception ex) { Log.w(TAG, "Cannot bind this launch to a profile"); }
    }

    public static void enter(Activity activity, File root) {
        Activity previous = pending.get();
        if (previous != null && !previous.isChangingConfigurations() && !previous.isDestroyed() &&
            !previous.isFinishing()) { activity.finish(); return; }
        pending = new java.lang.ref.WeakReference<>(activity);
        CrashRecovery task = new CrashRecovery(activity, root);
        IO.execute(() -> {
            try { task.inspect(); }
            catch (Exception ex) { Log.w(TAG, "Cannot read previous session", ex); }
            activity.runOnUiThread(() -> {
                if (pending.get() != activity) return;
                if (!task.alive()) return;
                if (task.message == null) task.proceed(false);
                else task.show();
            });
        });
    }

    private boolean alive() { return !activity.isDestroyed() && !activity.isFinishing(); }

    private boolean current() throws Exception {
        JSONObject state = new JSONObject(read(new File(own, SESSION), 131072));
        return !state.optBoolean("clean_exit", true) &&
            evidence.key.equals(state.optLong("start_ms") + "-" + state.optInt("pid")) &&
            instance(root).equals(settings.home) && !CrashEvidence.gameRunning(activity);
    }

    private void inspect() throws Exception {
        String raw = read(new File(own, SESSION), 131072);
        if (raw.isEmpty() || CrashEvidence.gameRunning(activity)) return;
        JSONObject session = new JSONObject(raw);
        if (session.optBoolean("clean_exit", true)) return;
        File home = instance(root);
        String recorded = read(new File(own, RUN), 8192);
        if (!recorded.isEmpty()) {
            JSONObject run = new JSONObject(recorded);
            long delay = session.optLong("start_ms") - run.optLong("time");
            bound = run.optInt("pid") == session.optInt("pid") && delay >= 0 && delay < 300000
                    && home.getCanonicalPath().equals(run.optString("home"));
            if (!bound) return;
        }
        if ((session.optLong("start_ms") + "-" + session.optInt("pid")).equals(read(new File(own, SEEN), 128))) return;
        evidence = CrashEvidence.load(activity, home, session, bound);
        if (evidence == null) return;
        settings = new RecoverySettings(home, own);
        Item target = bound && !settings.incomplete ? evidence.culprit(settings.active) : null;
        String intro = "上次中断阶段：" + evidence.stage() + "\n" + evidence.explanation();
        String resumed = settings.resume(evidence.key);
        if (resumed != null) {
            message = intro + "\n\n" + resumed;
            return;
        }
        if (target == null) {
            message = intro + "\n\n未自动停用任何项目。";
            if (!bound) message += "这是旧版启动记录，无法核实当时使用的实例。";
            if (settings.incomplete) message += "部分配置无法读取。";
            if (settings.active.isEmpty() && !settings.incomplete) message += "当前实例没有已启用的扩展。";
            return;
        }
        if (!current()) return;
        try {
            settings.disable(evidence.key, Collections.singleton(target));
            message = intro + "\n\n错误指向以下项目，已自动停用\n" + target;
        } catch (Exception ex) {
            message = intro + "\n\n疑似项目：" + target + "\n" + rollback();
        }
    }

    private String rollback() {
        return settings.undo() ? "未能停用，原配置已保留。请检查存储权限和剩余空间。"
                : "部分设置未能还原，请先在「已安装」中检查开关。";
    }

    private static String totals(List<Item> items) {
        int mods = 0, packs = 0, shaders = 0;
        for (Item item : items) {
            if (MOD.equals(item.kind)) mods++;
            else if (PACK.equals(item.kind)) packs++;
            else if (SHADER.equals(item.kind)) shaders++;
        }
        return "模组 " + mods + " · 资源包 " + packs + " · 光影 " + shaders;
    }

    // Keep all three original dialog actions. The bulk action has its own row
    // so it stays reachable on narrow landscape screens without opening a list.
    private Button bulkAction(AlertDialog.Builder dialog) {
        float scale = activity.getResources().getDisplayMetrics().density;
        int side = Math.round(20 * scale), vertical = Math.round(6 * scale);
        FrameLayout row = new FrameLayout(activity);
        row.setPadding(side, vertical, side, vertical);
        Button all = new Button(activity);
        all.setText(settings.incomplete ? "一键停用已识别项" : "一键全部停用");
        all.setTextSize(16);
        all.setTextColor(0xff201938);
        all.setMinHeight(Math.round(48 * scale));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(12 * scale);
        bg.setColor(0xffb39dff);
        all.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33201938), bg, null));
        row.addView(all, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        dialog.setView(row);
        return all;
    }

    private void show() {
        if (!alive()) return;
        boolean edited = !settings.changed.isEmpty();
        boolean offerAll = !edited && !settings.active.isEmpty();
        String note = edited ? "\n\n文件仍保留。请先备份原世界，避免缺少模组时保存世界。"
                : offerAll ? "\n\n当前实例 · " + totals(settings.active)
                    + "\n停用只改开关，可在此撤销。建议先用新世界试运行。"
                : "\n\n选择「进入启动器」会跳过本次自动进游戏。";
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(evidence.confirmed ? "上次游戏异常退出" : "上次游戏意外中断")
                .setMessage(message + note)
                .setCancelable(false)
                .setPositiveButton("进入启动器", (d, w) -> leave(false))
                .setNegativeButton("查看诊断", (d, w) -> leave(true));
        if (edited) dialog.setNeutralButton("撤销停用", (d, w) -> change(null, false));
        else if (offerAll) dialog.setNeutralButton("选择停用项", (d, w) -> choose());
        Button all = offerAll ? bulkAction(dialog) : null;
        AlertDialog box = dialog.create();
        if (all != null) all.setOnClickListener(v -> {
            if (busy || !alive() || !box.isShowing()) return;
            all.setEnabled(false);
            box.dismiss();
            change(new ArrayList<>(settings.active), true);
        });
        box.show();
    }

    private void choose() {
        List<Item> items = settings.active;
        String[] names = new String[items.size()];
        boolean[] checked = new boolean[names.length];
        for (int i=0; i<names.length; i++) names[i] = items.get(i).toString();
        AlertDialog box = new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("当前实例 · 勾选要停用的项目")
            .setMultiChoiceItems(names, checked, (d,i,on) -> checked[i] = on)
            .setNegativeButton("返回", (d,w) -> show())
            .setPositiveButton("停用所选", (d,w) -> {
                List<Item> selected = new ArrayList<>();
                for (int i=0; i<checked.length; i++) if (checked[i]) selected.add(items.get(i));
                if (selected.isEmpty()) show(); else change(selected, false);
            }).setOnCancelListener(d -> show()).create();
        box.show();
    }

    private void change(List<Item> items, boolean all) {
        if (busy) return;
        busy = true;
        IO.execute(() -> {
            try {
                if (!current()) message = "游戏或实例状态已变化，未继续修改配置。";
                else if (items == null) {
                    if (settings.undo()) {
                        settings = new RecoverySettings(settings.home, own);
                        message = "已撤销本次停用，原开关已恢复。";
                    } else message = "配置可能已被修改，未覆盖新设置。请检查「已安装」。";
                } else if (all) {
                    // Confirm the scope at click time; never silently include new additions.
                    RecoverySettings now = new RecoverySettings(settings.home, own);
                    if (!settings.sameSelection(now)) {
                        settings = now;
                        message = "启用项或配置已变化，未执行停用。请核对当前列表。";
                    } else {
                        settings.disable(evidence.key, items);
                        RecoverySettings after = new RecoverySettings(settings.home, own);
                        if (!after.active.isEmpty() || after.incomplete || settings.incomplete) {
                            message = "已写入以下停用设置，但无法确认所有项目均已关闭。\n"
                                    + totals(items) + "\n请先到「已安装」核对。";
                        } else {
                            message = "已停用当前实例的全部模组、资源包和光影。\n" + totals(items)
                                    + "\n点「进入启动器」，再点「开始游戏」。需要时可在「已安装」中逐项开启。";
                        }
                    }
                } else {
                    settings.disable(evidence.key, items);
                    StringBuilder m = new StringBuilder("已按你的选择停用 " + items.size() + " 项");
                    for (int i=0; i<Math.min(5,items.size()); i++) m.append("\n").append(items.get(i));
                    if (items.size() > 5) m.append("\n…");
                    message = m.toString();
                }
            } catch (Exception ex) { message = rollback(); }
            activity.runOnUiThread(() -> { busy = false; show(); });
        });
    }

    private void leave(boolean diagnostics) {
        if (busy) return;
        busy = true;
        IO.execute(() -> {
            try {
                // Use Starling's own one-shot route, including when launcher-play survived a crash.
                File open = new File(own, "launcher-open");
                if (!open.createNewFile() && !open.isFile()) throw new IOException("launcher-open");
                save(new File(own, SEEN), evidence.key);
            } catch (Exception ex) {
                activity.runOnUiThread(() -> {
                    busy = false;
                    message = "无法保存恢复状态，请释放存储空间后再试。";
                    if (alive()) show();
                });
                return;
            }
            activity.runOnUiThread(() -> {
                if (!alive()) return;
                if (diagnostics) {
                    try {
                        activity.startActivity(new Intent().setClassName(activity,
                            "io.github.juanluci.starling.DiagnosticsActivity")
                            .putExtra("io.github.juanluci.starling.INTERRUPTED_START", true));
                        activity.finish();
                        return;
                    } catch (RuntimeException ex) {
                        Toast.makeText(activity, "无法打开诊断，正在返回启动器", Toast.LENGTH_SHORT).show();
                    }
                }
                proceed(true);
            });
        });
    }

    private void proceed(boolean open) {
        ((Route)activity).finishRecovery(open);
    }
}
