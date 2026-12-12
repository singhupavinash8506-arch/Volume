package com.volumee;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private TextView status, button;

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(28), dp(28), dp(28), dp(28));
        frame.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        col.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));

        TextView title = text("Volumee", 30, 0xFFFFFFFF);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(0, dp(16), 0, dp(4));
        col.addView(title);

        TextView sub = text("Floating volume slider. Switches to call volume "
                + "automatically during phone, WhatsApp and Telegram calls.", 14, 0xFF9CA3AF);
        sub.setPadding(0, 0, 0, dp(28));
        col.addView(sub);

        status = text("", 14, 0xFFE5E7EB);
        GradientDrawable card = new GradientDrawable();
        card.setColor(0xFF1A1D24);
        card.setCornerRadius(dp(16));
        status.setBackground(card);
        status.setPadding(dp(18), dp(16), dp(18), dp(16));
        col.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        button = text("", 16, 0xFFFFFFFF);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setClickable(true);
        button.setOnClickListener(v -> onButton());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        blp.topMargin = dp(20);
        col.addView(button, blp);

        TextView foot = text("Tap the button to open the slider, swipe to change volume.\n"
                + "Drag it to move. Long-press it to close.\n"
                + "Works fully offline: no internet permission.", 12, 0xFF6B7280);
        foot.setPadding(0, dp(24), 0, 0);
        col.addView(foot);

        setContentView(frame);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        boolean on = FloatService.running;
        if (!canDraw()) {
            status.setText("One-time step: allow \"Display over other apps\" so the button can float.");
            button.setText("Allow permission");
        } else if (on) {
            status.setText("Volumee is running.");
            button.setText("Stop");
        } else {
            status.setText("Ready.");
            button.setText("Start");
        }
        GradientDrawable g = on && canDraw()
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xFF374151, 0xFF374151})
                : new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xFF6366F1, 0xFF7C3AED});
        g.setCornerRadius(dp(27));
        button.setBackground(g);
    }

    private boolean canDraw() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private void onButton() {
        if (!canDraw()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        Intent i = new Intent(this, FloatService.class);
        if (FloatService.running) {
            stopService(i);
            FloatService.running = false;
            render();
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        moveTaskToBack(true);
    }
}
