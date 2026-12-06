package io.github.bsavageidc.musicmode;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** The music screen: a full-screen web page (assets/ui) plus a native YouTube player on top when needed. */
public class MainActivity extends Activity {
    static final String TAG = "MusicMode";
    // the screen is served from this made-up https address so it behaves like a normal secure web page
    static final String APP_HOST = "appassets.androidplatform.net";
    static final String APP_URL = "https://" + APP_HOST + "/ui/index.html";
    static final Pattern AD_HOSTS = Pattern.compile("(doubleclick\\.net/|googlesyndication\\.com/|googleadservices\\.com/|"
            + "youtube\\.com/pagead/|youtube\\.com/api/stats/ads|youtube\\.com/get_midroll_info)");

    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService pool = Executors.newFixedThreadPool(3);
    FrameLayout root;
    WebView web;
    LinearLayout ytBox;
    WebView yt;
    TextView ytTitle;
    String ytUa;
    View fullView;
    WebChromeClient.CustomViewCallback fullCallback;
    AudioManager audio;
    SharedPreferences prefs;
    boolean visible;
    String lastArtKey = "";
    String lastArt = "";
    String pendingCallback;

    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            pushNow();
            ui.postDelayed(this, 1000);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        prefs = getSharedPreferences("musicmode", MODE_PRIVATE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#050508"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#050508"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "MM");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (APP_HOST.equals(u.getHost())) return asset(u.getPath());
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (APP_HOST.equals(u.getHost())) return false;
                openExternal(u.toString());
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        buildYtPlayer();
        setContentView(root);
        goFullScreen();
        web.loadUrl(APP_URL);
        handleIntent(getIntent());
    }

    WebResourceResponse asset(String path) {
        if (path == null || path.contains("..")) return null;
        String p = path.startsWith("/") ? path.substring(1) : path;
        String mime = p.endsWith(".html") ? "text/html" : p.endsWith(".css") ? "text/css" : p.endsWith(".js") ? "application/javascript"
                : p.endsWith(".jpg") ? "image/jpeg" : p.endsWith(".png") ? "image/png" : p.endsWith(".svg") ? "image/svg+xml" : "application/octet-stream";
        try {
            return new WebResourceResponse(mime, "utf-8", getAssets().open(p));
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }
    }

