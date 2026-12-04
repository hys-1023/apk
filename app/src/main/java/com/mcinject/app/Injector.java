package com.mcinject.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 注入管理：以 root 身份运行 assets/inject_core.sh，保存日志与状态，并通知界面刷新。
 * 全部状态放在静态变量里，Activity 重建、悬浮窗和主界面都读同一份。
 */
final class Injector {
    interface Listener {
        void onChanged();
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final StringBuilder LOG = new StringBuilder();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean running = false;
    private static volatile String curState = "idle";
    private static volatile Process proc = null;

    private Injector() {
    }

    // ===================== 监听 =====================
    static void addListener(Listener l) {
        if (!LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void notifyChanged() {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : LISTENERS) {
                    l.onChanged();
                }
            }
        });
    }

    // ===================== 状态 =====================
    static boolean isRunning() {
        return running;
    }

    static String stateLabel() {
        switch (curState) {
            case "prepare":
                return "启动中…";
            case "scanning":
                return "扫描中，等待新缓存目录";
            case "injecting":
                return "注入中…";
            case "done":
                return "✓ 注入完成";
            case "failed":
                return "✗ 失败，见日志";
            case "stopped":
                return "已停止";
            default:
                return "未运行";
        }
    }

    /** 状态胶囊用的短标签。 */
    static String stateShort() {
        switch (curState) {
            case "prepare":
                return "启动中";
            case "scanning":
                return "扫描中";
            case "injecting":
                return "注入中";
            case "done":
                return "完成";
            case "failed":
                return "失败";
            case "stopped":
                return "已停止";
            default:
                return "空闲";
        }
    }

    /** 悬浮球颜色。 */
    static int stateColor() {
        switch (curState) {
            case "prepare":
            case "injecting":
                return 0xFFFFA000;
            case "scanning":
                return 0xFF2979FF;
            case "done":
                return 0xFF43A047;
            case "failed":
                return 0xFFE53935;
            default:
                return 0xFF607D8B;
        }
    }

    // ===================== 日志 =====================
    static void emit(String line) {
        synchronized (LOG) {
            LOG.append(line).append('\n');
            if (LOG.length() > 60000) {
                LOG.delete(0, 30000);
            }
        }
        notifyChanged();
    }

    /** 取最后 max 行日志。 */
    static String lastLines(int max) {
        String text;
        synchronized (LOG) {
            text = LOG.toString();
        }
        String[] lines = text.split("\n");
        int from = Math.max(0, lines.length - max);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /** 按 [ OK ] / [WARN] / [FAIL] / [INFO] 前缀给每行上色（深色背景用）。 */
    static CharSequence render(String text) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (String line : text.split("\n")) {
            if (line.length() == 0) {
                continue;
            }
            int start = out.length();
            out.append(line).append('\n');
            String t = line.trim();
            int color = 0xFFE0E0E0;
            if (t.startsWith("[ OK ]")) {
                color = 0xFF66BB6A;
            } else if (t.startsWith("[WARN]")) {
                color = 0xFFFFCA28;
            } else if (t.startsWith("[FAIL]")) {
                color = 0xFFEF5350;
            } else if (t.startsWith("[INFO]")) {
                color = 0xFF4DD0E1;
            } else if (t.startsWith("——")) {
                color = 0xFF9E9E9E;
            }
            out.setSpan(new ForegroundColorSpan(color), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    // ===================== 启动 / 停止 =====================
    /** 启动注入。styleOverride 为 null 时用设置里保存的运行方式。返回是否真的启动了。 */
    static synchronized boolean start(Context ctx, String styleOverride) {
        if (running) {
            return false;
        }
        Context app = ctx.getApplicationContext();
        String style = styleOverride != null ? styleOverride : Prefs.style(app);
        if (!"diag".equals(style) && Library.selectedCount() == 0) {
            emit("[WARN] 还没有选择要注入的内容：在条目上长按即可多选");
            return false;
        }
        File dir = app.getFilesDir();
        File cfg = new File(dir, "inject.cfg");
        File script = new File(dir, "inject_core.sh");
        File stopFlag = new File(dir, "stop.flag");
        try {
            writeText(cfg, Prefs.buildConfig(app, style));
            copyAsset(app, "inject_core.sh", script);
            if (stopFlag.exists()) {
                stopFlag.delete();
            }
        } catch (IOException e) {
            emit("[FAIL] 准备文件失败：" + e.getMessage());
            return false;
        }
        synchronized (LOG) {
            LOG.setLength(0);
        }
        running = true;
        curState = "prepare";
        emit("[INFO] 正在请求Root权限并启动……");
        final String cmd = "sh '" + script.getAbsolutePath() + "' '" + cfg.getAbsolutePath() + "'";
        new Thread(new Runnable() {
            @Override
            public void run() {
                runProcess(cmd);
            }
        }).start();
        return true;
    }

    /** 检测缓存目录（只看不改），结果写进日志。 */
    static boolean diagnose(Context ctx) {
        return start(ctx, "diag");
    }

    /** 请求停止：先写停止标志让脚本自己退出，3 秒后还没退就强制结束。 */
    static void stop(Context ctx) {
        if (!running) {
            return;
        }
        Context app = ctx.getApplicationContext();
        try {
            new File(app.getFilesDir(), "stop.flag").createNewFile();
        } catch (IOException ignored) {
            // 创建失败时由下面的超时强杀兜底
        }
        emit("[WARN] 已发送停止指令……");
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                Process p = proc;
                if (running && p != null) {
                    p.destroy();
                }
            }
        }, 3000);
    }

    // 后台线程：以 su 执行脚本，逐行读输出；##STATE: 开头的是状态行
    private static void runProcess(String cmd) {
        int code = -1;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            proc = p;
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("##STATE:")) {
                    curState = line.substring(8).trim();
                    notifyChanged();
                } else {
                    emit(line);
                }
            }
            code = p.waitFor();
        } catch (IOException e) {
            emit("[FAIL] 无法执行su，设备可能没有Root：" + e.getMessage());
        } catch (InterruptedException e) {
            emit("[WARN] 已中断");
        }
        String st = curState;
        if (!"done".equals(st) && !"failed".equals(st) && !"stopped".equals(st)) {
            curState = (code == 0) ? "stopped" : "failed";
        }
        emit("—— 已结束（退出码 " + code + "）——");
        proc = null;
        running = false;
        notifyChanged();
    }

    // ===================== 文件工具 =====================
    private static void writeText(File f, String text) throws IOException {
        FileOutputStream os = new FileOutputStream(f);
        try {
            os.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            os.close();
        }
    }

    private static void copyAsset(Context ctx, String name, File dest) throws IOException {
        InputStream in = ctx.getAssets().open(name);
        try {
            FileOutputStream os = new FileOutputStream(dest);
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
            } finally {
                os.close();
            }
        } finally {
            in.close();
        }
    }
}
