package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 不依赖 material-components 库的 Material 3 风格弹层：
 * 28dp 大圆角 surface、浅色 tonal 底、pill 按钮、清晰标题/副标题。
 * 同一份 UI 可用于翼课进程内嵌的模块面板，也可用于独立 APK 里的关于/日志弹层。
 */
public class MaterialSheet extends Dialog {
    public final LinearLayout body;
    private final Activity act;
    private final Button positive;
    private final Button neutral;
    private final TextView statusBadge;

    public MaterialSheet(Activity act, String title, String subtitle, String badge) {
        super(act, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        this.act = act;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.38f);
        }

        FrameLayout root = new FrameLayout(act);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setPadding(Ui.dp(act, 20), Ui.dp(act, 18), Ui.dp(act, 20), Ui.dp(act, 18));

        LinearLayout surface = Ui.column(act);
        surface.setBackground(Ui.rounded(Ui.SURFACE, 28f, act));
        surface.setElevation(Ui.dp(act, 8));
        surface.setPadding(Ui.dp(act, 24), Ui.dp(act, 24), Ui.dp(act, 24), Ui.dp(act, 18));

        LinearLayout header = Ui.row(act);
        LinearLayout titles = Ui.column(act);
        TextView titleView = Ui.text(act, title, 26f, Ui.ON_SURFACE, true);
        titles.addView(titleView);
        if (subtitle != null && subtitle.length() > 0) {
            TextView sub = Ui.text(act, subtitle, 13f, Ui.ON_SURFACE_VARIANT, false);
            sub.setPadding(0, Ui.dp(act, 6), 0, 0);
            sub.setLineSpacing(Ui.dp(act, 2), 1f);
            titles.addView(sub);
        }
        header.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        statusBadge = Ui.text(act, badge == null ? "ekwingX" : badge, 11f, Ui.ON_PRIMARY_CONTAINER, true);
        statusBadge.setBackground(Ui.pill(Ui.PRIMARY_CONTAINER, act));
        statusBadge.setPadding(Ui.dp(act, 10), Ui.dp(act, 5), Ui.dp(act, 10), Ui.dp(act, 5));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.topMargin = Ui.dp(act, 4);
        header.addView(statusBadge, badgeLp);
        surface.addView(header);

        body = Ui.column(act);
        body.setPadding(0, Ui.dp(act, 10), 0, 0);
        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        // 展开自动作答选项后内容会很高；限制滚动区高度，保证标题和底部「完成」始终可见。
        int screenH = act.getResources().getDisplayMetrics().heightPixels;
        scroll.setMaxHeight(Math.max(Ui.dp(act, 280), screenH - Ui.dp(act, 390)));
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        surface.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = Ui.row(act);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        actions.setPadding(0, Ui.dp(act, 12), 0, 0);
        neutral = new Button(act);
        Ui.styleButton(neutral, Color.TRANSPARENT, Ui.PRIMARY, false);
        neutral.setVisibility(View.GONE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(act, 48));
        nlp.rightMargin = Ui.dp(act, 8);
        actions.addView(neutral, nlp);

        positive = new Button(act);
        Ui.styleButton(positive, Ui.PRIMARY, Ui.ON_PRIMARY, false);
        positive.setText("关闭");
        positive.setPadding(Ui.dp(act, 28), 0, Ui.dp(act, 28), 0);
        positive.setOnClickListener(new DismissClick(this));
        actions.addView(positive, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(act, 48)));
        surface.addView(actions);

        root.addView(surface, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        setCanceledOnTouchOutside(true);
    }

    public MaterialSheet setPositive(String label, View.OnClickListener after) {
        positive.setText(label);
        positive.setOnClickListener(new CloseThen(this, after));
        return this;
    }

    public MaterialSheet setNeutral(String label, View.OnClickListener action) {
        neutral.setText(label);
        neutral.setVisibility(View.VISIBLE);
        neutral.setOnClickListener(action);
        return this;
    }

    @Override
    public void show() {
        super.show();
        Window w = getWindow();
        if (w != null) {
            WindowManager.LayoutParams p = w.getAttributes();
            p.width = WindowManager.LayoutParams.MATCH_PARENT;
            p.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(p);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    static class DismissClick implements View.OnClickListener {
        final MaterialSheet sheet;

        DismissClick(MaterialSheet sheet) {
            this.sheet = sheet;
        }

        @Override
        public void onClick(View v) {
            sheet.dismiss();
        }
    }

    static class CloseThen implements View.OnClickListener {
        final MaterialSheet sheet;
        final View.OnClickListener after;

        CloseThen(MaterialSheet sheet, View.OnClickListener after) {
            this.sheet = sheet;
            this.after = after;
        }

        @Override
        public void onClick(View v) {
            sheet.dismiss();
            if (after != null) {
                after.onClick(v);
            }
        }
    }

    static class MaxHeightScrollView extends ScrollView {
        int maxHeight;

        MaxHeightScrollView(Activity act) {
            super(act);
        }

        void setMaxHeight(int value) {
            maxHeight = value;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int bounded = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, bounded);
            if (getMeasuredHeight() > maxHeight) {
                setMeasuredDimension(getMeasuredWidth(), maxHeight);
            }
        }
    }
}
