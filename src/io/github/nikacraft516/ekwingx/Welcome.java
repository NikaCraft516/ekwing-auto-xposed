package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 首次启用模块时的一次性 Material 欢迎指南，按钮直接打开翼课进程内的模块设置面板。 */
public class Welcome {
    static final Handler sHandler = new Handler(Looper.getMainLooper());
    static boolean sScheduled;

    public static void onMainResume(final Activity act) {
        if (sScheduled) return;
        try {
            if (Config.load(act).welcomeSeen) return;
        } catch (Throwable ignore) {
        }
        sScheduled = true;
        sHandler.postDelayed(new Show(act), 650L);
    }

    static class Show implements Runnable {
        final Activity act;

        Show(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            try {
                if (act.isFinishing() || act.isDestroyed()) {
                    sScheduled = false;
                    return;
                }
                Config c = Config.load(act);
                if (c.welcomeSeen) return;
                c.welcomeSeen = true;
                if (!Config.save(act, c)) {
                    sScheduled = false;
                    return;
                }
                show(act);
            } catch (Throwable t) {
                sScheduled = false;
                MainHook.write("welcome: show failed " + t);
            }
        }
    }

    static void show(final Activity act) {
        final MaterialSheet sheet = new MaterialSheet(act, "欢迎使用 ekwingX",
                "首次使用指南 · 设置入口在这里", "v" + About.VERSION);

        LinearLayout guide = Ui.card(act, Ui.PRIMARY_CONTAINER, 24f, 20);
        TextView label = Ui.text(act, "模块设置入口", 12f, Ui.ON_PRIMARY_CONTAINER, true);
        label.setLetterSpacing(0.06f);
        guide.addView(label);
        TextView path = Ui.text(act, "我的 → 设置 → ekwingX", 21f, Ui.ON_PRIMARY_CONTAINER, true);
        path.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 8));
        guide.addView(path);
        TextView desc = Ui.text(act,
                "打开翼课学生右下角的「我的」，点右上角「设置」，在列表里找到并点击 ekwingX。",
                14f, Ui.ON_PRIMARY_CONTAINER, false);
        desc.setLineSpacing(Ui.dp(act, 3), 1f);
        guide.addView(desc);
        sheet.body.addView(guide);

        TextView feature = Ui.text(act,
                "自动作答题型、朗读秒做分数和「屏蔽更新弹窗」等选项都在这里调整。\n也可以直接点下面的按钮打开模块设置。",
                13f, Ui.ON_SURFACE_VARIANT, false);
        feature.setLineSpacing(Ui.dp(act, 3), 1f);
        feature.setPadding(Ui.dp(act, 4), Ui.dp(act, 14), Ui.dp(act, 4), 0);
        sheet.body.addView(feature);

        sheet.setNeutral("稍后再看", new DismissSheet(sheet));
        sheet.setPositive("打开模块设置", new OpenPanel(act));
        sheet.show();
    }

    static class DismissSheet implements View.OnClickListener {
        final MaterialSheet sheet;

        DismissSheet(MaterialSheet sheet) {
            this.sheet = sheet;
        }

        @Override
        public void onClick(View v) {
            sheet.dismiss();
        }
    }

    static class OpenPanel implements View.OnClickListener {
        final Activity act;

        OpenPanel(Activity act) {
            this.act = act;
        }

        @Override
        public void onClick(View v) {
            MainHook.ModuleDialog.show(act);
        }
    }
}
