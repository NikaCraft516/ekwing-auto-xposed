package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XposedHelpers;

/**
 * v2.0 可选的「整套秒过」模式（默认关闭）。
 *
 * 注意：本模式不调用云知声评测，也不会向服务器上传示范音。它直接构造本地
 * EngineRecordResult（固定 98 分）写入朗读题 ViewModel 的答案列表，再走 App 自己的
 * 保存事件和完成页。支持「读记词语」(r.d) 与「课文跟读」(s.e)。分数只保证在手机上显示/本地缓存，不等于真实评测成绩，
 * 最终提交是否被服务器认可也没有保证。只有 ekwingx.instant 标志文件存在时启用。
 */
public class Instant {
    static final String MARKER = "ekwingx.instant";
    static final int LOCAL_SCORE = 98;
    // JADX 用 Kotlin metadata 还原了字段显示名；运行时 dex 里仍是原来的混淆名。
    static final String F_ALL_INDEX = "k0";          // r.d.allIndex
    static final String F_CURRENT_INDEX = "j0";      // r.d.currentIndex
    static final String F_CURRENT_WORD = "l0";       // r.d.currentDataEntity
    static final String F_ANSWERS = "e0";            // r.d.userAnswerList
    static final String F_DATA = "L";                // k.a.mData
    static final Handler sHandler = new Handler(Looper.getMainLooper());
    static final TryRun sTry = new TryRun();

    static Activity sAct;
    static Object sVm;
    static Object sDoneVm;
    static Object sOverlay;
    static volatile boolean sResumed;
    static volatile boolean sRunning;
    static volatile boolean sTextVm;
    static volatile long sStartNanos;

    static boolean enabled(Context act) {
        try {
            if (act == null) return false;
            Config c = Config.load(act);
            if (!c.enabled) return false;
            String name = act instanceof Activity
                    ? ((Activity) act).getClass().getName() : "";
            if (name.endsWith("ReadRememberWordAct")) return c.readWord;
            if (name.endsWith("ReadTextAct")) return c.readText;
            return c.readWord || c.readText || c.recite;
        } catch (Throwable t) {
            return false;
        }
    }

    /** start hook 用：已开启秒过时不再往真实 SDK 喂数据。 */
    public static boolean isActive() {
        return sRunning || sResumed;
    }

    /** 朗读页 onResume 时调用；返回 true 表示走秒过模式，调用方不要再启动真实评测状态机。 */
    public static boolean onResume(Activity act) {
        if (!enabled(act)) {
            return false;
        }
        sAct = act;
        sResumed = true;
        dismissOverlay();
        MainHook.write("instant: armed");
        schedule(100L);
        return true;
    }

    public static void onPause(Activity act) {
        if (act == sAct) {
            sResumed = false;
            sHandler.removeCallbacks(sTry);
        }
    }

    /** App 的「要求读 N 遍」4 秒倒计时 Dialog；真实模式保留，秒过模式直接关掉。 */
    public static void onOverlayShown(Object dialog) {
        if (dialog == null) {
            return;
        }
        sOverlay = dialog;
        MainHook.write("instant: countdown dialog captured resumed=" + sResumed);
        if (sResumed && enabled(sAct)) {
            dismissOverlay();
        }
    }

    static void dismissOverlay() {
        Object d = sOverlay;
        sOverlay = null;
        if (d != null) {
            try {
                XposedHelpers.callMethod(d, "dismiss");
                MainHook.write("instant: countdown dialog dismissed");
            } catch (Throwable t) {
                MainHook.write("instant: dismiss overlay warning " + t);
            }
        }
    }

    /** MainHook hook 到 f.e.b0.d.r.d.Z(data) 之后调用：数据已装载，记下 ViewModel。 */
    public static void onViewModelLoaded(Object vm) {
        sVm = vm;
        sTextVm = vm != null && "f.e.b0.d.s.e".equals(vm.getClass().getName());
        int n = -1;
        try {
            n = XposedHelpers.getIntField(vm, sTextVm ? "g0" : F_ALL_INDEX);
        } catch (Throwable ignore) {
        }
        MainHook.write("instant: model loaded kind=" + (sTextVm ? "text" : "word") + " allIndex=" + n);
        if (sResumed) {
            schedule(100L);
        }
    }

    static void schedule(long delayMs) {
        sHandler.removeCallbacks(sTry);
        if (sResumed && sVm != null && !sRunning && sVm != sDoneVm) {
            sHandler.postDelayed(sTry, delayMs);
        }
    }