    void goFullScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goFullScreen();
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        // coming back from Android's "display over other apps" screen: start the floating button if it was allowed
        if (prefs.getBoolean("floating", false) && !Settings.canDrawOverlays(this)) prefs.edit().putBoolean("floating", false).apply();
        FloatingButtonService.hidden = true;
        FloatingButtonService.apply(this);
        FloatingButtonService.setHidden(this, true);
        emit("perms", permsJson());
        ui.removeCallbacks(tick);
        ui.post(tick);
        emit("resume", new JSONObject());
    }

    @Override protected void onPause() {
        super.onPause();
        visible = false;
        FloatingButtonService.setHidden(this, false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    void handleIntent(Intent i) {
        Uri d = i == null ? null : i.getData();
        if (d != null && "musicmode".equals(d.getScheme())) {
            JSONObject o = new JSONObject();
            try {
                o.put("code", d.getQueryParameter("code"));
                o.put("state", d.getQueryParameter("state"));
                o.put("error", d.getQueryParameter("error"));
            } catch (JSONException ignored) { }
            pendingCallback = o.toString();
            emit("spotifyCode", o);
        }
    }

    @Override public void onBackPressed() {
        if (fullView != null) { hideFull(); return; }
        if (ytBox.getVisibility() == View.VISIBLE) {
            if (yt.canGoBack()) yt.goBack(); else closeYt();
            return;
        }
        moveTaskToBack(true);  // like Esc on the PC: back to whatever you were doing, music keeps playing
    }

    @Override protected void onDestroy() {
        pool.shutdownNow();
        YtAudioService.commander = null;
        YtAudioService.stop();
        if (yt != null) yt.destroy();
        web.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ talking to the page
    void emit(String type, Object data) {
        final String js = "window.mmEvent && window.mmEvent(" + JSONObject.quote(type) + "," + data + ")";
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    // ------------------------------------------------------------------ now playing (any app, through its media session)
    boolean listenerAllowed() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    MediaController bestController() {
        if (!listenerAllowed()) return null;
        try {
            MediaSessionManager m = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            List<MediaController> list = m.getActiveSessions(new ComponentName(this, NowPlayingService.class));
            MediaController first = null;
            for (MediaController c : list) {
                MediaMetadata md = c.getMetadata();
                if (md == null || md.getString(MediaMetadata.METADATA_KEY_TITLE) == null) continue;
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) return c;
                if (first == null) first = c;
            }
            return first;
        } catch (SecurityException e) {
            return null;
        }
    }

    /** What the now-playing card shows and its buttons control: Music Mode's YouTube player while it plays, else any app, else the LOCAL player. */
    MediaController currentController() {
        YtAudioService y = YtAudioService.instance;
        if (y != null && YtAudioService.playing) return y.controller();
        MediaController c = bestController();
        if (c != null && !isYt(c)) {
            PlaybackState st = c.getPlaybackState();
            if (st != null && st.getState() == PlaybackState.STATE_PLAYING) return c;
        }
        LocalPlayerService l = LocalPlayerService.instance;
        if (l != null && l.hasTrack()) {
            PlaybackState st = l.controller().getPlaybackState();
            if (st != null && st.getState() == PlaybackState.STATE_PLAYING) return l.controller();
        }
        if (y != null && ytBox.getVisibility() == View.VISIBLE) return y.controller();
        if (c != null) return c;
        return l != null && l.hasTrack() ? l.controller() : null;
    }

    boolean isYt(MediaController c) {
        YtAudioService y = YtAudioService.instance;
        return y != null && c.getSessionToken().equals(y.controller().getSessionToken());
    }

    void pushNow() {
        JSONObject o = new JSONObject();
        try {
            MediaController c = currentController();
            if (c != null) {
                MediaMetadata md = c.getMetadata();
                PlaybackState st = c.getPlaybackState();
                String pkg = c.getPackageName();
                String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (artist == null) artist = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                long len = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                long pos = 0;
                boolean playing = false;
                if (st != null) {
                    playing = st.getState() == PlaybackState.STATE_PLAYING;
                    pos = st.getPosition();
                    if (playing && st.getLastPositionUpdateTime() > 0) {
                        pos += (long) ((android.os.SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
                    }
                }
                String key = pkg + "|" + title + "|" + artist;
                if (!key.equals(lastArtKey)) {
                    lastArtKey = key;
                    Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                    if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                    lastArt = b == null ? "" : dataUri(b, 360);
                }
                o.put("title", title);
                o.put("artist", artist == null ? "" : artist);
                o.put("art", lastArt);
                o.put("source", isYt(c) ? (yt != null && isTikTok(yt.getUrl()) ? "TIKTOK" : "YOUTUBE") : source(pkg));
                o.put("app", pkg);
                o.put("playing", playing);
                o.put("pos", Math.max(0, pos) / 1000.0);
                o.put("len", Math.max(0, len) / 1000.0);
            }
            o.put("listener", listenerAllowed());
            o.put("volume", audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (double) Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
            o.put("muted", audio.isStreamMute(AudioManager.STREAM_MUSIC));
        } catch (Exception e) {
            Log.w(TAG, "now playing", e);
        }
        emit("now", o);
    }

    String source(String pkg) {
        if (pkg == null) return "MEDIA";
        if (pkg.equals(getPackageName())) return "LOCAL";
        if (pkg.contains("spotify")) return "SPOTIFY";
        if (pkg.contains("youtube")) return "YOUTUBE";
        return "MEDIA";
    }

    static String dataUri(Bitmap b, int max) {
        try {
            int w = b.getWidth(), h = b.getHeight();
            float k = Math.min(1f, max / (float) Math.max(w, h));
            Bitmap s = k < 1f ? Bitmap.createScaledBitmap(b, Math.max(1, (int) (w * k)), Math.max(1, (int) (h * k)), true) : b;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            s.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    void mediaCommand(String cmd) {
        MediaController c = currentController();
        if (c == null) return;
        MediaController.TransportControls t = c.getTransportControls();
        PlaybackState st = c.getPlaybackState();
        switch (cmd) {
            case "toggle":
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) t.pause(); else t.play();
                break;
            case "next": t.skipToNext(); break;
            case "prev": t.skipToPrevious(); break;
        }
        ui.postDelayed(this::pushNow, 250);
    }

    // ------------------------------------------------------------------ Spotify without leaving Music Mode
    static final String SPOTIFY_PKG = "com.spotify.music";

    /** Starts Spotify in the background (like pressing play on headphones), so it can be played from here. */
    void wakeSpotify() {
        long t = android.os.SystemClock.uptimeMillis();
        for (int a : new int[] { android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP }) {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(SPOTIFY_PKG)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new android.view.KeyEvent(t, t, a, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0));
            sendBroadcast(i);
        }
    }

    /** Spotify's own media session (needs NOW_PLAYING / notification access). */
    MediaController spotifyController() {
        if (!listenerAllowed()) return null;
        try {
            MediaSessionManager m = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            for (MediaController c : m.getActiveSessions(new ComponentName(this, NowPlayingService.class))) {
                if (SPOTIFY_PKG.equals(c.getPackageName())) return c;
            }
        } catch (SecurityException ignored) { }
        return null;
    }

    /** What Spotify is on right now, to tell whether a play request did anything. */
    static String nowId(MediaController c) {
        android.media.MediaMetadata m = c.getMetadata();
        String d = m == null ? "" : String.valueOf(m.getDescription().getMediaId()) + "|" + m.getDescription().getTitle();
        PlaybackState s = c.getPlaybackState();
        return d + "|" + (s == null ? 0 : s.getActiveQueueItemId());
    }

    /** Waits up to 4 s for Spotify to be playing something new (or to start playing at all). */
    static boolean startedNew(MediaController c, String before) throws InterruptedException {
        for (int n = 0; n < 16; n++) {
            Thread.sleep(250);
            PlaybackState s = c.getPlaybackState();
            int st = s == null ? 0 : s.getState();
            boolean going = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING;
            if (going && (n >= 3 || !nowId(c).equals(before))) return true;
        }
        return false;
    }

    /** Plays the song with this Spotify id if it is in Spotify's current queue. */
    static boolean jumpTo(MediaController c, String id) {
        List<android.media.session.MediaSession.QueueItem> q = c.getQueue();
        if (q == null || id.isEmpty()) return false;
        for (android.media.session.MediaSession.QueueItem it : q) {
            String mid = it.getDescription().getMediaId();
            if (mid != null && mid.contains(id)) {
                c.getTransportControls().skipToQueueItem(it.getQueueId());
                c.getTransportControls().play();
                return true;
            }
        }
        return false;
    }

    /**
     * Plays a playlist (or Liked Songs) and optionally one song in it, inside the Spotify app but without opening it.
     * Works offline with downloaded songs. Reports back with a "spPlayed" event: {ok, why}.
     */
    void spotifyPlayHere(String context, String track) {
        pool.execute(() -> {
            JSONObject r = new JSONObject();
            try {
                if (!listenerAllowed()) { r.put("ok", false); r.put("why", "listener"); emit("spPlayed", r); return; }
                MediaController c = spotifyController();
                if (c == null) {
                    wakeSpotify();
                    for (int n = 0; n < 40 && c == null; n++) { Thread.sleep(250); c = spotifyController(); }
                }
                if (c == null) { r.put("ok", false); r.put("why", "nosession"); emit("spPlayed", r); return; }
                String uri = context != null && !context.isEmpty() ? context : track;
                if ("liked".equals(uri)) uri = "spotify:collection:tracks";
                boolean hasTrack = track != null && !track.isEmpty();
                String id = hasTrack ? track.substring(track.lastIndexOf(':') + 1) : "";
                String before = nowId(c);
                // Song already in Spotify's queue: jump to it (Spotify takes this even offline)
                String how = null;
                if (hasTrack && !track.equals(uri) && jumpTo(c, id) && startedNew(c, before)) how = "queue";
                // Spotify doesn't let other apps start a playlist or song (only play/pause/skip and its own queue):
                // anything else is played through the Web API, or Spotify has to be opened
                Log.i(TAG, "spotify play here: " + how);
                if (how == null) { r.put("ok", false); r.put("why", "notqueued"); emit("spPlayed", r); return; }
                r.put("how", how);
                r.put("ok", true);
            } catch (Exception e) {
                Log.w(TAG, "spotify play", e);
                try { r.put("ok", false); r.put("why", String.valueOf(e.getMessage())); } catch (JSONException ignored) { }
            }
            emit("spPlayed", r);
            ui.postDelayed(this::pushNow, 600);
        });
    }

    // ------------------------------------------------------------------ YouTube player (ads blocked)
    static final String AD_SCRIPT = "(function(){if(window.__mmAds)return;window.__mmAds=true;"
            + "var K=['adPlacements','adSlots','playerAds','adBreakHeartbeatParams'];"
            + "function s(o){try{if(o&&typeof o==='object'){for(var i=0;i<K.length;i++){if(K[i] in o)delete o[K[i]];}if(o.playerResponse)s(o.playerResponse);}}catch(e){}return o;}"
            + "var jp=JSON.parse;JSON.parse=function(){return s(jp.apply(this,arguments));};"
            + "var rj=Response.prototype.json;Response.prototype.json=function(){return rj.apply(this,arguments).then(s);};"
            + "var ipr;try{Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return ipr;},set:function(v){ipr=s(v);}});}catch(e){}"
            + "var css='.ytp-ad-overlay-container,.ytp-ad-module,.video-ads,ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,"
            + "ad-slot-renderer,ytm-ad-slot-renderer,ytm-promoted-video-renderer,ytd-ad-slot-renderer,ytmusic-mealbar-promo-renderer,"
            + "ytmusic-statement-banner-renderer,ytm-mealbar-promo-renderer{display:none!important}';var mut=false;"
            + "setInterval(function(){if(!document.getElementById('mm-ads')&&document.documentElement){var st=document.createElement('style');st.id='mm-ads';st.textContent=css;(document.head||document.documentElement).appendChild(st);}"
            + "var sk=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,button[id^=\"skip-button\"]');if(sk)sk.click();"
            + "var p=document.getElementById('movie_player');var v=document.querySelector('video');"
            + "var ad=p&&(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting'));"
            + "if(ad&&v){if(!mut){mut=true;v.muted=true;}v.playbackRate=16;if(isFinite(v.duration)&&v.duration>0)v.currentTime=v.duration;}"
            + "else if(mut&&v){mut=false;v.muted=false;v.playbackRate=1;}},500);})();";

    // Keeps the video playing when the screen turns off or Music Mode goes to the background: the page is told it is
    // still visible. It also reports what is playing (for the lock screen) and takes play/pause/next/prev from it.
    static final String BG_SCRIPT = "(function(){if(window.__mmBg)return;window.__mmBg=true;"
            + "var D=Document.prototype;function f(n,v){try{Object.defineProperty(D,n,{configurable:true,get:function(){return v;}});}catch(e){}}"
            + "f('hidden',false);f('webkitHidden',false);f('visibilityState','visible');f('webkitVisibilityState','visible');"
            + "try{D.hasFocus=function(){return true;};}catch(e){}"
            + "['visibilitychange','webkitvisibilitychange','pagehide','freeze'].forEach(function(n){"
            + "window.addEventListener(n,function(e){e.stopImmediatePropagation();},true);"
            + "document.addEventListener(n,function(e){e.stopImmediatePropagation();},true);});"
            + "window.addEventListener('blur',function(e){if(e.target===window)e.stopImmediatePropagation();},true);"
            + "var H={};var ms=navigator.mediaSession;"
            + "if(ms&&ms.setActionHandler){var sah=ms.setActionHandler.bind(ms);ms.setActionHandler=function(a,h){H[a]=h;try{return sah(a,h);}catch(e){}};}"
            + "function vid(){var vs=document.querySelectorAll('video');for(var i=0;i<vs.length;i++){if(vs[i].currentSrc)return vs[i];}return vs[0];}"
            + "function rep(){try{var v=vid();if(!v||!window.MMYT)return;var m=ms&&ms.metadata;"
            + "var t=(m&&m.title)||document.title.replace(/ - YouTube( Music)?$/,'');var a=(m&&m.artist)||'';var img='';"
            + "if(m&&m.artwork&&m.artwork.length){img=m.artwork[m.artwork.length-1].src;}"
            + "if(!a){var ch=document.querySelector('.slim-owner-channel-name,ytm-slim-owner-renderer .YtmBadgeAndBylineRendererItemByline,.ytm-slim-owner-renderer h3,#owner #channel-name a');if(ch)a=ch.textContent.trim();}"
            + "var id=new URLSearchParams(location.search).get('v')||(location.pathname.split('/shorts/')[1]||'').slice(0,11);"
            + "if(!img&&id)img='https://i.ytimg.com/vi/'+id+'/hqdefault.jpg';"
            + "MMYT.state(JSON.stringify({t:t,a:a,img:img,p:!v.paused&&!v.ended,pos:v.currentTime||0,len:isFinite(v.duration)?v.duration:0}));}catch(e){}}"
            + "var um='';document.addEventListener('playing',function(e){var v=e.target;if(!v||v.tagName!=='VIDEO'||um===v.currentSrc)return;"
            + "var p=document.getElementById('movie_player');if(p&&(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting')))return;"
            + "um=v.currentSrc;if(v.muted){try{if(p&&p.unMute)p.unMute();}catch(x){}v.muted=false;"
            + "var b=document.querySelector('.ytm-muted-autoplay-unmute-button,button.ytp-unmute,ytm-muted-autoplay-endpoint-renderer button');if(b)b.click();}},true);"
            + "['play','playing','pause','ended','loadedmetadata','durationchange','seeked'].forEach(function(n){document.addEventListener(n,rep,true);});"
            + "setInterval(rep,1000);"
            + "window.__mmCmd=function(c){var v=vid();"
            + "if(c==='play'){if(H.play)H.play({action:'play'});else if(v)v.play();}"
            + "else if(c==='pause'){if(H.pause)H.pause({action:'pause'});else if(v)v.pause();}"
            + "else if(c==='next'){if(H.nexttrack)H.nexttrack({action:'nexttrack'});else{var p=document.getElementById('movie_player');"
            + "if(p&&p.nextVideo)p.nextVideo();else{var b=document.querySelector('.next-button,button[aria-label*=Next]');if(b)b.click();}}}"
            + "else if(c==='prev'){if(H.previoustrack)H.previoustrack({action:'previoustrack'});else if(v)v.currentTime=0;}"
            + "else if(c.indexOf('seek:')===0&&v){v.currentTime=parseInt(c.substring(5),10)/1000;}"
            + "setTimeout(rep,300);};})();";

    static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    static boolean isTikTok(String url) {
        if (url == null) return false;
        String h = Uri.parse(url).getHost();
        return h != null && (h.endsWith("tiktok.com") || h.endsWith("tiktokv.com") || h.endsWith("tiktokcdn.com")
                || h.endsWith("tiktokcdn-us.com") || h.endsWith("ttwstatic.com") || h.endsWith("byteoversea.com")
                || h.endsWith("ibytedtos.com") || h.endsWith("ibyteimg.com") || h.endsWith("tiktokw.us"));
    }

    /** The Google, Facebook and Apple pages TikTok's log-in buttons lead to. */
    static boolean isLogin(String h) {
        return h != null && (h.equals("accounts.google.com") || h.endsWith(".facebook.com") || h.equals("facebook.com")
                || h.equals("appleid.apple.com"));
    }

    /** Hides TikTok's "Open app" buttons, which only lead out of Music Mode, and makes its computer feed swipeable. */
    static final String TT_SCRIPT = "(function(){if(window.__mmTt)return;window.__mmTt=true;"
            + "setInterval(function(){var es=document.querySelectorAll('a,button');for(var i=0;i<es.length;i++){"
            + "var t=(es[i].textContent||'').trim().toLowerCase();if(t==='open app'||t==='open tiktok'||t==='get app')es[i].style.display='none';}"
            // the computer site is laid out 500 wide: shrink it to fit the phone's screen
            + "var vp=document.querySelector('meta[name=viewport]');if(vp&&vp.content!=='width=500')vp.setAttribute('content','width=500');},500);"
            // the computer feed moves with its own next/previous buttons, which a swipe up or down now presses
            + "window.__mmTtGo=function(next){var b=document.querySelector(next?'[data-e2e=feed-navigation-next]':'[data-e2e=feed-navigation-prev]');if(b){b.click();return true;}return false;};"
            + "var st=document.createElement('style');st.textContent='[class*=DivColumnListContainer]{touch-action:none}';document.documentElement.appendChild(st);"
            + "var y0=null,x0=0;document.addEventListener('touchstart',function(e){var c=e.target.closest&&e.target.closest('[class*=DivColumnListContainer]');y0=c?e.touches[0].clientY:null;x0=e.touches[0].clientX;},{passive:true});"
            + "document.addEventListener('touchend',function(e){if(y0===null)return;var t=e.changedTouches[0],dy=t.clientY-y0,dx=t.clientX-x0;y0=null;"
            + "if(Math.abs(dy)>50&&Math.abs(dy)>Math.abs(dx))window.__mmTtGo(dy<0);},{passive:true});"
            + "})();";

    void injectYt(WebView v) {
        if (isTikTok(v.getUrl())) v.evaluateJavascript(TT_SCRIPT, null);
        else v.evaluateJavascript(AD_SCRIPT, null);
        v.evaluateJavascript(BG_SCRIPT, null);
    }

    /** "play", "pause", "next", "prev" or "seek:ms" for the YouTube player (from the lock screen or Music Mode's buttons). */
    void ytCommand(String cmd) {
        if (yt == null || ytBox.getVisibility() != View.VISIBLE) return;
        if (isTikTok(yt.getUrl()) && (cmd.equals("next") || cmd.equals("prev"))) {
            // TikTok's computer feed has next/previous buttons; anywhere else a finger swipe is played into the player
            boolean next = cmd.equals("next");
            yt.evaluateJavascript("window.__mmTtGo&&window.__mmTtGo(" + next + ")", r -> { if (!"true".equals(r)) swipeYt(next); });
            return;
        }
        yt.evaluateJavascript("window.__mmCmd&&window.__mmCmd(" + JSONObject.quote(cmd) + ")", null);
    }

    void swipeYt(boolean next) {
        float x = yt.getWidth() / 2f, top = yt.getHeight() * 0.25f, bottom = yt.getHeight() * 0.75f;
        float from = next ? bottom : top, to = next ? top : bottom;
        long t0 = android.os.SystemClock.uptimeMillis();
        int steps = 8;
        yt.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, x, from, 0));
        for (int i = 1; i <= steps; i++) {
            final int n = i;
            ui.postDelayed(() -> {
                float y = from + (to - from) * n / steps;
                long t = android.os.SystemClock.uptimeMillis();
                yt.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t, android.view.MotionEvent.ACTION_MOVE, x, y, 0));
                if (n == steps) yt.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t, android.view.MotionEvent.ACTION_UP, x, to, 0));
            }, i * 16L);
        }
    }

    /** The YouTube page reports what it is playing. */
    class YtBridge {
        @JavascriptInterface public void state(String json) {
            ui.post(() -> {
                if (ytBox.getVisibility() != View.VISIBLE) return;
                try {
                    JSONObject o = new JSONObject(json);
                    YtAudioService.report(MainActivity.this, o.optString("t"), o.optString("a"), o.optString("img"),
                            o.optBoolean("p"), (long) (o.optDouble("pos", 0) * 1000), (long) (o.optDouble("len", 0) * 1000));
                } catch (Exception ignored) { }
            });
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    void buildYtPlayer() {
        ytBox = new LinearLayout(this);
        ytBox.setOrientation(LinearLayout.VERTICAL);
        ytBox.setBackgroundColor(Color.BLACK);
        ytBox.setVisibility(View.GONE);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#050508"));
        int pad = dp(8);
        bar.setPadding(pad, pad, pad, pad);
        bar.addView(barButton("◀ BACK", "#00F0FF", v -> { if (yt.canGoBack()) yt.goBack(); else closeYt(); }));
        TextView t = new TextView(this);
        ytTitle = t;
        t.setText("// YOUTUBE // NO_ADS");
        t.setTextColor(Color.parseColor("#FCEE0A"));
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.setTextSize(12);
        t.setPadding(dp(10), 0, 0, 0);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(barButton("✕ CLOSE", "#FF003C", v -> closeYt()));
        ytBox.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        View line = new View(this);
        line.setBackgroundColor(Color.parseColor("#FCEE0A"));
        ytBox.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));

        yt = new BackgroundWebView(this);
        yt.setBackgroundColor(Color.BLACK);
        WebSettings s = yt.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        ytUa = s.getUserAgentString();
        // TikTok's log-in sets its cookies from several of its own domains
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(yt, true);
        yt.addJavascriptInterface(new YtBridge(), "MMYT");
        // keep the player's process at full priority when Music Mode is in the background or the screen is off
        yt.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        YtAudioService.commander = cmd -> ui.post(() -> ytCommand(cmd));
        yt.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (AD_HOSTS.matcher(r.getUrl().toString()).find()) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String host = r.getUrl().getHost();
                if (isTikTok(v.getUrl()) || isTikTok(r.getUrl().toString()) || (v.getUrl() != null && isLogin(Uri.parse(v.getUrl()).getHost()))) {
                    // "Use TikTok app" on TikTok's log-in page: the TikTok app confirms the log-in, then Music Mode is logged in
                    String sch = r.getUrl().getScheme();
                    String cur = v.getUrl();
                    if (cur != null && cur.contains("/login") && r.hasGesture() && sch != null
                            && (sch.equals("tiktok") || sch.startsWith("snssdk"))) {
                        openExternal(r.getUrl().toString());
                        return true;
                    }
                    // stay in Music Mode: from TikTok only TikTok pages and its log-in pages open; "open the app" links go nowhere
                    return !isTikTok(r.getUrl().toString()) && !isLogin(host);
                }
                if (host != null && (host.endsWith("youtube.com") || host.endsWith("youtu.be") || host.endsWith("google.com")
                        || host.endsWith("gstatic.com") || host.endsWith("googleusercontent.com"))) return false;
                openExternal(r.getUrl().toString());
                return true;
            }
            @Override public void onPageStarted(WebView v, String url, Bitmap fav) { injectYt(v); }
            @Override public void onPageFinished(WebView v, String url) { injectYt(v); }
            @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
                injectYt(v);
                reportYt(url, v.getTitle());
            }
        });
        yt.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView v, String title) { reportYt(v.getUrl(), title); }
            @Override public void onShowCustomView(View view, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view;
                fullCallback = cb;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }
            @Override public void onHideCustomView() { hideFull(); }
        });
        ytBox.addView(yt, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(ytBox, new FrameLayout.LayoutParams(-1, -1));
    }

    /**
     * A WebView that keeps believing its window is on screen. Android reports the window as gone when the screen turns
     * off or Music Mode goes to the background, and the browser engine then pauses the video; this keeps it playing.
     */
    static class BackgroundWebView extends WebView {
        BackgroundWebView(Context c) { super(c); }
        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(View.VISIBLE);
        }
    }

    void hideFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        if (fullCallback != null) fullCallback.onCustomViewHidden();
        fullCallback = null;
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    String lastReported = "";
    void reportYt(String url, String title) {
        if (url == null || title == null || title.isEmpty()) return;
        if (!(url.contains("/watch") || url.contains("/shorts/"))) return;
        String key = url + "|" + title;
        if (key.equals(lastReported)) return;
        lastReported = key;
        JSONObject o = new JSONObject();
        try { o.put("url", url); o.put("title", title); } catch (JSONException ignored) { }
        emit("ytPlayed", o);
    }

    TextView barButton(String text, String color, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.parseColor(color));
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setTextSize(12);
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setStroke(dp(1), Color.parseColor(color));
        g.setColor(Color.parseColor("#22000000"));
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    void openYt(String url) {
        if (LocalPlayerService.instance != null) LocalPlayerService.instance.pauseIfPlaying();
        boolean tt = isTikTok(url);
        ytTitle.setText(tt ? "// TIKTOK // PLAY_HERE" : "// YOUTUBE // NO_ADS");
        // TikTok's computer site: its phone site stops the For You feed after a couple of videos to push the app,
        // and its search just hangs
        boolean desk = tt;
        yt.getSettings().setUserAgentString(desk ? DESKTOP_UA : ytUa);
        yt.getSettings().setUseWideViewPort(desk);
        yt.getSettings().setLoadWithOverviewMode(desk);
        ytBox.setVisibility(View.VISIBLE);
        yt.onResume();
        yt.loadUrl(url);
    }

    void closeYt() {
        hideFull();
        yt.loadUrl("about:blank");
        ytBox.setVisibility(View.GONE);
        YtAudioService.stop();
        emit("ytClosed", new JSONObject());
    }

    void openExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "open " + url, e);
        }
    }

    // ------------------------------------------------------------------ permissions
    boolean audioAllowed() {
        String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        emit("perms", permsJson());
    }

    JSONObject permsJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("listener", listenerAllowed());
            o.put("audio", audioAllowed());
            o.put("overlay", Settings.canDrawOverlays(this));
            o.put("floating", prefs.getBoolean("floating", false));
            o.put("spotifyApp", spotifyInstalled());
        } catch (JSONException ignored) { }
        return o;
    }

    boolean spotifyInstalled() {
        try {
            getPackageManager().getPackageInfo("com.spotify.music", 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ what the page can ask for
    class Bridge {
        @JavascriptInterface public String perms() { return permsJson().toString(); }

        @JavascriptInterface public void media(String cmd) { ui.post(() -> mediaCommand(cmd)); }

        @JavascriptInterface public void setVolume(double v) {
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (int) Math.round(Math.max(0, Math.min(1, v)) * max), 0);
        }

        @JavascriptInterface public void toggleMute() {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
        }

        @JavascriptInterface public void askNowPlaying() {
            ui.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            });
        }

        @JavascriptInterface public void askAudio() {
            ui.post(() -> {
                String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{p, Manifest.permission.POST_NOTIFICATIONS}, 1);
                else requestPermissions(new String[]{p}, 1);
            });
        }

        @JavascriptInterface public void setFloating(boolean on) {
            ui.post(() -> {
                if (on && !Settings.canDrawOverlays(MainActivity.this)) {
                    prefs.edit().putBoolean("floating", true).apply();
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                    return;
                }
                prefs.edit().putBoolean("floating", on).apply();
                FloatingButtonService.apply(MainActivity.this);
                emit("perms", permsJson());
            });
        }

        @JavascriptInterface public void loadLocal() {
            pool.execute(() -> {
                JSONArray songs = MusicLibrary.list(MainActivity.this);
                emit("local", songs);
            });
        }

        @JavascriptInterface public void playLocal(String songsJson, int index) {
            ui.post(() -> {
                try {
                    ytCommand("pause");   // one player at a time
                    Intent i = new Intent(MainActivity.this, LocalPlayerService.class);
                    i.setAction(LocalPlayerService.ACTION_QUEUE);
                    LocalPlayerService.pendingQueue = new JSONArray(songsJson);
                    LocalPlayerService.pendingIndex = index;
                    startForegroundService(i);
                } catch (Exception e) {
                    Log.w(TAG, "play local", e);
                }
            });
        }

        @JavascriptInterface public void openYouTube(String url) { ui.post(() -> openYt(url)); }

        @JavascriptInterface public void spotifyWake() { wakeSpotify(); }

        /** This phone's names, to find it among your Spotify devices. */
        @JavascriptInterface public String phoneNames() {
            JSONArray a = new JSONArray();
            a.put(Build.MODEL);
            String n = Settings.Global.getString(getContentResolver(), "device_name");
            if (n != null) a.put(n);
            return a.toString();
        }

        @JavascriptInterface public void spotifyPlayHere(String context, String track) {
            ui.post(() -> {
                ytCommand("pause");
                if (LocalPlayerService.instance != null) LocalPlayerService.instance.pauseIfPlaying();
                MainActivity.this.spotifyPlayHere(context, track);
            });
        }

        @JavascriptInterface public void open(String url) {
            ui.post(() -> {
                if (url.startsWith("spotify:") && !spotifyInstalled()) {
                    String web = url.startsWith("spotify:search:") ? "https://open.spotify.com/search/" + url.substring(15)
                            : url.equals("spotify:") ? "https://open.spotify.com" : url.replaceFirst("^spotify:(\\w+):(.+)$", "https://open.spotify.com/$1/$2");
                    openExternal(web);
                } else if (url.equals("spotify:")) {
                    Intent i = getPackageManager().getLaunchIntentForPackage("com.spotify.music");
                    if (i != null) startActivity(i); else openExternal("https://open.spotify.com");
                } else openExternal(url);
            });
        }

        @JavascriptInterface public String takeCallback() {
            String c = pendingCallback;
            pendingCallback = null;
            return c == null ? "" : c;
        }

        @JavascriptInterface public String sha256(String text) {
            try {
                byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
                return Base64.encodeToString(d, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface public String getPref(String key) { return prefs.getString("p_" + key, ""); }

        @JavascriptInterface public void setPref(String key, String value) { prefs.edit().putString("p_" + key, value).apply(); }

        /** Web requests for the page (Spotify and YouTube search), made natively so browser CORS rules don't get in the way. */
        @JavascriptInterface public void http(String id, String method, String url, String headersJson, String body) {
            pool.execute(() -> {
                JSONObject res = new JSONObject();
                try {
                    res.put("id", id);
                    Uri u = Uri.parse(url);
                    String host = u.getHost() == null ? "" : u.getHost();
                    if (!"https".equals(u.getScheme()) || !(host.endsWith("spotify.com") || host.endsWith("youtube.com"))) {
                        throw new IOException("blocked host");
                    }
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setRequestMethod(method);
                    c.setConnectTimeout(12000);
                    c.setReadTimeout(15000);
                    JSONObject h = headersJson == null || headersJson.isEmpty() ? new JSONObject() : new JSONObject(headersJson);
                    for (Iterator<String> it = h.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, h.getString(k)); }
                    if (body != null && !body.isEmpty()) {
                        c.setDoOutput(true);
                        try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                    } else if (!"GET".equals(method)) {
                        c.setDoOutput(true);
                        c.setFixedLengthStreamingMode(0);
                    }
                    int code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    String text = "";
                    if (in != null) {
                        ByteArrayOutputStream buf = new ByteArrayOutputStream();
                        byte[] b = new byte[16384];
                        int n;
                        while ((n = in.read(b)) > 0 && buf.size() < 6_000_000) buf.write(b, 0, n);
                        in.close();
                        text = buf.toString("UTF-8");
                    }
                    res.put("status", code);
                    res.put("body", text);
                } catch (Exception e) {
                    try { res.put("status", 0); res.put("body", String.valueOf(e.getMessage())); } catch (JSONException ignored) { }
                }
                emit("http", res);
            });
        }

        @JavascriptInterface public void leave() { ui.post(() -> moveTaskToBack(true)); }
    }
}
