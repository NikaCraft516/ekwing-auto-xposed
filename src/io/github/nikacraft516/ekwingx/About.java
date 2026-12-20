package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 「关于」面板 + 更新检查。
 *
 * 数据源是 GitHub 的 Releases API，不需要任何 token（匿名 60 次/小时，够用）。
 * 打开面板 / 进入模块界面时会做一次自动检查（24 小时最多一次），也可以点「检查更新」手动查。
 */
public class About {

    /** 发布时和 AndroidManifest 的 versionName / versionCode 保持同步。 */
    public static final String VERSION = "1.7";
    public static final int VERSION_CODE = 15;

    public static final String AUTHOR = "NikaCraft516";
    public static final String LICENSE = "GPL-3.0";
    public static final String REPO = "NikaCraft516/ekwing-auto-xposed";
    public static final String REPO_URL = "https://github.com/" + REPO;
    static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";

    static final String PREFS = "ekwingx";
    static final String KEY_LAST = "lastUpdateCheck";
    /** 自动检查的最小间隔：24 小时。 */
    static final long CHECK_INTERVAL = 24L * 60 * 60 * 1000;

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

    /** 弹出「关于」面板：版本 / 项目地址 / 许可证 / 检查更新。 */
    public static void show(final Activity act) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 22), dp(act, 8), dp(act, 22), 0);

        box.addView(line(act, "ekwingX", 22, COLOR_TEXT));
        box.addView(line(act, "版本  " + VERSION + " (" + VERSION_CODE + ")", 14, COLOR_MUTED));
        box.addView(line(act, "作者  " + AUTHOR, 14, COLOR_MUTED));
        box.addView(line(act, "许可证  " + LICENSE, 14, COLOR_MUTED));

        TextView url = line(act, REPO_URL, 13, COLOR_LINK);
        url.setPadding(0, dp(act, 8), 0, dp(act, 8));
        Linkify.addLinks(url, Linkify.WEB_URLS);
        url.setMovementMethod(LinkMovementMethod.getInstance());
        box.addView(url);

        final TextView status = line(act, "点「检查更新」查询 GitHub 上的最新版本", 12, COLOR_MUTED);
        status.setPadding(0, dp(act, 10), 0, 0);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button open = new Button(act);
        open.setText("打开项目");
        open.setAllCaps(false);
        open.setOnClickListener(new OpenUrl(act, REPO_URL));
        row.addView(open, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button check = new Button(act);
        check.setText("检查更新");
        check.setAllCaps(false);
        check.setOnClickListener(new CheckNow(act, status));
        row.addView(check, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        box.addView(row);
        box.addView(status);

        new AlertDialog.Builder(act)
                .setTitle("关于 ekwingX")
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 自动检查：24 小时内只查一次，发现新版本弹个 Toast。 */
    public static void autoCheck(final Activity act) {
        try {
            final SharedPreferences sp = act.getSharedPreferences(PREFS, 0);
            long last = sp.getLong(KEY_LAST, 0);
            if (System.currentTimeMillis() - last < CHECK_INTERVAL) {
                return;
            }
            sp.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply();
            startCheck(act, null, true);
        } catch (Throwable ignore) {
        }
    }

    static void startCheck(final Activity act, final TextView status, final boolean silent) {
        if (status != null) {
            status.setText("正在检查更新…");
        }
        try {
            new Thread(new CheckTask(act, status, silent)).start();
        } catch (Throwable t) {
            if (status != null) {
                status.setText("检查失败：" + t);
            }
        }
    }

    /** 后台线程：请求 GitHub API，然后把结果丢回主线程。 */
    static class CheckTask implements Runnable {
        final Activity act;
        final TextView status;
        final boolean silent;

        CheckTask(Activity act, TextView status, boolean silent) {
            this.act = act;
            this.status = status;
            this.silent = silent;
        }

        @Override
        public void run() {
            String tag = null;
            String url = REPO_URL;
            String apk = null;
            String error = null;
            try {
                String body = httpGet(API_LATEST);
                JSONObject rel = new JSONObject(body);
                tag = rel.optString("tag_name", "");
                url = rel.optString("html_url", REPO_URL);
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String n = a.optString("name", "");
                        if (n.toLowerCase().endsWith(".apk")) {
                            apk = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                error = String.valueOf(t.getMessage());
            }
            act.runOnUiThread(new Apply(act, status, silent, tag, url, apk, error));
        }
    }

    /** 在主线程把检查结果写到面板上（或弹 Toast）。 */
    static class Apply implements Runnable {
        final Activity act;
        final TextView status;
        final boolean silent;
        final String tag;
        final String url;
        final String apk;
        final String error;

        Apply(Activity act, TextView status, boolean silent,
              String tag, String url, String apk, String error) {
            this.act = act;
            this.status = status;
            this.silent = silent;
            this.tag = tag;
            this.url = url;
            this.apk = apk;
            this.error = error;
        }

        @Override
        public void run() {
            try {
                if (error != null || tag == null || tag.length() == 0) {
                    if (status != null) {
                        status.setText("检查失败：" + (error == null ? "无返回" : error));
                    }
                    return;
                }
                boolean newer = compareVersions(tag, VERSION) > 0;
                if (newer) {
                    final String dl = (apk != null && apk.length() > 0) ? apk : url;
                    if (status != null) {
                        status.setText("发现新版本 " + tag + " · 点此下载");
                        status.setOnClickListener(new OpenUrl(act, dl));
                    } else {
                        Toast.makeText(act, "发现新版本 " + tag + "，可在「关于」里查看",
                                Toast.LENGTH_LONG).show();
                    }
                } else if (status != null) {
                    status.setText("已是最新版本（v" + normalize(VERSION) + "）");
                }
            } catch (Throwable ignore) {
            }
        }
    }

    static class CheckNow implements View.OnClickListener {
        final Activity act;
        final TextView status;

        CheckNow(Activity act, TextView status) {
            this.act = act;
            this.status = status;
        }

        @Override
        public void onClick(View v) {
            startCheck(act, status, false);
        }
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

    /** 去掉 v 前缀，按点分段做数值比较：v1.10 > v1.9。 */
    static int compareVersions(String tag, String current) {
        String a = normalize(tag);
        String b = normalize(current);
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int xi = i < x.length ? intOf(x[i]) : 0;
            int yi = i < y.length ? intOf(y[i]) : 0;
            if (xi != yi) {
                return xi < yi ? -1 : 1;
            }
        }
        return 0;
    }

    static String normalize(String tag) {
        if (tag == null) {
            return "";
        }
        String s = tag.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        return s;
    }

    static int intOf(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Throwable t) {
            return 0;
        }
    }

    static String httpGet(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "ekwingX/" + VERSION);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) {
                throw new Exception("HTTP " + code);
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            br.close();
            if (code >= 400) {
                throw new Exception("HTTP " + code);
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
}
