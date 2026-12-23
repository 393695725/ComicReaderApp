package com.comicreader.utils.ebook.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.comicreader.service.ebook.EbookTtsService;

import java.util.ArrayList;
import java.util.List;

/**
 * 听书的**进程内唯一状态源**。
 *
 * <p>为什么不是把状态放在 Activity 里：听书必须能在退出阅读页、锁屏之后继续念。
 * 一旦 Activity 销毁，它手里的全文与「念到第几句」就全没了。所以全文、当前偏移、
 * 播放态、TTS 引擎统一由这个单例持有；Activity 只是「观察者 + 遥控器」，
 * 前后台切换、Activity 重建都不影响听书连续性。
 *
 * <p>状态机：
 * <pre>
 *   IDLE --play--> PREPARING --引擎就绪--> PLAYING --pause--> PAUSED --resume--> PREPARING
 *     ^                                        |                  |
 *     +------------------ stop ----------------+------------------+
 * </pre>
 *
 * <p>★暂停的语义：系统 TTS **不支持句中续读**，pause 就是把当前句掐掉、把游标退回
 * 「本句开头」，resume 从这一句的句首重念。所以连续「暂停/继续」会在同一句上反复重读，
 * 这是引擎限制，不是位置算错。
 */
public final class TtsSession {

    private static final String TAG = "EbookTts";

    public static final int STATE_IDLE = 0;
    public static final int STATE_PREPARING = 1;
    public static final int STATE_PLAYING = 2;
    public static final int STATE_PAUSED = 3;

    /** 听书自己的存档（语速 + 音色 + 每本书听到哪），与阅读设置分开存，互不影响。 */
    private static final String SP = "ebook_tts";
    private static final String KEY_RATE = "rate";
    private static final String KEY_VOICE = "voice";
    private static final String KEY_POS_PREFIX = "pos_";

    public interface Callback {
        /** 播放态变化（含每句切换后的状态刷新）。 */
        void onTtsChanged();

        /** 开始念新的一句；start/end 是相对全文的字符偏移，text 是清洗后的句子。 */
        void onTtsSentence(long start, long end, String text);

        void onTtsError(String message);

        /** 全书念完。 */
        void onTtsFinished();
    }

    private static TtsSession instance;

