package com.comicreader.utils.ebook.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 系统 TTS（TextToSpeech）的薄封装。
 *
 * <p>只做四件事：初始化、设中文/语速、念一句、立刻停。**不排队**、**不记位置** ——
 * 队列与位置全部由 {@link TtsSession} 管，这样暂停/跳句/改语速都能精确到句。
 *
 * <p>★初始化是异步的：构造 TextToSpeech 之后要等 {@code onInit} 回调，
 * 这期间 speak 会被丢弃。调用方（TtsSession）必须先 {@link #ensureInit()}，
 * 等 {@link Listener#onEngineReady} 再开口；已经就绪时 ensureInit 会**同步**走一次回调，
 * 所以调用方不必自己判断「是不是第一次」。
 *
 * <p>★<b>不能只试系统默认引擎</b>。国行机（华为/荣耀/小米等）很常见的一种坏状态：
 * 系统里「默认语音引擎」指向一个已被停用或私有化改造的包（典型是 com.google.android.tts），
 * 于是 {@code new TextToSpeech(ctx, cb)} 直接回调 {@code ERROR}，而机器上另一个引擎
 * （讯飞 / 厂商自带）其实是好的。所以这里分两步：
 * <ol>
 *   <li>先建默认引擎做**探测**：不管它成不成，都顺手把本机引擎列表摸出来
 *       （{@code getEngines()} 是**实例方法**，没有实例根本查不到，这也是必须走这一步的原因）；</li>
 *   <li>默认引擎不可用（起不来 / 不支持中文）时，按列表逐个指定包名重建，
 *       第一个「能起来且支持中文」的就采用。全部失败才报错，并把原因分门别类说清楚。</li>
 * </ol>
 *
 * <p>★每个实例都要有独立超时：个别 ROM 的引擎既不成功也不失败（onInit 永不回调），
 * 不设超时就会永久卡在「正在准备语音…」。
 *
 * <p>★Android 11+ 的包可见性会裁掉 {@code getEngines()} 的结果，
 * 需要在清单里声明 {@code <queries>} 里的 {@code TTS_SERVICE}（已在 AndroidManifest.xml 里加）。
 */
public class TtsEngine {

    private static final String TAG = "EbookTts";

    /** 单个实例从构造到 onInit 的等待上限；到点还没结论就换下一个候选。 */
    private static final long INIT_TIMEOUT_MS = 4000L;

    /** 语速参数键。等于 @hide 的 {@code TextToSpeech.Engine.KEY_PARAM_RATE}（值 "rate"）。 */
    private static final String KEY_PARAM_RATE = "rate";

    /** 音调参数键。等于 @hide 的 {@code TextToSpeech.Engine.KEY_PARAM_PITCH}（值 "pitch"）。 */
    private static final String KEY_PARAM_PITCH = "pitch";

    // ===== 音色预设 =====
    /** 原声：引擎默认音色 + 原音调。 */
    public static final int VOICE_DEFAULT = 0;
    /** 女声：优先挑引擎自带的女性音色；没有就抬音调。 */
    public static final int VOICE_FEMALE = 1;
    /** 男声：优先挑引擎自带的男性音色；没有就压音调。 */
    public static final int VOICE_MALE = 2;
    /** 童声：只靠音调，没有引擎会提供儿童音色。 */
    public static final int VOICE_CHILD = 3;

    private static final int GENDER_ANY = 0;
    private static final int GENDER_FEMALE = 1;
    private static final int GENDER_MALE = 2;

    public interface Listener {
        /** 引擎可用性结论；ok=false 时 message 是给用户看的原因。 */
        void onEngineReady(boolean ok, String message);

        void onUtteranceDone(String utteranceId);

        void onUtteranceError(String utteranceId, int code);
    }

    private final Context appCtx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;

    /** 当前**生效**的引擎实例：speak / stop / setRate 都打在它身上。 */
    private TextToSpeech tts;
    private boolean initStarted;
    private boolean ready;
    private boolean shutdown;
    private float rate = 1.0f;
    /** 用户选的音色档（{@link #VOICE_DEFAULT} 等）。 */
    private int voicePreset = VOICE_DEFAULT;
    /**
     * 本档**实际**生效的音调。
     * ★命中引擎自带的同性音色时收敛回 1.0（真音色已经对了，再叠音调会变成怪声）；
     * 只有靠音调模拟时才用 {@link #presetPitch(int)} 的偏置值。
     */
    private float effectivePitch = 1.0f;
    /** 是否已经用 {@link TextToSpeech#setVoice} 改过音色（切回原声/童声时必须还原）。 */
    private boolean voiceOverridden;

    /** 待尝试的引擎包名（探测阶段填），只在与默认引擎都失败后才用。 */
    private final List<String> candidates = new ArrayList<>();
    private int candIndex = -1;
    /** 代际号：每换一个实例就自增，过期的 onInit 回调与超时任务靠它作废。 */
    private int gen;
    /** 逐个尝试过程中攒下的线索，决定最终报什么话。 */
    private boolean sawMissingData;

    public TtsEngine(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isReady() {
        return ready;
    }

    public float getRate() {
        return rate;
    }

    /** 设语速。引擎未就绪时先记住，onInit 里补设（否则第一次念会用默认 1.0）。 */
    public void setRate(float r) {
        this.rate = r;
        if (tts != null && ready) {
            try {
                tts.setSpeechRate(r);
            } catch (Exception e) {
                Log.e(TAG, "设置语速失败", e);
            }
        }
    }

    /**
     * 设音色档。引擎未就绪时先记住，configure 里补应用（否则第一次念还是默认音色）。
     *
     * <p>已在播时**只影响下一句**（不打断当前这句）；需要「立刻换声」的由
     * {@code TtsSession} 负责重建引擎并从当前句重念。
     */
    public void setVoicePreset(int preset) {
        this.voicePreset = preset < VOICE_DEFAULT || preset > VOICE_CHILD ? VOICE_DEFAULT : preset;
        if (tts != null && ready) {
            try {
                applyPreset(tts);
            } catch (Exception e) {
                Log.e(TAG, "应用音色失败", e);
            }
        }
    }

    public int getVoicePreset() {
        return voicePreset;
    }

    /** 幂等：已就绪就直接回调一次；正在尝试中则什么都不做（结果会通过 listener 回来）。 */
    public void ensureInit() {
        if (shutdown) {
            // 退出听书后再次进入：重建实例，不能复用已 shutdown 的对象
            tts = null;
            initStarted = false;
            ready = false;
            shutdown = false;
            candidates.clear();
            candIndex = -1;
        }
        if (ready && tts != null) {
            notifyReady(true, null);
            return;
        }
        if (initStarted) return;
        initStarted = true;
        sawMissingData = false;
        candidates.clear();
        candIndex = -1;
        probeDefaultEngine();
    }

    /**
     * 第一步：建一个默认引擎实例。
     * 不管成败，都要用这个实例把引擎列表摸出来（{@code getEngines()} 是实例方法）。
     */
    private void probeDefaultEngine() {
        final int myGen = ++gen;
        final TextToSpeech[] holder = new TextToSpeech[1];

        main.postDelayed(() -> {
            if (shutdown || myGen != gen || ready) return;
            Log.w(TAG, "默认语音引擎 onInit 超时");
            closeQuietly(holder[0]);
            holder[0] = null;
            // 连实例都没起来就查不到列表，没法再试别的：只能如实报「无响应」
            failAll(true);
        }, INIT_TIMEOUT_MS);

        try {
            TextToSpeech.OnInitListener cb = status ->
                    main.post(() -> onProbeResult(myGen, holder[0], status));
            holder[0] = new TextToSpeech(appCtx, cb);
        } catch (Exception e) {
            Log.e(TAG, "创建默认语音引擎失败", e);
            closeQuietly(holder[0]);
            failAll(false);
        }
    }

    private void onProbeResult(int myGen, TextToSpeech t, int status) {
        if (shutdown) {
            closeQuietly(t);
            return;
        }
        if (myGen != gen) {
            closeQuietly(t);
            return;
        }

        // ★先把引擎列表摸出来：与这次 init 的成败无关，探测实例拿到手就能查
        collectEngines(t);

        if (status == TextToSpeech.SUCCESS && t != null && configure(t)) {
            adopt(t, null);
            return;
        }

        Log.w(TAG, "默认语音引擎不可用 status=" + status
                + "，改试其余 " + candidates.size() + " 个引擎");
        closeQuietly(t);
        tryNext();
    }

    /** 收集本机已装引擎的包名（探测实例在手时调用）。 */
    private void collectEngines(TextToSpeech t) {
        if (t == null) return;
        try {
            List<TextToSpeech.EngineInfo> list = t.getEngines();
            if (list == null) return;
            for (TextToSpeech.EngineInfo info : list) {
                if (info == null || TextUtils.isEmpty(info.name)) continue;
                if (!candidates.contains(info.name)) candidates.add(info.name);
            }
        } catch (Exception e) {
            Log.e(TAG, "读取语音引擎列表失败", e);
        }
        Log.i(TAG, "本机已装语音引擎 " + candidates.size() + " 个");
    }

    /** 第二步：按包名逐个试候选引擎，每个都带超时。 */
    private void tryNext() {
        if (shutdown) return;
        candIndex++;
        if (candIndex >= candidates.size()) {
            failAll(false);
            return;
        }
        final String pkg = candidates.get(candIndex);
        final int myGen = ++gen;
        final TextToSpeech[] holder = new TextToSpeech[1];

        main.postDelayed(() -> {
            if (shutdown || myGen != gen || ready) return;
            Log.w(TAG, "语音引擎 onInit 超时：" + pkg);
            closeQuietly(holder[0]);
            holder[0] = null;
            tryNext();
        }, INIT_TIMEOUT_MS);

        try {
            TextToSpeech.OnInitListener cb = status ->
                    main.post(() -> onCandidateResult(myGen, pkg, holder[0], status));
            holder[0] = new TextToSpeech(appCtx, cb, pkg);
        } catch (Exception e) {
            Log.e(TAG, "创建语音引擎失败：" + pkg, e);
            closeQuietly(holder[0]);
            tryNext();
        }
    }

    private void onCandidateResult(int myGen, String pkg, TextToSpeech t, int status) {
        if (shutdown) {
            closeQuietly(t);
            return;
        }
        if (myGen != gen) {
            closeQuietly(t);
            return;
        }
        if (status != TextToSpeech.SUCCESS || t == null) {
            Log.w(TAG, "语音引擎初始化失败：" + pkg + " status=" + status);
            closeQuietly(t);
            tryNext();
            return;
        }
        if (!configure(t)) {
            Log.w(TAG, "语音引擎不支持中文：" + pkg);
            closeQuietly(t);
            tryNext();
            return;
        }
        adopt(t, pkg);
    }

    /**
     * 配置引擎：进度回调、音频属性、中文、语速。
     *
     * @return 中文可用返回 true；引擎在但不支持中文 / 缺中文语音数据返回 false（同时记线索）
     */
    private boolean configure(TextToSpeech t) {
        try {
            t.setOnUtteranceProgressListener(progress);
            t.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            int r = t.setLanguage(Locale.CHINA);
            if (r == TextToSpeech.LANG_MISSING_DATA) {
                sawMissingData = true;   // 支持中文但数据包没下载，最后可以精确提示
                return false;
            }
            if (r == TextToSpeech.LANG_NOT_SUPPORTED) {
                return false;
            }
            // setLanguage 已把 voice 重置成该语言的默认音色，标记同步清掉
            voiceOverridden = false;
            // 语速 / 音色 / 音调统一在 applyPreset 里落实（含真实音色匹配）
            applyPreset(t);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "配置语音引擎失败", e);
            return false;
        }
    }

    // ===================== 音色 =====================

    /**
     * 把当前音色档落实到实例上：语速 + 音色 + 音调。
     *
     * <p>调用顺序有讲究：**必须先 setLanguage 再 setVoice** ——
     * AOSP 里 {@code setLanguage()} 会顺手把 voice 重置成该语言的默认音色，
     * 反过来写的话音色会被 setLanguage 覆盖掉，表现就是「选了男声还是女声」。
     */
    private void applyPreset(TextToSpeech t) {
        t.setSpeechRate(rate);
        final int want = presetGender(voicePreset);
        if (want == GENDER_ANY) {
            // 原声 / 童声：只靠音调，但必须清掉可能残留的异性音色（否则「切回原声还是男声」）
            restoreDefaultVoice(t);
            effectivePitch = presetPitch(voicePreset);
        } else {
            // 挑到了真实性别音色就用原音调，否则用音调偏置「模拟」出目标音色
            effectivePitch = applyPresetVoice(t, want) ? 1.0f : presetPitch(voicePreset);
        }
        t.setPitch(effectivePitch);
    }

    /**
     * 还原成「中文默认音色」。
     *
     * <p>★{@code setVoice(null)} 不行 —— 它只是把参数删掉，**不会**重新查默认值。
     * 正确手段就是再调一次 {@code setLanguage(Locale.CHINA)}：AOSP 实现里它会
     * {@code getDefaultVoiceNameFor()} 后把默认 voice 写回 {@code KEY_PARAM_VOICE_NAME}
     * （android-33 TextToSpeech#setLanguage L1563-1607）。
     * 这里再加一道 {@link #voiceOverridden} 守卫：没改过就不白跑一次 binder 调用。
     */
    private void restoreDefaultVoice(TextToSpeech t) {
        if (!voiceOverridden) return;
        try {
            t.setLanguage(Locale.CHINA);
            voiceOverridden = false;
        } catch (Exception e) {
            Log.e(TAG, "还原默认音色失败", e);
        }
    }

    /**
     * 按目标性别挑一个引擎**自带**的中文音色。
     *
     * <p>这是「真音色」路径，只在引擎确实提供了多个性别音色时才会成功
     * （Google TTS、部分讯飞/厂商引擎有；很多国产 ROM 只留一个音色）。
     * 挑不到就返回 false，由调用方退回音调模拟 —— 绝不假装切换成功。
     */
    private boolean applyPresetVoice(TextToSpeech t, int want) {
        Set<Voice> all;
        try {
            all = t.getVoices();
        } catch (Exception e) {
            Log.e(TAG, "读取音色列表失败", e);
            return false;
        }
        if (all == null || all.isEmpty()) return false;

        Voice best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Voice v : all) {
            if (v == null) continue;
            Locale loc = v.getLocale();
            if (loc == null || !"zh".equals(loc.getLanguage())) continue;
            // ★只认大陆普通话音色：setVoice 只写 voice 名、不改 language 参数（它们仍是 setLanguage
            // 留下的 zh-CN），两边不一致时引擎行为不可预期；而且港台音色念普通话本身也怪。
            if (!Locale.CHINA.equals(loc) && !"CN".equals(loc.getCountry())) continue;
            if (v.isNetworkConnectionRequired()) continue;   // 离线优先：断网时联网音色一开口就失败
            if (isNotInstalled(v)) continue;                 // 没下载的语音包选了也不会响
            if (genderOf(v) != want) continue;
            int score = voiceScore(v);
            if (score < bestScore) {
                bestScore = score;
                best = v;
            }
        }
        if (best == null) return false;
        try {
            if (t.setVoice(best) != TextToSpeech.SUCCESS) return false;
            voiceOverridden = true;
            Log.i(TAG, "采用音色：" + best.getName() + "（档 " + voicePreset + "）");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "设置音色失败：" + best.getName(), e);
            return false;
        }
    }

    /** 未下载的语音包会被引擎标记成 notInstalled。 */
    private static boolean isNotInstalled(Voice v) {
        Set<String> f;
        try {
            f = v.getFeatures();
        } catch (Exception e) {
            return false;
        }
        return f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    /**
     * 从音色名 / 特性里猜性别。
     * ★必须**先判 female 再判 male** —— "female" 里也含 "male"，顺序反了会把女声当成男声。
     */
    private static int genderOf(Voice v) {
        String n = v.getName() == null ? "" : v.getName().toLowerCase(Locale.US);
        if (n.contains("female") || n.contains("#f") || n.contains("_f_") || n.contains("-f-")) {
            return GENDER_FEMALE;
        }
        if (n.contains("male") || n.contains("#m") || n.contains("_m_") || n.contains("-m-")) {
            return GENDER_MALE;
        }
        try {
            Set<String> f = v.getFeatures();
            if (f != null) {
                if (f.contains("female")) return GENDER_FEMALE;
                if (f.contains("male")) return GENDER_MALE;
            }
        } catch (Exception e) {
            Log.e(TAG, "读取音色特性失败", e);
        }
        return GENDER_ANY;
    }

    /** 越小越优先：音质高的优先（locale 已在 {@link #applyPresetVoice} 里限定为大陆普通话）。 */
    private static int voiceScore(Voice v) {
        return -v.getQuality();
    }

    /** 靠音调模拟音色的偏置值。男声别低于 0.75，再低压得就明显发闷、像慢放。 */
    private static float presetPitch(int preset) {
        switch (preset) {
            case VOICE_FEMALE:
                return 1.10f;
            case VOICE_MALE:
                return 0.78f;
            case VOICE_CHILD:
                return 1.42f;
            default:
                return 1.0f;
        }
    }

    private static int presetGender(int preset) {
        switch (preset) {
            case VOICE_FEMALE:
                return GENDER_FEMALE;
            case VOICE_MALE:
                return GENDER_MALE;
            default:
                return GENDER_ANY;
        }
    }

    private void adopt(TextToSpeech t, String pkg) {
        tts = t;
        ready = true;
        Log.i(TAG, "采用语音引擎：" + (pkg == null ? "系统默认" : pkg));
        notifyReady(true, null);
    }

    /**
     * 所有路径都失败。
     *
     * @param noResponse true 表示连默认引擎都没回 onInit（TTS 服务整体没起来）
     */
    private void failAll(boolean noResponse) {
        initStarted = false;
        ready = false;
        tts = null;
        main.removeCallbacksAndMessages(null);

        String msg;
        if (noResponse) {
            msg = "语音引擎没有响应，请到系统「设置 → 文字转语音」确认默认引擎是否可用";
        } else if (candidates.isEmpty()) {
            // 连引擎列表都查不到，说明系统里确实一个语音引擎都没装
            msg = "这台设备没有可用的语音引擎，请先安装一个（如「讯飞语记」），再到系统「设置 → 文字转语音」里选为默认";
        } else if (sawMissingData) {
            msg = "语音引擎缺少中文语音数据，请在系统「设置 → 文字转语音」里下载中文语音包";
        } else {
            msg = "语音引擎无法启动（已尝试 " + candidates.size() + " 个），请到系统「设置 → 文字转语音」检查";
        }
        Log.e(TAG, "全部语音引擎不可用：" + msg);
        notifyReady(false, msg);
    }

    /**
     * 念一句。用 QUEUE_FLUSH：一次只念一句，前一句必须立即掐掉 ——
     * 暂停/跳句/改语速都靠这个「说停就停」。
     */
    public boolean speak(String text, String utteranceId) {
        if (tts == null || !ready || TextUtils.isEmpty(text)) return false;
        try {
            // ★必须是 Bundle：API 21 起 4 参 speak 的第三参是 Bundle，
            // 老的 HashMap 重载在 android.jar 里已按弃用裁掉，写成 HashMap 直接编译不过。
            android.os.Bundle params = new android.os.Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0F);
            // ★语速再显式写一份：setSpeechRate() 只是把值存进 TextToSpeech 的实例参数，
            // AOSP 会在 speak() 时把它合并进请求（getParams）；但个别厂商实现只认调用方
            // 传进来的这一份，显式写上最稳，也方便排查「改了语速没反应」。
            // 键名用字面量 "rate"：TextToSpeech.Engine.KEY_PARAM_RATE 的值就是它，
            // 但那个常量是 @hide，公开 SDK 里拿不到（写成常量会编译不过）。
            params.putInt(KEY_PARAM_RATE, (int) (rate * 100));
            // 音调同理：setPitch() 存的是实例参数，这里再显式写一份，只认请求参数的引擎才认。
            params.putInt(KEY_PARAM_PITCH, (int) (effectivePitch * 100));
            return tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                    == TextToSpeech.SUCCESS;
        } catch (Exception e) {
            Log.e(TAG, "听书失败", e);
            return false;
        }
    }

    /** 立刻停（队列一并清空）。注意：被打断的这一句不会触发 onDone，只有 onStop。 */
    public void stop() {
        if (tts == null) return;
        try {
            tts.stop();
        } catch (Exception e) {
            Log.e(TAG, "停止听书失败", e);
        }
    }

    /** 彻底释放。Activity 退出不调用它（后台还要继续念），只有「结束听书」才调。 */
    public void shutdown() {
        shutdown = true;
        ready = false;
        initStarted = false;
        gen++;                                  // 作废一切在途回调
        main.removeCallbacksAndMessages(null);  // 作废一切超时任务
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception e) {
                Log.e(TAG, "释放语音引擎失败", e);
            }
            tts = null;
        }
    }

    private void closeQuietly(TextToSpeech t) {
        if (t == null) return;
        try {
            t.stop();
            t.shutdown();
        } catch (Exception e) {
            Log.e(TAG, "关闭候选语音引擎失败", e);
        }
    }

    private void notifyReady(boolean ok, String message) {
        Listener l = listener;
        if (l != null) l.onEngineReady(ok, message);
    }

    /**
     * ★这些回调在 TTS 的 Binder 线程上抛出来，**不在主线程**。
     * 这里只做透传，线程切换与状态校验统一由 {@link TtsSession} 负责。
     */
    private final UtteranceProgressListener progress = new UtteranceProgressListener() {
        @Override
        public void onStart(String utteranceId) {
        }

        @Override
        public void onDone(String utteranceId) {
            Listener l = listener;
            if (l != null) l.onUtteranceDone(utteranceId);
        }

        @Override
        public void onError(String utteranceId) {
            Listener l = listener;
            if (l != null) l.onUtteranceError(utteranceId, -1);
        }

        @Override
        public void onError(String utteranceId, int errorCode) {
            Listener l = listener;
            if (l != null) l.onUtteranceError(utteranceId, errorCode);
        }
    };
}
