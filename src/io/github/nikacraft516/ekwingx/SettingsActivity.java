package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStreamWriter;

/**
 * 模块的极简控制台。全局 UI 用代码写，不依赖资源文件。
 *
 * - 总开关：写进 SharedPreferences("ekwingx", "auto")
 *   patch 进宿主 App 后，本界面与 App 同进程，模块直接读这份偏好（免 root）
 * - 日志：直接读 App 外部目录下的 ekwingx.log
 *
 * 需要 AndroidManifest 里有一条 xposedsharedprefs 的 meta-data，
 * 被 hook 的 App 才能读到这份偏好。
 */
public class SettingsActivity extends Activity {

    private static final String PKG = "com.ekwing.students";
    private static final String PREFS = "ekwingx";
    private static final String KEY_AUTO = "auto";
    private static final String KEY_INSTANT = "instant";
    private static final String INSTANT_FILE =
            "/sdcard/Android/data/com.ekwing.students/files/ekwingx.instant";
    /** 这个文件存在 = 关闭自动作答（由本界面用 root 创建/删除）。 */
    private static final String OFF_FILE =
            "/sdcard/Android/data/com.ekwing.students/files/ekwingx.off";

    private Switch mSwitch;
    private Switch mInstantSwitch;
    private TextView mStatus;
    private File mLog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(32), dp(24), dp(24));
        root.setBackgroundColor(0xFFF7F8FA);

        TextView title = new TextView(this);
        title.setText("ekwingX");
        title.setTextSize(24);
        title.setTextColor(0xFF1A1A1A);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("打开翼课网学生端，进入作业任务后自动作答并提交。");
        sub.setTextSize(13);
        sub.setTextColor(0xFF666666);
        sub.setPadding(0, dp(8), 0, dp(24));
        root.addView(sub);

        mSwitch = new Switch(this);
        mSwitch.setText("自动作答");
        mSwitch.setTextSize(16);
        mSwitch.setChecked(prefs().getBoolean(KEY_AUTO, true));
        mSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs().edit().putBoolean(KEY_AUTO, checked).apply();
            applySwitch(checked);
            refreshStatus();
        });
        root.addView(mSwitch);

        mInstantSwitch = new Switch(this);
        mInstantSwitch.setText("整套秒过（本地98分，非真实评测）");
        mInstantSwitch.setTextSize(16);
        mInstantSwitch.setChecked(prefs().getBoolean(KEY_INSTANT, false));
        mInstantSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs().edit().putBoolean(KEY_INSTANT, checked).apply();
            applyInstant(checked);
            refreshStatus();
        });
        root.addView(mInstantSwitch);

        mStatus = new TextView(this);
        mStatus.setTextSize(13);
        mStatus.setTextColor(0xFF666666);
        mStatus.setPadding(0, dp(16), 0, dp(16));
        root.addView(mStatus);

        root.addView(button("查看日志", v -> showLog()));
        root.addView(button("清空日志", v -> clearLog()));
        root.addView(button("打开翼课网", v -> openApp()));
        root.addView(button("关于 · 检查更新", v -> About.show(this)));

        TextView foot = new TextView(this);
        foot.setText("日志：/sdcard/Android/data/" + PKG + "/files/ekwingx.log");
        foot.setTextSize(11);
        foot.setTextColor(0xFF999999);
        foot.setPadding(0, dp(24), 0, 0);
        root.addView(foot);

        setContentView(root);
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        About.autoCheck(this);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private File logFile() {
        if (mLog == null) {
            mLog = new File("/sdcard/Android/data/" + PKG + "/files/ekwingx.log");
        }
        return mLog;
    }

    /**
     * 开关落地方式取决于运行形态：
     *  - 内嵌进 App（patch/LSPatch）：本界面跟 App 同进程同 UID，直接写 App 偏好即可，免 root
     *  - 独立模块 APK（LSPosed）：本界面是另一个 App，只能靠 root 把标志文件写进 App 目录
     */
    private void applySwitch(boolean on) {
        prefs().edit().putBoolean(KEY_AUTO, on).apply();

        if (PKG.equals(getPackageName())) {
            // 已经跑在翼课网 App 里了
            Toast.makeText(this, on ? "已开启自动作答" : "已关闭自动作答",
                    Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }

        final String cmd = on
                ? "rm -f " + OFF_FILE
                : "mkdir -p /sdcard/Android/data/" + PKG + "/files && echo off > " + OFF_FILE;
        new Thread(() -> {
            String msg;
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                int code = p.waitFor();
                msg = code == 0
                        ? (on ? "已开启自动作答" : "已关闭自动作答")
                        : "写入失败（code " + code + "），请先给「ekwingX」授予 root";
            } catch (Throwable t) {
                msg = "独立模块模式下需要 root：" + t
                        + "\n（把模块 patch 进 App 后可免 root）";
            }
            final String m = msg;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refreshStatus();
            });
        }).start();
    }

    /**
     * 「整套秒过」是本地写入 98 分、不调用真实评测的实验开关（默认关闭）。
     * 在独立模块里同样用 root 在宿主 App 的外部目录创建/删除标志文件。
     */
    private void applyInstant(boolean on) {
        if (PKG.equals(getPackageName())) {
            try {
                File marker = new File(getExternalFilesDir(null), "ekwingx.instant");
                if (on) {
                    marker.createNewFile();
                } else {
                    marker.delete();
                }
            } catch (Throwable t) {
                Toast.makeText(this, "切换失败：" + t, Toast.LENGTH_LONG).show();
            }
            refreshStatus();
            return;
        }
        final String cmd = on
                ? "mkdir -p /sdcard/Android/data/com.ekwing.students/files && touch " + INSTANT_FILE
                : "rm -f " + INSTANT_FILE;
        new Thread(() -> {
            String msg;
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                int code = p.waitFor();
                msg = code == 0
                        ? (on ? "已开启整套秒过：本地98分，非真实评测" : "已关闭整套秒过，恢复真实评测")
                        : "写入失败（code " + code + "），请先给「ekwingX」授予 root";
            } catch (Throwable t) {
                msg = "独立模块模式下需要 root：" + t;
            }
            final String m = msg;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refreshStatus();
            });
        }).start();
    }

    private void refreshStatus() {
        File f = logFile();
        String st = f.exists()
                ? "日志 " + (f.length() / 1024) + " KB"
                : "还没有日志（尚未在 App 内运行）";
        mStatus.setText((mSwitch.isChecked() ? "状态：自动作答已开启" : "状态：已关闭")
                + (mInstantSwitch != null && mInstantSwitch.isChecked()
                ? "\n整套秒过：已开启（本地98分，不调用真实评测）"
                : "\n整套秒过：未开启")
                + "\n" + st);
    }

    private void showLog() {
        File f = logFile();
        if (!f.exists()) {
            Toast.makeText(this, "暂无日志", Toast.LENGTH_SHORT).show();
            return;
        }
        String text;
        try {
            long len = f.length();
            long from = Math.max(0, len - 64 * 1024);
            FileInputStream in = new FileInputStream(f);
            in.skip(from);
            byte[] buf = new byte[(int) (len - from)];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n <= 0) {
                    break;
                }
                off += n;
            }
            in.close();
            text = new String(buf, 0, off, "UTF-8");
        } catch (Throwable t) {
            text = "读取失败：" + t;
        }

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setTextIsSelectable(true);
        tv.setMovementMethod(new ScrollingMovementMethod());
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("日志（最近 64 KB）")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void clearLog() {
        try {
            OutputStreamWriter w = new OutputStreamWriter(
                    new java.io.FileOutputStream(logFile(), false), "UTF-8");
            w.write("");
            w.close();
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "清空失败：" + t, Toast.LENGTH_SHORT).show();
        }
        refreshStatus();
    }

    private void openApp() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(PKG);
            if (i == null) {
                Toast.makeText(this, "未安装翼课网学生端", Toast.LENGTH_SHORT).show();
                return;
            }
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "打开失败：" + t, Toast.LENGTH_SHORT).show();
        }
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
