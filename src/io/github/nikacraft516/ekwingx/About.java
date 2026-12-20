package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「关于」面板：版本、作者、许可证、项目地址、下载地址。
 *
 * 仓库已设为私有，GitHub 的 Releases API 匿名访问会 404，
 * 所以「检查更新」改成了打开蓝奏云分享页（下载最新版）。
 */
public class About {

    /** 发布时和 AndroidManifest 的 versionName / versionCode 保持同步。 */
    public static final String VERSION = "1.8";
    public static final int VERSION_CODE = 16;

    public static final String AUTHOR = "NikaCraft516";
    public static final String LICENSE = "GPL-3.0";
    public static final String REPO = "NikaCraft516/ekwing-auto-xposed";
    public static final String REPO_URL = "https://github.com/" + REPO;

    /** 蓝奏云分享页（下载最新版）。 */
    public static final String DOWNLOAD_URL = "https://wwayt.lanzoul.com/ia3jD4kc5ode";
    public static final String DOWNLOAD_PASS = "dowp";

    static final int COLOR_TEXT = 0xFF1B1C1E;
    static final int COLOR_MUTED = 0xFF6B7280;
    static final int COLOR_LINK = 0xFF1A73E8;

    static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static TextView line(Activity act, String text, int size, int color) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(size);
        tv.setTextColor(color);
        tv.setPadding(0, dp(act, 3), 0, dp(act, 3));
        return tv;
    }

    static TextView linkLine(Activity act, String text) {
        TextView tv = line(act, text, 13, COLOR_LINK);
        tv.setPadding(0, dp(act, 8), 0, dp(act, 4));
        Linkify.addLinks(tv, Linkify.WEB_URLS);
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        return tv;
    }

    /** 弹出「关于」面板。 */
    public static void show(final Activity act) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 22), dp(act, 8), dp(act, 22), 0);

        box.addView(line(act, "ekwingX", 22, COLOR_TEXT));
        box.addView(line(act, "版本  " + VERSION + " (" + VERSION_CODE + ")", 14, COLOR_MUTED));
        box.addView(line(act, "作者  " + AUTHOR, 14, COLOR_MUTED));
        box.addView(line(act, "许可证  " + LICENSE, 14, COLOR_MUTED));

        box.addView(linkLine(act, REPO_URL));
        box.addView(linkLine(act, DOWNLOAD_URL));
        box.addView(line(act, "密码  " + DOWNLOAD_PASS, 13, COLOR_MUTED));

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button open = new Button(act);
        open.setText("打开项目");
        open.setAllCaps(false);
        open.setOnClickListener(new OpenUrl(act, REPO_URL));
        row.addView(open, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button dl = new Button(act);
        dl.setText("下载最新版");
        dl.setAllCaps(false);
        dl.setOnClickListener(new OpenUrl(act, DOWNLOAD_URL));
        row.addView(dl, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        box.addView(row);
        box.addView(line(act, "「下载最新版」会打开蓝奏云分享页，输入上面的密码即可",
                12, COLOR_MUTED));

        new AlertDialog.Builder(act)
                .setTitle("关于 ekwingX")
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
    }

    static class OpenUrl implements View.OnClickListener {
        final Activity act;
        final String url;

        OpenUrl(Activity act, String url) {
            this.act = act;
            this.url = url;
        }

        @Override
        public void onClick(View v) {
            try {
                act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Throwable t) {
                Toast.makeText(act, "打不开浏览器：" + t, Toast.LENGTH_SHORT).show();
            }
        }
    }
}
