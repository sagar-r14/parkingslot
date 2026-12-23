import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class ParkingWebServer {

    private static final Map<String, Long> ACTIVE_SLOTS = new ConcurrentHashMap<>();

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", ex -> sendHtml(ex, buildPage()));
        server.createContext("/api/check-in", ex -> handleCheckIn(ex));
        server.createContext("/api/slots", ex -> handleSlots(ex));
        server.createContext("/qr", ex -> handleQr(ex));

        server.setExecutor(null);
        server.start();
        System.out.println("ParkingWebServer running on port " + port);
    }

    private static void handleCheckIn(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getRawQuery();
        String slot = "F1-C1";
        if (query != null && query.contains("slot=")) {
            slot = query.split("slot=")[1].split("&")[0];
        }
        ACTIVE_SLOTS.put(slot, System.currentTimeMillis());
        sendJson(ex, "{\"status\":\"checked-in\",\"slot\":\"" + slot + "\"}");
    }

    private static void handleSlots(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : ACTIVE_SLOTS.entrySet()) {
            if (!first) sb.append(",");
            sb.append("\"").append(e.getKey()).append("\":").append(e.getValue());
            first = false;
        }
        sb.append("}");
        sendJson(ex, sb.toString());
    }

    private static void handleQr(HttpExchange ex) throws IOException {
        Path qrPath = Path.of("payment_qr.png");
        if (!Files.exists(qrPath)) qrPath = Path.of("payment_qr");
        if (!Files.exists(qrPath)) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        byte[] bytes = Files.readAllBytes(qrPath);
        ex.getResponseHeaders().set("Content-Type", "image/png");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String buildPage() {
        return """
            <!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>
            <title>Smart City Parking (Java)</title>
            <style>body{font-family:system-ui;background:#f6f3fc;margin:0;padding:24px;color:#1b1630}
            .box{max-width:680px;margin:auto;background:#fff;border:1px solid #ddd6fe;border-radius:16px;padding:20px}
            button{background:#6d28d9;color:#fff;border:0;padding:10px 16px;border-radius:8px;font-weight:700;cursor:pointer}
            img{max-width:220px;margin-top:12px;border-radius:10px}</style></head>
            <body><div class=box><h2 style='color:#5b21b6;margin-top:0'>Smart City Parking — Live Java Server</h2>
            <input id=slot value='F1-C1' style='padding:9px;border-radius:8px;border:1px solid #ddd6fe'>
            <button onclick='checkIn()'>Check In / Start Timer</button>
            <pre id=out></pre>
            <img src='/qr' alt='Payment QR' onerror="this.style.display='none'"></div>
            <script>
            async function checkIn(){
              const s = encodeURIComponent(document.getElementById('slot').value);
              await fetch('/api/check-in?slot='+s);
              refresh();
            }
            async function refresh(){
              const r = await fetch('/api/slots');
              document.getElementById('out').textContent = JSON.stringify(await r.json(), null, 2);
            }
            refresh(); setInterval(refresh, 2000);
            </script></body></html>
            """;
    }

    private static void sendHtml(HttpExchange ex, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendJson(HttpExchange ex, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
