package io.github.nikacraft516.ekwingx;

import android.app.Application;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPInputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * 侦察版：不改业务逻辑，只把 App 的 HTTP 请求/响应记下来，
 * 用来确认「题目数据里到底有没有标准答案」。
 *
 * 日志：/sdcard/Android/data/com.ekwing.students/files/ekwingx.log
 * 也可以 adb logcat -s Xposed
 *
 * 注意：这里刻意不用匿名内部类。javac 会为匿名类生成 this$0 字段，
 * build-tools 34 的 R8/d8 处理这种类时会 NPE，改成静态嵌套类就好了。
 */
public class MainHook implements IXposedHookLoadPackage {

    static final String PKG = "com.ekwing.students";
    static final String TAG = "[ekwingx] ";
    static final int MAX_BODY = 4000;
    static final SimpleDateFormat FMT =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    static Context sCtx;
    static File sLog;
    /** 调试脚本：存在则每次页面 onResume 后执行它并把结果写日志。 */
    static File sEval;
    /** 最近一次 getacpfcontent 解析出的答案（按题序）。 */
    static String[] sAnswers;
    /** 每题的 orders（选项显示顺序），选择题用它换算下标。 */
    static String[] sOrders;
    /** qid -> 答案字母 的 JSON 映射，按 qid 对齐，避免下标错位。 */
    static String sAnswerMap = "{}";
    /** qid -> 每个空的答案数组（完成句子这类一题多空用），值为 JSONArray。 */
    static String sWordMap = "{}";
    /** 这组题是不是选择题（qus_item[].items 非空）。 */
    static boolean sChoice;
    /** 当前题型暂不支持自动作答（如听写），避免拿旧答案乱提交。 */
    static boolean sUnsupported;
    /** 上次自动提交的时间，防止 onResume 反复触发重复交卷。 */
    static long sLastSubmit;
    /** 页面还没挂载时重试用。 */
    static android.webkit.WebView sWv;
    static int sTries;
    /** 答案还没回来时重试用（跟页面重试分开计数）。 */
    static int sAnsTries;
    /** 上一次的题目页，用来判断是不是换题了。 */
    static android.app.Activity sLastAct;
    /** 每次 WebView 页面 resume 的探针代次；旧页面遗留的重试链自动失效，避免秒过时重复交卷。 */
    static int sProbeGen;
    /** 秒过模式等待 essayRecite 组件挂载的重试计数。 */
    static int sReciteTries;
    /** 上一次弹过提示的朗读页，避免重复弹。 */
    static android.app.Activity sOralAct;

    static Config config() {
        if (sCtx == null) {
            return new Config();
        }
        return Config.load(sCtx);
    }

    static boolean objectiveActive() {
        Config c = config();
        return c.enabled && c.objective;
    }

    /** 客观题选用「整体秒做」时，才把等页面/等答案的轮询间隔压短。 */
    static boolean instantFastObjective() {
        Config c = config();
        return c.enabled && c.objective && c.objectiveMode == Config.MODE_INSTANT;
    }

