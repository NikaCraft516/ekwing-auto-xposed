package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 朗读题（com.ekwing.study.oral.*）自动作答 —— 把示范音直接作为评测 SDK 的输入流。
 *
 * 1. OkHttp hook 拿到 gethwcnt 的 word_list（text → audio mp3 URL）
 * 2. 后台预下载全部词的 mp3，用 MediaExtractor/MediaCodec 解码，重采样成 16kHz 单声道 16bit PCM
 * 3. App 实际使用的是云知声 OralEval SDK（kUnisound）。hook 它的
 *    OralEvalSDKFactory.start(Context, StartConfig, ICallback)，在启动前给
 *    StartConfig.setAudioStream 传入一个按需等待、每次读 200ms 的 PCM 输入流。
 *    App 自己生成评测文本、密钥并调用 SDK，SDK 自己编码/上传，结果照常回到 App。
 * 4. ViewPager2 同时挂着多个页面，findViewById(tv_word) 可能拿到别的词；
 *    因此题面只以 SDK 启动配置里的 oralText 为准，不用 tv_word 选音频。
 * 5. 首题轮询等待 App 自动开录，超时点一次 hw_record 触发；后续点 tv_next 后
 *    App 会自动开始下一题。PCM 送完点 hw_record 停录，等 onStop 收到评分再点下一个。
 */
public class Oral {
    static final int TICK_MS = 400;
    static final int PCM_STOP_DELAY_MS = 350;
    static final int RESULT_SETTLE_MS = 650;
    static final int MAX_RECORD_MS = 25000;
    static final int MAX_STOP_WAIT_MS = 15000;
    static final int FIRST_START_WAIT_MS = 3500;
    static final int NEXT_START_WAIT_MS = 5000;

    static final int PHASE_IDLE = 0;
    static final int PHASE_RECORDING = 1;
    static final int PHASE_WAIT_STOP = 2;
    static final int PHASE_WAIT_NEXT = 3;

    static Activity sAct;
    static final Handler sHandler = new Handler(Looper.getMainLooper());
    static final Tick sTick = new Tick();
    static boolean sActive;
    static int sPhase = PHASE_IDLE;
    static long sPhaseAt;
    static int sUtterSeq = 0;
    static int sDone = 0;

    /** word -> 示范音 mp3 URL（来自 gethwcnt 的 word_list）。 */
    static final Map<String, String> sAudio = new HashMap<String, String>();

    static volatile int sPcmPos;
    /** 正在向 SDK 的输入流供数。 */
    static volatile boolean sFeeding;
    /** 每次点录音自增，旧输入流据此失效。 */
    static volatile int sFeedGen;
    static volatile long sResumeAt;
    static volatile long sEngineDoneAt;
    static volatile String sTargetWord = "";
    static volatile PcmStream sStream;
    static volatile boolean sFallbackClicked;

    /** 示范音 PCM 缓存：word -> 16kHz 单声道 16bit 小端 PCM。 */
    static final Object sCacheLock = new Object();
    static final Map<String, byte[]> sPcmCache = new HashMap<String, byte[]>();
    static final java.util.HashSet<String> sPcmLoading = new java.util.HashSet<String>();
    static final java.util.HashSet<String> sPcmBad = new java.util.HashSet<String>();
    static volatile boolean sPrefetchStarted;

