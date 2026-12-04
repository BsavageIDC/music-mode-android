package io.github.bsavageidc.musicmode;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONObject;

/** Plays the phone's own music files and keeps playing in the background, with lock-screen controls. */
public class LocalPlayerService extends Service {
    static final String ACTION_QUEUE = "queue", ACTION_TOGGLE = "toggle", ACTION_NEXT = "next", ACTION_PREV = "prev", ACTION_STOP = "stop";
    static final String CHANNEL = "playback";
    static LocalPlayerService instance;
    static JSONArray pendingQueue;
    static int pendingIndex;

    JSONArray queue = new JSONArray();
    int index = -1;
    MediaPlayer player;
    MediaSession session;
    AudioManager audio;
    AudioFocusRequest focus;
    Bitmap art;
    boolean prepared;
    int fails;

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        session = new MediaSession(this, "MusicModeLocal");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onStop() { stopAll(); }
            @Override public void onSeekTo(long pos) { if (player != null && prepared) { player.seekTo((int) pos); updateState(); } }
        });
        session.setActive(true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Music playing", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
                }).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        // a foreground service must show its notification right away
        startForegroundNow();
        if (ACTION_QUEUE.equals(a) && pendingQueue != null) {
            queue = pendingQueue;
            index = pendingIndex;
            pendingQueue = null;
            open();
        } else if (ACTION_TOGGLE.equals(a)) {
            if (player != null && player.isPlaying()) pause(); else play();
        } else if (ACTION_NEXT.equals(a)) step(1);
        else if (ACTION_PREV.equals(a)) prev();
        else if (ACTION_STOP.equals(a)) stopAll();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    boolean hasTrack() { return index >= 0 && index < queue.length(); }

    MediaController controller() { return session.getController(); }

    JSONObject song() { return queue.optJSONObject(index); }

    void open() {
        if (!hasTrack()) { stopAll(); return; }
        releasePlayer();
        JSONObject s = song();
        prepared = false;
        art = loadArt(Uri.parse(s.optString("uri")));
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        try {
            player.setDataSource(this, Uri.parse(s.optString("uri")));
        } catch (Exception e) {
            Log.w("MusicMode", "open song", e);
            skipBroken();
            return;
        }
        player.setOnPreparedListener(mp -> { prepared = true; fails = 0; play(); });
        player.setOnCompletionListener(mp -> step(1));
        player.setOnErrorListener((mp, what, extra) -> { skipBroken(); return true; });
        player.prepareAsync();
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.optString("title"))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s.optString("artist"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, s.optLong("length") * 1000)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .build());
        updateState();
    }

    void skipBroken() {
        if (++fails >= 5) { stopAll(); return; }
        step(1);
    }

    Bitmap loadArt(Uri uri) {
        try {
            if (Build.VERSION.SDK_INT >= 29) return getContentResolver().loadThumbnail(uri, new Size(512, 512), null);
        } catch (Exception ignored) { }
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            byte[] b = r.getEmbeddedPicture();
            return b == null ? null : BitmapFactory.decodeByteArray(b, 0, b.length);
        } catch (Exception e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    void play() {
        if (player == null) { if (hasTrack()) open(); return; }
        if (!prepared) return;
        audio.requestAudioFocus(focus);
        player.start();
        updateState();
    }

    void pause() {
        if (player != null && prepared && player.isPlaying()) player.pause();
        updateState();
    }

    void pauseIfPlaying() { if (player != null && prepared && player.isPlaying()) pause(); }

    void step(int d) {
        int n = index + d;
        if (n >= queue.length() || n < 0) {
            if (n < 0) { if (player != null && prepared) player.seekTo(0); return; }
            stopAll();
            return;
        }
        index = n;
        open();
    }

    void prev() {
        if (player != null && prepared && player.getCurrentPosition() > 3000) { player.seekTo(0); updateState(); }
        else step(-1);
    }

    void stopAll() {
        releasePlayer();
        index = -1;
        session.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0).build());
        audio.abandonAudioFocusRequest(focus);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        prepared = false;
    }

    void updateState() {
        boolean playing = player != null && prepared && player.isPlaying();
        long pos = player != null && prepared ? player.getCurrentPosition() : 0;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, playing ? 1f : 0f)
                .build());
        getSystemService(NotificationManager.class).notify(1, buildNotification(playing));
    }

    PendingIntent action(String a, int code) {
        Intent i = new Intent(this, LocalPlayerService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    Notification buildNotification(boolean playing) {
        JSONObject s = song();
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(s == null ? "Music Mode" : s.optString("title"))
                .setContentText(s == null ? "" : s.optString("artist"))
                .setLargeIcon(art)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setDeleteIntent(action(ACTION_STOP, 4))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_prev), "Previous", action(ACTION_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? R.drawable.ic_pause : R.drawable.ic_play),
                        playing ? "Pause" : "Play", action(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_next), "Next", action(ACTION_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    void startForegroundNow() {
        Notification n = buildNotification(player != null && prepared && player.isPlaying());
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, n);
    }

    @Override public void onDestroy() {
        releasePlayer();
        session.release();
        instance = null;
        super.onDestroy();
    }
}
