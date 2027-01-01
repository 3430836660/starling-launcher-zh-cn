package io.github.juanluci.starling;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;
import static io.github.juanluci.starling.RecoverySettings.*;

/** Only the failed session's fatal section is evidence. Never inspect chat or loaded-pack lists. */
final class CrashEvidence {
    private static final Pattern OWNER = Pattern.compile(
        "(?im)^in native mod ([a-z0-9_.-]+), hook [^\\n]+|^in converted package ([a-z0-9_.:-]+), export ");
    private static final Pattern ERROR = Pattern.compile(
        "(?i)panicked|failed|could not load|crashed|error loading|unreadable library|trap:");
    private static final Pattern MOD_ERROR = Pattern.compile(
        "(?im)^(?:sunrise: )?(?:(?:failed to (?:load|initialize|start)|error loading) (?:native )?mod " +
        "|(?:native )?mod )[\u0060'\"]?([a-z0-9_.-]+)[\u0060'\"]?(?=[:, ]|$)");
    final String key, phase, fatal;
    final boolean confirmed;
    final int reason;

    private CrashEvidence(String key, String phase, String fatal, boolean confirmed, int reason) {
        this.key = key;
        this.phase = phase;
        this.fatal = fatal;
        this.confirmed = confirmed;
        this.reason = reason;
    }