    /** 解析 gethwcnt 响应里的 word_list。 */
    static void parseWordList(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                // 本地缓存里存的是内层对象：{"word_list": [...]}，没有外层 data
                data = root;
            }
            JSONArray list = data.optJSONArray("word_list");
            if (list == null) {
                return;
            }
            int n = 0;
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                String text = o.optString("text", "");
                String audio = o.optString("audio", "");
                if (text.length() > 0 && audio.length() > 0) {
                    synchronized (sAudio) {
                        sAudio.put(text.trim().replaceAll("\\s+", " ").toLowerCase(Locale.US), audio);
                        n++;
                    }
                }
            }
            MainHook.write("oral: word_list parsed n=" + n);
        } catch (Throwable t) {
            MainHook.write("oral: word_list parse fail " + t);
        }
    }

    /** 朗读页 onResume 时调用。 */
    public static void onResume(Activity act) {
        if (Instant.onResume(act)) {
            // 可选秒过模式：不启动真实 SDK 状态机，由 Instant 直接写本地结果。
            sActive = false;
            sFeeding = false;
            sFeedGen++;
            sStream = null;
            sHandler.removeCallbacks(sTick);
            return;
        }
        if (!"com.ekwing.study.oral.ReadRememberWordAct".equals(act.getClass().getName())) {
            // 课文跟读的真实评测状态机尚未适配，只在秒过模式处理（已在上面 return）。
            sActive = false;
            return;
        }
        if (sActive && act == sAct) {
            return;
        }
        sAct = act;
        sActive = true;
        sPhase = PHASE_IDLE;
        sPhaseAt = System.currentTimeMillis();
        sFeeding = false;
        sFeedGen++;
        sResumeAt = sPhaseAt;
        sEngineDoneAt = 0;
        sTargetWord = "";
        sStream = null;
        sPcmPos = 0;
        sFallbackClicked = false;
        loadWordList(act);
        prefetchAll(act);
        MainHook.write("oral: start " + act.getClass().getSimpleName());
        sHandler.removeCallbacks(sTick);
        sHandler.postDelayed(sTick, 1200);
    }

    /**
     * 词表可能已经缓存在 App 的 SharedPreferences 里（SP_STUDY_CNT / key_cnt_json），
     * 这时不会再请求 gethwcnt —— 直接从本地读出来补上映射。
     */
    static void loadWordList(Activity act) {
        try {
            android.content.SharedPreferences sp =
                    act.getSharedPreferences("SP_STUDY_CNT", android.content.Context.MODE_PRIVATE);
            String json = sp.getString("key_cnt_json", "");
            MainHook.write("oral: prefs json len=" + (json == null ? -1 : json.length())
                    + " head=" + (json == null ? "null" : json.substring(0, Math.min(120, json.length()))));
            if (json != null && json.indexOf("word_list") >= 0) {
                parseWordList(json);
            }
        } catch (Throwable t) {
            MainHook.write("oral: loadWordList fail " + t);
        }
    }

    /** 朗读页 onPause 时调用。 */
    public static void onPause(Activity act) {
        if (act != sAct) {
            return;
        }
        sActive = false;
        sFeeding = false;
        sFeedGen++;
        PcmStream cur = sStream;
        if (cur != null) {
            cur.close();
        }
        sHandler.removeCallbacks(sTick);
        MainHook.write("oral: stop (done=" + sDone + ")");
    }

    static Activity act() {
        return sAct;
    }

    static View find(Activity act, String idName) {
        try {
            int id = act.getResources().getIdentifier(idName, "id", act.getPackageName());
            if (id == 0) {
                return null;
            }
            return act.findViewById(id);
        } catch (Throwable t) {
            return null;
        }
    }

    static String textOf(Activity act, String idName) {
        try {
            View v = find(act, idName);
            if (v instanceof TextView) {
                CharSequence cs = ((TextView) v).getText();
                if (cs != null) {
                    return cs.toString().trim();
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    static void click(Activity act, String idName) {
        try {
            View v = find(act, idName);
            if (v != null) {
                v.performClick();
            }
        } catch (Throwable t) {
            MainHook.write("oral: click " + idName + " fail: " + t);
        }
    }

    static class Tick implements Runnable {
        @Override
        public void run() {
            if (!sActive || sAct == null) {
                return;
            }
            try {
                step();
            } catch (Throwable t) {
                MainHook.write("oral: tick err " + t);
            }
            if (sActive) {
                sHandler.postDelayed(this, TICK_MS);
            }
        }
    }

    static void step() {
        Activity act = sAct;
        long now = System.currentTimeMillis();
        if (act.isFinishing() || act.isDestroyed()) {
            sActive = false;
            sFeeding = false;
            return;
        }
        if (sPhase == PHASE_IDLE) {
            // 正常流程：App 自己播放提示音后会调用 OralEvalSDKFactory.start 自动开始录音，
            // 我们在 start hook 里接上示范音流并把状态切到 RECORDING。
            // 首题若等待一段时间仍没有自动开始，则点一次录音按钮兜底触发。
            if (!sFallbackClicked && now - sResumeAt > FIRST_START_WAIT_MS) {
                sFallbackClicked = true;
                MainHook.write("oral: no auto start after " + (now - sResumeAt)
                        + "ms, click hw_record as fallback");
                click(act, "hw_record");
            }
        } else if (sPhase == PHASE_RECORDING) {
            PcmStream st = sStream;
            boolean activeStream = st != null && st.gen == sFeedGen;
            boolean drained = activeStream && st.drained && now - st.drainedAt >= PCM_STOP_DELAY_MS;
            if (drained || now - sPhaseAt > MAX_RECORD_MS) {
                sFeeding = false;
                sPhase = PHASE_WAIT_STOP;
                sPhaseAt = now;
                sEngineDoneAt = 0;
                MainHook.write("oral: stop record target=" + sTargetWord
                        + " pos=" + sPcmPos + "/" + (activeStream ? st.length : 0)
                        + (drained ? "" : " reason=timeout"));
                click(act, "hw_record");
            }
        } else if (sPhase == PHASE_WAIT_STOP) {
            if (sEngineDoneAt >= sPhaseAt && now - sEngineDoneAt >= RESULT_SETTLE_MS) {
                sPhase = PHASE_WAIT_NEXT;
                sPhaseAt = now;
                MainHook.write("oral: result ready target=" + sTargetWord + " → click next");
                click(act, "tv_next");
            } else if (now - sPhaseAt > MAX_STOP_WAIT_MS) {
                MainHook.write("oral: no result callback in " + MAX_STOP_WAIT_MS
                        + "ms target=" + sTargetWord + ", click next anyway");
                sPhase = PHASE_WAIT_NEXT;
                sPhaseAt = now;
                click(act, "tv_next");
            }
        } else if (sPhase == PHASE_WAIT_NEXT) {
            // 点击下一个后 App 会切换 ViewPager 页并自动开始下一题的录音；
            // start hook 一旦收到新的 start 会直接把状态切回 RECORDING。
            if (now - sPhaseAt > NEXT_START_WAIT_MS) {
                MainHook.write("oral: no next recording after " + NEXT_START_WAIT_MS
                        + "ms, finish (done=" + sDone + ")");
                sActive = false;
                sFeeding = false;
            }
        }
    }

    /** 由 UnisoundEngine.onStop hook 调用。state==2 时 App 的原逻辑会收到并处理结果。 */
    static void onEngineStop(int state) {
        if (state == 2) {
            sEngineDoneAt = System.currentTimeMillis();
            sDone++;
        }
    }

    // ---------------- PCM 准备 ----------------

    /** 从 App 实际提交给评测 SDK 的 oralText 中取出本题文本。 */
    static String targetOf(Object config) {
        try {
            Object v = config.getClass().getMethod("getOralText").invoke(config);
            if (!(v instanceof String)) {
                return "";
            }
            String text = ((String) v).trim();
            if (text.startsWith("{")) {
                try {
                    String d = new JSONObject(text).optString("DisplayText", "");
                    if (d.length() > 0) {
                        text = d;
                    }
                } catch (Throwable ignore) {
                }
            }
            return text.trim().replaceAll("\\s+", " ").toLowerCase(Locale.US);
        } catch (Throwable t) {
            MainHook.write("oral: read oralText fail " + t);
            return "";
        }
    }

    static void prefetchAll(android.content.Context context) {
        synchronized (sCacheLock) {
            if (sPrefetchStarted) {
                return;
            }
            sPrefetchStarted = true;
        }
        new Thread(new Prefetch(context.getApplicationContext())).start();
    }

    static class Prefetch implements Runnable {
        final android.content.Context ctx;

        Prefetch(android.content.Context ctx) {
            this.ctx = ctx;
        }

        @Override
        public void run() {
            String[] words;
            synchronized (sAudio) {
                words = sAudio.keySet().toArray(new String[0]);
            }
            MainHook.write("oral: prefetch begin n=" + words.length);
            for (int i = 0; i < words.length; i++) {
                ensurePrepared(ctx, words[i]);
                // 让题面正在等待的词优先解码，而不是等整张词表排完。
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    return;
                }
            }
            MainHook.write("oral: prefetch queued/ready n=" + words.length);
        }
    }

    static void ensurePrepared(android.content.Context act, String word) {
        String url;
        synchronized (sAudio) {
            url = sAudio.get(word);
        }
        if (url == null) {
            synchronized (sCacheLock) {
                sPcmBad.add(word);
                sCacheLock.notifyAll();
            }
            MainHook.write("oral: no audio url for target=" + word);
            return;
        }
        synchronized (sCacheLock) {
            if (sPcmCache.containsKey(word) || sPcmLoading.contains(word) || sPcmBad.contains(word)) {
                return;
            }
            sPcmLoading.add(word);
        }
        MainHook.write("oral: load model audio target=" + word + " url=" + url);
        new Thread(new PrepWord(act.getApplicationContext(), word, url)).start();
    }

    static class PrepWord implements Runnable {
        final android.content.Context ctx;
        final String word;
        final String url;

        PrepWord(android.content.Context ctx, String word, String url) {
            this.ctx = ctx;
            this.word = word;
            this.url = url;
        }

        @Override
        public void run() {
            try {
                File dir = ctx.getCacheDir();
                File f = new File(dir, "ekwingx_" + Math.abs(word.hashCode()) + ".mp3");
                if (!f.exists() || f.length() == 0) {
                    download(url, f);
                }
                byte[] pcm = decode(f);
                if (pcm == null || pcm.length == 0) {
                    throw new Exception("decode returned empty");
                }
                synchronized (sCacheLock) {
                    sPcmCache.put(word, pcm);
                    sPcmLoading.remove(word);
                    sCacheLock.notifyAll();
                }
                MainHook.write("oral: model PCM ready target=" + word + " bytes=" + pcm.length);
            } catch (Throwable t) {
                synchronized (sCacheLock) {
                    sPcmLoading.remove(word);
                    sPcmBad.add(word);
                    sCacheLock.notifyAll();
                }
                MainHook.write("oral: prepare FAILED target=" + word + " " + t);
            }
        }
    }

    static void download(String urlStr, File out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "ekwingX");
            int code = c.getResponseCode();
            if (code != 200) {
                throw new Exception("HTTP " + code);
            }
            InputStream in = c.getInputStream();
            FileOutputStream fo = new FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                fo.write(buf, 0, n);
            }
            fo.close();
            in.close();
        } finally {
            c.disconnect();
        }
    }

    /** 解码 mp3 → 16kHz 单声道 16bit PCM。 */
    static byte[] decode(File f) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(f.getAbsolutePath());
        int track = -1;
        MediaFormat fmt = null;
        try {
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat mf = ex.getTrackFormat(i);
                String mime = mf.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = mf;
                    break;
                }
            }
            if (track < 0 || fmt == null) {
                return null;
            }
            ex.selectTrack(track);
            int inRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int inCh = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            boolean eosIn = false;
            boolean eosOut = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long t0 = System.currentTimeMillis();
            while (!eosOut && System.currentTimeMillis() - t0 < 15000) {
                if (!eosIn) {
                    int ii = codec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(ii);
                        int sz = ex.readSampleData(ib, 0);
                        if (sz < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            eosIn = true;
                        } else {
                            long tm = ex.getSampleTime();
                            codec.queueInputBuffer(ii, 0, sz, tm, 0);
                            ex.advance();
                        }
                    }
                }
                int oi = codec.dequeueOutputBuffer(info, 10000);
                if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        byte[] chunk = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(chunk, 0, info.size);
                        raw.write(chunk);
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        eosOut = true;
                    }
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        inCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }
            codec.stop();
            codec.release();
            MainHook.write("oral: decoded " + f.getName() + " rate=" + inRate
                    + " ch=" + inCh + " raw=" + raw.size());
            return to16kMono(raw.toByteArray(), inRate, inCh);
        } finally {
            ex.release();
        }
    }

    /** 16bit PCM：下混成单声道，重采样到 16k。 */
    static byte[] to16kMono(byte[] pcm, int rate, int ch) {
        if (pcm == null || pcm.length < 2) {
            return pcm;
        }
        if (ch < 1) {
            ch = 1;
        }
        int frames = (pcm.length / 2) / ch;
        short[] mono = new short[frames];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < ch; c++) {
                int idx = (i * ch + c) * 2;
                int lo = pcm[idx] & 0xFF;
                int hi = pcm[idx + 1];
                sum += (short) ((hi << 8) | lo);
            }
            mono[i] = (short) (sum / ch);
        }
        short[] out;
        if (rate == 16000) {
            out = mono;
        } else if (rate > 0) {
            int outLen = (int) ((long) frames * 16000 / rate);
            out = new short[outLen];
            for (int i = 0; i < outLen; i++) {
                double src = (double) i * rate / 16000.0;
                int i0 = (int) src;
                double frac = src - i0;
                int i1 = Math.min(i0 + 1, frames - 1);
                double v = mono[Math.min(i0, frames - 1)] * (1 - frac) + mono[i1] * frac;
                out[i] = (short) v;
            }
        } else {
            out = mono;
        }
        byte[] bytes = new byte[out.length * 2];
        for (int i = 0; i < out.length; i++) {
            bytes[i * 2] = (byte) (out[i] & 0xFF);
            bytes[i * 2 + 1] = (byte) ((out[i] >> 8) & 0xFF);
        }
        return bytes;
    }

    // ---------------- 云知声评测 SDK 的 InputStream 入口 ----------------

    /**
     * 由 MainHook 在 OralEvalSDKFactory.start(Context, StartConfig, ICallback)
     * 之前调用。只替换本次启动配置的音频来源，评测文本、密钥、uid、回调和结果解析
     * 全部保持 App 原样。
     */
    static void attachStream(Object config) {
        if (config == null) {
            return;
        }
        String target = targetOf(config);
        MainHook.write("oral: unisound start target=[" + target + "] phase=" + sPhase
                + " active=" + sActive + " cfg@" + Integer.toHexString(System.identityHashCode(config)));
        if (!sActive) {
            return;
        }
        if (target.length() == 0) {
            MainHook.write("oral: skip start (no target text)");
            return;
        }
        Activity act = sAct;
        if (act == null) {
            return;
        }
        // App 在切到下一题后会自动播放提示音并开始录音；这里每次 start 都视为新的一次作答。
        int gen = ++sFeedGen;
        sTargetWord = target;
        sPcmPos = 0;
        sEngineDoneAt = 0;
        sFeeding = true;
        sPhase = PHASE_RECORDING;
        sPhaseAt = System.currentTimeMillis();
        final PcmStream in = new PcmStream(target, gen);
        ensurePrepared(act, target);
        try {
            config.getClass().getMethod("setAudioStream", InputStream.class)
                    .invoke(config, in);
            sStream = in;
            sUtterSeq++;
            MainHook.write("oral: stream attached gen=" + gen + " target=" + target
                    + " attempt=" + sUtterSeq + " cached=" + cachedPcmLength(target));
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            MainHook.write("oral: attach stream FAILED " + cause);
            sFeeding = false;
        }
    }

    static int cachedPcmLength(String target) {
        synchronized (sCacheLock) {
            byte[] pcm = sPcmCache.get(target);
            return pcm == null ? -1 : pcm.length;
        }
    }

    /**
     * 按 SDK 的节奏每次交给它 200ms PCM（6400 字节）。示范音读完后继续补静音，
     * 不主动 EOF；这样由 App 的「停止录音」触发正常收尾并进入原有的评分/保存流程。
     */
    static class PcmStream extends InputStream {
        final String target;
        final int gen;
        volatile int length;
        int pos;
        boolean loggedFull;
        volatile boolean closed;
        volatile boolean drained;
        volatile long drainedAt;

        PcmStream(String target, int gen) {
            this.target = target;
            this.gen = gen;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] buf, int off, int len) {
            if (closed || gen != sFeedGen) {
                return -1;
            }
            if (buf == null) {
                throw new NullPointerException();
            }
            if (off < 0 || len < 0 || off + len > buf.length) {
                throw new IndexOutOfBoundsException();
            }
            if (len == 0) {
                return 0;
            }
            byte[] pcm;
            synchronized (sCacheLock) {
                while (true) {
                    if (closed || gen != sFeedGen) {
                        return -1;
                    }
                    pcm = sPcmCache.get(target);
                    if (pcm != null) {
                        break;
                    }
                    if (sPcmBad.contains(target)) {
                        MainHook.write("oral: stream EOF, PCM unavailable target=" + target);
                        return -1;
                    }
                    try {
                        sCacheLock.wait(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return -1;
                    }
                }
            }
            length = pcm.length;
            int n = Math.min(len, pcm.length - pos);
            if (n > 0) {
                System.arraycopy(pcm, pos, buf, off, n);
                pos += n;
                if (sStream == this && pos > sPcmPos) {
                    sPcmPos = pos;
                }
                if (pos >= pcm.length && !loggedFull) {
                    drained = true;
                    drainedAt = System.currentTimeMillis();
                    loggedFull = true;
                    MainHook.write("oral: stream PCM drained gen=" + gen + " target=" + target
                            + " bytes=" + pcm.length);
                }
            }
            if (n < len) {
                java.util.Arrays.fill(buf, off + n, off + len, (byte) 0);
            }
            return len;
        }

        @Override
        public void close() {
            synchronized (sCacheLock) {
                if (closed) {
                    return;
                }
                closed = true;
                sCacheLock.notifyAll();
            }
            MainHook.write("oral: stream closed gen=" + gen + " target=" + target
                    + " pos=" + pos + "/" + length);
        }
    }
}
