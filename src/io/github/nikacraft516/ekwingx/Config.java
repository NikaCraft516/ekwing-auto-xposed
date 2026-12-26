package io.github.nikacraft516.ekwingx;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 模块的自动作答配置。存在宿主外部目录的 ekwingx.config，进程内直接读写；
 * 独立 APK 通过 root 读写同一份文件，这样两种界面和宿主 hook 看到的状态一致。
 */
public class Config {
    static final String HOST_PKG = "com.ekwing.students";
    static final String FILE_NAME = "ekwingx.config";
    static final int MODE_MANUAL = 0;
    static final int MODE_INSTANT = 1;
    static final int DEFAULT_SCORE = 98;

    boolean enabled = true;
    boolean objective = true;
    int objectiveMode = MODE_MANUAL;
    boolean readWord = false;
    boolean readText = false;
    boolean recite = false;
    boolean readTarget = false;
    boolean oralReply = false;
    /** 更多原生朗读/口语题型的实验总开关（按模板族分批适配）。 */
    boolean oralOther = false;
    /** 为后续听说套题留的字段；旧版 Avalon H5 尚未接入。 */
    boolean exam = false;
    int score = DEFAULT_SCORE;
    /** 默认开启：拦截翼课「发现新版本」升级弹窗。 */
    boolean blockUpdate = true;
    /** 首次欢迎弹窗是否已经展示过。 */
    boolean welcomeSeen = false;

    static Config defaults(Context ctx) {
        Config c = new Config();
        try {
            File dir = ctx.getExternalFilesDir(null);
            boolean legacyInstant = dir != null && new File(dir, "ekwingx.instant").exists();
            boolean legacyOff = dir != null && new File(dir, "ekwingx.off").exists();
            boolean prefAuto = ctx.getSharedPreferences("ekwingx", 0).getBoolean("auto", true);
            c.enabled = prefAuto && !legacyOff;
            c.objective = c.enabled;
            c.objectiveMode = legacyInstant ? MODE_INSTANT : MODE_MANUAL;
            c.readWord = c.readText = c.recite = c.enabled && legacyInstant;
            c.readTarget = c.oralReply = c.readText;
        } catch (Throwable ignore) {
        }
        return c;
    }

    static Config load(Context ctx) {
        if (!HOST_PKG.equals(ctx.getPackageName())) {
            return loadExternal(ctx);
        }
        try {
            File f = new File(ctx.getExternalFilesDir(null), FILE_NAME);
            if (!f.isFile()) {
                return defaults(ctx);
            }
            return parse(readAll(new FileInputStream(f)));
        } catch (Throwable t) {
            return defaults(ctx);
        }
    }

    static Config loadExternal(Context ctx) {
        Config fallback = defaults(ctx);
        // 独立 app 没有宿主 SharedPreferences 的访问权限，先给安全的旧版默认值。
        fallback.enabled = true;
        fallback.objective = true;
        fallback.objectiveMode = MODE_MANUAL;
        fallback.readWord = fallback.readText = fallback.recite = false;
        String host = hostFiles();
        String text = runSu("cat '" + host + "/" + FILE_NAME + "' 2>/dev/null");
        if (text != null && text.trim().length() > 0) {
            return parse(text);
        }
        // 首次迁移：没有新配置时，根据旧的标志文件推断秒过状态。
        String instant = runSu("[ -f '" + host + "/ekwingx.instant' ] && echo yes");
        if (instant != null && instant.contains("yes")) {
            fallback.objectiveMode = MODE_INSTANT;
            fallback.readWord = fallback.readText = fallback.recite = true;
            fallback.readTarget = fallback.oralReply = true;
        }
        String off = runSu("[ -f '" + host + "/ekwingx.off' ] && echo yes");
        if (off != null && off.contains("yes")) {
            fallback.enabled = false;
        }
        return fallback;
    }

