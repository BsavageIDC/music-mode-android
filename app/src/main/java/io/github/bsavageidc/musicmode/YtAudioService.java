package io.github.bsavageidc.musicmode;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Keeps YouTube and YouTube Music playing while the phone is locked or Music Mode is in the background:
 * a foreground service (so Android doesn't stop the app), wake locks while a video plays, and
 * lock-screen / notification controls that drive the player inside Music Mode.
 */
public class YtAudioService extends Service {
    static final String ACTION_UPDATE = "update", ACTION_TOGGLE = "yt-toggle", ACTION_NEXT = "yt-next", ACTION_PREV = "yt-prev", ACTION_STOP = "yt-stop";
    static final int NOTE_ID = 2;

    /** What MainActivity's YouTube player is doing right now. */
    static String title = "", artist = "", thumb = "";
    static boolean playing;
    static long posMs, lenMs;
    /** Sends "play", "pause", "next", "prev" or "stop" to the YouTube player. Set by MainActivity. */
    static Commander commander;
    static YtAudioService instance;

    interface Commander { void command(String cmd); }

    MediaSession session;
    PowerManager.WakeLock cpu;
    WifiManager.WifiLock wifi;
    Bitmap art;
    String artFor = "";

    /** Called by MainActivity whenever the YouTube player reports its state. Starts the service when something plays. */
    static void report(Context c, String t, String a, String img, boolean p, long pos, long len) {
        boolean changed = p != playing || !t.equals(title) || !a.equals(artist) || !img.equals(thumb);
        title = t; artist = a; thumb = img; playing = p; posMs = pos; lenMs = len;
        if (instance != null) { if (changed) instance.refresh(); else instance.updateState(); return; }
        if (p) {
            Intent i = new Intent(c, YtAudioService.class).setAction(ACTION_UPDATE);
            // Android 12+ refuses to start this from the background; the next report from the foreground starts it
            try { c.startForegroundService(i); } catch (Exception ignored) { }
        }
    }

    /** The YouTube player was closed. */
    static void stop() {
        playing = false; title = ""; artist = ""; thumb = "";
        if (instance != null) instance.shutdown();
    }

    MediaController controller() { return session.getController(); }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        session = new MediaSession(this, "MusicModeYouTube");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { send("play"); }
            @Override public void onPause() { send("pause"); }
            @Override public void onSkipToNext() { send("next"); }
            @Override public void onSkipToPrevious() { send("prev"); }
            @Override public void onStop() { send("pause"); }
            @Override public void onSeekTo(long pos) { send("seek:" + pos); }
        });
        session.setActive(true);
        NotificationChannel ch = new NotificationChannel(LocalPlayerService.CHANNEL, "Music playing", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MusicMode:youtube");
        cpu.setReferenceCounted(false);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifi = wm.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_HIGH_PERF : WifiManager.WIFI_MODE_FULL, "MusicMode:youtube");
        wifi.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        startForegroundNow();
        if (ACTION_TOGGLE.equals(a)) send(playing ? "pause" : "play");
        else if (ACTION_NEXT.equals(a)) send("next");
        else if (ACTION_PREV.equals(a)) send("prev");
        else if (ACTION_STOP.equals(a)) { send("pause"); shutdown(); return START_NOT_STICKY; }
        refresh();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    void send(String cmd) {
        if (commander != null) commander.command(cmd);
    }

    /** New song or play/pause: metadata, cover, notification, wake locks. */
    void refresh() {
        final String want = thumb;
        if (!want.equals(artFor)) {
            artFor = want;
            art = null;
            if (!want.isEmpty()) {
                new Thread(() -> {
                    Bitmap b = download(want);
                    if (b != null && want.equals(artFor)) {
                        art = b;
                        new android.os.Handler(getMainLooper()).post(this::refresh);
                    }
                }).start();
            }
        }
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title.isEmpty() ? "YouTube" : title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, lenMs)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .build());
        updateState();
        if (playing) {
            if (!cpu.isHeld()) cpu.acquire(4 * 60 * 60 * 1000L);   // let go after 4 hours no matter what
            if (!wifi.isHeld()) wifi.acquire();
        } else {
            if (cpu.isHeld()) cpu.release();
            if (wifi.isHeld()) wifi.release();
        }
    }

    void updateState() {
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, posMs, playing ? 1f : 0f)
                .build());
        getSystemService(NotificationManager.class).notify(NOTE_ID, buildNotification());
    }

    static Bitmap download(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            try (InputStream in = c.getInputStream()) { return BitmapFactory.decodeStream(in); }
        } catch (Exception e) {
            return null;
        }
    }

    PendingIntent action(String a, int code) {
        Intent i = new Intent(this, YtAudioService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new Notification.Builder(this, LocalPlayerService.CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(title.isEmpty() ? "YouTube" : title)
                .setContentText(artist.isEmpty() ? "YouTube // Music Mode" : artist)
                .setLargeIcon(art)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 10, open, PendingIntent.FLAG_IMMUTABLE))
                .setDeleteIntent(action(ACTION_STOP, 14))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_prev), "Previous", action(ACTION_PREV, 11)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? R.drawable.ic_pause : R.drawable.ic_play),
                        playing ? "Pause" : "Play", action(ACTION_TOGGLE, 12)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_next), "Next", action(ACTION_NEXT, 13)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    void startForegroundNow() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NOTE_ID, n);
    }

    void shutdown() {
        if (cpu.isHeld()) cpu.release();
        if (wifi.isHeld()) wifi.release();
        session.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0).build());
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (cpu.isHeld()) cpu.release();
        if (wifi.isHeld()) wifi.release();
        session.release();
        instance = null;
        super.onDestroy();
    }
}
