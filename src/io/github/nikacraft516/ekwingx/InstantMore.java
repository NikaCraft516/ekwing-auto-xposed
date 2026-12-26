package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import de.robv.android.xposed.XposedHelpers;

/**
 * 两个走 worklib 原生模板的口语/朗读题：
 * 读记目标句 ReadRememberAct、口头回答问题 OralReplyAct。
 * 它们不使用 r.d / s.e 的 ViewModel，答案模型也不同，但都可直接构造本地
 * EngineRecordResult，再由 Activity 自己的提交方法走真实 hwdoitem。
 */
public class InstantMore {
    static final Handler sHandler = new Handler(Looper.getMainLooper());
    static final WeakHashMap<Activity, Boolean> sSubmitted = new WeakHashMap<Activity, Boolean>();
    static final WeakHashMap<Activity, Integer> sTries = new WeakHashMap<Activity, Integer>();

    static void onTargetSentence(Activity act) {
        start(act, new TryTarget(act));
    }

    static void onOralReply(Activity act) {
        start(act, new TryOralReply(act));
    }

    /** 对话跟读：sentenceLists 是 CommonHwEntity 列表，提交模型是通用 UserAnswer。 */
    static void onDialogue(Activity act) {
        start(act, new TryDialogue(act));
    }

    static void onSceneDialogue(Activity act) {
        start(act, new TrySceneDialogue(act));
    }

    static void onParagraph(Activity act) {
        start(act, new TryParagraph(act));
    }

    static void onReadSentenceTwo(Activity act) {
        start(act, new TryReadSentenceTwo(act));
    }

    static void onRequestOrExample(Activity act) {
        start(act, new TryRequestOrExample(act));
    }

    static void onFindTarget(Activity act) {
        start(act, new TryFindTarget(act));
    }

    static void start(Activity act, Runnable r) {
        if (sSubmitted.containsKey(act)) return;
        sHandler.postDelayed(r, 80L);
    }

    static Object call(Object target, String name, Object... args) throws Exception {
        return XposedHelpers.callMethod(target, name, args);
    }

