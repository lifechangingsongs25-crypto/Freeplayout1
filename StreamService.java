package com.freeplayout;

import android.app.*;
import android.content.Intent;
import android.media.*;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.*;
import java.nio.ByteBuffer;
import java.util.*;

public class StreamService extends Service {
    static volatile String status = "Ready";
    static volatile boolean running;
    private volatile boolean stop;

    private static class Frame {
        byte[] data; long pts; boolean video, key;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in == null || "stop".equals(in.getAction())) {
            stop = true;
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("live", "Live stream", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "live")
                .setContentTitle("Free Playout is streaming")
                .setSmallIcon(android.R.drawable.ic_media_play).build());
        running = true;
        stop = false;
        ArrayList<Uri> files = in.getParcelableArrayListExtra("files");
        String url = in.getStringExtra("url"), key = in.getStringExtra("key");
        long millis = (long) (in.getDoubleExtra("hours", 5) * 3600000);
        new Thread(() -> work(files, url, key, millis)).start();
        return START_NOT_STICKY;
    }

    private void work(List<Uri> files, String url, String key, long millis) {
        PowerManager.WakeLock wake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "playout:cpu");
        WifiManager.WifiLock wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "playout:wifi");
        wake.acquire();
        wifi.acquire();
        long end = SystemClock.elapsedRealtime() + millis;
        String error = null;
        while (!stop && SystemClock.elapsedRealtime() < end) {
            status = "Connecting...";
            try (Rtmp rtmp = new Rtmp(url, key)) {
                long start = SystemClock.elapsedRealtime(), offset = 0;
                for (int i = 0; !stop && SystemClock.elapsedRealtime() < end; i = (i + 1) % files.size()) {
                    offset = play(rtmp, files.get(i), start, offset, end);
                }
            } catch (IllegalArgumentException e) {
                error = e.getMessage();
                break;
            } catch (Exception e) {
                status = "Problem: " + e.getMessage() + ". Retrying...";
                for (int i = 0; i < 50 && !stop; i++) SystemClock.sleep(100);
            }
        }
        status = error != null ? error : stop ? "Stopped" : "Finished";
        wifi.release();
        wake.release();
        running = false;
        stopForeground(true);
        stopSelf();
    }

    private long play(Rtmp rtmp, Uri uri, long start, long offset, long end) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(this, uri, null);
            int video = -1, audio = -1;
            MediaFormat vf = null, af = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (video < 0 && "video/avc".equals(mime)) { video = i; vf = f; }
                if (audio < 0 && "audio/mp4a-latm".equals(mime)) { audio = i; af = f; }
            }
            if (video < 0 || audio < 0)
                throw new IllegalArgumentException("Each video must be MP4 with H.264 video and AAC audio");
            ex.selectTrack(video);
            ex.selectTrack(audio);
            rtmp.videoConfig(bytes(vf.getByteBuffer("csd-0")), bytes(vf.getByteBuffer("csd-1")), offset);
            rtmp.audioConfig(bytes(af.getByteBuffer("csd-0")), offset);

            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            ArrayDeque<Frame> queue = new ArrayDeque<>();
            PriorityQueue<Long> times = new PriorityQueue<>(); // gives decode times when there are B-frames
            long length = 0;
            boolean more = true;
            while (!stop && SystemClock.elapsedRealtime() < end) {
                while (more && times.size() < 16) {
                    int size = ex.readSampleData(buf, 0);
                    if (size < 0) { more = false; break; }
                    Frame f = new Frame();
                    f.data = new byte[size];
                    buf.position(0);
                    buf.get(f.data, 0, size);
                    buf.clear();
                    f.pts = Math.max(0, ex.getSampleTime() / 1000);
                    f.video = ex.getSampleTrackIndex() == video;
                    f.key = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                    if (f.video) times.add(f.pts);
                    length = Math.max(length, f.pts + 40);
                    queue.add(f);
                    ex.advance();
                }
                Frame f = queue.poll();
                if (f == null) break;
                long at = offset + (f.video ? times.poll() : f.pts + 500);
                long wait = start + at - SystemClock.elapsedRealtime();
                if (wait > 0) SystemClock.sleep(Math.min(wait, 1000));
                if (f.video) rtmp.video(f.data, f.key, at, (int) Math.max(0, offset + f.pts + 500 - at));
                else rtmp.audio(f.data, at);
                long left = Math.max(0, end - SystemClock.elapsedRealtime()) / 1000;
                status = String.format(Locale.US, "Streaming. Time left %d:%02d:%02d",
                        left / 3600, left % 3600 / 60, left % 60);
            }
            return offset + length + 500;
        } finally {
            ex.release();
        }
    }

    private static byte[] bytes(ByteBuffer b) {
        byte[] a = new byte[b.remaining()];
        b.duplicate().get(a);
        return a;
    }

    @Override public void onDestroy() { stop = true; }
}
