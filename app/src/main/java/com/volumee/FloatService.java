package com.volumee;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Floating button (its own small window, so dragging stays smooth on old phones) and a
 * volume panel window next to it: one big slider for Media / Call / Bluetooth / Ring / Alarm,
 * or "All" sliders side by side.
 */
public class FloatService extends Service {

    static final String ACTION_STOP = "com.volumee.STOP";
    static volatile boolean running;

    private static final int HIDE_DELAY_MS = 3500;
    private static final int FADE_DELAY_MS = 2500;
    private static final int STREAM_BLUETOOTH_SCO = 6;      // hidden constant, used on Android 11 and older

    // channel ids
    private static final int MEDIA = 0, CALL = 1, BLUETOOTH = 2, RING = 3, ALARM = 4, ALL = 9;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private AudioManager am;
    private SharedPreferences prefs;

    private ImageView bubble;
    private WindowManager.LayoutParams bubbleLp, panelLp;
    private LinearLayout panel, sliderRow, tabRow;
    private TextView title;
    private boolean bubbleAdded, panelAdded, panelShown, receiverOn;
    private int bubbleSize, edge;
    private int mode = MEDIA;                     // MEDIA..ALARM or ALL
    private boolean userPicked;                   // the user chose a tab during this panel session
    private long outsideHiddenAt;
    private ValueAnimator snapAnim;

    private final List<VolumeSlider> sliders = new ArrayList<>();
    private final List<Integer> sliderChannels = new ArrayList<>();

