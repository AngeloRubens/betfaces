import java.io.RandomAccessFile;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Many simulated players against one node, on the same machine as the server: the numbers compare two
 * versions of the application, they are not the capacity of a production server.
 *
 * <pre>java Load.java serverPid serverLog holdSeconds serverSlip steps...</pre>
 */
public class Load {

    static final int SLOTS = 28;
    static final String BASE = "http://localhost:8080/";
    static final URI SOCKET = URI.create("ws://localhost:8080/ws/odds");

    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30)).build();

    static final AtomicLong BYTES = new AtomicLong();
    static final AtomicLong MESSAGES = new AtomicLong();
    static final AtomicInteger FAILED = new AtomicInteger();
    static final AtomicInteger CLOSED = new AtomicInteger();
    static final AtomicIntegerArray DELAYS = new AtomicIntegerArray(60_001);
    static volatile boolean measuring;

    /** Each slot's current match and prices, as the server last sent them. */
    static final Map<Integer, String[]> BOARD = new ConcurrentHashMap<>();

    static final Pattern STAMP = Pattern.compile("^\\{\"t\":(\\d+),");
    static final Pattern ENTRY = Pattern.compile("\"slot\":(\\d+),\"id\":\"([0-9-]+)\"");
    static final Pattern PRICE = Pattern.compile("\"odds\":\\{\"([A-Z]+)\":(\\d+)");

    static boolean serverSlip;

    static final class Player implements WebSocket.Listener {
        final Random random;
        final int width;
        final int[] picks;
        int first;
        int stake = 10;
        int revision;
        WebSocket socket;
        CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
        final StringBuilder partial = new StringBuilder();
        final boolean oracle;
        volatile boolean open;

        Player(int number) {
            oracle = number < 0;
            random = new Random(number);
            // Six players in ten on a phone, which shows few rows; three in ten with a slip.
            width = oracle ? SLOTS : random.nextInt(10) < 6 ? 5 : 12;
            first = oracle ? 0 : random.nextInt(SLOTS - width + 1);
            picks = oracle || random.nextInt(10) >= 3 ? new int[0]
                    : random.ints(0, SLOTS).distinct().limit(1 + random.nextInt(8)).toArray();
        }

        synchronized void send(String text) {
            sending = sending.handle((a, b) -> null).thenCompose(ignored -> socket.sendText(text, true));
        }

        void subscribe() {
            var slots = new java.util.TreeSet<Integer>();
            for (int i = 0; i < width; i++) {
                slots.add(first + i);
            }
            if (!serverSlip) {
                for (int pick : picks) {
                    slots.add(pick);
                }
            }
            send("{\"slots\":" + slots.toString().replace(" ", "") + "}");
        }

        void slip() {
            if (!serverSlip || picks.length == 0) {
                return;
            }
            var list = new ArrayList<String>();
            for (int pick : picks) {
                String[] match = BOARD.get(pick);
                if (match != null && match[1] != null) {
                    list.add("{\"match\":\"" + match[0] + "\",\"selection\":\"" + match[1] + "\",\"agreed\":" + match[2] + "}");
                }
            }
            send("{\"slip\":{\"rev\":" + ++revision + ",\"higher\":true,\"stake\":" + stake
                    + ",\"picks\":[" + String.join(",", list) + "]}}");
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                long now = System.currentTimeMillis();
                String text = partial.toString();
                partial.setLength(0);
                if (oracle) {
                    learn(text);
                }
                else {
                    BYTES.addAndGet(text.length());
                    MESSAGES.incrementAndGet();
                    Matcher stamp = STAMP.matcher(text);
                    if (measuring && stamp.find()) {
                        DELAYS.incrementAndGet((int) Math.clamp(now - Long.parseLong(stamp.group(1)), 0, 60_000));
                    }
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            lost();
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            lost();
        }

        private void lost() {
            if (open) {
                open = false;
                CLOSED.incrementAndGet();
            }
        }
    }

    static void learn(String message) {
        for (String chunk : message.split("(?=\\{\"slot\":)")) {
            Matcher entry = ENTRY.matcher(chunk);
            if (!entry.find()) {
                continue;
            }
            int slot = Integer.parseInt(entry.group(1));
            Matcher price = PRICE.matcher(chunk);
            String[] known = BOARD.get(slot);
            boolean same = known != null && known[0].equals(entry.group(2));
            if (price.find()) {
                BOARD.put(slot, new String[] {entry.group(2), price.group(1), price.group(2)});
            }
            else if (!same) {
                BOARD.put(slot, new String[] {entry.group(2), null, null});
            }
        }
    }

    static void connect(Player player, Semaphore room) throws InterruptedException {
        room.acquire();
        HTTP.newWebSocketBuilder().header("Origin", "http://localhost:8080").connectTimeout(Duration.ofSeconds(30))
                .buildAsync(SOCKET, player).whenComplete((socket, error) -> {
                    room.release();
                    if (error != null) {
                        FAILED.incrementAndGet();
                        return;
                    }
                    player.socket = socket;
                    player.open = true;
                    player.subscribe();
                    player.slip();
                });
    }

    /* Bets, placed as the page places them: over HTTP, with the identity of a first wallet call. */

    static final Map<String, String> FORM = new LinkedHashMap<>();
    static final Map<String, Integer> OUTCOMES = new ConcurrentHashMap<>();
    static final List<Long> BET_MILLIS = Collections.synchronizedList(new ArrayList<>());

    static void readForm() throws Exception {
        String page = HTTP.send(HttpRequest.newBuilder(URI.create(BASE)).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        Matcher form = Pattern.compile("<form id=\"slip\".*?</form>", Pattern.DOTALL).matcher(page);
        if (!form.find()) {
            throw new IllegalStateException("no slip form");
        }
        for (Matcher tag = Pattern.compile("<input[^>]*>").matcher(form.group()); tag.find();) {
            Matcher name = Pattern.compile("name=\"([^\"]*)\"").matcher(tag.group());
            Matcher value = Pattern.compile("value=\"([^\"]*)\"").matcher(tag.group());
            if (name.find()) {
                FORM.put(name.group(1), value.find() ? value.group(1) : "");
            }
        }
        Matcher button = Pattern.compile("<button id=\"slip:place\"[^>]*>").matcher(form.group());
        if (!button.find()) {
            throw new IllegalStateException("no button to play with");
        }
        Matcher render = Pattern.compile("\\bu:(?:&quot;|&#39;|\"|')([^\"'&]+)").matcher(button.group());
        FORM.put("jakarta.faces.partial.render", render.find() ? render.group(1).replaceAll("[ ,]+", " ") : "@all");
    }

    static CompletableFuture<HttpResponse<String>> post(Map<String, String> fields, String cookie) {
        StringBuilder body = new StringBuilder();
        fields.forEach((name, value) -> body.append(body.isEmpty() ? "" : "&")
                .append(URLEncoder.encode(name, StandardCharsets.UTF_8)).append('=')
                .append(URLEncoder.encode(value, StandardCharsets.UTF_8)));
        var request = HttpRequest.newBuilder(URI.create(BASE)).timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Faces-Request", "partial/ajax").header("Origin", "http://localhost:8080")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    static void bet(Random random) {
        var open = BOARD.values().stream().filter(match -> match[1] != null).toList();
        if (open.isEmpty()) {
            OUTCOMES.merge("no open market", 1, Integer::sum);
            return;
        }
        String[] match = open.get(random.nextInt(open.size()));
        var wallet = new LinkedHashMap<String, String>();
        for (String name : List.of("jakarta.faces.source", "jakarta.faces.partial.execute", "account:betfacesWallet")) {
            wallet.put(name, "account:betfacesWallet");
        }
        wallet.put("jakarta.faces.ViewState", "stateless");
        wallet.put("jakarta.faces.partial.ajax", "true");
        wallet.put("jakarta.faces.partial.render", "account:wallet");
        wallet.put("account_SUBMIT", "1");
        wallet.put("account", "account");
        long started = System.nanoTime();
        post(wallet, null).thenCompose(first -> {
            String cookie = first.headers().allValues("set-cookie").stream().filter(c -> c.startsWith("bf_id="))
                    .findFirst().map(c -> c.substring(0, c.indexOf(';'))).orElse(null);
            var fields = new LinkedHashMap<>(FORM);
            fields.put("slip:key", UUID.randomUUID().toString());
            fields.put("slip:legs", match[0] + ":" + match[1] + ":" + match[2]);
            fields.put("slip:stake_input", "10");
            fields.put("slip:stake_hinput", "10");
            fields.put("slip:higher_input", "on");
            fields.put("slip:higher", "on");
            fields.put("jakarta.faces.partial.ajax", "true");
            fields.put("jakarta.faces.source", "slip:place");
            fields.put("jakarta.faces.partial.execute", "@all");
            fields.put("slip:place", "slip:place");
            return post(fields, cookie);
        }).whenComplete((reply, error) -> {
            BET_MILLIS.add((System.nanoTime() - started) / 1_000_000);
            String outcome = error != null ? "error " + error.getClass().getSimpleName()
                    : reply.statusCode() != 200 ? "status " + reply.statusCode()
                    : reply.body().contains("Giocata ricevuta") ? "placed" : "refused";
            OUTCOMES.merge(outcome, 1, Integer::sum);
        });
    }

    /* The server process, and what it logs about its ticks. */

    static long cpuTicks(String pid) throws Exception {
        String stat = Files.readString(Path.of("/proc", pid, "stat"));
        String[] fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
        return Long.parseLong(fields[11]) + Long.parseLong(fields[12]);
    }

    static long heapKb(String pid) throws Exception {
        var process = new ProcessBuilder("jcmd", pid, "GC.heap_info").redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes());
        process.waitFor();
        long used = 0;
        // G1 says "garbage-first heap total …, used …"; other collectors list one line a space.
        for (Matcher m = Pattern.compile("(?m)^ *(?:garbage-first heap|def new generation|tenured generation|PSYoungGen|ParOldGen) +total.*?used (\\d+)K").matcher(out); m.find();) {
            used += Long.parseLong(m.group(1));
        }
        return used;
    }

    static final Pattern STATS = Pattern.compile("STATS at=(\\d+) clients=(\\d+) tick=([0-9,]+) late=([0-9,]+)");

    static String ticks(String log, long from, long to) throws Exception {
        var took = new ArrayList<Integer>();
        var late = new ArrayList<Integer>();
        String text;
        try (var file = new RandomAccessFile(log, "r")) {
            byte[] all = new byte[(int) file.length()];
            file.readFully(all);
            text = new String(all, StandardCharsets.UTF_8);
        }
        for (Matcher m = STATS.matcher(text); m.find();) {
            long at = Long.parseLong(m.group(1));
            if (at > from && at <= to) {
                for (String value : m.group(3).split(",")) {
                    took.add(Integer.parseInt(value));
                }
                for (String value : m.group(4).split(",")) {
                    late.add(Integer.parseInt(value));
                }
            }
        }
        if (took.isEmpty()) {
            return "tickMs=none";
        }
        Collections.sort(took);
        Collections.sort(late);
        return "ticks=" + took.size() + " tickMs_p50=" + took.get(took.size() / 2) + " tickMs_max=" + took.getLast()
                + " lateMs_p50=" + late.get(late.size() / 2) + " lateMs_max=" + late.getLast();
    }

    static String percentile(int wanted) {
        long total = 0;
        for (int i = 0; i < DELAYS.length(); i++) {
            total += DELAYS.get(i);
        }
        long seen = 0;
        for (int i = 0; i < DELAYS.length(); i++) {
            seen += DELAYS.get(i);
            if (total > 0 && seen * 100 >= total * wanted) {
                return String.valueOf(i);
            }
        }
        return "none";
    }

    public static void main(String[] args) throws Exception {
        String pid = args[0];
        String log = args[1];
        int hold = Integer.parseInt(args[2]);
        serverSlip = Boolean.parseBoolean(args[3]);
        var room = new Semaphore(100);
        var oracle = new Player(-1);
        connect(oracle, room);
        for (int i = 0; i < 100 && BOARD.size() < SLOTS; i++) {
            Thread.sleep(100);
        }
        readForm();
        var players = new ArrayList<Player>();
        var random = new Random(1);
        System.out.println("LOAD load generator and server share this runner: compare versions, not capacity");
        for (int arg = 4; arg < args.length; arg++) {
            int step = Integer.parseInt(args[arg]);
            long ramp = System.nanoTime();
            while (players.size() < step) {
                var player = new Player(players.size());
                players.add(player);
                connect(player, room);
                if (players.size() % 25 == 0) {
                    Thread.sleep(100);
                }
            }
            room.acquire(100);
            room.release(100);
            long rampSeconds = (System.nanoTime() - ramp) / 1_000_000_000;
            Thread.sleep(8_000);

            for (int i = 0; i < DELAYS.length(); i++) {
                DELAYS.set(i, 0);
            }
            long bytes = BYTES.get(), messages = MESSAGES.get();
            OUTCOMES.clear();
            BET_MILLIS.clear();
            long cpu = cpuTicks(pid), own = cpuTicks(String.valueOf(ProcessHandle.current().pid()));
            long from = System.currentTimeMillis(), started = System.nanoTime(), heap = 0;
            measuring = true;
            int bettors = step / 20;
            int placed = 0;
            for (int second = 1; second <= hold; second++) {
                // Each second a thirtieth of the players scroll, or type another stake.
                for (int i = second % 30; i < players.size(); i += 30) {
                    var player = players.get(i);
                    if (!player.open) {
                        continue;
                    }
                    if (player.picks.length > 0 && random.nextBoolean()) {
                        player.stake = 1 + random.nextInt(100);
                        player.slip();
                    }
                    else {
                        player.first = random.nextInt(SLOTS - player.width + 1);
                        player.subscribe();
                    }
                }
                while (placed < bettors * second / hold) {
                    bet(random);
                    placed++;
                }
                if (second % 5 == 0) {
                    heap = Math.max(heap, heapKb(pid));
                }
                long next = started + second * 1_000_000_000L - System.nanoTime();
                if (next > 0) {
                    TimeUnit.NANOSECONDS.sleep(next);
                }
            }
            measuring = false;
            double seconds = (System.nanoTime() - started) / 1e9;
            long to = System.currentTimeMillis();
            double serverCpu = (cpuTicks(pid) - cpu) / 100.0 / seconds * 100;
            double ownCpu = (cpuTicks(String.valueOf(ProcessHandle.current().pid())) - own) / 100.0 / seconds * 100;
            long open = players.stream().filter(p -> p.open).count();
            Thread.sleep(6_000); // the server logs its ticks every five
            var betTimes = new ArrayList<>(BET_MILLIS);
            Collections.sort(betTimes);
            System.out.println("LOAD step=" + step + " open=" + open + " rampS=" + rampSeconds
                    + " serverCpu%=" + Math.round(serverCpu) + " heapMaxMB=" + heap / 1024
                    + " bytesPerS=" + Math.round((BYTES.get() - bytes) / seconds)
                    + " messagesPerS=" + Math.round((MESSAGES.get() - messages) / seconds)
                    + " " + ticks(log, from, to + 5_000)
                    + " delayMs_p50=" + percentile(50) + " p95=" + percentile(95) + " p99=" + percentile(99)
                    + " failedConnects=" + FAILED.get() + " closed=" + CLOSED.get()
                    + " bets=" + OUTCOMES + " betMs_p95=" + (betTimes.isEmpty() ? "none" : betTimes.get(betTimes.size() * 95 / 100))
                    + " generatorCpu%=" + Math.round(ownCpu));
        }
        System.exit(0);
    }
}