    static boolean h5FastStart() {
        Config c = config();
        return c.enabled && (c.recite || (c.objective && c.objectiveMode == Config.MODE_INSTANT));
    }

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (!PKG.equals(lp.packageName)) {
            return;
        }
        XposedBridge.log(TAG + "loaded pid=" + lp.processName + " code=1.5");
        hookApp(lp);
        hookOkHttp(lp);
        hookAppCallback(lp);
        hookJson(lp);
        hookActivity(lp);
        hookSettings(lp);
        hookUnisound(lp);
        hookInstant(lp);
        hookUpdate(lp);
    }

    /** 屏蔽更新提示：Config.blockUpdate 默认 true；关闭后完全走翼课原来的升级流程。 */
    static void hookUpdate(LoadPackageParam lp) {
        try {
            Class<?> dialog = XposedHelpers.findClass(
                    "com.ekwing.update.dialog.UpdateDialog", lp.classLoader);
            XposedBridge.hookAllMethods(dialog, "show", new UpdateDialogShowHook());
            write("update dialog hook installed");
        } catch (Throwable t) {
            write("update dialog hook FAILED: " + t);
        }
    }

    static class UpdateDialogShowHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                Config c = config();
                if (c.blockUpdate) {
                    param.setResult(null);
                    write("update: 已拦截「发现新版本」弹窗（可在自动作答选项 → 其他里关闭）");
                }
            } catch (Throwable t) {
                write("update: block hook error " + t);
            }
        }
    }

    /** 可选「整套秒过」：读取题面数据、写入本地结果并完成；仅在 ekwingx.instant 标志存在时启用。 */
    static void hookInstant(LoadPackageParam lp) {
        try {
            Class<?> vm = XposedHelpers.findClass("f.e.b0.d.r.d", lp.classLoader);
            XposedBridge.hookAllMethods(vm, "Z", new InstantLoadHook());
            XposedBridge.hookAllMethods(vm, "c1", new InstantStartBlockHook());
            Class<?> textVm = XposedHelpers.findClass("f.e.b0.d.s.e", lp.classLoader);
            XposedBridge.hookAllMethods(textVm, "Z", new InstantLoadHook());
            XposedBridge.hookAllMethods(textVm, "W0", new InstantStartBlockHook());
            Class<?> countdown = XposedHelpers.findClass("f.e.b0.f.a", lp.classLoader);
            // show() 继承自 android.app.Dialog，不在子类 declared methods 里；构造器必然在 f.e.b0.f.a 中。
            XposedBridge.hookAllConstructors(countdown, new InstantCountdownHook());
            Class<?> wordAct = XposedHelpers.findClass(
                    "com.ekwing.study.oral.ReadRememberWordAct", lp.classLoader);
            XposedBridge.hookAllMethods(wordAct, "j0", new InstantSubmitGuardHook());
            Class<?> textAct = XposedHelpers.findClass(
                    "com.ekwing.study.oral.ReadTextAct", lp.classLoader);
            XposedBridge.hookAllMethods(textAct, "j0", new InstantSubmitGuardHook());
            write("instant hooks installed");
        } catch (Throwable t) {
            write("instant hooks FAILED: " + t);
        }
    }

    static class InstantLoadHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                Instant.onViewModelLoaded(param.thisObject);
            } catch (Throwable t) {
                write("instant: load hook error " + t);
            }
        }
    }

    static class InstantStartBlockHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (Instant.isActive()) {
                param.setResult(null);
                write("instant: blocked real recording start");
            }
        }
    }

    static class InstantCountdownHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                Instant.onOverlayShown(param.thisObject);
            } catch (Throwable t) {
                write("instant: countdown hook error " + t);
            }
        }
    }

    /** 秒过模式可能留下比当前 Activity wordList 更多的条目；点「完成」前按题数截齐，避免崩溃。 */
    static class InstantSubmitGuardHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!Instant.isActive()) {
                return;
            }
            try {
                Object fixed = Instant.sanitizeSubmitAnswer(param.thisObject, param.args[0]);
                if (fixed != null) {
                    param.args[0] = fixed;
                }
            } catch (Throwable t) {
                write("instant: submit guard warning " + t);
            }
        }
    }

    /** 朗读题实际走 com.unisound.edu.oraleval.sdk.sep15（不是 chivox / zhiyan）。 */
    static void hookUnisound(LoadPackageParam lp) {
        try {
            Class<?> factory = XposedHelpers.findClass(
                    "com.unisound.edu.oraleval.sdk.sep15.OralEvalSDKFactory", lp.classLoader);
            XposedBridge.hookAllMethods(factory, "start", new UnisoundStartHook());
            Class<?> engine = XposedHelpers.findClass(
                    "com.ekwing.engine.unisound.UnisoundEngine", lp.classLoader);
            XposedBridge.hookAllMethods(engine, "onStop", new UnisoundResultHook(false));
            XposedBridge.hookAllMethods(engine, "onError", new UnisoundResultHook(true));
            write("unisound start hook installed");
        } catch (Throwable t) {
            write("unisound start hook FAILED: " + t);
        }
    }

    static class UnisoundResultHook extends XC_MethodHook {
        final boolean error;

        UnisoundResultHook(boolean error) {
            this.error = error;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                int state = XposedHelpers.getIntField(param.thisObject, "mState");
                if (error) {
                    write("oral: engine onError state=" + state + " err=" + param.args[1]);
                } else {
                    Oral.onEngineStop(state);
                    Object result = param.args.length > 1 ? param.args[1] : null;
                    Object extra = param.args.length > 3 ? param.args[3] : null;
                    write("oral: engine onStop state=" + state
                            + " bool=" + (param.args.length > 2 ? param.args[2] : null)
                            + " resultLen=" + (result instanceof String ? ((String) result).length() : -1)
                            + " extraLen=" + (extra instanceof String ? ((String) extra).length() : -1)
                            + " end=" + (param.args.length > 4 ? param.args[4] : null));
                    if (result instanceof String) {
                        String raw = (String) result;
                        int p = raw.indexOf("\"score\"");
                        if (p >= 0) {
                            write("oral: engine result preview "
                                    + raw.substring(Math.max(0, p - 100), Math.min(raw.length(), p + 500)));
                        }
                    }
                }
            } catch (Throwable t) {
                write("oral: result hook error " + t);
            }
        }
    }

    static class UnisoundStartHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                if (!Instant.isActive() && param.args.length >= 2) {
                    Oral.attachStream(param.args[1]);
                }
            } catch (Throwable t) {
                write("oral: unisound hook error " + t);
            }
        }
    }

    /** 在翼课网「设置」页插一行「ekwingX」，点开模块界面。 */
    static void hookSettings(LoadPackageParam lp) {
        try {
            Class<?> c = XposedHelpers.findClass(
                    "com.ekwing.user.core.activity.UserSettingPageAct", lp.classLoader);
            XposedBridge.hookAllMethods(c, "onResume", new Hook("settings"));
            write("settings hook installed");
        } catch (Throwable t) {
            write("settings hook FAILED: " + t);
        }
    }

    static void onSettings(XC_MethodHook.MethodHookParam param) {
        Object o = param.thisObject;
        if (!(o instanceof android.app.Activity)) {
            return;
        }
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(new InjectEntry((android.app.Activity) o), 600);
    }

    /** 作业题目页是 H5（HwWebContentAct），onResume 时找到 WebView 注入探针。 */
    static void hookActivity(LoadPackageParam lp) {
        try {
            XposedBridge.hookAllMethods(android.app.Activity.class, "onResume", new Hook("activity"));
            XposedBridge.hookAllMethods(android.app.Activity.class, "onPause", new Hook("activityPause"));
            write("activity hook installed");
        } catch (Throwable t) {
            write("activity hook FAILED: " + t);
        }
    }

    static void onActivityPause(XC_MethodHook.MethodHookParam param) {
        Object o = param.thisObject;
        if (o instanceof android.app.Activity) {
            Instant.onPause((android.app.Activity) o);
            Oral.onPause((android.app.Activity) o);
            ExamInstant.onPause((android.app.Activity) o);
        }
    }

    /** 混淆字段在运行时的名字，仅调试新题型时写入日志。 */
    static void logFields(Class<?> c) {
        try {
            java.lang.StringBuilder sb = new java.lang.StringBuilder("FIELD ");
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                sb.append(f.getName()).append(':').append(f.getType().getSimpleName()).append(' ');
            }
            write(sb.toString());
        } catch (Throwable t) {
            write("FIELD dump fail " + t);
        }
        try {
            for (int level = 0; level < 2; level++) {
                Class<?> cur = level == 0 ? c : c.getSuperclass();
                if (cur == null) continue;
                java.lang.StringBuilder sb = new java.lang.StringBuilder("METHODS " + cur.getSimpleName() + " ");
                for (java.lang.reflect.Method m : cur.getDeclaredMethods()) {
                    String n = m.getName();
                    if (n.startsWith("get") || n.equals("clickSubmit") || n.equals("reqPostParamsHwDoItem")) {
                        sb.append(n).append('/').append(m.getParameterTypes().length).append(' ');
                    }
                }
                write(sb.toString());
            }
        } catch (Throwable t) {
            write("METHOD dump fail " + t);
        }
    }

    static void onActivity(XC_MethodHook.MethodHookParam param) {
        Object o = param.thisObject;
        if (!(o instanceof android.app.Activity)) {
            return;
        }
        android.app.Activity act = (android.app.Activity) o;
        String cn = act.getClass().getName();
        if ("com.ekwing.students.activity.MainActivity".equals(cn)) {
            Welcome.onMainResume(act);
        }
        // 原生朗读题只保留「整体秒做」；是否处理由自动作答选项里对应题型决定。
        if (cn.startsWith("com.ekwing.study.oral.")) {
            Config ac = Config.load(act);
            if ("com.ekwing.study.oral.ReadRememberWordAct".equals(cn)) {
                boolean on = ac.enabled && ac.readWord;
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 整体秒做=" + on);
                }
                sOralAct = act;
                if (on) {
                    Oral.onResume(act);
                }
            } else if ("com.ekwing.study.oral.ReadTextAct".equals(cn)) {
                boolean on = ac.enabled && ac.readText;
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 整体秒做=" + on);
                }
                sOralAct = act;
                if (on) {
                    Oral.onResume(act);
                }
            } else if ("com.ekwing.study.oral.ReadRememberAct".equals(cn)) {
                boolean on = ac.enabled && ac.readTarget;
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 读记目标句整体秒做=" + on);
                    logFields(act.getClass());
                }
                sOralAct = act;
                if (on) {
                    InstantMore.onTargetSentence(act);
                }
            } else if ("com.ekwing.study.oral.OralReplyAct".equals(cn)) {
                boolean on = ac.enabled && ac.oralReply;
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 口头回答问题整体秒做=" + on);
                    logFields(act.getClass());
                }
                sOralAct = act;
                if (on) {
                    InstantMore.onOralReply(act);
                }
            } else if ("com.ekwing.study.oral.DialogueAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 对话跟读整体秒做（实验）");
                    logFields(act.getClass());
                }
                sOralAct = act;
                InstantMore.onDialogue(act);
            } else if ("com.ekwing.study.oral.SceneDialogueAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 情景对话整体秒做（实验）");
                }
                sOralAct = act;
                InstantMore.onSceneDialogue(act);
            } else if ("com.ekwing.study.oral.ParagraphAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 段落朗读整体秒做（实验）");
                }
                sOralAct = act;
                InstantMore.onParagraph(act);
            } else if ("com.ekwing.study.oral.ReadSentenceTwoAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 句子朗读二整体秒做（实验）");
                }
                sOralAct = act;
                InstantMore.onReadSentenceTwo(act);
            } else if ("com.ekwing.study.oral.RequestOrExampleAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 请求或示例整体秒做（实验）");
                }
                sOralAct = act;
                InstantMore.onRequestOrExample(act);
            } else if ("com.ekwing.study.oral.FindTargetAct".equals(cn) && ac.enabled && ac.oralOther) {
                if (act != sOralAct) {
                    write("朗读页 " + cn + " → 找读目标语整体秒做（实验）");
                    logFields(act.getClass());
                }
                sOralAct = act;
                InstantMore.onFindTarget(act);
            } else if (act != sOralAct) {
                sOralAct = act;
                write("朗读页 " + cn + " → 暂未适配");
                toast("这是朗读/口语题，当前题型暂未适配，需要你自己完成");
            }
            return;
        }
        if ("com.ekwing.study.core.exam.ExamAct".equals(cn)) {
            // 真机探查结论：ExamAct 是旧版 Avalon + RequireJS H5，没有 #app.__vue__，
            // 与作业客观题/课文背诵的 Vue 组件树不同，不能直接复用旧探针。
            if (act != sLastAct) {
                sLastAct = act;
                write("听说套题 ExamAct：旧版 Avalon H5，与作业 Vue H5 不同，暂未自动作答");
            }
            if (sEvalMode()) {
                android.webkit.WebView ewv = findWebView(act.getWindow().getDecorView());
                if (ewv != null) {
                    final int eg = ++sProbeGen;
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Probe(ewv, eg), 1200L);
                }
            } else {
                Config ec = Config.load(act);
                if (ec.enabled && ec.exam) {
                    ExamInstant.onResume(act);
                }
            }
            return;
        }
        if (cn.indexOf("studyweb") < 0) {
            return;
        }
        // 换了一个题目页（新 Activity）→ 重置「防重复提交」和时间计数。
        // 注意：不清 sAnswers —— 取题响应可能比 onResume 还早，
        // 清掉会导致「答案还没回来」死等。答案是否属于当前页由 qid 匹配判断。
        if (act != sLastAct) {
            sLastAct = act;
            sLastSubmit = 0;
            sTries = 0;
            sAnsTries = 0;
            sReciteTries = 0;
            write("新题目页 " + cn + " → 重置提交锁");
        }
        android.webkit.WebView wv = findWebView(act.getWindow().getDecorView());
        if (wv == null) {
            write("no webview in " + cn);
            return;
        }
        write("webview found in " + cn);
        final int probeGen = ++sProbeGen;
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(new Probe(wv, probeGen), h5FastStart() ? 160L : 3000L);
    }

    /** 延迟 3 秒等 H5 渲染完，再跑探针。 */
    static class Probe implements Runnable {
        final android.webkit.WebView wv;
        final int gen;

        Probe(android.webkit.WebView w, int gen) {
            this.wv = w;
            this.gen = gen;
        }

        @Override
        public void run() {
            if (gen == sProbeGen) {
                probe(wv, gen);
            }
        }
    }

    // 注意：这里只能用原始类型 implements ValueCallback（不带 <String>）。
    // javac 会为泛型实现生成 Signature 属性，build-tools 34 的 R8 读它会 NPE。
    static class JsCallback implements android.webkit.ValueCallback {
        final String tag;
        final int gen;

        JsCallback(String tag) {
            this.tag = tag;
            this.gen = sProbeGen;
        }

        JsCallback(String tag, int gen) {
            this.tag = tag;
            this.gen = gen;
        }

        @Override
        public void onReceiveValue(Object value) {
            String s = String.valueOf(value);
            write("JS[" + tag + "] " + trim(s));
            if ("recite".equals(tag)) {
                if (gen != sProbeGen || sWv == null) {
                    return;
                }
                if (s != null && s.contains("INSTANT_RECITE_CALLED")) {
                    sLastSubmit = System.currentTimeMillis();
                    sTries = 0;
                    write("instant: 课文背诵本地设定分答案已交给 H5 doSub（真实提交 hwdoitembtk） score="
                            + config().score);
                } else if (s != null && s.contains("NOT_RECITE")) {
                    // 普通客观题页面：回到原本的 Vue 作答探针。
                    probeObjective(sWv, gen);
                } else if (s != null && s.contains("BUSY")) {
                    write("instant: 课文背诵正在提交，忽略重复触发");
                } else if (s != null && s.contains("ERR")) {
                    write("instant: 课文背诵注入脚本报错 " + trim(s));
                } else if (sReciteTries < 60) {
                    // essayRecite 组件还没挂载（或 ansArr/coreList 还没准备好），90ms 后再看。
                    sReciteTries++;
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Retry(gen), 90L);
                } else {
                    write("instant: 等待 essayRecite 组件超时");
                }
            } else if ("sub".equals(tag)) {
                boolean fast = instantFastObjective();
                if (s != null && (s.contains("choice:") || s.contains("fill:")
                        || s.contains("dict:") || s.contains("submitted"))) {
                    sLastSubmit = System.currentTimeMillis();
                    sTries = 0;
                } else if (s != null && s.contains("unsupported:")) {
                    String t = s.substring(s.indexOf("unsupported:") + 12).replace("\"", "");
                    write("朗读/其它题型，提示用户：" + t);
                    toast("这是「" + t + "」题型，需要你自己完成（模块只做客观题）");
                } else if (s != null && s.contains("nomatch:")) {
                    // 页面上的题和手上的答案对不上 → 这一题的答案还没到，等一会儿再试
                    if (sAnsTries < (fast ? 50 : 10) && sWv != null) {
                        sAnsTries++;
                        write("probe: 答案与本题不匹配，第 " + sAnsTries + " 次重试");
                        new android.os.Handler(android.os.Looper.getMainLooper())
                                .postDelayed(new Retry(gen), fast ? 120L : 1500L);
                    } else {
                        write("probe: 一直等不到本题答案，跳过");
                    }
                } else if (s != null && (s.contains("no store") || s.contains("no qus_item")
                        || s.contains("no hw component") || s.contains("no vue"))
                        && sTries < (fast ? 60 : 6) && sWv != null) {
                    sTries++;
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Retry(gen), fast ? 110L : 2000L);
                }
            }
        }
    }

    static void probe(android.webkit.WebView wv) {
        probe(wv, sProbeGen);
    }

    static void probe(android.webkit.WebView wv, int probeGen) {
        if (probeGen != sProbeGen) {
            return;
        }
        sWv = wv;
        if (sEvalMode()) {
            runEval(wv);
            return;
        }
        if (sDumpMode()) {
            dumpState(wv);
            return;
        }
        Config c = config();
        if (!c.enabled) {
            write("probe: 自动作答总开关已关闭，跳过");
            return;
        }
        if (sUnsupported) {
            if (c.objective) submitDictation(wv);
            return;
        }
        if (c.recite) {
            // 朗读题只保留整体秒做：先看页面是不是 H5「课文背诵」。
            wv.evaluateJavascript(buildReciteFastJs(c.score), new JsCallback("recite", probeGen));
            return;
        }
        if (c.objective) {
            probeObjective(wv, probeGen);
        } else {
            write("probe: 当前题型未启用自动作答，跳过");
        }
    }

    /** 秒过开启时，普通客观题仍走这里：正确答案 + 极速轮询。 */
    static void probeObjective(android.webkit.WebView wv, int probeGen) {
        if (probeGen != sProbeGen) {
            return;
        }
        sWv = wv;
        if (!objectiveActive()) {
            return;
        }
        if (sAnswers == null || sAnswers.length == 0) {
            // 新题目的取题响应可能晚于 onResume，这里等一会儿再试，别直接放弃
            boolean fast = instantFastObjective();
            if (sAnsTries < (fast ? 60 : 10)) {
                sAnsTries++;
                write("probe: 答案还没回来，第 " + sAnsTries + " 次重试");
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(new Retry(probeGen), fast ? 120L : 1500L);
            } else {
                write("probe: 等不到答案，放弃（可重启 App 重试）");
            }
            return;
        }
        if (System.currentTimeMillis() - sLastSubmit < 8000) {
            write("probe: 刚提交过，跳过（防重复交卷）");
            return;
        }
        String arr = new org.json.JSONArray(java.util.Arrays.asList(sAnswers)).toString();
        String js = "(function(m,wm,arr){"
                + "var root=document.querySelector('#app');"
                + "var vm=root&&root.__vue__;"
                + "if(!vm)return 'no vue';"
                + "var st=null;"
                + "try{st=vm.$store?vm.$store.state:null;}catch(e){}"
                + "if(!st)return 'no store';"
                + "var t=null;"
                + "function walk(v,d){"
                + "if(!v||d>9)return;"
                + "var mm=(v.$options&&v.$options.methods)||{};"
                + "if(typeof mm.doSub==='function'){"
                + "var dd='';try{dd=v.doType||(v.$options.propsData&&v.$options.propsData.doType)||'';}catch(e){}"
                + "if(!t)t=v;"
                + "if(dd){t=v;return;}}"
                + "var ch=v.$children||[];"
                + "for(var i=0;i<ch.length;i++)walk(ch[i],d+1);}"
                + "walk(vm,0);"
                + "if(!t)return 'no hw component';"
                + "var dt='';"
                + "try{dt=t.doType||(t.$options.propsData&&t.$options.propsData.doType)||'';}catch(e){}"
                + "if(/read|speech|record|recite|follow|dubbing|aloud/i.test(dt))"
                + "return 'unsupported:'+dt;"
                + "var choice=/Choice|SlideTab|Judge/i.test(dt);"
                + "var qs=(st.list&&st.list.question&&st.list.question.qus_item)||[];"
                + "if(!qs.length)return 'no qus_item';"
                + "var multi=0;"
                + "for(var i=0;i<qs.length;i++){var w=wm[String(qs[i].id)];if(w&&w.length>1)multi++;}"
                + "if(multi>0){"
                + "var groups=[],total=0;"
                + "for(var i=0;i<qs.length;i++){var w=wm[String(qs[i].id)]||[];groups.push(w.length);total+=w.length;}"
                + "var ai=(typeof st.activeIndex==='number'&&st.activeIndex<qs.length)?st.activeIndex:0;"
                + "var start=0;for(var i=0;i<ai;i++)start+=groups[i];"
                + "var ins=document.querySelectorAll('.input-model');"
                + "var cur=wm[String(qs[ai].id)]||[];"
                + "for(var j=0;j<cur.length&&start+j<ins.length;j++){"
                + "try{ins[start+j].style.webkitUserModify='read-write';"
                + "ins[start+j].textContent=cur[j];"
                + "ins[start+j].dispatchEvent(new Event('input',{bubbles:true}));}catch(e){}}"
                + "var comp=null;"
                + "(function findArr(v,d){if(!v||comp||d>9)return;"
                + "if(v.$data&&v.$data.ansArr)comp=v;"
                + "var ch=v.$children||[];for(var i=0;i<ch.length&&!comp;i++)findArr(ch[i],d+1);})(vm,0);"
                + "if(comp){try{comp.ansArr=cur.slice();}catch(e){}}"
                + "st.ansMap=st.ansMap||{};"
                + "for(var i=0;i<qs.length;i++){"
                + "var w=wm[String(qs[i].id)]||[];"
                + "try{vm.$set(st.ansMap,String(qs[i].id),w.slice());}catch(e){st.ansMap[String(qs[i].id)]=w.slice();}}"
                + "var fn0=dt+'Sub';"
                + "if(typeof t[fn0]!=='function')return 'no method '+fn0;"
                + "try{t[fn0]();return 'multi:'+total+' via '+fn0+' page '+ai;}"
                + "catch(e){return 'err:'+e;}"
                + "}"
                + "var vals=[],hit=0;"
                + "for(var i=0;i<qs.length;i++){"
                + "var a=m[String(qs[i].id)]||arr[i]||'';"
                + "if(m[String(qs[i].id)])hit++;"
                + "if(choice){"
                + "var ord=qs[i].orders;"
                + "if(typeof ord==='string'){try{ord=JSON.parse(ord);}catch(e){ord=[];}}"
                + "if(!ord||typeof ord.length!=='number')ord=[];"
                + "var k=a.charCodeAt(0)-65;"
                + "vals.push(ord[k]||a);"
                + "}else{vals.push(a);}}"
                + "if(hit===0&&qs.length>0)return 'nomatch:'+qs.length;"
                + "if(choice){"
                + "for(var j=0;j<vals.length;j++){"
                + "try{t.$set(t.hwAnswer,j,vals[j]);}catch(e){}"
                + "try{t.$set(st.hwAnswer,j,vals[j]);}catch(e){}}"
                + "}else{"
                + "st.ansMap=st.ansMap||{};"
                + "for(var j=0;j<vals.length;j++){"
                + "vm.$set(st.ansMap,String(qs[j].id),new Array(vals[j]));"
                + "try{t.$set(t.hwAnswer,j,vals[j]);}catch(e){}}}"
                + "var fn=dt+'Sub';"
                + "if(typeof t[fn]!=='function')return 'no method '+fn;"
                + "try{t[fn]();return (choice?'choice:':'fill:')+hit+'/'+vals.length+' via '+fn;}"
                + "catch(e){return 'err:'+e;}"
                + "})(" + sAnswerMap + "," + sWordMap + "," + arr + ")";
        wv.evaluateJavascript(js, new JsCallback("sub", probeGen));
    }

    /**
     * H5 课文背诵（Vue essayRecite）秒做脚本。只填该组件自己的录答数据模型：
     * ansArr 28 句，每句 score/pronunciation/integrity/fluency=设定分数，再调它原有的 doSub()
     * 发送 hwdoitembtk。网络请求/路由/成绩页仍由 H5 自己处理，不调用录音和评测 SDK。
     */
    static String buildReciteFastJs(int localScore) {
        int score = Math.max(0, Math.min(100, localScore));
        return "(function(){try{"
                + "var root=document.querySelector('#app'),vm=root&&root.__vue__;"
                + "if(!vm)return 'EARLY';var c=null;"
                + "function walk(v,d){if(!v||c||d>10)return;var n='';try{n=(v.$options.name||v.$options._componentTag||'')}catch(e){}"
                + "if(n==='essayRecite'){c=v;return}var ch=v.$children||[];for(var i=0;i<ch.length;i++)walk(ch[i],d+1)}"
                + "walk(vm,0);if(!c)return 'NOT_RECITE';if(c.isSubmitting)return 'BUSY';"
                + "var src=c.ansArr||[],cores=c.coreList||[];if(!src.length||!cores.length)return 'EARLY_DATA';"
                + "var arr=[];for(var i=0;i<src.length;i++){var s=src[i]||{},core=cores[i]||{};var it=Object.assign({},s);"
                + "it.id=core.id||s.id;"
                + "it.answer=core.answer_real_text||core.answer||core.realTxt||s.realTxt||s.text||'';"
                + "it.audio='';it._from='unisound';it.recordId='instant_'+i;it.record_duration=core.duration||1000;"
                + "it.score='" + score + "';it.pronunciation=" + score
                + ";it.integrity=" + score + ";it.fluency=" + score + ";arr.push(it);}"
                + "c.$set(c,'ansArr',arr);var scores=[];for(var j=0;j<arr.length;j++)scores.push(" + score + ");"
                + "c.$set(c,'itemScoreData',scores);"
                + "c.canSubFlag=true;c.isSubmitting=false;c.subPopFlag=false;c.recording=false;"
                + "try{c.doSub()}catch(e){return 'ERR '+e}"
                + "return 'INSTANT_RECITE_CALLED n='+arr.length;"
                + "}catch(e){return 'ERR '+e}})()";
    }

    /** 在主线程弹一句提示。 */
    static void toast(String msg) {
        final String m = msg;
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Toaster(m));
        } catch (Throwable ignore) {
        }
    }

    /** 静态嵌套类，避免匿名内部类让 d8 崩。 */
    static class Toaster implements Runnable {
        final String m;

        Toaster(String m) {
            this.m = m;
        }

        @Override
        public void run() {
            try {
                android.widget.Toast.makeText(sCtx, m,
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable ignore) {
            }
        }
    }

    /**
     * 读总开关。两种形态都能用：
     *  - 内嵌进 App（patch/LSPatch）：直接读 App 自己的 SharedPreferences，无需 root
     *  - 独立模块（LSPosed）：App 里没有这个键，回退到 ekwingx.off 标志文件（需要 root 写入）
     */
    static boolean autoEnabled() {
        try {
            if (sCtx == null) {
                return true;
            }
            boolean on = sCtx.getSharedPreferences("ekwingx", 0)
                    .getBoolean("auto", true);
            if (!on) {
                write("autoEnabled=false（App 偏好）");
                return false;
            }
            java.io.File off = new java.io.File(sCtx.getExternalFilesDir(null), "ekwingx.off");
            if (off.exists()) {
                write("autoEnabled=false（ekwingx.off 存在）");
                return false;
            }
            return true;
        } catch (Throwable t) {
            write("autoEnabled err: " + t);
            return true;
        }
    }

    /** 放一个 ekwingx.dump 文件就切到「只 dump 不提交」的调试模式。 */
    static boolean sDumpMode() {
        try {
            return sCtx != null
                    && new File(sCtx.getExternalFilesDir(null), "ekwingx.dump").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 找可用的调试脚本：优先 App 内部目录（/data/user/0/<pkg>/files，root 可写、App 可读），
     *  其次外部目录（部分机型上 shell/root 创建的外部文件 App 读不到，会 EACCES）。 */
    static File findEval() {
        try {
            if (sCtx != null) {
                File in = new File(sCtx.getFilesDir(), "ekwingx.eval.js");
                if (in.isFile() && in.length() > 0) {
                    return in;
                }
            }
            if (sEval != null && sEval.isFile() && sEval.length() > 0) {
                return sEval;
            }
        } catch (Throwable t) {
            // ignore
        }
        return null;
    }

    /** 有 ekwingx.eval.js 就进入「执行自定义 JS」调试模式。 */
    static boolean sEvalMode() {
        return findEval() != null;
    }

    /** 读文件里的 JS 丢给页面执行；结果由 JsCallback 写进日志（tag=eval）。 */
    static void runEval(android.webkit.WebView wv) {
        File f = findEval();
        if (f == null) {
            write("eval: file not found");
            return;
        }
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && bos.size() < 200000) {
                bos.write(buf, 0, n);
            }
            in.close();
            String js = new String(bos.toByteArray(), "UTF-8");
            write("eval: loaded " + js.length() + " chars from " + f);
            wv.evaluateJavascript(js, new JsCallback("eval"));
        } catch (Throwable t) {
            write("eval fail: " + t);
        }
    }

    static void dumpState(android.webkit.WebView wv) {
        String js = "(function(){"
                + "var root=document.querySelector('#app');"
                + "var vm=root&&root.__vue__;"
                + "if(!vm)return 'no vue';"
                + "var st=(vm.$store&&vm.$store.state)||null;"
                + "var out={hw:st?JSON.stringify(st.hwAnswer||null).slice(0,200):'-',"
                + "ansMap:st?JSON.stringify(st.ansMap||null).slice(0,200):'-'};"
                + "var comps=[];"
                + "function walk(v,d){"
                + "if(!v||d>9)return;"
                + "try{"
                + "var mm=(v.$options&&v.$options.methods)||{};"
                + "if(v.$data&&(v.$data.inputList||v.$data.ans)){"
                + "var subs=[];for(var k in mm){if(/Sub|sub/.test(k))subs.push(k);}"
                + "comps.push({d:d,kind:'dict',subs:subs.slice(0,14),"
                + "ans:JSON.stringify(v.$data.ans||null).slice(0,160),"
                + "inputList:JSON.stringify(v.$data.inputList||null).slice(0,160),"
                + "listenInput:JSON.stringify(v.$data.listenInput||null).slice(0,80),"
                + "total:v.$data.total,"
                + "keys:Object.keys(v.$data).slice(0,16)});}"
                + "if(typeof mm.doSub==='function'){"
                + "var dt='';try{dt=v.doType||(v.$options.propsData&&v.$options.propsData.doType)||'';}catch(e){}"
                + "comps.push({d:d,doType:dt,"
                + "hw:JSON.stringify(v.hwAnswer||null).slice(0,80),"
                + "listLen:((v.list&&v.list.question&&v.list.question.qus_item)||[]).length,"
                + "keys:Object.keys(v.$data||{}).slice(0,14)});}}catch(e){}"
                + "var ch=v.$children||[];for(var i=0;i<ch.length;i++)walk(ch[i],d+1);}"
                + "walk(vm,0);out.comps=comps;"
                + "return JSON.stringify(out);})()";
        wv.evaluateJavascript(js, new JsCallback("dump"));
    }

    /** 听写：ans[i] 逐词写入，再调组件自己的 doSub()。 */
    static void submitDictation(android.webkit.WebView wv) {
        if (sAnswers == null || sAnswers.length == 0) {
            write("dict: 无答案");
            return;
        }
        String words = new org.json.JSONArray(java.util.Arrays.asList(sAnswers)).toString();
        String js = "(function(w){"
                + "var root=document.querySelector('#app');"
                + "var vm=root&&root.__vue__;"
                + "if(!vm)return 'no vue';"
                + "var t=null;"
                + "function walk(v,d){"
                + "if(!v||t||d>9)return;"
                + "try{var a=v.$data&&v.$data.ans;"
                + "if(a&&Object.prototype.toString.call(a)==='[object Array]'"
                + "&&typeof v.doSub==='function'){t=v;return;}}catch(e){}"
                + "var ch=v.$children||[];"
                + "for(var i=0;i<ch.length&&!t;i++)walk(ch[i],d+1);}"
                + "walk(vm,0);"
                + "if(!t)return 'no dict component';"
                + "var n=Math.min(w.length,t.ans.length);"
                + "for(var i=0;i<n;i++){"
                + "try{t.$set(t.ans,i,w[i]);}catch(e){}"
                + "try{if(t.listenInput&&t.listenInput[i])t.$set(t.listenInput[i],'_value',w[i]);}catch(e){}}"
                + "try{t.doSub();return 'dict:'+n+'/'+w.length;}"
                + "catch(e){return 'err:'+e;}"
                + "})(" + words + ")";
        wv.evaluateJavascript(js, new JsCallback("sub"));
    }

    /** 在设置列表里找到「检测新版本」那一行，紧跟着插入我们自己的入口。 */
    static class InjectEntry implements Runnable {
        final android.app.Activity act;

        InjectEntry(android.app.Activity a) {
            this.act = a;
        }

        @Override
        public void run() {
            try {
                android.view.View root = act.getWindow().getDecorView();
                if (root.findViewWithTag("ekwingx_entry") != null) {
                    return;
                }
                android.widget.TextView anchor = findText(root, "检测新版本");
                if (anchor == null) {
                    write("settings: 没找到锚点行");
                    return;
                }
                android.view.View row = anchor;
                android.view.ViewGroup list = null;
                for (int i = 0; i < 8; i++) {
                    if (!(row.getParent() instanceof android.view.View)) {
                        break;
                    }
                    android.view.View parent = (android.view.View) row.getParent();
                    if (parent instanceof android.view.ViewGroup) {
                        android.view.ViewGroup g = (android.view.ViewGroup) parent;
                        // 设置页真正的行容器：ScrollView 下的垂直 LinearLayout（十几行）
                        if (g.getClass().getName().contains("LinearLayout")
                                && g.getChildCount() >= 6) {
                            list = g;
                            break;
                        }
                    }
                    row = parent;
                }
                if (list == null) {
                    write("settings: 没找到列表容器");
                    return;
                }
                android.view.View mine = buildRow();
                mine.setTag("ekwingx_entry");
                list.addView(mine, list.indexOfChild(row) + 1);
                write("settings: 入口已插入（容器 " + list.getClass().getSimpleName()
                        + "，共 " + list.getChildCount() + " 行）");
            } catch (Throwable t) {
                write("settings inject fail: " + t);
            }
        }

        private android.view.View buildRow() {
            float d = act.getResources().getDisplayMetrics().density;
            android.widget.LinearLayout row = new android.widget.LinearLayout(act);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding((int) (20 * d), (int) (18 * d), (int) (16 * d), (int) (18 * d));

            android.widget.TextView title = new android.widget.TextView(act);
            title.setText("ekwingX");
            title.setTextSize(16);
            title.setTextColor(0xFF333333);
            row.addView(title, new android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            android.widget.TextView arrow = new android.widget.TextView(act);
            arrow.setText("›");
            arrow.setTextSize(20);
            arrow.setTextColor(0xFFBBBBBB);
            row.addView(arrow);

            row.setOnClickListener(new OpenSettings(act));
            return row;
        }
    }

    /** 点这一行 → 在宿主内弹出模块面板。用静态嵌套类，匿名内部类会让 d8 崩。 */
    static class OpenSettings implements android.view.View.OnClickListener {
        final android.app.Activity act;

        OpenSettings(android.app.Activity a) {
            this.act = a;
        }

        @Override
        public void onClick(android.view.View v) {
            try {
                ModuleDialog.show(act);
            } catch (Throwable t) {
                write("open panel fail: " + t);
            }
        }
    }

    /** 面板里的「关于 · 检查更新」按钮 → About 面板。 */
    static class OpenAbout implements android.view.View.OnClickListener {
        final android.app.Activity act;

        OpenAbout(android.app.Activity a) {
            this.act = a;
        }

        @Override
        public void onClick(android.view.View v) {
            try {
                About.show(act);
            } catch (Throwable t) {
                write("about fail: " + t);
            }
        }
    }

    /**
     * 模块面板。刻意用 Dialog 而不是 Activity：
     * patch 进宿主 App 后，宿主的清单里没有我们的 Activity，启动会失败；
     * Dialog 只依赖当前 Activity 的 Context，两种形态都能用。
     */
    static class ModuleDialog {
        static void show(final android.app.Activity act) {
            MaterialSheet sheet = new MaterialSheet(act, "ekwingX", "自动化设置 · 仅限本人账号", "MODULE");
            final AutoPanel panel = new AutoPanel(act, null, false);
            sheet.body.addView(panel, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            final android.widget.TextView tip = new android.widget.TextView(act);
            tip.setTextSize(12.5f);
            tip.setTextColor(Ui.ON_TERTIARY_CONTAINER);
            tip.setIncludeFontPadding(false);
            tip.setLineSpacing(Ui.dp(act, 3), 1f);
            updateTip(tip, act);
            LinearLayout note = Ui.card(act, Ui.TERTIARY_CONTAINER, 20f, 16);
            android.widget.TextView noteTitle = Ui.text(act, "使用说明", 13f, Ui.ON_TERTIARY_CONTAINER, true);
            note.addView(noteTitle);
            tip.setPadding(0, Ui.dp(act, 5), 0, 0);
            note.addView(tip);
            LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            noteLp.topMargin = Ui.dp(act, 12);
            sheet.body.addView(note, noteLp);

            final android.widget.Button aboutBtn = new android.widget.Button(act);
            aboutBtn.setText("关于与检查更新");
            Ui.styleButton(aboutBtn, Ui.SECONDARY_CONTAINER, Ui.ON_SECONDARY_CONTAINER, false);
            aboutBtn.setOnClickListener(new OpenAbout(act));
            LinearLayout.LayoutParams aboutLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 50));
            aboutLp.topMargin = Ui.dp(act, 16);
            sheet.body.addView(aboutBtn, aboutLp);

            About.autoCheck(act);
            sheet.setNeutral("清空日志", new ClearLog(act));
            sheet.setPositive("完成", new CommitScore(panel));
            sheet.show();
        }

        static LinearLayout settingRow(android.app.Activity act, String title, String supporting,
                                       android.widget.Switch sw) {
            LinearLayout row = Ui.row(act);
            row.setPadding(Ui.dp(act, 14), Ui.dp(act, 14), Ui.dp(act, 10), Ui.dp(act, 14));
            row.setBackground(Ui.rounded(Ui.SURFACE_LOW, 22f, act));
            LinearLayout col = Ui.column(act);
            col.addView(Ui.text(act, title, 17f, Ui.ON_SURFACE, true));
            android.widget.TextView s = Ui.text(act, supporting, 12.5f, Ui.ON_SURFACE_VARIANT, false);
            s.setLineSpacing(Ui.dp(act, 2), 1f);
            s.setPadding(0, Ui.dp(act, 4), 0, 0);
            col.addView(s);
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = Ui.dp(act, 10);
            row.addView(sw, slp);
            row.setOnClickListener(new ToggleRow(sw));
            return row;
        }

        static void updateTip(android.widget.TextView tip, android.app.Activity act) {
            tip.setText("点「自动作答选项」展开，可按题型启用或关闭。\n"
                    + "客观题可选「模拟手动」或「整体秒做」；朗读题只有整体秒做，分数可在 0–100 设置。\n"
                    + "秒做分数只在本机写入，不调用真实评测 SDK，不代表真实发音水平，提交是否被认可没有保证。");
        }
    }

    static class CommitScore implements android.view.View.OnClickListener {
        final AutoPanel panel;

        CommitScore(AutoPanel panel) {
            this.panel = panel;
        }

        @Override
        public void onClick(android.view.View v) {
            panel.commitScore();
        }
    }

    static class ToggleRow implements android.view.View.OnClickListener {
        final android.widget.Switch sw;

        ToggleRow(android.widget.Switch sw) {
            this.sw = sw;
        }

        @Override
        public void onClick(android.view.View v) {
            sw.toggle();
        }
    }

    static class InstantToggleListener implements android.widget.CompoundButton.OnCheckedChangeListener {
        final android.content.SharedPreferences sp;
        final android.app.Activity act;

        InstantToggleListener(android.content.SharedPreferences sp, android.app.Activity act) {
            this.sp = sp;
            this.act = act;
        }

        @Override
        public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
            try {
                sp.edit().putBoolean("instant", checked).apply();
                java.io.File marker = new java.io.File(act.getExternalFilesDir(null), "ekwingx.instant");
                if (checked) {
                    marker.createNewFile();
                } else {
                    marker.delete();
                }
            } catch (Throwable t) {
                write("instant toggle fail: " + t);
            }
            android.widget.Toast.makeText(act,
                    checked ? "已开启整套秒过：本地98分，不调用真实评测" : "已关闭整套秒过",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    static class ToggleListener implements android.widget.CompoundButton.OnCheckedChangeListener {
        final android.content.SharedPreferences sp;
        final android.widget.TextView tip;
        final android.app.Activity act;

        ToggleListener(android.content.SharedPreferences sp, android.widget.TextView tip,
                       android.app.Activity act) {
            this.sp = sp;
            this.tip = tip;
            this.act = act;
        }

        @Override
        public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
            sp.edit().putBoolean("auto", checked).apply();
            // 顺手清掉/补上标志文件，兼容独立模块形态
            try {
                java.io.File off = new java.io.File(act.getExternalFilesDir(null), "ekwingx.off");
                if (checked) {
                    off.delete();
                } else {
                    off.createNewFile();
                }
            } catch (Throwable ignore) {
            }
            android.widget.Toast.makeText(act, checked ? "已开启自动作答" : "已关闭自动作答",
                    android.widget.Toast.LENGTH_SHORT).show();
            ModuleDialog.updateTip(tip, act);
        }
    }

    /** 清空日志（在宿主进程里，直接有权限）。 */
    static class ClearLog implements android.view.View.OnClickListener {
        final android.app.Activity act;

        ClearLog(android.app.Activity act) {
            this.act = act;
        }

        @Override
        public void onClick(android.view.View d) {
            try {
                java.io.File f = new java.io.File(act.getExternalFilesDir(null), "ekwingx.log");
                new java.io.FileOutputStream(f, false).close();
                android.widget.Toast.makeText(act, "日志已清空",
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                android.widget.Toast.makeText(act, "清空失败：" + t,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }

    static android.widget.TextView findText(android.view.View v, String text) {
        if (v instanceof android.widget.TextView) {
            CharSequence cs = ((android.widget.TextView) v).getText();
            if (cs != null && text.contentEquals(cs.toString().trim())) {
                return (android.widget.TextView) v;
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.widget.TextView r = findText(g.getChildAt(i), text);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 页面 Vue 还没挂载时，隔 2 秒再试。 */
    static class Retry implements Runnable {
        final int gen;

        Retry(int gen) {
            this.gen = gen;
        }

        @Override
        public void run() {
            if (sWv != null && gen == sProbeGen) {
                probe(sWv, gen);
            }
        }
    }

    /** 在 Vue 组件树里找到带 doSub 的组件并调用（等价于用户点「完成 → 确定」）。 */
    static class Submitter implements Runnable {
        final android.webkit.WebView wv;

        Submitter(android.webkit.WebView wv) {
            this.wv = wv;
        }

        @Override
        public void run() {
            String js = "(function(){"
                    + "var root=document.querySelector('#app');"
                    + "var vm=root&&root.__vue__;"
                    + "if(!vm)return 'no root';"
                    + "var target=null;"
                    + "function walk(v,d){"
                    + "if(!v||target||d>8)return;"
                    + "if(typeof v.doSub==='function'&&v.$refs&&v.$refs.proccBar){target=v;return;}"
                    + "var ch=v.$children||[];"
                    + "for(var i=0;i<ch.length&&!target;i++)walk(ch[i],d+1);}"
                    + "walk(vm,0);"
                    + "if(!target)return 'no doSub';"
                    + "try{target.doSub();return 'ok';}catch(e){return 'err:'+e;}"
                    + "})()";
            wv.evaluateJavascript(js, new JsCallback("doSub"));
            // 兜底：1.5 秒后如果还停在答题页，就模拟一次不冒泡的 tap
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new TapText(wv, "完成"), 1500);
        }
    }

    /** 派发不冒泡的 touch 事件 + click，避免触发滑动手势。 */
    static class TapText implements Runnable {
        final android.webkit.WebView wv;
        final String text;

        TapText(android.webkit.WebView wv, String text) {
            this.wv = wv;
            this.text = text;
        }

        @Override
        public void run() {
            String js = "(function(t){"
                    + "var n=document.querySelectorAll('*');"
                    + "for(var i=0;i<n.length;i++){var e=n[i];"
                    + "if(e.children.length)continue;"
                    + "if((e.textContent||'').trim()!==t)continue;"
                    + "try{"
                    + "e.dispatchEvent(new Event('touchstart',{bubbles:false}));"
                    + "e.dispatchEvent(new Event('touchend',{bubbles:false}));"
                    + "}catch(x){}"
                    + "e.click();return 'ok';}"
                    + "return 'nf';})('" + text + "')";
            wv.evaluateJavascript(js, new JsCallback("tap:" + text));
            if ("完成".equals(text)) {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(new TapText(wv, "确定"), 1500);
            }
        }
    }

    /** 按文字找元素并点击（H5 里按钮都是 div/span）。 */
    static class Clicker implements Runnable {
        final android.webkit.WebView wv;
        final String text;

        Clicker(android.webkit.WebView wv, String text) {
            this.wv = wv;
            this.text = text;
        }

        @Override
        public void run() {
            // 这个 H5 用的是 mobListener("tap")，监听 touchstart/touchend，
            // 单纯 element.click() 不会触发提交，所以两种都派发一遍。
            String js = "(function(t){"
                    + "var n=document.querySelectorAll('*');"
                    + "for(var i=0;i<n.length;i++){var e=n[i];"
                    + "if(e.children.length)continue;"
                    + "if((e.textContent||'').trim()!==t)continue;"
                    + "try{"
                    + "e.dispatchEvent(new Event('touchstart',{bubbles:true}));"
                    + "e.dispatchEvent(new Event('touchend',{bubbles:true}));"
                    + "}catch(x){}"
                    + "e.click();"
                    + "return 'ok';}"
                    + "return 'not found';})('" + text + "')";
            wv.evaluateJavascript(js, new JsCallback("click:" + text));
            if ("完成".equals(text)) {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(new Clicker(wv, "确定"), 1800);
            }
        }
    }

    static android.webkit.WebView findWebView(android.view.View v) {
        if (v instanceof android.webkit.WebView) {
            return (android.webkit.WebView) v;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.webkit.WebView r = findWebView(g.getChildAt(i));
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 抓「取题 JSON 被解析成哪个类」，用来定位作答模型。 */
    static void hookJson(LoadPackageParam lp) {
        try {
            Class<?> c = XposedHelpers.findClass("f.e.f.a.a", lp.classLoader);
            XposedBridge.hookAllMethods(c, "d", new Hook("json"));   // (String, Class)
            XposedBridge.hookAllMethods(c, "e", new Hook("json"));   // (String, Type)
            write("json hook installed");
        } catch (Throwable t) {
            write("json hook FAILED: " + t);
        }
    }

    /** 统一的 hook 回调：按 kind 分发，避免为每个方法建一个匿名类。 */
    static class Hook extends XC_MethodHook {
        final String kind;

        Hook(String kind) {
            this.kind = kind;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                if ("app".equals(kind)) {
                    onApp(param);
                } else if ("okhttp".equals(kind)) {
                    onOkHttp(param);
                } else if ("json".equals(kind)) {
                    onJson(param);
                } else if ("activity".equals(kind)) {
                    onActivity(param);
                } else if ("activityPause".equals(kind)) {
                    onActivityPause(param);
                } else if ("settings".equals(kind)) {
                    onSettings(param);
                } else {
                    onCallback(param);
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + "hook error: " + t);
            }
        }
    }

    static void hookApp(LoadPackageParam lp) {
        try {
            XposedBridge.hookAllMethods(Application.class, "onCreate", new Hook("app"));
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook app fail: " + t);
        }
    }

    static void hookOkHttp(LoadPackageParam lp) {
        try {
            Class<?> chain = XposedHelpers.findClass(
                    "okhttp3.internal.http.RealInterceptorChain", lp.classLoader);
            XposedBridge.hookAllMethods(chain, "proceed", new Hook("okhttp"));
            write("okhttp hook installed");
        } catch (Throwable t) {
            write("okhttp hook FAILED: " + t);
        }
    }

    static void hookAppCallback(LoadPackageParam lp) {
        try {
            Class<?> cb = XposedHelpers.findClass(
                    "com.ekwing.http.common.imp.BaseCallBack", lp.classLoader);
            XposedBridge.hookAllMethods(cb, "onSuccess", new Hook("callback"));
            write("app callback hook installed");
        } catch (Throwable t) {
            write("app callback hook skipped: " + t);
        }
    }

    static void onApp(XC_MethodHook.MethodHookParam param) {
        try {
            Application app = (Application) param.thisObject;
            sCtx = app.getApplicationContext();
            File dir = sCtx.getExternalFilesDir(null);
            if (dir != null) {
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                sLog = new File(dir, "ekwingx.log");
                sEval = new File(dir, "ekwingx.eval.js");
            }
            write("=== app started, log=" + sLog + " ===");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "ctx fail: " + t);
        }
    }

    static void onOkHttp(XC_MethodHook.MethodHookParam param) {
        Object resp = param.getResult();
        Object req = param.args.length > 0 ? param.args[0] : null;
        if (resp == null || req == null) {
            return;
        }
        String url = String.valueOf(XposedHelpers.callMethod(req, "url"));
        if (!interesting(url)) {
            return;
        }
        String method = (String) XposedHelpers.callMethod(req, "method");
        Object code = XposedHelpers.callMethod(resp, "code");
        String body = "";
        try {
            Object bodyObj = XposedHelpers.callMethod(resp, "peekBody", (long) (1 << 20));
            if (bodyObj != null) {
                byte[] raw = (byte[]) XposedHelpers.callMethod(bodyObj, "bytes");
                body = decode(raw);
            }
        } catch (Throwable ignore) {
            // 响应体可能已经流式消费掉，拿不到就算了
        }
        write(">>> " + method + " " + url + "  [" + code + "]");
        write(trim(body));
        logRequestBody(req);
        if (url.indexOf("getacpfcontent") >= 0) {
            parseAnswers(body);
        }
        if (body != null && body.indexOf("word_list") >= 0) {
            Oral.parseWordList(body);
        }
    }

    /** 把请求体也记下来，用来确认提交时到底发了什么字段。 */
    static void logRequestBody(Object req) {
        try {
            Object rb = XposedHelpers.callMethod(req, "body");
            if (rb == null) {
                return;
            }
            Class<?> cl = rb.getClass().getClassLoader() != null
                    ? XposedHelpers.findClass("okio.Buffer", rb.getClass().getClassLoader())
                    : Class.forName("okio.Buffer");
            Object buf = XposedHelpers.newInstance(cl);
            XposedHelpers.callMethod(rb, "writeTo", buf);
            String s = (String) XposedHelpers.callMethod(buf, "readUtf8");
            if (s != null && s.length() > 0) {
                write("REQ " + trim(s));
            }
        } catch (Throwable t) {
            write("req body skip: " + t);
        }
    }

    /** 从取题响应里抽出 qus_item[].answer，存成按题序的数组。 */
    static void parseAnswers(String body) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(body);
            org.json.JSONArray data = root.getJSONArray("data");
            if (data.length() == 0) {
                return;
            }
            org.json.JSONObject blk = data.getJSONObject(0);
            org.json.JSONObject qobj = blk.optJSONObject("question");
            if (qobj == null) {
                // 听写类：data[0].ques_item[].text
                org.json.JSONArray words = blk.optJSONArray("ques_item");
                if (words != null && words.length() > 0) {
                    String[] w = new String[words.length()];
                    for (int i = 0; i < words.length(); i++) {
                        w[i] = words.getJSONObject(i).optString("text", "");
                    }
                    sAnswers = w;
                    sChoice = false;
                    sUnsupported = true;
                    write("dictation content: n=" + w.length + "（暂不支持自动作答）");
                    return;
                }
                sAnswers = null;
                sUnsupported = false;
                write("content shape unknown, 清空答案");
                return;
            }
            org.json.JSONArray qus = qobj.getJSONArray("qus_item");
            String[] out = new String[qus.length()];
            String[] orders = new String[qus.length()];
            boolean choice = false;
            int multi = 0;
            org.json.JSONObject byId = new org.json.JSONObject();
            org.json.JSONObject wById = new org.json.JSONObject();
            for (int i = 0; i < qus.length(); i++) {
                org.json.JSONObject item = qus.getJSONObject(i);
                String raw = item.optString("answer", "");
                String a = raw;
                org.json.JSONArray words = null;
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(raw);
                    if (arr.length() > 0) {
                        words = new org.json.JSONArray();
                        for (int k = 0; k < arr.length(); k++) {
                            String w = arr.optString(k, "").trim();
                            int s2 = w.indexOf("||");
                            if (s2 > 0) {
                                w = w.substring(0, s2).trim();
                            }
                            words.put(w);
                        }
                        a = words.optString(0, "");
                    }
                } catch (Throwable ignore) {
                }
                a = a.replace("[", "").replace("]", "").trim();
                // 翼课用 || 分隔「多个可接受答案」，提交其中一个即可；
                // 整串提交会被判错（回执里 ans 与 std_ans 相同但 right=0）。
                int sep = a.indexOf("||");
                if (sep > 0) {
                    a = a.substring(0, sep).trim();
                }
                if (words == null) {
                    words = new org.json.JSONArray();
                    words.put(a);
                }
                if (words.length() > 1) {
                    multi++;
                }
                out[i] = a;
                orders[i] = item.optString("orders", "[]");
                byId.put(String.valueOf(item.opt("id")), a);
                wById.put(String.valueOf(item.opt("id")), words);
                org.json.JSONArray its = item.optJSONArray("items");
                if (its != null && its.length() > 0) {
                    choice = true;
                }
            }
            sAnswers = out;
            sOrders = orders;
            sChoice = choice;
            sUnsupported = false;
            sAnswerMap = byId.toString();
            sWordMap = wById.toString();
            if (multi > 0) {
                write("multi-blank items: " + multi + "/" + out.length);
            }
            write("answers parsed: n=" + out.length + " choice=" + choice
                    + " first=" + (out.length > 0 ? out[0] : "-"));
        } catch (Throwable t) {
            write("parse answers fail: " + t);
        }
    }

    /** 服务端多半是 gzip，peekBody 拿到的是压缩后的原始字节，这里解一下。 */
    static String decode(byte[] raw) throws Exception {
        if (raw == null || raw.length == 0) {
            return "";
        }
        if (raw.length > 2 && (raw[0] & 0xFF) == 0x1f && (raw[1] & 0xFF) == 0x8b) {
            GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(raw));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY * 4) {
                    break;
                }
            }
            in.close();
            return new String(out.toByteArray(), "UTF-8");
        }
        return new String(raw, "UTF-8");
    }

    static void onCallback(XC_MethodHook.MethodHookParam param) {
        if (param.args.length > 0 && param.args[0] instanceof String) {
            write("<<< callback " + trim((String) param.args[0]));
        }
    }

    /** 只在解析「题目 JSON」时打一行：落到哪个类。 */
    static void onJson(XC_MethodHook.MethodHookParam param) {
        if (param.args.length < 2 || !(param.args[0] instanceof String)) {
            return;
        }
        String s = (String) param.args[0];
        if (s == null || s.length() < 80) {
            return;
        }
        if (!s.contains("qus_item") && !s.contains("answering_type")) {
            return;
        }
        write("JSON-> " + param.args[1] + "  len=" + s.length());
    }

    /** 只看翼课的业务接口，避免图片/统计之类的噪音。 */
    static boolean interesting(String url) {
        if (url == null) {
            return false;
        }
        String u = url.toLowerCase(Locale.US);
        return u.contains("ekwing") || u.contains("/wapi/") || u.contains("/hw/")
                || u.contains("timu") || u.contains("ans");
    }

    static String trim(String s) {
        if (s == null) {
            return "(null)";
        }
        return s.length() <= MAX_BODY ? s : s.substring(0, MAX_BODY) + "...(" + s.length() + " chars)";
    }

    static synchronized void write(String line) {
        XposedBridge.log(TAG + line);
        if (sLog == null) {
            return;
        }
        try {
            FileOutputStream fos = new FileOutputStream(sLog, true);
            OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
            w.write(FMT.format(new Date()) + " " + line + "\n");
            w.close();
        } catch (Throwable ignore) {
        }
    }
}