    private static class Exits {
        static int reason(Context ctx, int pid, long start, String[] owner) {
            ActivityManager am = ctx.getSystemService(ActivityManager.class);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(ctx.getPackageName(), pid, 5)) {
                if (e.getPid() == pid && e.getTimestamp() >= start &&
                    ctx.getPackageName().equals(e.getProcessName())) {
                    if (e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE && Build.VERSION.SDK_INT >= 31) {
                        try (InputStream stream = e.getTraceInputStream()) {
                            owner[0] = NativeCrashOwner.find(stream, ctx.getFilesDir(), start);
                        } catch (Exception ignored) { /* Missing or unsupported system evidence. */ }
                    }
                    return e.getReason();
                }
            }
            return 0;
        }
    }

    static boolean gameRunning(Context ctx) {
        try {
            ActivityManager manager = ctx.getSystemService(ActivityManager.class);
            List<ActivityManager.RunningAppProcessInfo> list = manager.getRunningAppProcesses();
            if (list != null) for (ActivityManager.RunningAppProcessInfo p : list) {
                if (p.uid == android.os.Process.myUid() && ctx.getPackageName().equals(p.processName)) return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    private static String report(File home, long start, long now) {
        File dir = new File(home, "crash-reports");
        if (Files.isSymbolicLink(dir.toPath())) return "";
        File[] files = dir.listFiles();
        if (files == null) return "";
        File last = null;
        long time = 0;
        for (File f : files) {
            if (!f.getName().matches("crash-[0-9._-]+-client\\.txt") ||
                Files.isSymbolicLink(f.toPath()) || !f.isFile()) continue;
            long mtime = f.lastModified();
            if (mtime >= start && mtime <= now && mtime > time) {
                last = f;
                time = mtime;
            }
        }
        if (last == null) return "";
        try (FileInputStream input = new FileInputStream(last)) {
            byte[] data = new byte[32768];
            int count = 0, n;
            while (count < data.length && (n = input.read(data, count, data.length-count)) > 0) count += n;
            String text = new String(data, 0, count, StandardCharsets.UTF_8).replace("\r", "");
            if (!text.startsWith("---- Minecraft Crash Report ----") &&
                !text.startsWith("---- Horizon Crash Report ----") &&
                !text.startsWith("---- Sunrise Crash Report ----")) return "";
            int pos = text.indexOf("\nDescription: ");
            if (pos < 0) return "";
            String body = text.substring(pos+1);
            for (String end : new String[]{"\n\tat ", "\nA detailed walkthrough", "\n-- "}) {
                int i = body.indexOf(end);
                if (i >= 0) body = body.substring(0, i);
            }
            return body.trim();
        } catch (Exception ignored) { return ""; }
    }

    static CrashEvidence load(Context ctx, File home, JSONObject session, boolean sameRun) {
        if (!session.has("clean_exit") || session.optBoolean("clean_exit", true)) return null;
        long start = session.optLong("start_ms"), now = System.currentTimeMillis();
        int pid = session.optInt("pid");
        String phase = session.optString("phase");
        if (pid <= 0 || start <= 0 || start > now || phase.startsWith("launcher")) return null;
        boolean early = "native_start".equals(phase) || "renderer_init".equals(phase)
                || "resource_loading".equals(phase);
        int reason = 0;
        String[] owner = {""};
        if (Build.VERSION.SDK_INT >= 30) {
            try { reason = Exits.reason(ctx, pid, start, owner); } catch (RuntimeException ignored) {}
        }
        // User termination, permission changes, application replacements and updates.
        if (reason == 10 || reason == 11 || reason == 8 || reason == 15 || reason == 16) return null;
        String body = sameRun ? report(home, start, now) : "";
        if (body.isEmpty() && session.optBoolean("fatal_error"))
            body = session.optString("last_handled_error", "");
        if (body.isEmpty() && sameRun && !owner[0].isEmpty()) body = "faulting library: " + owner[0];
        boolean confirmed = !body.isEmpty() || session.optBoolean("fatal_error") ||
                            reason == 4 || reason == 5 || reason == 6;
        boolean background = phase.equals("background") || phase.equals("suspended");
        if (!confirmed && (background || (!early && !phase.equals("world_loading") &&
                !(phase.equals("in_world") && (reason == 0 || reason == 3 || reason == 2))))) return null;
        if (!sameRun && (!early || now - start > 7L * 86400000L)) return null;
        return new CrashEvidence(start + "-" + pid, phase, body, confirmed, reason);
    }

    private static String unquote(String s) {
        return s.replace("\u0060","").replace("\"","").replace("'","");
    }

    private static boolean namesPack(String line, Item item) {
        String type = item.kind.equals(PACK) ? "resource" : "shader";
        String folder = type + "packs/";
        String name = item.name;
        String normal = unquote(line).replace('\\','/');
        if (!unquote(name).equals(name)) return false;
        String quoted = Pattern.quote(name);
        return Pattern.compile("(?i:(?:^|\\s)" + type + "[ -]?pack(?:\\s+|:\\s*)|(?:^|[/\\s])" +
            folder + ")(?:file/)?"+quoted+"(?=$|[:,;)]|\\s+(?i:failed|crashed|panicked|could not|is invalid)\\b)")
            .matcher(normal).find();
    }

    Item culprit(List<Item> active) {
        if (!confirmed || fatal.isEmpty() || reason == 3 || reason == 6 ||
                fatal.contains("the underlying handle is not available")) return null;
        Set<String> owners = new HashSet<>(), packages = new HashSet<>();
        if (reason == 5 && fatal.startsWith("faulting library: ")) owners.add(fatal.substring("faulting library: ".length()));
        Matcher m = OWNER.matcher(fatal);
        while (m.find()) {
            if (m.group(2) != null) packages.add(m.group(2));
            else owners.add(m.group(1));
        }
        if (!packages.isEmpty()) owners = packages; // Never disable a shared converter on its guest's behalf.
        if (owners.isEmpty()) {
            for (String line : fatal.split("\n")) {
                String t = line.trim();
                Matcher match = MOD_ERROR.matcher(t);
                if (match.find() && ERROR.matcher(t).find())
                    owners.add(match.group(1));
            }
        }
        if (owners.size() > 1) return null;
        Set<Item> hits = new LinkedHashSet<>();
        for (Item a : active) {
            if (!owners.isEmpty()) {
                if (a.kind.equals(MOD) && owners.contains(a.name)) hits.add(a);
            } else if (!a.kind.equals(MOD)) {
                for (String line : fatal.split("\n")) {
                    if (line.length() > 2048 || line.trim().isEmpty()) continue;
                    String t = line.trim().toLowerCase(Locale.ROOT);
                    if (t.contains("failed") || t.contains("invalid") || t.contains("error") ||
                        t.contains("panic") || t.contains("could not") || t.contains("crashed") ||
                        t.startsWith("resource pack ") || t.startsWith("shader pack ")) {
                        if (namesPack(line, a)) hits.add(a);
                    }
                }
            }
        }
        return hits.size() == 1 ? hits.iterator().next() : null;
    }

    String explanation() {
        String lower = fatal.toLowerCase(Locale.ROOT);
        if (reason == 3 || lower.contains("out of memory") || lower.contains("outofmemory"))
            return "退出记录指向内存不足。可尝试降低视距或减少高清资源包。";
        if (reason == 6) return "系统记录到应用长时间没有响应。";
        if (lower.contains("the underlying handle is not available"))
            return "游戏无法取得底层窗口句柄。报告没有指明是哪个扩展引起的。";
        if (lower.contains("device lost") || lower.contains("device was lost"))
            return "渲染时图形设备连接中断。可尝试先关闭光影。";
        if (lower.startsWith("faulting library: ")) return "系统记录显示，出错位置位于原生模组库中。";
        if (lower.contains("in native mod ")) return "游戏在执行原生模组的回调时出错。";
        if (lower.contains("shader pack") || lower.contains("shaderpacks/")) return "致命错误涉及光影处理。";
        if (lower.contains("resource pack") || lower.contains("resourcepacks/")) return "致命错误涉及资源包加载。";
        if (MOD_ERROR.matcher(fatal).find()) return "加载或运行模组时发生致命错误。";
        if (reason == 5) return "系统记录到原生代码崩溃，未能定位具体扩展。";
        if (reason == 4) return "系统记录到应用异常退出，未能定位具体扩展。";
        if (!confirmed) return "上次游戏没有留下正常结束记录，系统终止应用也可能出现这种情况。";
        return "游戏发生致命错误，报告未能确认具体原因。";
    }

    String stage() {
        switch (phase) {
            case "native_start": return "原生初始化";
            case "renderer_init": return "渲染器初始化";
            case "resource_loading": return "加载资源";
            case "world_loading": return "加载世界";
            case "in_world": return "游玩中";
            case "background": case "suspended": return "切换到后台";
            case "title": return "游戏主菜单";
            default: return "游戏运行中";
        }
    }
}
