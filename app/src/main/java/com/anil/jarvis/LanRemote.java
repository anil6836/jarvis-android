package com.anil.jarvis;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 📱 Another phone / tablet as the pro camera's remote (camera + studio build 8): while he keeps it on, a tiny web
 * page on this phone (same Wi-Fi only) with the live picture and 📸 ⏱️ 🎬 ➖ ➕; its address carries a 6-digit key
 * shown only on the camera screen. Off when he turns it off or leaves the camera. Nothing goes to the internet.
 */
final class LanRemote {
    interface Host {
        /** The newest small JPEG of the camera screen (or null). */
        byte[] picture();
        /** A button pressed there (shot / timer / rec / zin / zout): what to show back. */
        String act(String action);
    }

    private final Host host;
    private final String key = ProExtras.key(new SecureRandom());
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final List<Socket> open = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger watching = new AtomicInteger();
    private ServerSocket server;
    private volatile boolean on;
    private String address = "";

    LanRemote(Host h) { host = h; }

    /** Starts; the page's address (http://192.168.x.y:port/?k=…), or null when there is no Wi-Fi address. */
    String start() throws Exception {
        String ip = wifiIp();
        if (ip == null) return null;
        server = new ServerSocket(0);
        on = true;
        address = "http://" + ip + ":" + server.getLocalPort() + "/?k=" + key;
        Thread t = new Thread(this::accept, "jarvis-cam-remote");
        t.setDaemon(true);
        t.start();
        return address;
    }

    String address() { return address; }
    boolean on() { return on; }
    int watching() { return watching.get(); }

    void stop() {
        on = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        synchronized (open) { for (Socket s : open) try { s.close(); } catch (Exception ignored) {} open.clear(); }
        pool.shutdownNow();
    }

    private void accept() {
        while (on) {
            try {
                Socket s = server.accept();
                s.setSoTimeout(15_000);
                open.add(s);
                pool.execute(() -> serve(s));
            } catch (Exception e) {
                if (!on) return;
            }
        }
    }

    private void serve(Socket s) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String first = in.readLine();
            if (first == null) return;
            String l;
            while ((l = in.readLine()) != null && !l.isEmpty()) { /* (headers: not needed) */ }
            String[] parts = first.split(" ");
            if (parts.length < 2 || !parts[0].equals("GET")) { reply(s, 405, "text/plain", "no".getBytes(StandardCharsets.UTF_8)); return; }
            String target = parts[1];
            int q = target.indexOf('?');
            String path = q < 0 ? target : target.substring(0, q), query = q < 0 ? "" : target.substring(q + 1);
            if (!ProExtras.keyOk(query, key)) { reply(s, 403, "text/plain; charset=utf-8", "Jarvis: తాళం తప్పు (కెమెరా స్క్రీన్‌లో ఉన్న అడ్రస్ వాడండి)".getBytes(StandardCharsets.UTF_8)); return; }
            switch (path) {
                case "/": reply(s, 200, "text/html; charset=utf-8", ProExtras.page(key).getBytes(StandardCharsets.UTF_8)); break;
                case "/live": live(s); break;
                case "/do": {
                    String a = ProExtras.action(query);
                    String said = a == null ? "?" : host.act(a);
                    reply(s, 200, "text/plain; charset=utf-8", (said == null ? "సరే" : said).getBytes(StandardCharsets.UTF_8));
                    break;
                }
                default: reply(s, 404, "text/plain", "no".getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        } finally {
            open.remove(s);
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private void live(Socket s) throws Exception {
        if (watching.incrementAndGet() > 2) { watching.decrementAndGet(); reply(s, 429, "text/plain", "busy".getBytes(StandardCharsets.UTF_8)); return; }
        try {
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Type: multipart/x-mixed-replace; boundary=jarvisframe\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            byte[] last = null;
            while (on && !s.isClosed()) {
                byte[] j = host.picture();
                if (j != null && j != last) {
                    o.write(("--jarvisframe\r\nContent-Type: image/jpeg\r\nContent-Length: " + j.length + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    o.write(j);
                    o.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    o.flush();
                    last = j;
                }
                Thread.sleep(120);
            }
        } finally {
            watching.decrementAndGet();
        }
    }

    private static void reply(Socket s, int code, String type, byte[] body) throws Exception {
        OutputStream o = s.getOutputStream();
        String status = code == 200 ? "OK" : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : code == 429 ? "Busy" : "Error";
        o.write(("HTTP/1.1 " + code + " " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        o.write(body);
        o.flush();
    }

    /** This phone's address on the local network (Wi-Fi or its own hotspot), or null. */
    static String wifiIp() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName() == null ? "" : ni.getName();
                for (InetAddress ad : Collections.list(ni.getInetAddresses())) {
                    if (!(ad instanceof Inet4Address) || !ad.isSiteLocalAddress()) continue;
                    if (n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap")) return ad.getHostAddress();
                    if (fallback == null && !n.startsWith("rmnet") && !n.startsWith("ccmni")) fallback = ad.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return fallback;
    }
}