    static class TryRun implements Runnable {
        @Override
        public void run() {
            try {
                if (!sResumed || sVm == null || sAct == null || sVm == sDoneVm || sRunning) {
                    return;
                }
                if (!enabled(sAct)) {
                    return;
                }
                Object data = XposedHelpers.getObjectField(sVm, F_DATA);
                if (data == null) {
                    schedule(60L);
                    return;
                }
                Object contentObj = XposedHelpers.callMethod(data, "getContent");
                if (!(contentObj instanceof List) || ((List<?>) contentObj).isEmpty()) {
                    schedule(60L);
                    return;
                }
                sRunning = true;
                sStartNanos = System.nanoTime();
                try {
                    dismissOverlay();
                    inject(sAct, sVm, (List<?>) contentObj);
                    sDoneVm = sVm;
                } catch (Throwable t) {
                    MainHook.write("instant: FAILED " + t + "\n" + android.util.Log.getStackTraceString(t));
                } finally {
                    sRunning = false;
                }
            } catch (Throwable t) {
                MainHook.write("instant: runner error " + t);
                sRunning = false;
            }
        }
    }

    static Object call(Object target, String name, Object... args) throws Exception {
        return XposedHelpers.callMethod(target, name, args);
    }

    static Object construct(ClassLoader cl, String name, Class<?>[] sig, Object[] args) throws Exception {
        Class<?> c = Class.forName(name, false, cl);
        return c.getConstructor(sig).newInstance(args);
    }

    static String str(Object target, String name) throws Exception {
        Object v = call(target, name);
        return v == null ? "" : String.valueOf(v);
    }

    static void inject(Activity act, Object vm, List<?> words) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int localScore = Math.max(0, Math.min(100, Config.load(act).score));
        boolean textTask = "f.e.b0.d.s.e".equals(vm.getClass().getName());
        String fAllIndex = textTask ? "g0" : F_ALL_INDEX;
        String fCurrentIndex = textTask ? "f0" : F_CURRENT_INDEX;
        String fCurrentItem = textTask ? "h0" : F_CURRENT_WORD;
        // 先停掉 App 本来要自动播放提示音/自动开录的定时任务（不会写入任何真实评测结果）。
        try {
            if (textTask) {
                call(vm, "X0");
            } else {
                call(vm, "Y0");
            }
        } catch (Throwable t) {
            MainHook.write("instant: cancel auto prep warning " + t);
        }
        try {
            Object h = call(vm, "getHandler");
            XposedHelpers.callMethod(h, "removeCallbacksAndMessages", new Object[]{null});
        } catch (Throwable ignore) {
        }

        ArrayList<Object> list = (ArrayList<Object>) XposedHelpers.getObjectField(vm, F_ANSWERS);
        list.clear();
        int n = words.size();
        XposedHelpers.setIntField(vm, fAllIndex, n);
        Class<?> engineResultClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> answerItemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> cacheItemClass = Class.forName("com.ekwing.worklib.model.UserAnswerCacheItem", false, cl);

        Object lastEngineResult = null;
        ArrayList<Object> submitItems = new ArrayList<Object>();
        Object textEntity = textTask ? XposedHelpers.getObjectField(vm, F_DATA) : null;
        String textAudioPath = textTask ? str(textEntity, "getAudioPath") : "";
        for (int i = 0; i < n; i++) {
            Object word = words.get(i);
            XposedHelpers.setIntField(vm, fCurrentIndex, i);
            XposedHelpers.setObjectField(vm, fCurrentItem, word);
            Object engineResult = buildEngineResult(act, cl, word, i, localScore);
            lastEngineResult = engineResult;
            String text = str(word, "getText");
            String textForEngine = str(word, "getTextForEngine");
            String translation = str(word, "getTranslation");
            String id = str(word, "getId");
            String audioUrl = textTask ? textAudioPath : str(word, "getAudioUrl");
            int audioStart = ((Number) call(word, "getAudioStart")).intValue();
            int audioDuration = ((Number) call(word, "getAudioDuration")).intValue();
            int recordDuration = ((Number) call(word, "getRecordDuration")).intValue();
            Object answerItem = construct(cl, "com.ekwing.worklib.model.UserAnswerItem",
                    new Class[]{engineResultClass, String.class, String.class, String.class,
                            String.class, String.class, int.class, int.class, int.class},
                    new Object[]{engineResult, text, textForEngine, translation, id, audioUrl,
                            Integer.valueOf(audioStart), Integer.valueOf(audioDuration),
                            Integer.valueOf(recordDuration)});
            Object cacheItem = construct(cl, "com.ekwing.worklib.model.UserAnswerCacheItem",
                    new Class[]{engineResultClass, answerItemClass},
                    new Object[]{engineResult, answerItem});
            list.add(cacheItem);
            submitItems.add(answerItem);
        }

