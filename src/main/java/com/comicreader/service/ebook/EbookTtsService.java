package com.comicreader.service.ebook;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.comicreader.R;
import com.comicreader.activities.ebook.EbookReaderActivity;
import com.comicreader.utils.ebook.tts.TtsSession;

/**
 * 听书的前台服务：**不放音频、不持引擎**，只做两件事 ——
 * ① 把进程抬成前台，锁屏/切后台时不被系统顺手杀掉；
 * ② 提供通知栏与锁屏（MediaSession）的播放/暂停/上一句/下一句。
 *
 * <p>听书状态全部在 {@link TtsSession}（进程内单例），所以 Activity 销毁后服务继续念，
 * 重新进阅读页再挂上回调即可接回现场 —— 这是「前后台都能听书」的关键。
 */
public class EbookTtsService extends Service {

    private static final String TAG = "EbookTts";
    private static final String CHANNEL_ID = "ebook_tts";
    private static final int NOTIF_ID = 0x7A11;

    public static final String ACTION_TOGGLE = "com.comicreader.tts.TOGGLE";
    public static final String ACTION_PREV = "com.comicreader.tts.PREV";
    public static final String ACTION_NEXT = "com.comicreader.tts.NEXT";
    public static final String ACTION_STOP = "com.comicreader.tts.STOP";
    private static final String ACTION_START = "com.comicreader.tts.START";

    private MediaSession mediaSession;

    private final TtsSession.Callback sessionCallback = new TtsSession.Callback() {
        @Override
        public void onTtsChanged() {
            refreshNotification();
        }

        @Override
        public void onTtsSentence(long start, long end, String text) {
            // 每句都刷通知太吵（几秒一次），这里只跟状态；句子预览在面板里看
        }

        @Override
        public void onTtsError(String message) {
            refreshNotification();
        }

        @Override
        public void onTtsFinished() {
            refreshNotification();
        }
    };

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, EbookTtsService.class);
        i.setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Exception e) {
            Log.e(TAG, "启动听书服务失败", e);
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, EbookTtsService.class));
        } catch (Exception e) {
            Log.e(TAG, "停止听书服务失败", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        setupMediaSession();
        TtsSession.get(this).addCallback(sessionCallback);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // ★startForegroundService 之后必须 5 秒内 startForeground，先抬前台再处理动作
        pushForeground();

        String action = intent == null ? null : intent.getAction();
        if (action != null) {
            TtsSession s = TtsSession.get(this);
            switch (action) {
                case ACTION_TOGGLE:
                    s.toggle();
                    break;
                case ACTION_PREV:
                    s.prev();
                    break;
                case ACTION_NEXT:
                    s.next();
                    break;
                case ACTION_STOP:
                    s.stopAll();
                    stopSelf();
                    break;
                default:
                    break;
            }
        }

        refreshNotification();
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 用户从最近任务里划掉 App：听书一并结束，避免「划掉了还在念」
        TtsSession.get(this).stopAll();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        TtsSession.get(this).removeCallback(sessionCallback);
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (Exception e) {
                Log.e(TAG, "释放 MediaSession 失败", e);
            }
            mediaSession = null;
        }
        // ★必须显式撤通知：只 stopSelf 的话，部分 ROM 会把「已结束」的通知留在通知栏里
        try {
            stopForeground(true);
        } catch (Exception e) {
            Log.e(TAG, "撤销听书通知失败", e);
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void pushForeground() {
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Exception e) {
            Log.e(TAG, "进入前台失败", e);
        }
    }

    private void refreshNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            nm.notify(NOTIF_ID, buildNotification());
        } catch (Exception e) {
            Log.e(TAG, "刷新听书通知失败", e);
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "听书",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("电子书听书的后台播放控制");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private void setupMediaSession() {
        try {
            mediaSession = new MediaSession(this, "EbookTts");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    TtsSession.get(EbookTtsService.this).resume();
                }

                @Override
                public void onPause() {
                    TtsSession.get(EbookTtsService.this).pause();
                }

                @Override
                public void onSkipToNext() {
                    TtsSession.get(EbookTtsService.this).next();
                }

                @Override
                public void onSkipToPrevious() {
                    TtsSession.get(EbookTtsService.this).prev();
                }

                @Override
                public void onStop() {
                    TtsSession.get(EbookTtsService.this).stopAll();
                    stopSelf();
                }
            });
            mediaSession.setActive(true);
        } catch (Exception e) {
            Log.e(TAG, "创建 MediaSession 失败", e);
            mediaSession = null;
        }
    }

    private void updatePlaybackState(boolean playing) {
        if (mediaSession == null) return;
        try {
            PlaybackState.Builder b = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f);
            mediaSession.setPlaybackState(b.build());
        } catch (Exception e) {
            Log.e(TAG, "更新播放状态失败", e);
        }
    }

    private Notification buildNotification() {
        TtsSession s = TtsSession.get(this);
        boolean playing = s.isActive();
        updatePlaybackState(playing);

        String title = s.getBookTitle();
        if (TextUtils.isEmpty(title)) title = "听书";
        int pct = s.getPercent();
        String stateText;
        if (s.getState() == TtsSession.STATE_PREPARING) {
            stateText = "正在准备语音…";
        } else if (playing) {
            stateText = "正在听书 · " + pct + "%";
        } else if (s.getState() == TtsSession.STATE_PAUSED) {
            stateText = "已暂停 · " + pct + "%";
        } else {
            stateText = "已结束";
        }

        PendingIntent content = buildContentIntent(s.getBookPath());
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;

        PendingIntent togglePi = PendingIntent.getService(this, 1,
                new Intent(this, EbookTtsService.class).setAction(ACTION_TOGGLE), piFlags);
        PendingIntent prevPi = PendingIntent.getService(this, 2,
                new Intent(this, EbookTtsService.class).setAction(ACTION_PREV), piFlags);
        PendingIntent nextPi = PendingIntent.getService(this, 3,
                new Intent(this, EbookTtsService.class).setAction(ACTION_NEXT), piFlags);
        PendingIntent stopPi = PendingIntent.getService(this, 4,
                new Intent(this, EbookTtsService.class).setAction(ACTION_STOP), piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ebook_ic_tts)
                .setContentTitle(title)
                .setContentText(stateText)
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT);
        String sentence = s.getSentenceText();
        if (!TextUtils.isEmpty(sentence)) {
            b.setSubText(sentence.length() > 40 ? sentence.substring(0, 40) + "…" : sentence);
        }
        if (content != null) b.setContentIntent(content);

        // 用已废弃的 int 图标重载：minSdk 21 上没有 Icon 对象，且 MediaStyle 只看动作本身
        b.addAction(R.drawable.ebook_ic_chapter_prev, "上一句", prevPi);
        b.addAction(playing ? R.drawable.ebook_ic_pause : R.drawable.ebook_ic_play,
                playing ? "暂停" : "播放", togglePi);
        b.addAction(R.drawable.ebook_ic_chapter_next, "下一句", nextPi);
        b.addAction(R.drawable.ic_close, "结束", stopPi);

        if (Build.VERSION.SDK_INT >= 21) {
            Notification.MediaStyle style = new Notification.MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2);
            if (mediaSession != null) {
                style.setMediaSession(mediaSession.getSessionToken());
            }
            b.setStyle(style);
        }
        return b.build();
    }

    private PendingIntent buildContentIntent(String bookPath) {
        if (TextUtils.isEmpty(bookPath)) return null;
        Intent i = new Intent(this, EbookReaderActivity.class);
        i.putExtra(EbookReaderActivity.EXTRA_PATH, bookPath);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 9, i, flags);
    }
}