    static boolean save(Context ctx, Config c) {
        String text = encode(c);
        if (HOST_PKG.equals(ctx.getPackageName())) {
            try {
                File dir = ctx.getExternalFilesDir(null);
                File f = new File(dir, FILE_NAME);
                File tmp = new File(dir, FILE_NAME + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                out.write(text.getBytes("UTF-8"));
                out.close();
                if (!tmp.renameTo(f)) {
                    FileOutputStream direct = new FileOutputStream(f);
                    direct.write(text.getBytes("UTF-8"));
                    direct.close();
                    tmp.delete();
                }
                syncLegacyFlags(dir, c);
                return true;
            } catch (Throwable t) {
                android.util.Log.w("ekwingx-config", "save failed " + t);
                return false;
            }
        }
        String host = hostFiles();
        String b64 = android.util.Base64.encodeToString(text.getBytes(), android.util.Base64.NO_WRAP);
        String cmd = "mkdir -p '" + host + "' && echo '" + b64 + "' | base64 -d > '" + host + "/"
                + FILE_NAME + "'";
        return runSu(cmd) != null;
    }

    /** 保留旧的标志文件，让可能还装着旧 APK 的宿主进程也能看到大致状态。 */
    static void syncLegacyFlags(File dir, Config c) {
        try {
            boolean anyInstant = c.objective && c.objectiveMode == MODE_INSTANT
                    || c.readWord || c.readText || c.recite;
            File marker = new File(dir, "ekwingx.instant");
            if (anyInstant) {
                marker.createNewFile();
            } else {
                marker.delete();
            }
            File off = new File(dir, "ekwingx.off");
            if (c.enabled) {
                off.delete();
            } else {
                off.createNewFile();
            }
        } catch (Throwable ignore) {
        }
    }

    static String hostFiles() {
        return "/sdcard/Android/data/" + HOST_PKG + "/files";
    }

    static String encode(Config c) {
        c.score = Math.max(0, Math.min(100, c.score));
        return "enabled=" + (c.enabled ? "1" : "0") + "\n"
                + "objective=" + (c.objective ? "1" : "0") + "\n"
                + "objective_mode=" + (c.objectiveMode == MODE_INSTANT ? "instant" : "manual") + "\n"
                + "read_word=" + (c.readWord ? "1" : "0") + "\n"
                + "read_text=" + (c.readText ? "1" : "0") + "\n"
                + "recite=" + (c.recite ? "1" : "0") + "\n"
                + "target_sentence=" + (c.readTarget ? "1" : "0") + "\n"
                + "oral_reply=" + (c.oralReply ? "1" : "0") + "\n"
                + "oral_other=" + (c.oralOther ? "1" : "0") + "\n"
                + "exam=" + (c.exam ? "1" : "0") + "\n"
                + "block_update=" + (c.blockUpdate ? "1" : "0") + "\n"
                + "welcome_seen=" + (c.welcomeSeen ? "1" : "0") + "\n"
                + "score=" + c.score + "\n";
    }

    static Config parse(String text) {
        Config c = new Config();
        c.readWord = c.readText = c.recite = false;
        boolean seenTarget = false, seenReply = false;
        for (String line : text.split("\\r?\\n")) {
            int p = line.indexOf('=');
            if (p <= 0) {
                continue;
            }
            String k = line.substring(0, p).trim();
            String v = line.substring(p + 1).trim();
            boolean b = "1".equals(v) || "true".equalsIgnoreCase(v);
            if ("enabled".equals(k)) c.enabled = b;
            else if ("objective".equals(k)) c.objective = b;
            else if ("objective_mode".equals(k)) c.objectiveMode = "instant".equals(v) ? MODE_INSTANT : MODE_MANUAL;
            else if ("read_word".equals(k)) c.readWord = b;
            else if ("read_text".equals(k)) c.readText = b;
            else if ("recite".equals(k)) c.recite = b;
            else if ("target_sentence".equals(k)) { c.readTarget = b; seenTarget = true; }
            else if ("oral_reply".equals(k)) { c.oralReply = b; seenReply = true; }
            else if ("oral_other".equals(k)) c.oralOther = b;
            else if ("exam".equals(k)) c.exam = b;
            else if ("block_update".equals(k)) c.blockUpdate = b;
            else if ("welcome_seen".equals(k)) c.welcomeSeen = b;
            else if ("score".equals(k)) {
                try {
                    c.score = Math.max(0, Math.min(100, Integer.parseInt(v)));
                } catch (Throwable ignore) {
                }
            }
        }
        // 升级迁移：旧配置没有两个新键时，沿用原朗读秒做的启用状态。
        if (!seenTarget) c.readTarget = c.readText || c.recite;
        if (!seenReply) c.oralReply = c.readText || c.recite;
        return c;
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    static String runSu(String cmd) {
        try {
            // 某些 KernelSU 环境的 app 进程 PATH 里没有 su，必须用绝对路径。
            Process p;
            try {
                p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c", cmd});
            } catch (java.io.IOException directFailed) {
                // 有些 KernelSU 把 su 只挂给 adb/已授权进程；先经系统 sh 再尝试一次。
                String quoted = "'" + cmd.replace("'", "'\\''") + "'";
                p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", "su -c " + quoted});
            }
            String out = readAll(p.getInputStream());
            String err = readAll(p.getErrorStream());
            int code = p.waitFor();
            if (code != 0) {
                android.util.Log.w("ekwingx-config", "su exit=" + code + " " + err);
                return null;
            }
            return out;
        } catch (Throwable t) {
            android.util.Log.w("ekwingx-config", "su failed " + t);
            return null;
        }
    }
}