        // 更新进度并把最终答案列表交给 App 原有的 SAVE 事件（写本地缓存）。
        Object progressLive = call(vm, "I");
        Object progress = call(progressLive, "getValue");
        int beforeCurrent = -1, beforeTotal = -1, beforeCount = -1, beforeCountTotal = -1;
        if (progress != null) {
            beforeCurrent = ((Number) call(progress, "getCurrent")).intValue();
            beforeTotal = ((Number) call(progress, "getTotal")).intValue();
            beforeCount = ((Number) call(progress, "getCurrentCount")).intValue();
            beforeCountTotal = ((Number) call(progress, "getTotalCount")).intValue();
            call(progress, "setCurrent", Integer.valueOf(n));
            call(progress, "setTotal", Integer.valueOf(n));
            call(progress, "setCurrentCount", Integer.valueOf(Math.max(1, Math.max(beforeCount, beforeCountTotal))));
            call(progressLive, "setValue", progress);
        }

        int answerTime = ((Number) call(vm, "Q")).intValue();
        int currentNum = progress == null ? 1 : ((Number) call(progress, "getCurrentCount")).intValue();
        Object cacheEntity = construct(cl, "com.ekwing.worklib.model.CacheEntity",
                new Class[]{int.class, int.class, int.class, int.class, ArrayList.class},
                new Object[]{Integer.valueOf(n - 1), Integer.valueOf(0), Integer.valueOf(answerTime),
                        Integer.valueOf(currentNum), list});
        Class<?> eventTypeClass = Class.forName("com.ekwing.worklib.event.EventType", false, cl);
        Object saveType = Enum.valueOf((Class) eventTypeClass, "SAVE");
        Class<?> eventClass = Class.forName("f.e.b0.b.a", false, cl);
        Object event = eventClass.getConstructor(eventTypeClass, Object.class).newInstance(saveType, cacheEntity);
        call(vm, "X", event);
        MainHook.write("instant: local answers built n=" + n + " before(current=" + beforeCurrent
                + ",total=" + beforeTotal + ",count=" + beforeCount + ",countTotal=" + beforeCountTotal
                + ")");

        // 与真实流程最后一个词点击「下一个」后一样：通知完成，让 Activity 打开结果页。
        if (lastEngineResult != null) {
            try {
                int score = ((Number) call(lastEngineResult, "getScore")).intValue();
                Object resultObs = construct(cl, "com.ekwing.worklib.model.observe.WorkDataRecordResult",
                        new Class[]{int.class, engineResultClass}, new Object[]{Integer.valueOf(score), lastEngineResult});
                Object resultLive = call(vm, textTask ? "P0" : "T0");
                call(resultLive, "setValue", resultObs);
            } catch (Throwable t) {
                MainHook.write("instant: last result LiveData warning " + t);
            }
        }
        XposedHelpers.setIntField(vm, fCurrentIndex, 0);
        XposedHelpers.setObjectField(vm, fCurrentItem, words.get(0));
        call(vm, "F0");

