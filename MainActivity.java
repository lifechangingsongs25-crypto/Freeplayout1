package com.freeplayout;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private final ArrayList<Uri> files = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView count, status, badge;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        SharedPreferences prefs = getSharedPreferences("app", MODE_PRIVATE);
        for (String s : prefs.getString("files", "").split("\n"))
            if (!s.isEmpty()) files.add(Uri.parse(s));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(18), dp(18), dp(30));
        text(page, "Free Playout", 28, Color.WHITE);
        text(page, "Loop your videos live", 15, Color.LTGRAY);

        LinearLayout live = card(page, "Stream Status");
        badge = text(live, "OFFLINE", 20, Color.rgb(255, 110, 110));
        status = text(live, "Ready", 15, Color.LTGRAY);

        LinearLayout library = card(page, "My Videos");
        count = text(library, "", 15, Color.LTGRAY);
        showCount();
        button(library, "+ Add video", Color.rgb(0, 121, 107), () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/mp4");
            startActivityForResult(i, 1);
        });
        button(library, "Clear list", Color.DKGRAY, () -> {
            if (StreamService.running) return;
            files.clear();
            save();
        });

        LinearLayout setup = card(page, "Stream Settings");
        EditText url = field(setup, "Server URL",
                prefs.getString("url", "rtmps://a.rtmps.youtube.com:443/live2"));
        EditText key = field(setup, "Stream key", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText hours = field(setup, "Hours", "5");
        hours.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        button(page, "START STREAM", Color.rgb(230, 81, 0), () -> {
            double h;
            try { h = Double.parseDouble(hours.getText().toString()); }
            catch (NumberFormatException e) { h = 0; }
            String k = key.getText().toString().trim();
            String u = url.getText().toString().trim();
            if (files.isEmpty() || k.isEmpty() || h <= 0) {
                Toast.makeText(this, "Add videos, stream key and hours", Toast.LENGTH_LONG).show();
                return;
            }
            prefs.edit().putString("url", u).apply();
            startForegroundService(new Intent(this, StreamService.class)
                    .putParcelableArrayListExtra("files", files)
                    .putExtra("url", u).putExtra("key", k).putExtra("hours", h));
        });
        button(page, "STOP", Color.rgb(183, 28, 28), () -> {
            if (StreamService.running)
                startService(new Intent(this, StreamService.class).setAction("stop"));
        });

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(12, 20, 20));
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        handler.post(new Runnable() {
            public void run() {
                boolean on = StreamService.running;
                badge.setText(on ? "RUNNING" : "OFFLINE");
                badge.setTextColor(on ? Color.rgb(105, 240, 174) : Color.rgb(255, 110, 110));
                status.setText(StreamService.status);
                handler.postDelayed(this, 1000);
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            files.add(uri);
            save();
        }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void save() {
        StringBuilder b = new StringBuilder();
        for (Uri u : files) b.append(u).append('\n');
        getSharedPreferences("app", MODE_PRIVATE).edit().putString("files", b.toString()).apply();
        showCount();
    }

    private void showCount() { count.setText(files.size() + " video(s) in playlist"); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(16));
        return g;
    }

    private void add(LinearLayout parent, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(10);
        parent.addView(v, p);
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(12), dp(16), dp(16));
        c.setBackground(round(Color.rgb(28, 44, 44)));
        add(parent, c);
        text(c, title, 18, Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
        return c;
    }

    private TextView text(LinearLayout parent, String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        add(parent, t);
        return t;
    }

    private void button(LinearLayout parent, String s, int color, Runnable action) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(color));
        b.setOnClickListener(v -> action.run());
        add(parent, b);
    }

    private EditText field(LinearLayout parent, String name, String value) {
        text(parent, name, 13, Color.LTGRAY);
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(value);
        e.setTextColor(Color.WHITE);
        add(parent, e);
        return e;
    }
}
