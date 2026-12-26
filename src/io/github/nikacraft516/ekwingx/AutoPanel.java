package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Material 风格的可展开「自动作答选项」面板。宿主内嵌设置和独立设置页共用。
 * 所有改动立即写 Config；不依赖匿名内部类。
 */
public class AutoPanel extends LinearLayout implements View.OnClickListener,
        CompoundButton.OnCheckedChangeListener, RadioGroup.OnCheckedChangeListener,
        TextWatcher, View.OnFocusChangeListener {

    public interface Callback {
        void onConfigChanged();
    }

    final Activity act;
    final Callback callback;
    Config cfg;
    boolean loading;
    boolean expanded;
    LinearLayout details;
    TextView summary;
    TextView toggle;
    Switch swMaster;
    Switch swObjective;
    Switch swReadWord;
    Switch swReadText;
    Switch swRecite;
    Switch swReadTarget;
    Switch swOralReply;
    Switch swBlockUpdate;
    Switch swExam;
    Switch swOralOther;
    RadioButton rbManual;
    RadioButton rbInstant;
    EditText etScore;

    public AutoPanel(Activity act, Callback callback, boolean expanded) {
        super(act);
        this.act = act;
        this.callback = callback;
        this.cfg = Config.load(act);
        this.expanded = expanded;
        setOrientation(VERTICAL);
        build();
        refresh();
    }

    void build() {
        LinearLayout header = Ui.row(act);
        header.setBackground(Ui.rippleOutline(act, Ui.SURFACE_LOW, 24f, Ui.OUTLINE_VARIANT));
        header.setPadding(Ui.dp(act, 18), Ui.dp(act, 15), Ui.dp(act, 16), Ui.dp(act, 15));
        LinearLayout titles = Ui.column(act);
        titles.addView(Ui.text(act, "自动作答选项", 17f, Ui.ON_SURFACE, true));
        summary = Ui.text(act, "", 12.5f, Ui.ON_SURFACE_VARIANT, false);
        summary.setLineSpacing(Ui.dp(act, 2), 1f);
        summary.setPadding(0, Ui.dp(act, 4), 0, 0);
        titles.addView(summary);
        header.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        toggle = Ui.text(act, "", 13f, Ui.PRIMARY, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(act, 10);
        header.addView(toggle, tlp);
        header.setOnClickListener(this);
        addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        details = Ui.column(act);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(act, 8);
        addView(details, dlp);

        // 总开关
        LinearLayout masterCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swMaster = makeSwitch("启用自动作答");
        masterCard.addView(makeRow("启用自动作答", "总开关；关闭后所有题型都不自动处理", swMaster));
        details.addView(masterCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 客观题：可单独启用，并可在「模拟手动 / 整体秒做」之间切换
        TextView objLabel = Ui.section(act, "客观题");
        details.addView(objLabel);
        LinearLayout objCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swObjective = makeSwitch("客观题自动作答");
        objCard.addView(makeRow("客观题", "选择、判断、填空、听写、完成句子等 H5 题型", swObjective));
        objCard.addView(makeDivider());
        RadioGroup modes = new RadioGroup(act);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        modes.setPadding(Ui.dp(act, 10), Ui.dp(act, 6), Ui.dp(act, 10), Ui.dp(act, 12));
        rbManual = makeRadio("模拟手动", "manual");
        rbInstant = makeRadio("整体秒做", "instant");
        modes.addView(rbManual, new RadioGroup.LayoutParams(0, Ui.dp(act, 46), 1f));
        modes.addView(rbInstant, new RadioGroup.LayoutParams(0, Ui.dp(act, 46), 1f));
        modes.setOnCheckedChangeListener(this);
        objCard.addView(modes);
        TextView hint = Ui.text(act, "模拟手动：按标准答案模拟选择并提交，沿旧流程。\n整体秒做：跳过等待、极速轮询后仍按标准答案真实提交。", 12f, Ui.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(Ui.dp(act, 2), 1f);
        hint.setPadding(Ui.dp(act, 16), 0, Ui.dp(act, 16), Ui.dp(act, 12));
        objCard.addView(hint);
        details.addView(objCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 朗读题：没有手动模式，只保留整体秒做
        details.addView(Ui.section(act, "朗读题 · 仅整体秒做"));
        LinearLayout readCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swReadWord = makeSwitch("读记词语整体秒做");
        readCard.addView(makeRow("读记词语", "单词朗读 · 本地生成整题结果，不调用评测 SDK", swReadWord));
        readCard.addView(makeDivider());
        swReadText = makeSwitch("课文跟读整体秒做");
        readCard.addView(makeRow("课文跟读", "逐句跟读 · 本地生成整套结果，不调用评测 SDK", swReadText));
        readCard.addView(makeDivider());
        swRecite = makeSwitch("课文背诵整体秒做");
        readCard.addView(makeRow("课文背诵", "H5 背诵 · 28 句整套生成本地结果并提交", swRecite));
        readCard.addView(makeDivider());
        swReadTarget = makeSwitch("读记目标句整体秒做");
        readCard.addView(makeRow("读记目标句", "目标句朗读 · 按组整套生成本地结果并提交", swReadTarget));
        readCard.addView(makeDivider());
        swOralReply = makeSwitch("口头回答问题整体秒做");
        readCard.addView(makeRow("口头回答问题", "听后作答 · 逐题生成本地结果并提交", swOralReply));
        readCard.addView(makeDivider());
        readCard.addView(makeScoreRow());
        details.addView(readCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView note = Ui.text(act,
                "秒做结果只写入本机；朗读分数可在 0–100 设置，不代表真实发音水平，服务器是否认可没有保证。",
                12f, Ui.ON_TERTIARY_CONTAINER, false);
        note.setLineSpacing(Ui.dp(act, 2), 1f);
        note.setBackground(Ui.rounded(Ui.TERTIARY_CONTAINER, 16f, act));
        note.setPadding(Ui.dp(act, 14), Ui.dp(act, 10), Ui.dp(act, 14), Ui.dp(act, 10));
        details.addView(note, Ui.lpMargins(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 10, 0, 0, act));

        details.addView(Ui.section(act, "听说套题"));
        LinearLayout examCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swExam = makeSwitch("听说套题整体秒做");
        examCard.addView(makeRow("听说套题 · 整体秒做", "旧版 Avalon H5 · 七部分本地录答并自动交卷，使用上方朗读分数",
                swExam));
        details.addView(examCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout otherOralCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swOralOther = makeSwitch("更多朗读/口语题型整体秒做");
        otherOralCard.addView(makeRow("更多朗读/口语题型", "按模板族自动识别，共用上方朗读分数；实验性适配，逐族验证中",
                swOralOther));
        details.addView(otherOralCard, Ui.lpMargins(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, act));

        details.addView(Ui.section(act, "其他"));
        LinearLayout otherCard = Ui.card(act, Ui.SURFACE_LOW, 22f, 4);
        swBlockUpdate = makeSwitch("屏蔽更新弹窗");
        otherCard.addView(makeRow("屏蔽更新弹窗", "默认开启 · 拦截「发现新版本 / 立即升级」提示", swBlockUpdate));
        details.addView(otherCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    Switch makeSwitch(String description) {
        Switch sw = new Switch(act);
        Ui.styleSwitch(sw);
        sw.setContentDescription(description);
        sw.setOnCheckedChangeListener(this);
        return sw;
    }

    RadioButton makeRadio(String label, String description) {
        RadioButton rb = new RadioButton(act);
        rb.setText(label);
        rb.setTextSize(15f);
        rb.setContentDescription(description);
        rb.setGravity(Gravity.CENTER_VERTICAL);
        rb.setTextColor(new ColorStateList(new int[][]{
                new int[]{android.R.attr.state_checked}, new int[]{}
        }, new int[]{Ui.PRIMARY, Ui.ON_SURFACE_VARIANT}));
        rb.setButtonTintList(new ColorStateList(new int[][]{
                new int[]{android.R.attr.state_checked}, new int[]{}
        }, new int[]{Ui.PRIMARY, Ui.OUTLINE}));
        rb.setPadding(Ui.dp(act, 4), 0, Ui.dp(act, 4), 0);
        return rb;
    }

    LinearLayout makeRow(String title, String supporting, Switch sw) {
        LinearLayout row = Ui.row(act);
        row.setPadding(Ui.dp(act, 14), Ui.dp(act, 13), Ui.dp(act, 8), Ui.dp(act, 13));
        LinearLayout col = Ui.column(act);
        col.addView(Ui.text(act, title, 16f, Ui.ON_SURFACE, true));
        TextView sub = Ui.text(act, supporting, 12.5f, Ui.ON_SURFACE_VARIANT, false);
        sub.setLineSpacing(Ui.dp(act, 2), 1f);
        sub.setPadding(0, Ui.dp(act, 4), 0, 0);
        col.addView(sub);
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Ui.dp(act, 8);
        row.addView(sw, slp);
        ToggleSwitch tr = new ToggleSwitch(sw);
        row.setOnClickListener(tr);
        return row;
    }

    View makeDivider() {
        View v = new View(act);
        v.setBackgroundColor(Ui.OUTLINE_VARIANT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 1));
        lp.setMargins(Ui.dp(act, 14), 0, Ui.dp(act, 14), 0);
        v.setLayoutParams(lp);
        return v;
    }

    View makeScoreRow() {
        LinearLayout row = Ui.row(act);
        row.setPadding(Ui.dp(act, 14), Ui.dp(act, 13), Ui.dp(act, 12), Ui.dp(act, 13));
        LinearLayout col = Ui.column(act);
        col.addView(Ui.text(act, "朗读秒做分数", 16f, Ui.ON_SURFACE, true));
        TextView sub = Ui.text(act, "范围 0–100，默认 98；对以上五项朗读生效", 12f, Ui.ON_SURFACE_VARIANT, false);
        sub.setLineSpacing(Ui.dp(act, 2), 1f);
        sub.setPadding(0, Ui.dp(act, 4), 0, 0);
        col.addView(sub);
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        etScore = new EditText(act);
        etScore.setTextSize(17f);
        etScore.setTextColor(Ui.PRIMARY);
        etScore.setGravity(Gravity.CENTER);
        etScore.setSingleLine(true);
        etScore.setInputType(InputType.TYPE_CLASS_NUMBER);
        etScore.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
        etScore.setBackground(Ui.rippleOutline(act, Ui.SURFACE, 16f, Ui.OUTLINE));
        etScore.setPadding(0, 0, 0, 0);
        etScore.setContentDescription("朗读题秒做分数");
        etScore.setOnFocusChangeListener(this);
        etScore.addTextChangedListener(this);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(Ui.dp(act, 68), Ui.dp(act, 46));
        elp.leftMargin = Ui.dp(act, 8);
        row.addView(etScore, elp);
        TextView unit = Ui.text(act, "分", 14f, Ui.ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = Ui.dp(act, 5);
        row.addView(unit, ulp);
        return row;
    }

    void refresh() {
        loading = true;
        boolean on = cfg.enabled;
        swMaster.setChecked(on);
        swObjective.setChecked(cfg.objective);
        swReadWord.setChecked(cfg.readWord);
        swReadText.setChecked(cfg.readText);
        swRecite.setChecked(cfg.recite);
        swReadTarget.setChecked(cfg.readTarget);
        swOralReply.setChecked(cfg.oralReply);
        swBlockUpdate.setChecked(cfg.blockUpdate);
        swExam.setChecked(cfg.exam);
        swOralOther.setChecked(cfg.oralOther);
        rbManual.setChecked(cfg.objectiveMode != Config.MODE_INSTANT);
        rbInstant.setChecked(cfg.objectiveMode == Config.MODE_INSTANT);
        String scoreText = String.valueOf(cfg.score);
        if (!scoreText.contentEquals(etScore.getText())) {
            etScore.setText(scoreText);
        }
        swObjective.setAlpha(cfg.objective ? 1f : 0.55f);
        swReadWord.setAlpha(cfg.readWord ? 1f : 0.55f);
        swReadText.setAlpha(cfg.readText ? 1f : 0.55f);
        swRecite.setAlpha(cfg.recite ? 1f : 0.55f);
        swReadTarget.setAlpha(cfg.readTarget ? 1f : 0.55f);
        swOralReply.setAlpha(cfg.oralReply ? 1f : 0.55f);
        swBlockUpdate.setAlpha(cfg.blockUpdate ? 1f : 0.55f);
        swExam.setAlpha(cfg.exam ? 1f : 0.55f);
        swOralOther.setAlpha(cfg.oralOther ? 1f : 0.55f);
        rbManual.setEnabled(cfg.objective);
        rbInstant.setEnabled(cfg.objective);
        loading = false;
        details.setVisibility(expanded ? VISIBLE : GONE);
        toggle.setText(expanded ? "收起 ▴" : "展开 ▾");
        if (!cfg.enabled) {
            summary.setText("已关闭 · 点击展开配置");
        } else {
            String obj = cfg.objective ? "客观题 " + (cfg.objectiveMode == Config.MODE_INSTANT ? "整体秒做" : "模拟手动")
                    : "客观题关闭";
            int n = readingCount();
            String read = n == 0 ? "朗读题关闭" : "朗读 " + n + "/5 · " + cfg.score + " 分";
            summary.setText(obj + " · " + read + (cfg.exam ? " · 听说秒做" : ""));
        }
    }

    void changed() {
        boolean saved = Config.save(act, cfg);
        if (!saved && !Config.HOST_PKG.equals(act.getPackageName())) {
            Toast.makeText(act, "保存失败：独立设置页需要 root 权限；可到翼课「设置 → ekwingX」修改", Toast.LENGTH_LONG).show();
            cfg = Config.load(act);
        }
        refresh();
        if (saved && callback != null) {
            callback.onConfigChanged();
        }
    }

    @Override
    public void onClick(View v) {
        expanded = !expanded;
        refresh();
    }

    @Override
    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
        if (loading) {
            return;
        }
        if (buttonView == swMaster) cfg.enabled = isChecked;
        else if (buttonView == swObjective) cfg.objective = isChecked;
        else if (buttonView == swReadWord) cfg.readWord = isChecked;
        else if (buttonView == swReadText) cfg.readText = isChecked;
        else if (buttonView == swRecite) cfg.recite = isChecked;
        else if (buttonView == swReadTarget) cfg.readTarget = isChecked;
        else if (buttonView == swOralReply) cfg.oralReply = isChecked;
        else if (buttonView == swBlockUpdate) cfg.blockUpdate = isChecked;
        else if (buttonView == swExam) cfg.exam = isChecked;
        else if (buttonView == swOralOther) cfg.oralOther = isChecked;
        else return;
        changed();
    }

    @Override
    public void onCheckedChanged(RadioGroup group, int checkedId) {
        if (loading) {
            return;
        }
        cfg.objectiveMode = checkedId == rbInstant.getId() ? Config.MODE_INSTANT : Config.MODE_MANUAL;
        changed();
    }

    @Override
    public void beforeTextChanged(CharSequence s, int start, int count, int after) {
    }

    @Override
    public void onTextChanged(CharSequence s, int start, int before, int count) {
    }

    @Override
    public void afterTextChanged(Editable s) {
        if (loading) {
            return;
        }
        try {
            int value = Integer.parseInt(s.toString());
            if (value >= 0 && value <= 100) {
                cfg.score = value;
                boolean saved = Config.save(act, cfg);
                if (!saved && !Config.HOST_PKG.equals(act.getPackageName())) {
                    Toast.makeText(act, "保存失败：独立设置页需要 root 权限", Toast.LENGTH_LONG).show();
                    cfg = Config.load(act);
                    refresh();
                    return;
                }
                // 只更新摘要和状态，不能在这里 setText（会打断输入）。
                refreshSummaryOnly();
                if (callback != null) callback.onConfigChanged();
            }
        } catch (Throwable ignore) {
        }
    }

    void refreshSummaryOnly() {
        if (!cfg.enabled) {
            summary.setText("已关闭 · 点击展开配置");
        } else {
            String obj = cfg.objective ? "客观题 " + (cfg.objectiveMode == Config.MODE_INSTANT ? "整体秒做" : "模拟手动")
                    : "客观题关闭";
            int n = readingCount();
            String read = n == 0 ? "朗读题关闭" : "朗读 " + n + "/5 · " + cfg.score + " 分";
            summary.setText(obj + " · " + read + (cfg.exam ? " · 听说秒做" : ""));
        }
    }

    @Override
    public void onFocusChange(View v, boolean hasFocus) {
        if (!hasFocus && v == etScore) {
            commitScore();
        }
    }

    public void commitScore() {
        int value = cfg.score;
        try {
            value = Integer.parseInt(etScore.getText().toString().trim());
        } catch (Throwable ignore) {
        }
        value = Math.max(0, Math.min(100, value));
        cfg.score = value;
        loading = true;
        etScore.setText(String.valueOf(value));
        etScore.setSelection(etScore.getText().length());
        loading = false;
        boolean saved = Config.save(act, cfg);
        if (!saved && !Config.HOST_PKG.equals(act.getPackageName())) {
            Toast.makeText(act, "保存失败：独立设置页需要 root 权限", Toast.LENGTH_LONG).show();
            cfg = Config.load(act);
            refresh();
            return;
        }
        refreshSummaryOnly();
        if (callback != null) callback.onConfigChanged();
    }

    int readingCount() {
        return (cfg.readWord ? 1 : 0) + (cfg.readText ? 1 : 0) + (cfg.recite ? 1 : 0)
                + (cfg.readTarget ? 1 : 0) + (cfg.oralReply ? 1 : 0);
    }

    static class ToggleSwitch implements View.OnClickListener {
        final Switch sw;

        ToggleSwitch(Switch sw) {
            this.sw = sw;
        }

        @Override
        public void onClick(View v) {
            sw.toggle();
        }
    }
}