    private final Runnable hidePanel = this::hidePanel;
    private final Runnable fadeBubble = () -> {
        if (bubble != null) bubble.animate().alpha(0.55f).setDuration(300).start();
    };

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (panelShown) refreshAll(true);
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        // startForeground must come first on Android 8+, otherwise the system kills the app.
        goForeground();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        prefs = getSharedPreferences("volumee", MODE_PRIVATE);
        mode = prefs.getInt("mode", MEDIA);
        if (!Compat.canDrawOverlays(this) || !buildBubble()) {
            Toast.makeText(this, "Volumee: allow \"Display over other apps\" / floating window",
                    Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        running = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            prefs.edit().putBoolean("on", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs.edit().putBoolean("on", true).apply();
        return START_STICKY;      // restarted by the system if the phone kills it (Xiaomi, Realme…)
    }

    // ---------------------------------------------------------------- notification

    private void goForeground() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("volumee", "Volumee",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
            b = new Notification.Builder(this, "volumee");
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, FloatService.class).setAction(ACTION_STOP), piFlags);
        // PNG small icon: vector notification icons crash SystemUI on some old phones.
        Notification n = b.setContentTitle("Volumee is on")
                .setContentText("Tap the floating button to change volume")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .setOngoing(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, n);
            }
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- helpers

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @SuppressWarnings("deprecation")
    private DisplayMetrics metrics() {
        DisplayMetrics m = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getMetrics(m);
            if (m.widthPixels > 0 && m.heightPixels > 0) return m;
        } catch (Exception ignored) { }
        return getResources().getDisplayMetrics();
    }

    private int screenW() { return metrics().widthPixels; }

    private int screenH() {
        DisplayMetrics m = metrics();
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int status = id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
        return m.heightPixels - status;
    }

    private Drawable icon(int res) {
        return getResources().getDrawable(res).mutate();
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    // ---------------------------------------------------------------- floating button

    private boolean buildBubble() {
        bubbleSize = dp(52);
        edge = dp(6);
        bubble = new ImageView(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF6366F1, 0xFF7C3AED});
        bg.setShape(GradientDrawable.OVAL);
        bubble.setBackground(bg);
        bubble.setImageDrawable(icon(R.drawable.ic_volume));
        int p = dp(14);
        bubble.setPadding(p, p, p, p);

        bubbleLp = new WindowManager.LayoutParams(bubbleSize, bubbleSize, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.LEFT;      // absolute coordinates on every Android version
        bubbleLp.x = prefs.getInt("x", screenW() - bubbleSize - edge);
        bubbleLp.y = prefs.getInt("y", screenH() / 3);
        clampBubble();
        bubble.setOnTouchListener(new BubbleTouch());
        try {
            wm.addView(bubble, bubbleLp);
            bubbleAdded = true;
        } catch (Exception e) {        // BadTokenException / SecurityException: overlay not allowed
            return false;
        }
        scheduleFade();
        return true;
    }

    private void clampBubble() {
        bubbleLp.x = Math.max(0, Math.min(bubbleLp.x, screenW() - bubbleSize));
        bubbleLp.y = Math.max(0, Math.min(bubbleLp.y, screenH() - bubbleSize));
    }

    private void updateBubble() {
        if (!bubbleAdded) return;
        try { wm.updateViewLayout(bubble, bubbleLp); } catch (Exception ignored) { }
    }

    private class BubbleTouch implements View.OnTouchListener {
        int startX, startY;
        float touchX, touchY;
        boolean moved, longPressed;
        final Runnable longPress = () -> {
            longPressed = true;
            bubble.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            prefs.edit().putBoolean("on", false).apply();
            stopSelf();
        };

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (snapAnim != null) snapAnim.cancel();
                    bubble.animate().cancel();
                    bubble.setAlpha(1f);
                    handler.removeCallbacks(fadeBubble);
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    startX = bubbleLp.x;
                    startY = bubbleLp.y;
                    moved = false;
                    longPressed = false;
                    handler.postDelayed(longPress, 700);
                    bubble.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - touchX, dy = e.getRawY() - touchY;
                    if (!moved && (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8))) {
                        moved = true;
                        handler.removeCallbacks(longPress);
                        if (panelShown) hidePanelNow();
                    }
                    if (moved) {
                        bubbleLp.x = startX + (int) dx;
                        bubbleLp.y = startY + (int) dy;
                        clampBubble();
                        updateBubble();
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longPress);
                    bubble.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    if (longPressed) return true;
                    if (moved) {
                        snapToEdge();
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        // A tap on the button right after an outside tap closed the panel → keep it closed.
                        if (SystemClock.uptimeMillis() - outsideHiddenAt < 400) { scheduleFade(); return true; }
                        if (panelShown) hidePanel(); else showPanel();
                    }
                    return true;
            }
            return false;
        }
    }

    private void snapToEdge() {
        int w = screenW();
        int target = bubbleLp.x + bubbleSize / 2 > w / 2 ? w - bubbleSize - edge : edge;
        snapAnim = ValueAnimator.ofInt(bubbleLp.x, target);
        snapAnim.setDuration(220);
        snapAnim.setInterpolator(new DecelerateInterpolator());
        snapAnim.addUpdateListener(a -> { bubbleLp.x = (int) a.getAnimatedValue(); updateBubble(); });
        snapAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                prefs.edit().putInt("x", bubbleLp.x).putInt("y", bubbleLp.y).apply();
                scheduleFade();
            }
        });
        snapAnim.start();
    }

    private void scheduleFade() {
        handler.removeCallbacks(fadeBubble);
        handler.postDelayed(fadeBubble, FADE_DELAY_MS);
    }

    // ---------------------------------------------------------------- audio

    private boolean inCall() {
        int m = am.getMode();
        if (m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m >= 4) return true;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                for (AudioPlaybackConfiguration c : am.getActivePlaybackConfigurations()) {
                    if (c.getAudioAttributes().getUsage() == AudioAttributes.USAGE_VOICE_COMMUNICATION) return true;
                }
            } catch (Exception ignored) { }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private boolean bluetoothOn() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                    int t = d.getType();
                    if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || t == 23 /* hearing aid */ || t == 26 /* BLE headset */ || t == 27 /* BLE speaker */) {
                        return true;
                    }
                }
                return false;
            }
            return am.isBluetoothA2dpOn() || am.isBluetoothScoOn();
        } catch (Exception e) {
            return false;
        }
    }

    /** Android stream behind a channel. Bluetooth = what is playing on the headset right now. */
    @SuppressWarnings("deprecation")
    private int stream(int ch) {
        switch (ch) {
            case CALL: return AudioManager.STREAM_VOICE_CALL;
            case RING: return AudioManager.STREAM_RING;
            case ALARM: return AudioManager.STREAM_ALARM;
            case BLUETOOTH:
                if (!inCall()) return AudioManager.STREAM_MUSIC;            // A2DP media volume
                if (Build.VERSION.SDK_INT < 31 && am.isBluetoothScoOn()) {
                    try {
                        if (am.getStreamMaxVolume(STREAM_BLUETOOTH_SCO) > 0) return STREAM_BLUETOOTH_SCO;
                    } catch (Exception ignored) { }
                }
                return AudioManager.STREAM_VOICE_CALL;
            default: return AudioManager.STREAM_MUSIC;
        }
    }

    private String label(int ch) {
        switch (ch) {
            case CALL: return "Call";
            case BLUETOOTH: return "Bluetooth";
            case RING: return "Ring";
            case ALARM: return "Alarm";
            case ALL: return "All";
            default: return "Media";
        }
    }

    private int iconRes(int ch, int level) {
        switch (ch) {
            case CALL: return R.drawable.ic_call;
            case BLUETOOTH: return R.drawable.ic_bluetooth;
            case RING: return R.drawable.ic_ring;
            case ALARM: return R.drawable.ic_alarm;
            case ALL: return R.drawable.ic_all;
            default: return level == 0 ? R.drawable.ic_volume_off : R.drawable.ic_music;
        }
    }

    private int color(int ch) {
        switch (ch) {
            case CALL: return 0xFFA7F3D0;
            case BLUETOOTH: return 0xFFBFDBFE;
            case RING: return 0xFFFDE68A;
            case ALARM: return 0xFFFECACA;
            default: return 0xFFF1F1FF;
        }
    }

    private int minVolume(int st) {
        if (Build.VERSION.SDK_INT >= 28) {
            try { return am.getStreamMinVolume(st); } catch (Exception ignored) { }
        }
        return st == AudioManager.STREAM_VOICE_CALL || st == STREAM_BLUETOOTH_SCO ? 1 : 0;
    }

    private List<Integer> channels() {
        List<Integer> l = new ArrayList<>();
        l.add(MEDIA);
        l.add(CALL);
        if (bluetoothOn()) l.add(BLUETOOTH);
        l.add(RING);
        l.add(ALARM);
        return l;
    }

    private void setVolume(int ch, int level) {
        int st = stream(ch);
        try {
            am.setStreamVolume(st, level, 0);
        } catch (SecurityException e) {     // ring volume while Do Not Disturb is on (Android 7+)
            Toast.makeText(this, "Turn off Do Not Disturb to change " + label(ch).toLowerCase() + " volume",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { }
        if (ch == MEDIA) bubble.setImageDrawable(icon(iconRes(MEDIA, level)));
    }

    // ---------------------------------------------------------------- panel

    private void buildPanel() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(round(0xF0151821, 22));
        panel.setPadding(dp(10), dp(10), dp(10), dp(10));
        panel.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                outsideHiddenAt = SystemClock.uptimeMillis();
                hidePanel();
                return true;
            }
            postponeHide();
            return false;
        });

        title = new TextView(this);
        title.setTextColor(0xFFE5E7EB);
        title.setTextSize(13);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(8));
        panel.addView(title);

        sliderRow = new LinearLayout(this);
        sliderRow.setOrientation(LinearLayout.HORIZONTAL);
        sliderRow.setGravity(Gravity.CENTER);
        panel.addView(sliderRow);

        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        panel.addView(tabRow, tlp);

        panelLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.TOP | Gravity.LEFT;
    }

    /** Rebuilds the sliders and tab buttons for the current mode. */
    private void fillPanel() {
        List<Integer> chs = channels();
        if (mode == BLUETOOTH && !chs.contains(BLUETOOTH)) mode = MEDIA;
        sliders.clear();
        sliderChannels.clear();
        sliderRow.removeAllViews();
        List<Integer> shown = new ArrayList<>();
        if (mode == ALL) shown.addAll(chs); else shown.add(mode);
        boolean all = mode == ALL;
        int w = all ? dp(40) : dp(56), h = all ? dp(170) : dp(200);
        for (int i = 0; i < shown.size(); i++) {
            final int ch = shown.get(i);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            VolumeSlider s = new VolumeSlider(this);
            s.setFillColor(color(ch));
            s.setListener(new VolumeSlider.Listener() {
                @Override public void onStep(int step) { setVolume(ch, step); s.setIcon(icon(iconRes(ch, step))); }
                @Override public void onTouched() { postponeHide(); }
            });
            col.addView(s, new LinearLayout.LayoutParams(w, h));
            if (all) {
                TextView t = new TextView(this);
                t.setText(label(ch));
                t.setTextColor(0xFF9CA3AF);
                t.setTextSize(10);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(4), 0, 0);
                col.addView(t);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(8);
            sliderRow.addView(col, clp);
            sliders.add(s);
            sliderChannels.add(ch);
        }
        title.setText(all ? "All volumes" : label(mode) + " volume");

        tabRow.removeAllViews();
        List<Integer> tabs = new ArrayList<>(chs);
        tabs.add(ALL);
        for (final int ch : tabs) {
            ImageView tab = new ImageView(this);
            tab.setImageDrawable(icon(iconRes(ch, 1)));
            boolean sel = ch == mode;
            tab.setBackground(round(sel ? 0xFF6366F1 : 0xFF262A36, 17));
            tab.setAlpha(sel ? 1f : 0.85f);
            int p = dp(8);
            tab.setPadding(p, p, p, p);
            tab.setContentDescription(label(ch));
            tab.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                mode = ch;
                userPicked = true;
                prefs.edit().putInt("mode", ch == CALL || ch == BLUETOOTH ? MEDIA : ch).apply();
                fillPanel();
                refreshAll(false);
                placePanel(true);
                postponeHide();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            tabRow.addView(tab, lp);
        }
    }

    private void refreshAll(boolean animate) {
        for (int i = 0; i < sliders.size(); i++) {
            VolumeSlider s = sliders.get(i);
            if (s.isDragging()) continue;
            int ch = sliderChannels.get(i), st = stream(ch);
            int cur;
            int max;
            try {
                cur = am.getStreamVolume(st);
                max = am.getStreamMaxVolume(st);
            } catch (Exception e) {
                continue;
            }
            s.setState(minVolume(st), max, cur, animate);
            s.setIcon(icon(iconRes(ch, cur)));
        }
    }

    /** Puts the panel beside the button, on the side that has more room. */
    private void placePanel(boolean update) {
        panel.measure(View.MeasureSpec.makeMeasureSpec(screenW(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(screenH(), View.MeasureSpec.AT_MOST));
        int pw = panel.getMeasuredWidth(), ph = panel.getMeasuredHeight();
        int gap = dp(10), sw = screenW(), sh = screenH();
        boolean right = bubbleLp.x + bubbleSize / 2 > sw / 2;
        int x = right ? bubbleLp.x - gap - pw : bubbleLp.x + bubbleSize + gap;
        panelLp.x = Math.max(0, Math.min(x, sw - pw));
        panelLp.y = Math.max(0, Math.min(bubbleLp.y + bubbleSize / 2 - ph / 2, sh - ph));
        panel.setPivotX(right ? pw : 0);
        panel.setPivotY(Math.max(0, Math.min(ph, bubbleLp.y + bubbleSize / 2 - panelLp.y)));
        if (update && panelAdded) {
            try { wm.updateViewLayout(panel, panelLp); } catch (Exception ignored) { }
        }
    }

    private void showPanel() {
        if (panel == null) buildPanel();
        handler.removeCallbacks(fadeBubble);
        userPicked = false;
        if (inCall()) mode = bluetoothOn() ? BLUETOOTH : CALL;   // during calls: call volume first
        else if (mode == CALL || mode == BLUETOOTH) mode = prefs.getInt("mode", MEDIA);
        fillPanel();
        refreshAll(false);
        placePanel(false);
        panel.animate().cancel();
        panel.setAlpha(0f);
        panel.setScaleX(0.9f);
        panel.setScaleY(0.9f);
        try {
            if (!panelAdded) { wm.addView(panel, panelLp); panelAdded = true; }
            else wm.updateViewLayout(panel, panelLp);
        } catch (Exception e) {
            return;
        }
        panel.setVisibility(View.VISIBLE);
        panelShown = true;
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (!receiverOn) {
            IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            try {
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(volumeReceiver, f, RECEIVER_EXPORTED);
                else registerReceiver(volumeReceiver, f);
                receiverOn = true;
            } catch (Exception ignored) { }
        }
        postponeHide();
    }

    private void hidePanel() {
        if (!panelShown) return;
        handler.removeCallbacks(hidePanel);
        panel.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(150)
                .withEndAction(this::hidePanelNow).start();
    }

    private void hidePanelNow() {
        if (!panelShown) return;
        panelShown = false;
        handler.removeCallbacks(hidePanel);
        panel.animate().cancel();
        if (panelAdded) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
            panelAdded = false;
        }
        if (receiverOn) {
            try { unregisterReceiver(volumeReceiver); } catch (Exception ignored) { }
            receiverOn = false;
        }
        scheduleFade();
    }

    private void postponeHide() {
        handler.removeCallbacks(hidePanel);
        handler.postDelayed(hidePanel, HIDE_DELAY_MS);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (!bubbleAdded) return;
        if (panelShown) hidePanelNow();
        clampBubble();
        updateBubble();
    }

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (receiverOn) {
            try { unregisterReceiver(volumeReceiver); } catch (Exception ignored) { }
        }
        if (panelAdded) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
        }
        if (bubbleAdded) {
            try { wm.removeView(bubble); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }
}
