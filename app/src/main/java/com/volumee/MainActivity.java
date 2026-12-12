package com.volumee;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView status, button, batteryBtn;

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        ScrollView scroll = new ScrollView(this);          // small screens on old phones
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(28), dp(28), dp(28), dp(28));
        scroll.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        col.addView(logo, new LinearLayout.LayoutParams(dp(88), dp(88)));

        TextView title = text("Volumee", 30, 0xFFFFFFFF);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(0, dp(14), 0, dp(4));
        col.addView(title);

        TextView sub = text("Floating volume button. Change Media, Call, Bluetooth, Ring and Alarm "
                + "volume, or all of them at once.", 14, 0xFF9CA3AF);
        sub.setPadding(0, 0, 0, dp(24));
        col.addView(sub);

        status = text("", 14, 0xFFE5E7EB);
        GradientDrawable card = new GradientDrawable();
        card.setColor(0xFF1A1D24);
        card.setCornerRadius(dp(16));
        status.setBackground(card);
        status.setPadding(dp(18), dp(16), dp(18), dp(16));
        col.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        button = pill("", true);
        button.setOnClickListener(v -> onButton());
        col.addView(button, pillLp(20));

        // Extra switches that Xiaomi / Redmi / POCO, Realme / OPPO / OnePlus and Vivo hide in their own settings.
        if (Compat.needsExtraSteps()) {
            TextView hint = text("On " + Build.MANUFACTURER + " phones, also turn these on "
                    + "so the button shows and isn't closed by the phone:", 13, 0xFF9CA3AF);
            hint.setPadding(0, dp(22), 0, 0);
            col.addView(hint);
            if (Compat.isXiaomi()) {
                TextView pop = pill("Allow pop-up / floating windows", false);
                pop.setOnClickListener(v -> {
                    Compat.openOtherPermissions(this);
                    Toast.makeText(this, "Turn on \"Display pop-up windows while running in the background\" "
                            + "and \"Display pop-up window\"", Toast.LENGTH_LONG).show();
                });
                col.addView(pop, pillLp(12));
            }
            TextView auto = pill("Allow autostart", false);
            auto.setOnClickListener(v -> {
                Compat.openAutostart(this);
                Toast.makeText(this, "Turn on Volumee", Toast.LENGTH_SHORT).show();
            });
            col.addView(auto, pillLp(12));
        }
        if (Build.VERSION.SDK_INT >= 23) {
            batteryBtn = pill("Don't restrict battery", false);
            batteryBtn.setOnClickListener(v -> {
                Compat.openBatterySettings(this);
                Toast.makeText(this, "Choose \"No restrictions\" / \"Don't optimise\"", Toast.LENGTH_LONG).show();
            });
            col.addView(batteryBtn, pillLp(12));
        }

        TextView foot = text("Tap the button to open the slider, swipe up or down to change volume. "
                + "Use the small icons to pick Media, Call, Bluetooth, Ring, Alarm or All.\n"
                + "Drag the button anywhere; it stays where you leave it. Long-press it to close.\n"
                + "Works fully offline: no internet permission.", 12, 0xFF6B7280);
        foot.setPadding(0, dp(24), 0, 0);
        col.addView(foot);

        setContentView(scroll);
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

    private TextView pill(String s, boolean main) {
        TextView t = text(s, main ? 16 : 14, 0xFFFFFFFF);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setClickable(true);
        if (!main) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFF262A36);
            g.setCornerRadius(dp(23));
            t.setBackground(g);
        }
        return t;
    }

    private LinearLayout.LayoutParams pillLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(topDp);
        return lp;
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        boolean can = Compat.canDrawOverlays(this);
        boolean on = FloatService.running;
        if (!can) {
            status.setText("One-time step: allow \"Display over other apps\" (\"Floating window\" on "
                    + "Xiaomi / Realme) so the button can float.");
            button.setText("Allow permission");
        } else if (on) {
            status.setText("Volumee is running.");
            button.setText("Stop");
        } else {
            status.setText("Ready.");
            button.setText("Start");
        }
        GradientDrawable g = on && can
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF374151, 0xFF374151})
                : new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF6366F1, 0xFF7C3AED});
        g.setCornerRadius(dp(25));
        button.setBackground(g);
        if (batteryBtn != null) {
            boolean ok = Compat.ignoresBatteryOptimizations(this);
            batteryBtn.setText(ok ? "Battery: not restricted ✓" : "Don't restrict battery");
        }
    }

    private void onButton() {
        if (!Compat.canDrawOverlays(this)) {
            Compat.openOverlaySettings(this);
            return;
        }
        Intent i = new Intent(this, FloatService.class);
        if (FloatService.running) {
            stopService(i);
            FloatService.running = false;
            render();
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception e) {
            Toast.makeText(this, "Could not start: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        moveTaskToBack(true);
    }
}