        // App 的完成按钮（ReadRememberWordAct/ReadTextAct.j0 → clickSubmit）会用 OralAct.userAnswerSubmit
        // 与 Activity 自己的题目列表一一对应。这里显式重建一份长度严格等于题数的提交对象，
        // 避免 ViewModel 的存活数据/迟到回调多出条目导致点「完成」时 IndexOutOfBounds。
        try {
            Object titleLive = call(vm, "N");
            String title = String.valueOf(call(titleLive, "getValue"));
            int duration = answerTime;
            Class<?> userAnswerClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
            Object userAnswer = userAnswerClass.getConstructor(String.class, int.class, List.class)
                    .newInstance(title, Integer.valueOf(duration), submitItems);
            XposedHelpers.setObjectField(act, "L", userAnswer);
            Object wordList = XposedHelpers.getObjectField(act, "a0");
            int wlSize = wordList instanceof List ? ((List<?>) wordList).size() : -1;
            Object old = XposedHelpers.getObjectField(act, "L");
            int uas = ((List<?>) call(old, "getContent")).size();
            MainHook.write("instant: verified submit items=" + uas + " activityItems=" + wlSize
                    + " adapterAnswers=" + list.size());
        } catch (Throwable t) {
            MainHook.write("instant: submit object warning " + t);
        }
        long ms = (System.nanoTime() - sStartNanos) / 1000000L;
        MainHook.write("instant: DONE kind=" + (textTask ? "text" : "word") + " n=" + n
                + " localScore=" + localScore + " elapsedMs=" + ms);
    }

    /** 构造与真实 transformData 输出同类型的 EngineRecordResult；form=unisound，分数完全本地。 */
    static Object buildEngineResult(Activity act, ClassLoader cl, Object word, int index, int localScore) throws Exception {
        return buildEngineResultForText(act, cl, str(word, "getText"), index, localScore);
    }

    static Object buildEngineResultForText(Activity act, ClassLoader cl, String text, int index, int localScore) throws Exception {
        Class<?> rrClass = Class.forName("com.ekwing.engine.RecordResult", false, cl);
        Object rr = XposedHelpers.newInstance(rrClass);
        XposedHelpers.setObjectField(rr, "_from", "unisound");
        XposedHelpers.setObjectField(rr, "id", "instant_" + index);
        XposedHelpers.setObjectField(rr, "audioUrl", "");
        XposedHelpers.setIntField(rr, "begin", 0);
        XposedHelpers.setIntField(rr, "end", 1200);
        XposedHelpers.setIntField(rr, "fluency", 100);
        XposedHelpers.setIntField(rr, "integrity", 100);
        XposedHelpers.setIntField(rr, "pronunciation", localScore);
        XposedHelpers.setIntField(rr, "score", localScore);
        XposedHelpers.setIntField(rr, "stress", 100);
        XposedHelpers.setIntField(rr, "tone", 100);
        XposedHelpers.setIntField(rr, "sense", 100);
        XposedHelpers.setIntField(rr, "rhythm", 100);
        ArrayList<String> refText = new ArrayList<String>();
        refText.add(text);
        XposedHelpers.setObjectField(rr, "refText", refText);

        ArrayList<Object> words = new ArrayList<Object>();
        Object wr = call(rr, "allocWordResult");
        Object fragment = XposedHelpers.getObjectField(wr, "fragment");
        XposedHelpers.setIntField(fragment, "start", 0);
        XposedHelpers.setIntField(fragment, "end", 1200);
        XposedHelpers.setObjectField(wr, "text", text);
        XposedHelpers.setIntField(wr, "score", localScore);
        XposedHelpers.setIntField(wr, "stressRef", 100);
        XposedHelpers.setIntField(wr, "toneRef", 100);
        XposedHelpers.setIntField(wr, "stress", 100);
        XposedHelpers.setIntField(wr, "tone", 100);
        words.add(wr);
        XposedHelpers.setObjectField(rr, "words", words);
        XposedHelpers.setObjectField(rr, "errChars", new ArrayList<Object>());
        XposedHelpers.setObjectField(rr, "sentences", new ArrayList<Object>());
        XposedHelpers.setObjectField(rr, "statics", new ArrayList<Object>());

        String path = new File(act.getCacheDir(), "ekwingx_instant_" + index + ".wav").getAbsolutePath();
        return call(act, "transformData", rr, path);
    }

    /**
     * ReadRememberWordAct.j0(data) 用 Activity.wordList 逐项配 data.content。
     * 实测某些重做场景里 liveData 会给完成事件附带比题数多 1 的列表，导致点「完成」时
     * IndexOutOfBoundsException。这里在方法入口把 content 规范到和当前题数一致。
     */
    public static Object sanitizeSubmitAnswer(Object act, Object data) throws Exception {
        if (data == null) {
            return null;
        }
        List<?> content = (List<?>) call(data, "getContent");
        List<?> wordList = (List<?>) XposedHelpers.getObjectField(act, "a0");
        int answers = content.size();
        int words = wordList.size();
        MainHook.write("instant: submit guard answers=" + answers + " words=" + words);
        if (answers <= words) {
            return data;
        }
        ArrayList<Object> trimmed = new ArrayList<Object>(content.subList(0, words));
        String title = String.valueOf(call(data, "getTitle"));
        int duration = ((Number) call(data, "getDuration")).intValue();
        ClassLoader cl = act.getClass().getClassLoader();
        Class<?> ua = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        Object fixed = ua.getConstructor(String.class, int.class, List.class)
                .newInstance(title, Integer.valueOf(duration), trimmed);
        MainHook.write("instant: submit guard trimmed to " + words
                + " firstScore=" + scoreOfItem(trimmed.get(0))
                + " lastKeptScore=" + scoreOfItem(trimmed.get(words - 1))
                + " droppedScore=" + scoreOfItem(content.get(words)));
        return fixed;
    }

    static String scoreOfItem(Object item) {
        try {
            Object answer = call(item, "getAnswer");
            return String.valueOf(call(answer, "getScore"));
        } catch (Throwable t) {
            return "?";
        }
    }
}
