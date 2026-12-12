package com.volumee;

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
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Shows the floating bubble and the swipe volume slider. */
public class FloatService extends Service {

    static final String ACTION_STOP = "com.volumee.STOP";
    static volatile boolean running;

    private static final int HIDE_DELAY_MS = 3000;
    private static final int FADE_DELAY_MS = 2500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private AudioManager am;
    private WindowManager.LayoutParams lp;

    private LinearLayout root, panel;
    private ImageView bubble;
    private VolumeSlider slider;
    private TextView chip;

    private int bubbleSize, gap, panelHeight, edgeMargin;
    private boolean onRight;
    private boolean panelShown;
    private int stream = AudioManager.STREAM_MUSIC;
    private boolean receiverOn;
    private ValueAnimator snapAnim;
    private android.graphics.drawable.Drawable icVolume, icMute, icCall;

    private final Runnable hidePanel = this::hidePanel;
    private final Runnable fadeBubble = () ->
            bubble.animate().alpha(0.55f).setDuration(300).start();

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (panelShown && !slider.isDragging()) refreshSlider(true);
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        goForeground();
        buildOverlay();
        running = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) stopSelf();
        return START_NOT_STICKY;
    }

    // ---------------------------------------------------------------- notification

    private void goForeground() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("volumee", "Volumee",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                    .createNotificationChannel(ch);
            b = new Notification.Builder(this, "volumee");
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), piFlags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, FloatService.class).setAction(ACTION_STOP), piFlags);
        Notification n = b.setContentTitle("Volumee is on")
                .setContentText("Tap the floating button to change volume")
                .setSmallIcon(R.drawable.ic_volume)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }

    // ---------------------------------------------------------------- overlay

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private DisplayMetrics screen() { return getResources().getDisplayMetrics(); }

    private void buildOverlay() {
        icVolume = getResources().getDrawable(R.drawable.ic_volume).mutate();
        icMute = getResources().getDrawable(R.drawable.ic_volume_off).mutate();
        icCall = getResources().getDrawable(R.drawable.ic_call).mutate();
        bubbleSize = dp(52);
        gap = dp(10);
        edgeMargin = dp(6);
        int sliderW = dp(48), sliderH = dp(190);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);

        bubble = new ImageView(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF6366F1, 0xFF7C3AED});
        bg.setShape(GradientDrawable.OVAL);
        bubble.setBackground(bg);
        bubble.setImageResource(R.drawable.ic_volume);
        int p = dp(14);
        bubble.setPadding(p, p, p, p);
        bubble.setLayoutParams(new LinearLayout.LayoutParams(bubbleSize, bubbleSize));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setVisibility(View.GONE);

        slider = new VolumeSlider(this);
        slider.setLayoutParams(new LinearLayout.LayoutParams(sliderW, sliderH));
        slider.setListener(new VolumeSlider.Listener() {
            @Override public void onStep(int step) { setVolume(step); }
            @Override public void onTouched() { postponeHide(); }
        });

        chip = new TextView(this);
        chip.setTextColor(0xFFFFFFFF);
        chip.setTextSize(12);
        chip.setGravity(Gravity.CENTER);
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(0xE6202230);
        chipBg.setCornerRadius(dp(14));
        chip.setBackground(chipBg);
        chip.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipLp.topMargin = dp(8);
        chip.setLayoutParams(chipLp);
        chip.setOnClickListener(v -> {
            // Manual switch in case automatic call detection is wrong.
            stream = stream == AudioManager.STREAM_VOICE_CALL
                    ? AudioManager.STREAM_MUSIC : AudioManager.STREAM_VOICE_CALL;
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            refreshSlider(true);
            postponeHide();
        });

        panel.addView(slider);
        panel.addView(chip);
        panelHeight = sliderH + dp(8) + dp(28);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.x = edgeMargin;
        lp.y = screen().heightPixels / 3;
        onRight = true;
        applySide();

        bubble.setOnTouchListener(new BubbleTouch());
        wm.addView(root, lp);
        scheduleFade();
    }

    /** Puts the slider on the side of the bubble that faces the screen centre. */
    private void applySide() {
        root.removeAllViews();
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (onRight) {
            plp.rightMargin = gap;
            root.addView(panel, plp);
            root.addView(bubble);
        } else {
            plp.leftMargin = gap;
            root.addView(bubble);
            root.addView(panel, plp);
        }
        lp.gravity = Gravity.TOP | (onRight ? Gravity.END : Gravity.START);
    }

    private void update() {
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
    }

    private int clampY(int y, int height) {
        return Math.max(0, Math.min(y, screen().heightPixels - height));
    }

    private class BubbleTouch implements View.OnTouchListener {
        int startX, startY;
        float touchX, touchY;
        boolean moved, longPressed;
        final Runnable longPress = () -> {
            longPressed = true;
            bubble.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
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
                    moved = false;
                    longPressed = false;
                    handler.postDelayed(longPress, 600);
                    bubble.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - touchX, dy = e.getRawY() - touchY;
                    if (!moved && (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8))) {
                        moved = true;
                        handler.removeCallbacks(longPress);
                        if (panelShown) hidePanelNow();
                        // Switch to left-edge coordinates while dragging.
                        if (onRight) {
                            lp.x = screen().widthPixels - bubbleSize - lp.x;
                            onRight = false;
                            applySide();
                        }
                        startX = lp.x;
                        startY = lp.y;
                    }
                    if (moved) {
                        lp.x = startX + (int) dx;
                        lp.y = clampY(startY + (int) dy, bubbleSize);
                        update();
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longPress);
                    bubble.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    if (longPressed) return true;
                    if (moved) snapToEdge();
                    else if (e.getActionMasked() == MotionEvent.ACTION_UP) togglePanel();
                    return true;
            }
            return false;
        }
    }

    private void snapToEdge() {
        final int w = screen().widthPixels;
        final boolean right = lp.x + bubbleSize / 2 > w / 2;
        int target = right ? w - bubbleSize - edgeMargin : edgeMargin;
        snapAnim = ValueAnimator.ofInt(lp.x, target);
        snapAnim.setDuration(220);
        snapAnim.setInterpolator(new DecelerateInterpolator());
        snapAnim.addUpdateListener(a -> { lp.x = (int) a.getAnimatedValue(); update(); });
        snapAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (cancelled) return;
                if (right) {
                    onRight = true;
                    lp.x = edgeMargin;
                    applySide();
                    update();
                }
                scheduleFade();
            }
        });
        snapAnim.start();
    }

    // ---------------------------------------------------------------- panel

    private void togglePanel() {
        if (panelShown) hidePanel(); else showPanel();
    }

    private void showPanel() {
        panelShown = true;
        handler.removeCallbacks(fadeBubble);
        stream = detectStream();
        refreshSlider(false);

        // Centre the slider vertically on the bubble.
        panel.animate().cancel();
        lp.y = clampY(lp.y - (panelHeight - bubbleSize) / 2, panelHeight);
        panel.setVisibility(View.VISIBLE);
        panel.setAlpha(0f);
        panel.setScaleX(0.9f);
        panel.setScaleY(0.9f);
        update();
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();

        if (!receiverOn) {
            IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(volumeReceiver, f, RECEIVER_EXPORTED);
            else registerReceiver(volumeReceiver, f);
            receiverOn = true;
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
        panel.setVisibility(View.GONE);
        lp.y = clampY(lp.y + (panelHeight - bubbleSize) / 2, bubbleSize);
        update();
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

    private void scheduleFade() {
        handler.removeCallbacks(fadeBubble);
        handler.postDelayed(fadeBubble, FADE_DELAY_MS);
    }

    // ---------------------------------------------------------------- audio

    /**
     * Voice-call volume while any call is active (phone, WhatsApp, Telegram and
     * other VoIP apps), otherwise media volume.
     */
    private int detectStream() {
        int mode = am.getMode();
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
                || mode >= 4 /* call screening / redirect modes */) {
            return AudioManager.STREAM_VOICE_CALL;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                List<AudioPlaybackConfiguration> list = am.getActivePlaybackConfigurations();
                for (AudioPlaybackConfiguration c : list) {
                    int u = c.getAudioAttributes().getUsage();
                    if (u == AudioAttributes.USAGE_VOICE_COMMUNICATION) {
                        return AudioManager.STREAM_VOICE_CALL;
                    }
                }
            } catch (Exception ignored) { }
        }
        return AudioManager.STREAM_MUSIC;
    }

    private int minVolume() {
        if (Build.VERSION.SDK_INT >= 28) {
            try { return am.getStreamMinVolume(stream); } catch (Exception ignored) { }
        }
        return stream == AudioManager.STREAM_VOICE_CALL ? 1 : 0;
    }

    private void refreshSlider(boolean animate) {
        boolean call = stream == AudioManager.STREAM_VOICE_CALL;
        int cur = am.getStreamVolume(stream);
        slider.setState(minVolume(), am.getStreamMaxVolume(stream), cur, animate);
        slider.setFillColor(call ? 0xFFA7F3D0 : 0xFFF1F1FF);
        updateIcon(cur);
        chip.setText(call ? "Call" : "Media");
    }

    private void updateIcon(int step) {
        boolean call = stream == AudioManager.STREAM_VOICE_CALL;
        slider.setIcon(call ? icCall : step == 0 ? icMute : icVolume);
    }

    private void setVolume(int step) {
        try {
            am.setStreamVolume(stream, step, 0);
        } catch (SecurityException ignored) { }
        updateIcon(step);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (root == null) return;
        if (panelShown) hidePanelNow();
        lp.y = clampY(lp.y, bubbleSize);
        update();
    }

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (receiverOn) {
            try { unregisterReceiver(volumeReceiver); } catch (Exception ignored) { }
        }
        if (root != null) {
            try { wm.removeView(root); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }
}
