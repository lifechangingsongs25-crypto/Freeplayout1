package com.freeplayout;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private final ArrayList<Uri> files = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView count, status;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 40, 40, 40);
        button(box, "Add videos (one at a time, in order)", () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/mp4");
            startActivityForResult(i, 1);
        });
        count = label(box, "0 videos");
        button(box, "Clear list", () -> { files.clear(); count.setText("0 videos"); });
        EditText url = field(box, "Server URL", "rtmps://a.rtmps.youtube.com:443/live2");
        EditText key = field(box, "Stream key", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText hours = field(box, "Hours", "5");
        hours.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        button(box, "START", () -> {
            double h;
            try { h = Double.parseDouble(hours.getText().toString()); }
            catch (NumberFormatException e) { h = 0; }
            String k = key.getText().toString().trim();
            if (files.isEmpty() || k.isEmpty() || h <= 0) {
                Toast.makeText(this, "Add videos, stream key and hours", Toast.LENGTH_LONG).show();
                return;
            }
            startForegroundService(new Intent(this, StreamService.class)
                    .putParcelableArrayListExtra("files", files)
                    .putExtra("url", url.getText().toString().trim())
                    .putExtra("key", k).putExtra("hours", h));
        });
        button(box, "STOP", () -> {
            if (StreamService.running) startService(new Intent(this, StreamService.class).setAction("stop"));
        });
        status = label(box, "Ready");
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        scroll.setFitsSystemWindows(true);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        handler.post(new Runnable() {
            public void run() {
                status.setText(StreamService.status);
                handler.postDelayed(this, 1000);
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK && data != null && data.getData() != null) {
            files.add(data.getData());
            count.setText(files.size() + " videos");
        }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void button(LinearLayout box, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> action.run());
        box.addView(b);
    }

    private TextView label(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        box.addView(t);
        return t;
    }

    private EditText field(LinearLayout box, String name, String value) {
        label(box, name);
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(value);
        box.addView(e);
        return e;
    }
}
