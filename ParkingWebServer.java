import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ParkingWebServer {

    enum VehicleType {
        TWO_WHEELER(20.0, "Bike"),
        FOUR_WHEELER(50.0, "Car");
        final double hourlyRate;
        final String label;
        VehicleType(double rate, String label) { this.hourlyRate = rate; this.label = label; }
    }

    static class Slot {
        final int floor;
        final int slotNum;
        final String id;
        final VehicleType type;
        String plate;
        LocalDateTime entry;
        Slot(int floor, int slotNum, VehicleType type) {
            this.floor = floor;
            this.slotNum = slotNum;
            this.id = "F" + floor + "-S" + slotNum;
            this.type = type;
        }
    }

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final List<Slot> SLOTS = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, Slot> ACTIVE = new ConcurrentHashMap<>();
    private static int floorCount = 0;
    private static double revenue = 0.0;

    static {
        addFloor(2, 2);
        addFloor(2, 2);
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", ex -> sendHtml(ex, page()));
        server.createContext("/api/state", ex -> handleState(ex));
        server.createContext("/api/add-floor", ex -> handleAddFloor(ex));
        server.createContext("/api/park", ex -> handlePark(ex));
        server.createContext("/api/exit", ex -> handleExit(ex));
        server.createContext("/qr", ex -> handleQr(ex));

        server.setExecutor(null);
        server.start();
    }

    private static synchronized void addFloor(int bike, int car) {
        floorCount++;
        int n = 0;
        for (int i = 0; i < bike; i++) SLOTS.add(new Slot(floorCount, ++n, VehicleType.TWO_WHEELER));
        for (int i = 0; i < car; i++) SLOTS.add(new Slot(floorCount, ++n, VehicleType.FOUR_WHEELER));
    }

    private static Map<String, String> queryMap(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return m;
        for (String part : q.split("&")) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2) m.put(kv[0], kv[1].replace("+", " "));
        }
        return m;
    }

    private static void handleAddFloor(HttpExchange ex) throws IOException {
        Map<String, String> q = queryMap(ex);
        int bike = parseInt(q.get("bike"), 2);
        int car = parseInt(q.get("car"), 2);
        addFloor(Math.max(0, bike), Math.max(0, car));
        handleState(ex);
    }

    private static void handlePark(HttpExchange ex) throws IOException {
        Map<String, String> q = queryMap(ex);
        String plate = q.getOrDefault("plate", "").trim().toUpperCase();
        VehicleType type = "CAR".equalsIgnoreCase(q.get("type")) ? VehicleType.FOUR_WHEELER : VehicleType.TWO_WHEELER;
        if (plate.isEmpty()) { sendJson(ex, "{\"error\":\"Enter a plate number\"}"); return; }
        if (ACTIVE.containsKey(plate)) { sendJson(ex, "{\"error\":\"Already parked\"}"); return; }

        synchronized (SLOTS) {
            for (Slot s : SLOTS) {
                if (s.plate == null && s.type == type) {
                    s.plate = plate;
                    s.entry = LocalDateTime.now();
                    ACTIVE.put(plate, s);
                    sendJson(ex, "{\"ok\":true,\"slot\":\"" + s.id + "\"}");
                    return;
                }
            }
        }
        sendJson(ex, "{\"error\":\"No free " + type.label + " slot\"}");
    }

    private static void handleExit(HttpExchange ex) throws IOException {
        Map<String, String> q = queryMap(ex);
        String plate = q.getOrDefault("plate", "").trim().toUpperCase();
        Slot s = ACTIVE.remove(plate);
        if (s == null || s.entry == null) { sendJson(ex, "{\"error\":\"Vehicle not found\"}"); return; }

        long mins = Math.max(1, Duration.between(s.entry, LocalDateTime.now()).toMinutes());
        long hours = (mins + 59) / 60;
        double fee = hours * s.type.hourlyRate;
        synchronized (SLOTS) {
            revenue += fee;
            s.plate = null;
            s.entry = null;
        }
        sendJson(ex, "{\"ok\":true,\"plate\":\"" + plate + "\",\"hours\":" + hours + ",\"fee\":" + fee + "}");
    }

    private static void handleState(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{\"floors\":" + floorCount + ",\"revenue\":" + revenue + ",\"slots\":[");
        synchronized (SLOTS) {
            for (int i = 0; i < SLOTS.size(); i++) {
                Slot s = SLOTS.get(i);
                if (i > 0) sb.append(",");
                String elapsed = s.entry == null ? "--:--:--" : fmtDur(Duration.between(s.entry, LocalDateTime.now()));
                sb.append("{\"id\":\"").append(s.id).append("\"")
                  .append(",\"floor\":").append(s.floor)
                  .append(",\"type\":\"").append(s.type.label).append("\"")
                  .append(",\"rate\":").append((int) s.type.hourlyRate)
                  .append(",\"plate\":").append(s.plate == null ? "null" : "\"" + s.plate + "\"")
                  .append(",\"elapsed\":\"").append(elapsed).append("\"}");
            }
        }
        sb.append("]}");
        sendJson(ex, sb.toString());
    }

    private static String fmtDur(Duration d) {
        long sec = Math.max(0, d.getSeconds());
        return String.format("%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
    }

    private static void handleQr(HttpExchange ex) throws IOException {
        for (String name : List.of("payment_qr.jpg", "payment_qr.png", "payment_qr", "image.png")) {
            Path p = Path.of(name);
            if (Files.exists(p) && Files.isRegularFile(p)) {
                byte[] b = Files.readAllBytes(p);
                ex.getResponseHeaders().set("Content-Type", name.endsWith(".jpg") ? "image/jpeg" : "image/png");
                ex.sendResponseHeaders(200, b.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(b); }
                return;
            }
        }
        ex.sendResponseHeaders(404, -1);
    }

    private static int parseInt(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    private static String page() {
        return """
<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>
<title>Smart City Parking Allocator</title>
<style>
body{font-family:system-ui;margin:0;padding:18px;background:linear-gradient(180deg,#fff,#f3e8ff);color:#2e1065}
.bar{display:flex;flex-wrap:wrap;gap:10px;align-items:center;background:#fff;border:1px solid #c4b5fd;border-radius:12px;padding:12px;margin-bottom:14px}
button{background:#7e22ce;color:#fff;border:0;border-radius:8px;padding:9px 14px;font-weight:700;cursor:pointer}
input,select{padding:8px;border:1px solid #c4b5fd;border-radius:8px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(190px,1fr));gap:12px}
.card{background:#faf5ff;border:2px solid #10b981;border-radius:12px;padding:12px}
.occ{background:#f3e8ff;border-color:#9333ea}
#msg{font-weight:700;color:#581c87;margin:10px 0}
img{max-width:220px;border-radius:10px;margin-top:10px}
</style></head><body>
<div class=bar>
  <strong id=stats>Loading...</strong>
  <input id=plate placeholder='Plate (KA06AB1234)'>
  <select id=type><option value=BIKE>Bike (Rs.20/hr)</option><option value=CAR>Car (Rs.50/hr)</option></select>
  <button onclick=park()>Park Vehicle</button>
  <button onclick=exitVeh()>Exit & Bill</button>
  <input id=bike type=number value=2 min=0 style='width:58px' title='Bike slots'>
  <input id=car type=number value=2 min=0 style='width:58px' title='Car slots'>
  <button onclick=addFloor()>+ Add Floor</button>
</div>
<div id=msg></div>
<div class=grid id=grid></div>
<img src='/qr' alt='Payment QR' onerror="this.style.display='none'">
<script>
async function load(){
  const d = await (await fetch('/api/state')).json();
  const free = d.slots.filter(s=>!s.plate).length;
  document.getElementById('stats').textContent =
    `Floors: ${d.floors} | Free: ${free}/${d.slots.length} | Revenue: Rs. ${d.revenue.toFixed(2)}`;
  document.getElementById('grid').innerHTML = d.slots.map(s=>`
    <div class='card ${s.plate?"occ":""}'>
      <div><b>${s.id}</b> (${s.type})</div>
      <div>Status: ${s.plate?"OCCUPIED":"AVAILABLE"}</div>
      <div>Vehicle: ${s.plate||"-"}</div>
      <div>Timer: ${s.elapsed}</div>
    </div>`).join('');
}
async function park(){
  const p = encodeURIComponent(document.getElementById('plate').value);
  const t = document.getElementById('type').value;
  const r = await (await fetch(`/api/park?plate=${p}&type=${t}`)).json();
  document.getElementById('msg').textContent = r.error || `Parked at ${r.slot}`;
  load();
}
async function exitVeh(){
  const p = encodeURIComponent(document.getElementById('plate').value);
  const r = await (await fetch(`/api/exit?plate=${p}`)).json();
  document.getElementById('msg').textContent = r.error || `Exited ${r.plate} | ${r.hours} hr | Rs. ${r.fee}`;
  load();
}
async function addFloor(){
  const b = document.getElementById('bike').value;
  const c = document.getElementById('car').value;
  await fetch(`/api/add-floor?bike=${b}&car=${c}`);
  load();
}
load(); setInterval(load, 1000);
</script></body></html>
""";
    }

    private static void sendHtml(HttpExchange ex, String html) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    private static void sendJson(HttpExchange ex, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
