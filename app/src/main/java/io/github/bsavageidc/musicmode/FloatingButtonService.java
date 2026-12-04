package io.github.bsavageidc.musicmode;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The neon music button that floats over other apps and games. Tap: open Music Mode. Drag: move it. */
public class FloatingButtonService extends Service {
    static final String CHANNEL = "floating";
    static FloatingButtonService instance;
    static boolean hidden;
    WindowManager wm;
    FrameLayout button;
    WindowManager.LayoutParams lp;

    static void apply(Context c) {
        SharedPreferences p = c.getSharedPreferences("musicmode", MODE_PRIVATE);
        boolean on = p.getBoolean("floating", false) && Settings.canDrawOverlays(c);
        if (on && instance == null) c.startForegroundService(new Intent(c, FloatingButtonService.class));
        else if (!on && instance != null) instance.stopSelf();
    }

    static void setHidden(Context c, boolean h) {
        hidden = h;
        if (!h) apply(c);
        if (instance != null && instance.button != null) instance.button.setVisibility(h ? View.GONE : View.VISIBLE);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Floating music button", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle("Music Mode button is on")
                .setContentText("Tap to open Music Mode. Turn the button off in Music Mode.")
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(2, n);
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        show();
    }

    @SuppressLint("ClickableViewAccessibility")
    void show() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int size = dp(52);
        button = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E6050508"));
        bg.setStroke(dp(2), Color.parseColor("#00F0FF"));
        bg.setCornerRadius(dp(6));
        button.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_note);
        icon.setColorFilter(Color.parseColor("#FCEE0A"));
        int pad = dp(12);
        icon.setPadding(pad, pad, pad, pad);
        button.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        lp = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        SharedPreferences p = getSharedPreferences("musicmode", MODE_PRIVATE);
        lp.x = p.getInt("fx", dp(12));
        lp.y = p.getInt("fy", dp(120));
        button.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = lp.x; oy = lp.y; moved = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                        if (Math.abs(dx) + Math.abs(dy) > dp(6)) moved = true;
                        if (moved) { lp.x = ox - (int) dx; lp.y = oy + (int) dy; wm.updateViewLayout(button, lp); }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) p.edit().putInt("fx", lp.x).putInt("fy", lp.y).apply();
                        else startActivity(new Intent(FloatingButtonService.this, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                        return true;
                }
                return false;
            }
        });
        button.setVisibility(hidden ? View.GONE : View.VISIBLE);
        wm.addView(button, lp);
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        if (button != null && wm != null) try { wm.removeView(button); } catch (Exception ignored) { }
        instance = null;
        super.onDestroy();
    }
}
