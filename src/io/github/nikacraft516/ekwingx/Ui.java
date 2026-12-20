package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 轻量 Material 3 风格工具：只依赖 Android framework 的动态 drawable，不引入 androidx/material。
 * 这样无 Gradle 的 javac → d8 → aapt2 流程和宿主内嵌 Dialog 都不受影响。
 */
public final class Ui {
    public static final int BG = 0xFFFEF7FF;
    public static final int SURFACE = 0xFFFFFFFF;
    public static final int SURFACE_LOW = 0xFFF7F2FA;
    public static final int SURFACE_VARIANT = 0xFFE7E0EC;
    public static final int ON_SURFACE = 0xFF1D1B20;
    public static final int ON_SURFACE_VARIANT = 0xFF49454F;
    public static final int OUTLINE = 0xFF79747E;
    public static final int OUTLINE_VARIANT = 0xFFCAC4D0;
    public static final int PRIMARY = 0xFF6750A4;
    public static final int ON_PRIMARY = 0xFFFFFFFF;
    public static final int PRIMARY_CONTAINER = 0xFFEADDFF;
    public static final int ON_PRIMARY_CONTAINER = 0xFF21005D;
    public static final int SECONDARY_CONTAINER = 0xFFE8DEF8;
    public static final int ON_SECONDARY_CONTAINER = 0xFF1D192B;
    public static final int TERTIARY_CONTAINER = 0xFFFFD8E4;
    public static final int ON_TERTIARY_CONTAINER = 0xFF31111D;
    public static final int ERROR = 0xFFB3261E;
    public static final int ERROR_CONTAINER = 0xFFF9DEDC;
    public static final int ON_ERROR_CONTAINER = 0xFF410E0B;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static GradientDrawable rounded(int color, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable outlined(int fill, float radiusDp, int strokeColor, Context c) {
        GradientDrawable g = rounded(fill, radiusDp, c);
        g.setStroke(dp(c, 1), strokeColor);
        return g;
    }

    public static Drawable ripple(Context c, int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x337F5AA0),
                rounded(color, radiusDp, c), null);
    }

    public static Drawable rippleOutline(Context c, int fill, float radiusDp, int strokeColor) {
        return new RippleDrawable(ColorStateList.valueOf(0x337F5AA0),
                outlined(fill, radiusDp, strokeColor, c), null);
    }

    public static TextView text(Context c, CharSequence value, float sp, int color, boolean medium) {
        TextView tv = new TextView(c);
        tv.setText(value);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        if (medium) {
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return tv;
    }

    public static TextView section(Context c, String label) {
        TextView tv = text(c, label, 13f, PRIMARY, true);
        tv.setLetterSpacing(0.04f);
        tv.setPadding(dp(c, 4), dp(c, 18), 0, dp(c, 8));
        return tv;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout card(Context c, int color, float radiusDp, int padDp) {
        LinearLayout l = column(c);
        l.setBackground(rounded(color, radiusDp, c));
        l.setPadding(dp(c, padDp), dp(c, padDp), dp(c, padDp), dp(c, padDp));
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lpMargins(int w, int h, int left, int top, int right, int bottom, Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(c, left), dp(c, top), dp(c, right), dp(c, bottom));
        return p;
    }

    public static GradientDrawable pill(int color, Context c) {
        return rounded(color, 100f, c);
    }

    public static void styleSwitch(Switch sw) {
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        int[] thumb = new int[]{ON_PRIMARY, OUTLINE};
        sw.setThumbTintList(new ColorStateList(states, thumb));
        // 平台 Switch 会对 tint 再套一层主题透明度，选中轨道会偏淡；直接给一个两态轨道 drawable。
        StateListDrawable tracks = new StateListDrawable();
        tracks.addState(new int[]{android.R.attr.state_checked},
                rounded(PRIMARY, 100f, sw.getContext()));
        tracks.addState(new int[]{}, outlined(SURFACE_VARIANT, 100f, OUTLINE_VARIANT, sw.getContext()));
        sw.setTrackDrawable(tracks);
        sw.setTrackTintList(null);
        if (Build.VERSION.SDK_INT >= 21) {
            sw.setButtonTintList(new ColorStateList(states, new int[]{PRIMARY, SURFACE_VARIANT}));
        }
    }

    public static void styleButton(Button b, int background, int foreground, boolean outlined) {
        b.setAllCaps(false);
        b.setTextColor(foreground);
        b.setTextSize(15f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(b.getContext(), 20), 0, dp(b.getContext(), 20), 0);
        b.setStateListAnimator(null);
        b.setElevation(0);
        if (outlined) {
            b.setBackground(rippleOutline(b.getContext(), background, 24f, OUTLINE_VARIANT));
        } else {
            b.setBackground(ripple(b.getContext(), background, 24f));
        }
    }

    public static void lightSystemBars(Activity act) {
        Window w = act.getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        w.getDecorView().setSystemUiVisibility(flags);
    }
}
