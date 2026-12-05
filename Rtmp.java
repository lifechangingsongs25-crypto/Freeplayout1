package com.freeplayout;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.SSLSocketFactory;

/** Minimal RTMP/RTMPS publisher for H.264 + AAC. */
public class Rtmp implements Closeable {
    private Socket sock;
    private OutputStream out;
    private volatile boolean dead;

    public Rtmp(String url, String key) throws IOException, InterruptedException {
        URI u = URI.create(url);
        boolean tls = "rtmps".equals(u.getScheme());
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 1935);
        sock = tls ? SSLSocketFactory.getDefault().createSocket() : new Socket();
        sock.connect(new InetSocketAddress(u.getHost(), port), 15000);
        sock.setSoTimeout(15000);
        out = new BufferedOutputStream(sock.getOutputStream(), 65536);
        DataInputStream in = new DataInputStream(sock.getInputStream());
        byte[] c1 = new byte[1536];
        out.write(3); out.write(c1); out.flush();
        in.readByte();
        byte[] s1 = new byte[1536], s2 = new byte[1536];
        in.readFully(s1); out.write(s1); out.flush(); in.readFully(s2);
        sock.setSoTimeout(0);
        Thread reader = new Thread(() -> {
            byte[] b = new byte[4096];
            try { while (in.read(b) >= 0) { } } catch (IOException ignored) { }
            dead = true;
        });
        reader.setDaemon(true);
        reader.start();

        String app = u.getPath().substring(1);
        send(2, 1, 0, 0, new byte[]{0, 0, 16, 0}); // chunk size 4096
        Amf a = new Amf().str("connect").num(1);
        a.d.write(3);
        a.prop("app", app).prop("type", "nonprivate").prop("tcUrl", url);
        a.d.write(new byte[]{0, 0, 9});
        send(3, 20, 0, 0, a.bytes());
        out.flush(); Thread.sleep(1000);
        send(3, 20, 0, 0, new Amf().str("releaseStream").num(2).nul().str(key).bytes());
        send(3, 20, 0, 0, new Amf().str("FCPublish").num(3).nul().str(key).bytes());
        send(3, 20, 0, 0, new Amf().str("createStream").num(4).nul().bytes());
        out.flush(); Thread.sleep(1000);
        send(3, 20, 1, 0, new Amf().str("publish").num(5).nul().str(key).str("live").bytes());
        out.flush(); Thread.sleep(1000);
        if (dead) throw new IOException("Server refused the stream");
    }

    private static class Amf {
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        final DataOutputStream d = new DataOutputStream(buf);
        Amf str(String s) throws IOException { d.write(2); d.writeUTF(s); return this; }
        Amf num(double n) throws IOException { d.write(0); d.writeDouble(n); return this; }
        Amf nul() throws IOException { d.write(5); return this; }
        Amf prop(String k, String v) throws IOException { d.writeUTF(k); return str(v); }
        byte[] bytes() { return buf.toByteArray(); }
    }

    private void int3(int v) throws IOException { out.write(v >>> 16); out.write(v >>> 8); out.write(v); }
    private void int4(long v) throws IOException { out.write((int) (v >>> 24)); int3((int) v); }

    private void send(int chunk, int type, int stream, long time, byte[] data) throws IOException {
        if (dead) throw new IOException("Connection closed");
        boolean ext = time >= 0xFFFFFF; // needed after about 4.6 hours
        out.write(chunk);
        int3(ext ? 0xFFFFFF : (int) time);
        int3(data.length);
        out.write(type);
        out.write(stream); out.write(0); out.write(0); out.write(0);
        if (ext) int4(time);
        for (int p = 0; p < data.length; p += 4096) {
            if (p > 0) { out.write(0xC0 | chunk); if (ext) int4(time); }
            out.write(data, p, Math.min(4096, data.length - p));
        }
    }

    /** Splits an Annex B buffer into NAL units. */
    private static java.util.List<byte[]> nals(byte[] b) {
        java.util.List<byte[]> list = new java.util.ArrayList<>();
        int start = -1;
        for (int i = 0; i + 2 < b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (start >= 0) {
                    int end = i;
                    while (end > start && b[end - 1] == 0) end--;
                    list.add(java.util.Arrays.copyOfRange(b, start, end));
                }
                start = i + 3;
                i += 2;
            }
        }
        if (start >= 0) list.add(java.util.Arrays.copyOfRange(b, start, b.length));
        return list;
    }

    public void videoConfig(byte[] spsAnnexB, byte[] ppsAnnexB, long time) throws IOException {
        byte[] sps = nals(spsAnnexB).get(0), pps = nals(ppsAnnexB).get(0);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        d.write(new byte[]{0x17, 0, 0, 0, 0, 1, sps[1], sps[2], sps[3], (byte) 0xFF, (byte) 0xE1});
        d.writeShort(sps.length); d.write(sps);
        d.write(1); d.writeShort(pps.length); d.write(pps);
        send(6, 9, 1, time, b.toByteArray());
    }

    public void video(byte[] annexB, boolean key, long dts, int cts) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        d.write(key ? 0x17 : 0x27); d.write(1);
        d.write(cts >>> 16); d.write(cts >>> 8); d.write(cts);
        for (byte[] n : nals(annexB)) { d.writeInt(n.length); d.write(n); }
        send(6, 9, 1, dts, b.toByteArray());
        out.flush();
    }

    private void audioTag(int kind, byte[] data, long time) throws IOException {
        byte[] p = new byte[data.length + 2];
        p[0] = (byte) 0xAF; p[1] = (byte) kind;
        System.arraycopy(data, 0, p, 2, data.length);
        send(4, 8, 1, time, p);
    }

    public void audioConfig(byte[] asc, long time) throws IOException { audioTag(0, asc, time); }
    public void audio(byte[] aac, long time) throws IOException { audioTag(1, aac, time); out.flush(); }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) { }
    }
}