    static int integer(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Throwable t) {
            return 0;
        }
    }

    static int durationOf(Activity act) {
        try {
            return Math.max(0, integer(call(act, "getDuration")));
        } catch (Throwable t) {
            return 0;
        }
    }

    static boolean active(Activity act, boolean target) {
        Config c = Config.load(act);
        return c.enabled && (target ? c.readTarget : c.oralReply);
    }

    /** 运行期继承的 getter 可能被混淆改名，按唯一返回类型找无参 getter。 */
    static Object beanByReturnType(Object target, String suffix) throws Exception {
        for (java.lang.reflect.Method m : target.getClass().getMethods()) {
            if (m.getParameterTypes().length == 0
                    && m.getReturnType().getName().endsWith(suffix)) {
                m.setAccessible(true);
                return m.invoke(target);
            }
        }
        throw new NoSuchMethodException("no zero-arg getter returning " + suffix);
    }

    /** 模板引擎初始化完成（时长/作业信息已可读）后才提交，成功回调才能正常跳成绩页。 */
    static boolean templateReady(Activity act) {
        try {
            Object duration = call(act, "getDuration");
            if (duration == null || String.valueOf(duration).trim().length() == 0) return false;
            if (beanByReturnType(act, "HwListEntity") == null) return false;
            if (beanByReturnType(act, "HwDetailListEntity") == null) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 模板答案回调本来会调用 R(answer.getDuration())；本地直接答题时先补一个时长，避免成功回调 parse 空值。 */
    static void ensureDuration(Activity act) {
        try {
            if (call(act, "getDuration") == null) {
                XposedHelpers.callMethod(act, "R", "0");
                MainHook.write("instant-more: duration initialized=" + call(act, "getDuration"));
            }
        } catch (Throwable t) {
            MainHook.write("instant-more: duration init warning " + t);
        }
    }

    /** 运行期字段名被混淆，按“列表首项类型”定位所需数据列表。 */
    static List<?> findListField(Activity act, String elementTypeSuffix) throws Exception {
        Class<?> c = act.getClass();
        while (c != null && c != Object.class) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (!List.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                Object v = f.get(act);
                if (!(v instanceof List) || ((List<?>) v).isEmpty()) continue;
                Object first = ((List<?>) v).get(0);
                if (first != null && first.getClass().getName().endsWith(elementTypeSuffix)) {
                    return (List<?>) v;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    static void setFieldOfType(Activity act, String typeName, Object value) throws Exception {
        Class<?> c = act.getClass();
        while (c != null && c != Object.class) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType().getName().equals(typeName)) {
                    f.setAccessible(true);
                    f.set(act, value);
                    return;
                }
            }
            c = c.getSuperclass();
        }
    }

    static class TryDialogue implements Runnable {
        final Activity act;

        TryDialogue(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                List<?> list = findListField(act, "CommonHwEntity");
                if (list == null || list.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectDialogue(act, list);
            } catch (Throwable t) {
                MainHook.write("instant-more dialogue warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    static void injectDialogue(Activity act, List<?> sentences) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object s : sentences) {
            if (s == null) continue;
            String text = String.valueOf(call(s, "getText"));
            String real = String.valueOf(call(s, "getRealText"));
            String translation = String.valueOf(call(s, "getTranslation"));
            String id = String.valueOf(call(s, "getId"));
            String audio = String.valueOf(call(s, "getAudio"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(
                    engClass, String.class, String.class, String.class,
                    String.class, String.class, int.class, int.class, int.class)
                    .newInstance(er, text, real, translation, id, audio,
                            Integer.valueOf(integer(call(s, "getStart"))),
                            Integer.valueOf(integer(call(s, "getKeep"))),
                            Integer.valueOf(integer(call(s, "getRecord_duration"))));
            items.add(item);
            idx++;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("对话跟读", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more dialogue: DONE sentences=" + idx + " localScore=" + score
                + " elapsedMs=" + ms);
        Object answers = XposedHelpers.callMethod(act, "j0", ua);
        MainHook.write("instant-more dialogue: request entities ready → l0 hwdoitem(102)");
        XposedHelpers.callMethod(act, "l0", answers);
    }

    static class TrySceneDialogue implements Runnable {
        final Activity act;

        TrySceneDialogue(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                List<?> list = findListField(act, "CommonHwEntity");
                if (list == null || list.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectSceneDialogue(act, list);
            } catch (Throwable t) {
                MainHook.write("instant-more scene dialogue warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    /** 情景对话同样是 CommonHwEntity 列表 + 通用 UserAnswer；原 j0 后再 l0(data, results)，where=112。 */
    static void injectSceneDialogue(Activity act, List<?> sentences) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object s : sentences) {
            if (s == null) continue;
            String text = String.valueOf(call(s, "getText"));
            String real = String.valueOf(call(s, "getRealText"));
            String translation = String.valueOf(call(s, "getTranslation"));
            String id = String.valueOf(call(s, "getId"));
            String audio = String.valueOf(call(s, "getAudio"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(
                    engClass, String.class, String.class, String.class,
                    String.class, String.class, int.class, int.class, int.class)
                    .newInstance(er, text, real, translation, id, audio,
                            Integer.valueOf(integer(call(s, "getStart"))),
                            Integer.valueOf(integer(call(s, "getKeep"))),
                            Integer.valueOf(integer(call(s, "getRecord_duration"))));
            items.add(item);
            idx++;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("情景对话", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more scene dialogue: DONE sentences=" + idx + " localScore=" + score
                + " elapsedMs=" + ms);
        Object answers = XposedHelpers.callMethod(act, "j0", ua);
        MainHook.write("instant-more scene dialogue: request entities ready → l0 hwdoitem(112)");
        XposedHelpers.callMethod(act, "l0", ua, answers);
    }

    static class TryParagraph implements Runnable {
        final Activity act;

        TryParagraph(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                List<?> list = findListField(act, "ParagraphSentenceBean");
                if (list == null || list.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectParagraph(act, list);
            } catch (Throwable t) {
                MainHook.write("instant-more paragraph warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    /** 段落朗读：ParagraphSentenceBean 列表 → 通用 UserAnswer → 原 clickSubmit（106）。 */
    static void injectParagraph(Activity act, List<?> sentences) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object s : sentences) {
            if (s == null) continue;
            String text = String.valueOf(call(s, "getText"));
            String real = String.valueOf(call(s, "getReal_txt"));
            String id = String.valueOf(call(s, "getId"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(
                    engClass, String.class, String.class, String.class,
                    String.class, String.class, int.class, int.class, int.class)
                    .newInstance(er, text, real, "", id, "",
                            Integer.valueOf(integer(call(s, "getP_start"))),
                            Integer.valueOf(integer(call(s, "getP_duration"))),
                            Integer.valueOf(integer(call(s, "getP_record_duration"))));
            items.add(item);
            idx++;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("段落朗读", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more paragraph: DONE sentences=" + idx + " localScore=" + score
                + " elapsedMs=" + ms + " → clickSubmit(106)");
        XposedHelpers.callMethod(act, "clickSubmit");
    }

    static class TryReadSentenceTwo implements Runnable {
        final Activity act;

        TryReadSentenceTwo(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                List<?> list = findListField(act, "HwReadSentenceTwoEntity");
                if (list == null || list.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectReadSentenceTwo(act, list);
            } catch (Throwable t) {
                MainHook.write("instant-more sentence two warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    /** 句子朗读二：scentenceLists 为 HwReadSentenceTwoEntity 列表；j0(UserAnswer) → l0(data,results)，where=110。 */
    static void injectReadSentenceTwo(Activity act, List<?> sentences) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object s : sentences) {
            if (s == null) continue;
            String text = String.valueOf(call(s, "getText"));
            String real = String.valueOf(call(s, "getReal_txt"));
            String id = String.valueOf(call(s, "getId"));
            String audio = String.valueOf(call(s, "getAudio"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(
                    engClass, String.class, String.class, String.class,
                    String.class, String.class, int.class, int.class, int.class)
                    .newInstance(er, text, real, "", id, audio,
                            Integer.valueOf(integer(call(s, "getStart"))),
                            Integer.valueOf(integer(call(s, "getDuration"))),
                            Integer.valueOf(integer(call(s, "getRecord_duration"))));
            items.add(item);
            idx++;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("句子朗读", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more sentence two: DONE sentences=" + idx + " localScore=" + score
                + " elapsedMs=" + ms);
        Object answers = XposedHelpers.callMethod(act, "j0", ua);
        MainHook.write("instant-more sentence two: request entities ready → l0 hwdoitem(110)");
        XposedHelpers.callMethod(act, "l0", ua, answers);
    }

    static class TryRequestOrExample implements Runnable {
        final Activity act;

        TryRequestOrExample(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                List<?> list = findListField(act, "HwSpeakQuestonBean");
                if (list == null || list.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectRequestOrExample(act, list);
            } catch (Throwable t) {
                MainHook.write("instant-more request/example warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    /** 请求或示例（朗读/口语）：speakQuestList 是 HwSpeakQuestonBean 列表；原 j0→l0，where=109。 */
    static void injectRequestOrExample(Activity act, List<?> questions) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object q : questions) {
            if (q == null) continue;
            String text = String.valueOf(call(q, "getAnswer"));
            String real = String.valueOf(call(q, "getReal_txt"));
            String id = String.valueOf(call(q, "getId"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(
                    engClass, String.class, String.class, String.class,
                    String.class, String.class, int.class, int.class, int.class)
                    .newInstance(er, text, real, "", id, "",
                            Integer.valueOf(integer(call(q, "getStart"))),
                            Integer.valueOf(integer(call(q, "getDuration"))),
                            Integer.valueOf(integer(call(q, "getRecord_duration"))));
            items.add(item);
            idx++;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("请求或示例", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more request/example: DONE questions=" + idx + " localScore=" + score
                + " elapsedMs=" + ms);
        Object answers = XposedHelpers.callMethod(act, "j0", ua);
        MainHook.write("instant-more request/example: request entities ready → l0 hwdoitem(109)");
        XposedHelpers.callMethod(act, "l0", ua, answers);
    }

    static class TryFindTarget implements Runnable {
        final Activity act;

        TryFindTarget(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act)) return;
            try {
                Config c = Config.load(act);
                if (!c.enabled || !c.oralOther) return;
                Object raw = XposedHelpers.getObjectField(act, "a0");
                if (raw == null || !raw.getClass().getName().endsWith("HwFindListBean")) {
                    retry(act, this);
                    return;
                }
                List<?> groups = (List<?>) call(raw, "getList");
                if (groups == null || groups.isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                injectFindTarget(act, groups);
            } catch (Throwable t) {
                MainHook.write("instant-more find target warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
                retry(act, this);
            }
        }
    }

    /** 找读目标语：rawData.list[].avilable_text[] 全部文本是顺序录答；i0(UA) 生成结果后 l0(UA,result)，where=103。 */
    static void injectFindTarget(Activity act, List<?> groups) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> uaClass = Class.forName("com.ekwing.worklib.model.UserAnswer", false, cl);
        ArrayList<Object> items = new ArrayList<Object>();
        int idx = 0, groupCount = 0;
        long started = System.nanoTime();
        for (Object group : groups) {
            if (group == null) continue;
            groupCount++;
            List<?> texts = (List<?>) call(group, "getAvilable_text");
            if (texts == null) continue;
            for (Object s : texts) {
                if (s == null) continue;
                String text = String.valueOf(call(s, "getText"));
                String real = String.valueOf(call(s, "getReal_text"));
                String id = String.valueOf(call(s, "getId"));
                String audio = String.valueOf(call(s, "getAudio"));
                Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
                Object item = itemClass.getConstructor(
                        engClass, String.class, String.class, String.class,
                        String.class, String.class, int.class, int.class, int.class)
                        .newInstance(er, text, real, "", id, audio,
                                Integer.valueOf(integer(call(s, "getStart"))),
                                Integer.valueOf(integer(call(s, "getDuration"))),
                                Integer.valueOf(integer(call(s, "getRecord_duration"))));
                items.add(item);
                idx++;
            }
        }
        if (idx == 0) {
            MainHook.write("instant-more find target: no available texts yet");
            return;
        }
        Object ua = uaClass.getConstructor(String.class, int.class, List.class)
                .newInstance("找读目标语", Integer.valueOf(durationOf(act)), items);
        setFieldOfType(act, "com.ekwing.worklib.model.UserAnswer", ua);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more find target: DONE groups=" + groupCount + " answers=" + idx
                + " localScore=" + score + " elapsedMs=" + ms);
        Object answers = XposedHelpers.callMethod(act, "i0", ua);
        MainHook.write("instant-more find target: request entities ready → l0 hwdoitem(103)");
        XposedHelpers.callMethod(act, "l0", ua, answers);
    }

    static void debugReady(Activity act) {
        try {
            Object dur = call(act, "getDuration");
            Object home = beanByReturnType(act, "HwListEntity");
            Object pass = beanByReturnType(act, "HwDetailListEntity");
            MainHook.write("instant-more ready: duration=" + dur + " home=" + (home != null)
                    + " pass=" + (pass != null));
        } catch (Throwable t) {
            MainHook.write("instant-more ready check failed " + t);
        }
    }

    /** 等到 Activity 的题目数据已装载后再注入；最多等约 4 秒。 */
    static boolean retry(Activity act, Runnable next) {
        Integer n = sTries.get(act);
        int tries = n == null ? 0 : n.intValue();
        if (tries >= 45) {
            MainHook.write("instant-more: 等待题目数据超时");
            debugReady(act);
            return false;
        }
        sTries.put(act, Integer.valueOf(tries + 1));
        sHandler.postDelayed(next, 90L);
        return true;
    }

    static class TryTarget implements Runnable {
        final Activity act;

        TryTarget(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act) || !active(act, true)) return;
            try {
                // 注意 Kotlin metadata 的显示名和运行期 dex 字段不同：a0=list, b0=sentenceAnswers。
                Object listObj = XposedHelpers.getObjectField(act, "a0");
                if (!(listObj instanceof List) || ((List<?>) listObj).isEmpty()
                        || ((List<?>) listObj).get(0) == null) {
                    retry(act, this);
                    return;
                }
                List<?> groups = (List<?>) listObj;
                // 组内句子有时异步填充；只有看到第一组句子才真正注入。
                Object firstGroup = groups.get(0);
                if (firstGroup == null || !(XposedHelpers.callMethod(firstGroup, "getSentence") instanceof List)
                        || ((List<?>) XposedHelpers.callMethod(firstGroup, "getSentence")).isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                if (!templateReady(act)) {
                    retry(act, this);
                    return;
                }
                inject(act, groups);
            } catch (Throwable t) {
                MainHook.write("instant-more target try warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
                retry(act, this);
            }
        }
    }

    static void inject(Activity act, List<?> groups) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> rrClass = Class.forName("com.ekwing.engine.RecordResult", false, cl);
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> answerItemClass = Class.forName("com.ekwing.worklib.model.UserAnswerItem", false, cl);
        Class<?> cacheItemClass = Class.forName("com.ekwing.worklib.model.UserAnswerCacheItem", false, cl);
        @SuppressWarnings("unchecked")
        ArrayList<ArrayList<Object>> cacheGroups =
                (ArrayList<ArrayList<Object>>) XposedHelpers.getObjectField(act, "b0");
        cacheGroups.clear();
        ArrayList<ArrayList<Object>> submitGroups = new ArrayList<ArrayList<Object>>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object group : groups) {
            if (group == null) continue;
            List<?> sentences = (List<?>) XposedHelpers.callMethod(group, "getSentence");
            ArrayList<Object> cacheItems = new ArrayList<Object>();
            ArrayList<Object> submitItems = new ArrayList<Object>();
            for (Object sentence : sentences) {
                String text = String.valueOf(call(sentence, "getText"));
                String real = String.valueOf(call(sentence, "getReal_txt"));
                String translation = String.valueOf(call(sentence, "getTranslation"));
                String id = String.valueOf(call(sentence, "getId"));
                String audio = String.valueOf(call(sentence, "getAudio"));
                int start = integer(call(sentence, "getStart"));
                int duration = integer(call(sentence, "getDuration"));
                int recordDuration = integer(call(sentence, "getRecord_duration"));
                Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
                Object answerItem = answerItemClass.getConstructor(
                        engClass, String.class, String.class, String.class,
                        String.class, String.class, int.class, int.class, int.class)
                        .newInstance(er, text, real, translation, id, audio,
                                Integer.valueOf(start), Integer.valueOf(duration), Integer.valueOf(recordDuration));
                Object cacheItem = cacheItemClass.getConstructor(engClass, answerItemClass)
                        .newInstance(er, answerItem);
                cacheItems.add(cacheItem);
                submitItems.add(answerItem);
                idx++;
            }
            cacheGroups.add(cacheItems);
            submitGroups.add(submitItems);
        }
        if (idx == 0) {
            MainHook.write("instant-more target: no sentences yet");
            return;
        }
        int duration = durationOf(act);
        // UserReadRememberAnswer(String title, int duration, ArrayList<ArrayList<UserAnswerItem>>)
        Class<?> uraClass = Class.forName("com.ekwing.worklib.model.UserReadRememberAnswer", false, cl);
        Object data = uraClass.getConstructor(String.class, int.class, ArrayList.class)
                .newInstance("读记目标句", Integer.valueOf(duration), submitGroups);
        XposedHelpers.setObjectField(act, "userAnswerRememberSubmit", data);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more target: DONE groups=" + groups.size() + " sentences=" + idx
                + " localScore=" + score + " elapsedMs=" + ms);
        // 不走 clickSubmit 的音频上传队列（本地合成结果没有待上传音频，会卡「音频处理中」）。
        // j0 只把本地结果映射成提交实体，l0 是它原来 onUploadFinished 后调用的真正网络提交。
        Object results = XposedHelpers.callMethod(act, "j0", data);
        MainHook.write("instant-more target: request entities ready → l0 hwdoitem");
        submitTargetDirect(act, results, cl);
    }

    /** 复刻 ReadRememberAct.l0 的参数组装，但显式记录异常（原方法 catch 后静默返回）。 */
    static void submitTargetDirect(Activity act, Object results, ClassLoader cl) {
        try {
            Object jsonObj = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("f.e.f.a.a", cl), "g", results);
            String answer = String.valueOf(jsonObj);
            java.util.HashMap<String, Object> map = new java.util.HashMap<String, Object>();
            map.put("hid", call(act, "getHid"));
            map.put("hwcid", call(act, "getHwcid"));
            map.put("method", call(act, "getMethod"));
            map.put("pause", call(act, "getPause"));
            map.put("duration", call(act, "getDuration"));
            map.put("answer", answer);
            // 正常作业 is_exercise="0"；旧 getMIshistory getter 的运行名被混淆。
            map.put("is_exercise", "0");
            Object home = beanByReturnType(act, "HwListEntity");
            Object archive = "0";
            try {
                archive = call(home, "getArchiveId");
            } catch (Throwable ignore) {
            }
            map.put("archiveId", archive == null ? "0" : archive);
            Object pass = beanByReturnType(act, "HwDetailListEntity");
            Object biz = call(pass, "getTk_biz");
            MainHook.write("instant-more target: request map built answerChars=" + answer.length()
                    + " archiveId=" + map.get("archiveId") + " duration=" + map.get("duration"));
            XposedHelpers.callMethod(act, "reqPostParamsHwDoItem",
                    "https://mapi.ekwing.com/student/Hw/hwdoitem", map,
                    Integer.valueOf(107), act, Boolean.TRUE, biz);
            MainHook.write("instant-more target: reqPostParamsHwDoItem invoked");
        } catch (Throwable t) {
            MainHook.write("instant-more target direct FAILED " + t + "\n"
                    + android.util.Log.getStackTraceString(t));
        }
    }

    static class TryOralReply implements Runnable {
        final Activity act;

        TryOralReply(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            if (sSubmitted.containsKey(act) || !active(act, false)) return;
            try {
                // 运行期字段：a0=dataList, b0=wordAnswerList, f0=oralReplyAnswer。
                Object raw = XposedHelpers.getObjectField(act, "a0");
                if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) {
                    retry(act, this);
                    return;
                }
                List<?> list = (List<?>) raw;
                Object first = list.get(0);
                if (first == null) {
                    retry(act, this);
                    return;
                }
                Object itemsObj = XposedHelpers.callMethod(first, "getItem");
                if (!(itemsObj instanceof List) || ((List<?>) itemsObj).isEmpty()) {
                    retry(act, this);
                    return;
                }
                ensureDuration(act);
                debugReady(act);
                injectReply(act, (List<?>) itemsObj);
            } catch (Throwable t) {
                MainHook.write("instant-more oral reply try warning " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
                retry(act, this);
            }
        }
    }

    static void injectReply(Activity act, List<?> questions) throws Exception {
        ClassLoader cl = act.getClass().getClassLoader();
        int score = Math.max(0, Math.min(100, Config.load(act).score));
        Class<?> engClass = Class.forName("com.ekwing.worklib.model.EngineRecordResult", false, cl);
        Class<?> itemClass = Class.forName("com.ekwing.worklib.model.OralReplyAnswerItem", false, cl);
        Class<?> answerClass = Class.forName("com.ekwing.worklib.model.OralReplyAnswer", false, cl);
        ArrayList<Object> content = new ArrayList<Object>();
        int idx = 0;
        long started = System.nanoTime();
        for (Object q : questions) {
            if (q == null) continue;
            Object ansObj = XposedHelpers.callMethod(q, "getAnswer");
            ArrayList<String> answers = new ArrayList<String>();
            if (ansObj instanceof List) {
                for (Object a : (List<?>) ansObj) {
                    if (a != null) answers.add(String.valueOf(a));
                }
            }
            String ask = String.valueOf(XposedHelpers.callMethod(q, "getAsk"));
            String text = answers.isEmpty() ? ask : answers.get(0);
            String id = String.valueOf(XposedHelpers.callMethod(q, "getId"));
            int recordDuration = integer(XposedHelpers.callMethod(q, "getRecord_duration"));
            Object er = Instant.buildEngineResultForText(act, cl, text, idx, score);
            Object item = itemClass.getConstructor(engClass, List.class, List.class, String.class, int.class)
                    .newInstance(er, answers, answers, id, Integer.valueOf(recordDuration));
            content.add(item);
            idx++;
        }
        if (idx == 0) return;
        Object data = answerClass.getConstructor(String.class, int.class, List.class)
                .newInstance("口头回答问题", Integer.valueOf(durationOf(act)), content);
        XposedHelpers.setObjectField(act, "f0", data);
        sSubmitted.put(act, Boolean.TRUE);
        long ms = (System.nanoTime() - started) / 1000000L;
        MainHook.write("instant-more oral reply: DONE questions=" + idx + " localScore=" + score
                + " elapsedMs=" + ms + " → clickSubmit");
        XposedHelpers.callMethod(act, "clickSubmit");
    }
}