    public static synchronized TtsSession get(Context ctx) {
        if (instance == null) {
            instance = new TtsSession(ctx.getApplicationContext());
        }
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Callback> callbacks = new ArrayList<>();

    private TtsEngine engine;
    private final TtsEngine.Listener engineListener = new TtsEngine.Listener() {
        @Override
        public void onEngineReady(final boolean ok, final String message) {
            main.post(() -> handleEngineReady(ok, message));
        }

        @Override
        public void onUtteranceDone(final String utteranceId) {
            main.post(() -> handleUtteranceDone(utteranceId));
        }

        @Override
        public void onUtteranceError(final String utteranceId, final int code) {
            main.post(() -> handleUtteranceError(code));
        }
    };

    private AudioManager audioManager;
    /** ★声明成 Object 而不是 AudioFocusRequest：字段类型在类加载时就要解析，API 21 上会找不到类。 */
    private Object focusRequest;
    private boolean focusHeld;
    private boolean resumeOnFocusGain;

    private String bookPath;
    private String bookTitle;
    private String fullText;
    private long totalChars;
    /** 当前句的起点；也就是「下次从这里开始念」。 */
    private long cursor;
    private long curStart;
    private long curEnd;
    private int state = STATE_IDLE;
    private float rate = 1.0f;
    /** 音色档（{@link TtsEngine#VOICE_DEFAULT} 等），跨书、跨次启动都保留。 */
    private int voicePreset = TtsEngine.VOICE_DEFAULT;
    private int seq;
    /** 引擎初始化超时看门狗的分代号：每次重新准备都自增，旧的一次到点即作废。 */
    private int prepToken;
    private String lastUtterId;
    private String lastSentenceText = "";
    /**
     * 最近一次失败原因。
     * ★必须留住：失败后状态回到 IDLE，面板原来会把它刷成「未开始 · 点播放…」，
     * 用户看不到到底为什么没声音，只能看到一个「点了没反应」的面板。
     */
    private String lastError;

    private TtsSession(Context app) {
        this.app = app;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        rate = sp.getFloat(KEY_RATE, 1.0f);
        if (rate < 0.25f || rate > 3.0f) rate = 1.0f;
        voicePreset = sp.getInt(KEY_VOICE, TtsEngine.VOICE_DEFAULT);
        if (voicePreset < TtsEngine.VOICE_DEFAULT || voicePreset > TtsEngine.VOICE_CHILD) {
            voicePreset = TtsEngine.VOICE_DEFAULT;
        }
    }

    // ===================== 对外：数据与状态 =====================

    /**
     * 绑定当前阅读的书。切换书籍时会先把上一本静默停掉。
     * 同一本书重复调用是幂等的（全文不重复拷贝，游标不重置）。
     */
    public void attach(String path, String text, String title) {
        if (TextUtils.isEmpty(path)) return;
        boolean sameBook = TextUtils.equals(bookPath, path);
        if (!sameBook && state != STATE_IDLE) {
            stopAll();
        }
        bookPath = path;
        bookTitle = title;
        if (!sameBook || fullText == null) {
            fullText = text;
            totalChars = text == null ? 0 : text.length();
            cursor = loadPos(path);
            curStart = cursor;
            curEnd = cursor;
            if (state == STATE_IDLE) notifyChanged();
        }
    }

    public int getState() {
        return state;
    }

    public boolean isActive() {
        return state == STATE_PLAYING || state == STATE_PREPARING;
    }

    public float getRate() {
        return rate;
    }

    public int getVoicePreset() {
        return voicePreset;
    }

    /**
     * 切换音色档：原声 / 女声 / 男声 / 童声。
     *
     * <p>★与改语速同一个理由必须**重建引擎**：{@code setVoice()} / {@code setPitch()} 在部分
     * 厂商引擎上对已入队的句子无效，热更新会出现「点了男声听起来还是女声」。所以这里同样
     * shutdown 旧实例、从当前句句首重念，代价约 1 秒停顿 —— 但一定生效。
     *
     * <p>换音色不动语速；换语速也不动音色，两者各自存 SP。
     */
    public void setVoicePreset(int preset) {
        int v = (preset < TtsEngine.VOICE_DEFAULT || preset > TtsEngine.VOICE_CHILD)
                ? TtsEngine.VOICE_DEFAULT : preset;
        if (v == voicePreset) return;              // 同一档，别白折腾一次引擎
        voicePreset = v;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        sp.edit().putInt(KEY_VOICE, v).apply();

        if (state == STATE_PLAYING || state == STATE_PREPARING) {
            invalidateUtterance();
            cursor = curStart;                     // 从当前句开头重念，位置不丢
            if (engine != null) {
                engine.shutdown();
                engine = null;
            }
            state = STATE_PREPARING;
            notifyChanged();
            ensureEngineAndSpeak();                // 就绪后自动 speakAtCursor()
            return;
        }
        if (engine != null) engine.setVoicePreset(v);   // 未在播：只同步，下次开口生效
        notifyChanged();
    }

    public long getCursor() {
        return cursor;
    }

    public long getTotalChars() {
        return totalChars;
    }

    public String getSentenceText() {
        return lastSentenceText;
    }

    /** 最近一次失败原因；没有失败返回 null。 */
    public String getLastError() {
        return lastError;
    }

    /**
     * 当前句的起止偏移（等于「正在念的这句」在全文中的范围）。
     * 没在念时返回空区间（start == end），调用方据此判断有没有可高亮的内容。
     */
    public long getSentenceStart() {
        return curStart;
    }

    public long getSentenceEnd() {
        return curEnd;
    }

    /**
     * 某本书上次听到的字符偏移；没有记录返回 -1。
     * 只读存档，不改变当前会话状态 —— 「断点续听」用它判断要不要把阅读位置拉过去。
     */
    public long getSavedPos(String path) {
        if (TextUtils.isEmpty(path)) return -1L;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        String key = KEY_POS_PREFIX + Integer.toHexString(path.hashCode());
        return sp.contains(key) ? sp.getLong(key, -1L) : -1L;
    }

    public String getBookTitle() {
        return bookTitle;
    }

    public String getBookPath() {
        return bookPath;
    }

    /** 已听书比例 0~100，用于面板/通知显示。 */
    public int getPercent() {
        if (totalChars <= 0L) return 0;
        int p = (int) (cursor * 100L / totalChars);
        return Math.max(0, Math.min(100, p));
    }

    public void addCallback(Callback c) {
        if (c != null && !callbacks.contains(c)) callbacks.add(c);
    }

    public void removeCallback(Callback c) {
        callbacks.remove(c);
    }

    // ===================== 对外：播放控制 =====================

    /**
     * 开始听书。
     *
     * @param from 起始字符偏移；传 -1 表示从当前游标继续
     */
    public void play(long from) {
        if (TextUtils.isEmpty(fullText)) {
            emitError("正文还没有加载完成，请稍候再试");
            return;
        }
        if (from >= 0) {
            cursor = clamp(from);
            curStart = cursor;
            curEnd = cursor;
        }
        // 上次已经念到文末：再次点播放要从头开始，否则会「一点就提示全书已念完」
        if (fullText != null && cursor >= fullText.length()) {
            cursor = 0L;
            curStart = 0L;
            curEnd = 0L;
        }
        if (state == STATE_PAUSED) {
            resume();
            return;
        }
        if (state == STATE_PLAYING || state == STATE_PREPARING) return;

        lastError = null;
        state = STATE_PREPARING;
        notifyChanged();
        startService();
        requestFocus();
        ensureEngineAndSpeak();
    }

    public void pause() {
        pauseInternal(false);
    }

    /**
     * 从指定位置**重新**开始念。
     *
     * <p>与 {@link #play(long)} 的差别：本方法在「正在念」时也会先掐掉当前这句再重来，
     * 供面板的「从当前页播放」使用 —— 那个按钮的语义就是「别管念到哪了，从我看到的地方开始」。
     * 暂停态则直接被 play(from) 走 resume 分支，不重复起服务。
     */
    public void playFrom(long from) {
        if (TextUtils.isEmpty(fullText)) {
            emitError("正文还没有加载完成，请稍候再试");
            return;
        }
        if (state == STATE_PLAYING || state == STATE_PREPARING) {
            invalidateUtterance();
            if (engine != null) engine.stop();
            state = STATE_PAUSED;      // 让下面的 play() 走 resume 分支，不重复 startService
        }
        play(from);
    }

    public void resume() {
        if (state != STATE_PAUSED) return;
        if (TextUtils.isEmpty(fullText)) {
            emitError("正文还没有加载完成，请稍候再试");
            return;
        }
        lastError = null;
        state = STATE_PREPARING;
        notifyChanged();
        startService();
        requestFocus();
        ensureEngineAndSpeak();
    }

    public void toggle() {
        if (state == STATE_PLAYING || state == STATE_PREPARING) {
            pause();
        } else if (state == STATE_PAUSED) {
            resume();
        } else {
            play(-1);
        }
    }

    /** 下一句。暂停态只移动位置、不自动开念（与主流播放器一致）。 */
    public void next() {
        if (TextUtils.isEmpty(fullText)) return;
        long target = (curEnd > curStart) ? curEnd : cursor;
        moveTo(target);
    }

    /** 上一句。 */
    public void prev() {
        if (TextUtils.isEmpty(fullText)) return;
        int[] r = SentenceSplitter.prev(fullText, (int) Math.max(0L, curStart));
        moveTo(r == null ? 0L : r[0]);
    }

    /**
     * 改语速。系统 TTS 不支持句中变速，正在播时从**当前句开头**重念 ——
     * 与「暂停/继续」同一个代价，用户可预期。
     */
    /**
     * 切换语速。
     *
     * <p>★<b>不能只调 {@code tts.setSpeechRate()} 热更新</b>：各厂商引擎对这个 API 的处理并不一致
     * ——有的只在构造/初始化时读一次，有的对已入队的句子无效，结果就是「点了 2.0x 听起来还是 1.0x」。
     * 唯一稳定的做法是**重建引擎**：shutdown 当前实例 → 新建 → 就绪后从当前句句首重念。
     * 代价是约 1 秒的停顿，但至少是「一定生效」的。
     *
     * <p>不重建的情形有两个：同一档重复点（无意义）、当前没在播（只同步字段，下次开口自然生效）。
     */
    public void setRate(float r) {
        float v = Math.max(0.5f, Math.min(3.0f, r));
        if (Math.abs(v - rate) < 0.001f) return;   // 同一档，别白折腾一次引擎
        rate = v;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        sp.edit().putFloat(KEY_RATE, v).apply();

        if (state == STATE_PLAYING || state == STATE_PREPARING) {
            invalidateUtterance();
            cursor = curStart;                     // 从当前句开头重念（系统 TTS 不支持句中改速）
            if (engine != null) {
                engine.shutdown();
                engine = null;
            }
            state = STATE_PREPARING;
            notifyChanged();
            ensureEngineAndSpeak();                // 就绪后会自动 speakAtCursor()
            return;
        }
        if (engine != null) engine.setRate(v);     // 未在播：只同步，下次开口生效
        notifyChanged();
    }

    /** 结束听书：停念、释放引擎、撤通知与前台服务、释放全文。 */
    public void stopAll() {
        boolean wasActive = state != STATE_IDLE;
        invalidateUtterance();
        if (engine != null) {
            engine.shutdown();
            engine = null;
        }
        if (state != STATE_IDLE) {
            state = STATE_IDLE;
            savePos(cursor);
        }
        abandonFocus();
        resumeOnFocusGain = false;
        fullText = null;
        totalChars = 0L;
        lastSentenceText = "";
        EbookTtsService.stop(app);
        if (wasActive) notifyChanged();
    }

    // ===================== 内部：状态迁移 =====================

    private void pauseInternal(boolean fromFocusLoss) {
        if (state != STATE_PLAYING && state != STATE_PREPARING) return;
        invalidateUtterance();
        if (engine != null) engine.stop();
        state = STATE_PAUSED;
        cursor = curStart;      // 暂停 = 回到本句开头，继续时整句重念
        savePos(cursor);
        if (!fromFocusLoss) abandonFocus();
        notifyChanged();
    }

    private void moveTo(long offset) {
        invalidateUtterance();
        if (engine != null) engine.stop();
        cursor = clamp(offset);
        curStart = cursor;
        curEnd = cursor;
        savePos(cursor);

        if (state == STATE_PLAYING || state == STATE_PREPARING) {
            if (engine != null && engine.isReady()) {
                state = STATE_PLAYING;
                notifyChanged();
                speakAtCursor();
            } else {
                state = STATE_PREPARING;
                notifyChanged();
                ensureEngineAndSpeak();
            }
        } else {
            notifyChanged();
        }
    }

    private void ensureEngineAndSpeak() {
        if (engine == null) {
            engine = new TtsEngine(app);
            engine.setRate(rate);
            engine.setVoicePreset(voicePreset);
            engine.setListener(engineListener);
        }
        // 已就绪时会同步回调 handleEngineReady，未就绪则等 onInit
        engine.ensureInit();
        // ★看门狗：个别 ROM 的语音引擎永远不回 onInit，不能让界面卡在「正在准备语音…」
        // ★这里只兜「整体卡死」。单个引擎的超时由 TtsEngine 自己按 4s 逐个切换，
        // 候选有多个时总耗时会超过 8s，所以这里的预算必须放宽，否则会抢在引擎切换前误报。
        final int token = ++prepToken;
        main.postDelayed(() -> {
            if (token != prepToken || state != STATE_PREPARING) return;
            if (engine != null) {
                engine.shutdown();
                engine = null;
            }
            state = STATE_IDLE;
            abandonFocus();
            EbookTtsService.stop(app);
            notifyChanged();
            emitError("语音引擎无响应，请检查系统「文字转语音」设置");
        }, 20000L);
    }

    private void handleEngineReady(boolean ok, String message) {
        if (!ok) {
            if (engine != null) {
                engine.shutdown();
                engine = null;
            }
            state = STATE_IDLE;
            abandonFocus();
            EbookTtsService.stop(app);
            notifyChanged();
            emitError(message == null ? "语音引擎不可用" : message);
            return;
        }
        // 用户可能在引擎初始化期间就暂停/结束了：状态已经不是 PREPARING 就什么都别做
        if (state != STATE_PREPARING) return;
        lastError = null;
        state = STATE_PLAYING;
        notifyChanged();
        speakAtCursor();
    }

    /** 从 cursor 起找下一句可念的文本并开口；找不到（或已到文末）就收尾。 */
    private void speakAtCursor() {
        if (TextUtils.isEmpty(fullText)) {
            finishPlayback();
            return;
        }
        String say = null;
        int guard = 0;
        while (guard++ < 500) {
            int[] r = SentenceSplitter.next(fullText, (int) Math.min(cursor, (long) fullText.length()));
            if (r == null) break;
            cursor = r[0];
            String cleaned = SentenceSplitter.clean(fullText.substring(r[0], r[1]));
            if (cleaned.length() > 0) {
                curStart = r[0];
                curEnd = r[1];
                say = cleaned;
                break;
            }
            // 纯标点/纯空白碎片：跳过，游标前移，继续找
            cursor = r[1];
        }
        if (say == null) {
            finishPlayback();
            return;
        }

        String id = "s" + (++seq);
        lastUtterId = id;
        lastSentenceText = say;
        notifySentence();
        if (engine == null || !engine.speak(say, id)) {
            Log.e(TAG, "听书接口返回失败，按暂停处理");
            pauseInternal(false);
            emitError("听书失败，请检查系统语音引擎");
        }
    }

    private void handleUtteranceDone(String id) {
        if (id == null || !id.equals(lastUtterId)) return;   // 被掐掉的旧回调
        if (state != STATE_PLAYING) return;
        cursor = curEnd;
        speakAtCursor();
    }

    private void handleUtteranceError(int code) {
        Log.e(TAG, "听书出错 code=" + code);
        pauseInternal(false);
        emitError("听书出错（" + code + "），已暂停");
    }

    private void finishPlayback() {
        cursor = totalChars;
        savePos(cursor);
        invalidateUtterance();
        if (engine != null) {
            engine.shutdown();
            engine = null;
        }
        state = STATE_IDLE;
        abandonFocus();
        EbookTtsService.stop(app);
        notifyChanged();
        emitFinished();
    }

    /** 让所有在途的 onDone/onError 失效（暂停、跳句、换语速、结束都必须先调）。 */
    private void invalidateUtterance() {
        seq++;
        lastUtterId = null;
    }

    private long clamp(long off) {
        if (off < 0L) return 0L;
        if (fullText != null && off > fullText.length()) return fullText.length();
        return off;
    }

    // ===================== 内部：存档 =====================

    private void savePos(long off) {
        if (TextUtils.isEmpty(bookPath)) return;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        sp.edit().putLong(KEY_POS_PREFIX + Integer.toHexString(bookPath.hashCode()), off).apply();
    }

    private long loadPos(String path) {
        if (TextUtils.isEmpty(path)) return 0L;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        long v = sp.getLong(KEY_POS_PREFIX + Integer.toHexString(path.hashCode()), 0L);
        return v < 0L ? 0L : v;
    }

    // ===================== 内部：音频焦点 =====================

    private void requestFocus() {
        if (audioManager == null) {
            audioManager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        }
        if (audioManager == null || focusHeld) return;
        int r;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                    focusRequest = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(attrs)
                            .setAcceptsDelayedFocusGain(false)
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                r = audioManager.requestAudioFocus((android.media.AudioFocusRequest) focusRequest);
            } else {
                r = audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception e) {
            Log.e(TAG, "申请音频焦点失败", e);
            return;
        }
        focusHeld = (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        if (!focusHeld) {
            // 拿不到焦点也照念：部分 ROM 常误报失败，没必要因此让功能不可用
            Log.w(TAG, "音频焦点被拒绝，仍继续听书");
        }
    }

    private void abandonFocus() {
        if (audioManager == null || !focusHeld) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null) {
                audioManager.abandonAudioFocusRequest((android.media.AudioFocusRequest) focusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception e) {
            Log.e(TAG, "释放音频焦点失败", e);
        }
        focusHeld = false;
    }

    /** ★回调在 Binder/系统线程上，统一切回主线程再改状态。 */
    private final AudioManager.OnAudioFocusChangeListener focusListener = change ->
            main.post(() -> handleFocusChange(change));

    private void handleFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocusGain = false;
            pauseInternal(true);
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            resumeOnFocusGain = (state == STATE_PLAYING || state == STATE_PREPARING);
            pauseInternal(true);
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            focusHeld = true;
            if (resumeOnFocusGain) {
                resumeOnFocusGain = false;
                resume();
            }
        }
    }

    // ===================== 内部：通知 =====================

    private void startService() {
        try {
            EbookTtsService.start(app);
        } catch (Exception e) {
            Log.e(TAG, "启动听书服务失败", e);
        }
    }

    private void notifyChanged() {
        for (Callback c : new ArrayList<>(callbacks)) {
            try {
                c.onTtsChanged();
            } catch (Exception e) {
                Log.e(TAG, "听书状态回调异常", e);
            }
        }
    }

    private void notifySentence() {
        for (Callback c : new ArrayList<>(callbacks)) {
            try {
                c.onTtsSentence(curStart, curEnd, lastSentenceText);
            } catch (Exception e) {
                Log.e(TAG, "听书句子回调异常", e);
            }
        }
    }

    private void emitError(String message) {
        lastError = message;
        for (Callback c : new ArrayList<>(callbacks)) {
            try {
                c.onTtsError(message);
            } catch (Exception e) {
                Log.e(TAG, "听书错误回调异常", e);
            }
        }
    }

    private void emitFinished() {
        for (Callback c : new ArrayList<>(callbacks)) {
            try {
                c.onTtsFinished();
            } catch (Exception e) {
                Log.e(TAG, "听书完成回调异常", e);
            }
        }
    }
}
