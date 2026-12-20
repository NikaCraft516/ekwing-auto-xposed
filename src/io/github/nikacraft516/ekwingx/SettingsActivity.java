package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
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
        Ui.lightSystemBars(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = Ui.column(this);
        root.setPadding(dp(22), dp(28), dp(22), dp(36));

        // Material 3 large title + tonal badge
        LinearLayout header = Ui.row(this);
        LinearLayout headerText = Ui.column(this);
        TextView title = Ui.text(this, "ekwingX", 34f, Ui.ON_SURFACE, true);
        headerText.addView(title);
        TextView sub = Ui.text(this, "学习助手 · 让练习更省心", 14f, Ui.ON_SURFACE_VARIANT, false);
        sub.setPadding(0, dp(5), 0, 0);
        headerText.addView(sub);
        header.addView(headerText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = Ui.text(this, "LSPosed", 12f, Ui.ON_SECONDARY_CONTAINER, true);
        badge.setBackground(Ui.pill(Ui.SECONDARY_CONTAINER, this));
        badge.setPadding(dp(12), dp(6), dp(12), dp(6));
        header.addView(badge);
        root.addView(header);

        // Hero / status card (Material primary container)
        LinearLayout hero = Ui.card(this, Ui.PRIMARY_CONTAINER, 28f, 22);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        heroLp.topMargin = dp(24);
        TextView heroLabel = Ui.text(this, "当前配置", 12f, Ui.ON_PRIMARY_CONTAINER, true);
        heroLabel.setLetterSpacing(0.08f);
        hero.addView(heroLabel);
        mStatus = Ui.text(this, "", 17f, Ui.ON_PRIMARY_CONTAINER, true);
        mStatus.setLineSpacing(dp(6), 1f);
        mStatus.setPadding(0, dp(10), 0, 0);
        hero.addView(mStatus);
        root.addView(hero, heroLp);

        root.addView(Ui.section(this, "偏好设置"));
        LinearLayout prefCard = Ui.card(this, Ui.SURFACE, 24f, 4);
        prefCard.setElevation(dp(1));

        mSwitch = new Switch(this);
        mSwitch.setChecked(prefs().getBoolean(KEY_AUTO, true));
        Ui.styleSwitch(mSwitch);
        mSwitch.setContentDescription("自动作答");
        prefCard.addView(settingRow("自动作答", "进入任务后自动完成已适配题型",
                mSwitch));

        View divider = new View(this);
        divider.setBackgroundColor(Ui.OUTLINE_VARIANT);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.setMargins(dp(18), 0, dp(18), 0);
        prefCard.addView(divider, divLp);

        mInstantSwitch = new Switch(this);
        mInstantSwitch.setChecked(prefs().getBoolean(KEY_INSTANT, false));
        Ui.styleSwitch(mInstantSwitch);
        mInstantSwitch.setContentDescription("整套秒过");
        prefCard.addView(settingRow("整套秒过", "客观题极速作答 · 朗读类本地 98 分\n支持读记 / 跟读 / 背诵",
                mInstantSwitch));
        root.addView(prefCard);

        // Tonal warning callout
        LinearLayout notice = Ui.card(this, Ui.TERTIARY_CONTAINER, 20f, 16);
        LinearLayout.LayoutParams noticeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        noticeLp.topMargin = dp(12);
        TextView noticeTitle = Ui.text(this, "关于整套秒过", 13f, Ui.ON_TERTIARY_CONTAINER, true);
        notice.addView(noticeTitle);
        TextView noticeBody = Ui.text(this,
                "开启后客观题直接按标准答案极速作答；读记词语、课文跟读、课文背诵直接写入本地 98 分，不调用真实评测 SDK，朗读分数不代表真实发音水平，提交是否被认可没有保证。默认关闭。",
                12.5f, Ui.ON_TERTIARY_CONTAINER, false);
        noticeBody.setLineSpacing(dp(3), 1f);
        noticeBody.setPadding(0, dp(5), 0, 0);
        notice.addView(noticeBody);
        root.addView(notice, noticeLp);

        mSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs().edit().putBoolean(KEY_AUTO, checked).apply();
            applySwitch(checked);
            refreshStatus();
        });
        mInstantSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs().edit().putBoolean(KEY_INSTANT, checked).apply();
            applyInstant(checked);
            refreshStatus();
        });

        root.addView(Ui.section(this, "快捷操作"));
        root.addView(button("打开翼课网", Ui.PRIMARY, Ui.ON_PRIMARY, false, v -> openApp()));
        root.addView(button("查看运行日志", Ui.SECONDARY_CONTAINER, Ui.ON_SECONDARY_CONTAINER, false,
                v -> showLog()));
        root.addView(button("关于与检查更新", Ui.SURFACE, Ui.PRIMARY, true, v -> About.show(this)));
        root.addView(button("清空日志", Ui.SURFACE, Ui.ERROR, true, v -> clearLog()));

        TextView foot = Ui.text(this,
                "ekwingX v" + About.VERSION + " (" + About.VERSION_CODE + ") · " + About.LICENSE
                        + "\n日志：" + "/sdcard/Android/data/" + PKG + "/files/ekwingx.log",
                11.5f, Ui.ON_SURFACE_VARIANT, false);
        foot.setGravity(Gravity.CENTER);
        foot.setLineSpacing(dp(3), 1f);
        foot.setPadding(dp(8), dp(26), dp(8), 0);
        root.addView(foot);

        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        refreshStatus();
    }

    /** Material 3 list item: headline + supporting text + trailing switch. */
    private LinearLayout settingRow(String title, String supporting, Switch sw) {
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(18), dp(15), dp(12), dp(15));
        row.setBackground(Ui.rounded(Ui.SURFACE, 22f, this));
        row.setMinimumHeight(dp(76));
        LinearLayout textCol = Ui.column(this);
        TextView t = Ui.text(this, title, 17f, Ui.ON_SURFACE, true);
        textCol.addView(t);
        TextView s = Ui.text(this, supporting, 13f, Ui.ON_SURFACE_VARIANT, false);
        s.setLineSpacing(dp(2), 1f);
        s.setPadding(0, dp(4), 0, 0);
        textCol.addView(s);
        row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        swLp.leftMargin = dp(12);
        row.addView(sw, swLp);
        row.setOnClickListener(v -> sw.toggle());
        return row;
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
                ? "运行日志  " + (f.length() / 1024) + " KB"
                : "运行日志  暂无记录";
        String auto = mSwitch.isChecked() ? "自动作答  已开启" : "自动作答  已关闭";
        String instant = mInstantSwitch != null && mInstantSwitch.isChecked()
                ? "整套秒过  已开启 · 本地 98 分"
                : "整套秒过  未开启 · 真实评测优先";
        mStatus.setText(auto + "\n" + instant + "\n" + st);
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
        tv.setTextColor(Ui.ON_SURFACE);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setMovementMethod(new ScrollingMovementMethod());
        tv.setBackground(Ui.rounded(Ui.SURFACE_LOW, 16f, this));
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        tv.setLineSpacing(dp(2), 1f);
        MaterialSheet sheet = new MaterialSheet(this, "运行日志", "最近 64 KB · 仅在本机查看", "LOG");
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(340));
        sheet.body.addView(tv, tvLp);
        sheet.setPositive("关闭", null);
        sheet.show();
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

    private Button button(String text, int bg, int fg, boolean outlined, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        Ui.styleButton(b, bg, fg, outlined);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(outlined ? 50 : 52));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
