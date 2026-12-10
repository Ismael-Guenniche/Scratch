package dev.scratchwheel;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Descarga en bloque de letras (Ajustes → LETRAS, solo en la versión personal).
 *
 * Fiable porque:
 *  - Cada canción tiene un estado (descargada, ya tenía letra, sin letra, error, pendiente) guardado en
 *    lyrics/estado.tsv. Es un diario de solo añadir: si la app se cierra a mitad, no se pierde nada y la siguiente
 *    vez sigue por donde iba.
 *  - Los errores de red, límite de peticiones (429) y servidor (5xx) se reintentan con espera. Solo un 404 o una
 *    respuesta sin letra cuenta como «sin letra» (antes un error temporal se apuntaba como «no encontrada» para siempre).
 *  - Un registro con fecha en lyrics/registro.txt, y una lista legible en lyrics/checklist.txt. Ambas se pueden
 *    compartir desde Ajustes → LETRAS → COMPARTIR.
 *  - Peticiones de una en una, con pausa entre ellas, para no saturar lrclib.net.
 */
final class LyricsBulk {
    private static final String TAG_RUN = "INICIO";
    private static final long PAUSE_MS = 800;          // pausa entre peticiones
    private static final long LOG_MAX = 300L * 1024;   // al pasarlo, el registro se guarda como registro.1.txt
    private static final int SHARE_LOG_MAX = 200 * 1024;
    private static final int MAX_TRIES = 3;
    private static final String UA = "Scratch-personal (uso propio; https://github.com/Ismael-Guenniche/Scratch)";

    static volatile boolean running;
    private static volatile boolean cancel;
    static volatile int total;
    static volatile int done;
    static volatile int ok;        // descargadas en esta pasada
    static volatile int embedded;  // ya tenían letra (guardada o incrustada)
    static volatile int none;      // sin letra en lrclib
    static volatile int errors;    // fallaron tras reintentar
    static volatile int skipped;   // saltadas (ya estaban o ya se sabía que no había)

    private static final Object LOCK = new Object();
    private static Map<String, LyricsPlan.Entry> state;

    private LyricsBulk() {
    }

    static boolean running() {
        return running;
    }

    static void stop() {
        cancel = true;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "lyrics");
        d.mkdirs();
        return d;
    }

    static File checklistFile(Context c) {
        return new File(dir(c), "checklist.txt");
    }

    static File logFile(Context c) {
        return new File(dir(c), "registro.txt");
    }

    private static File stateFile(Context c) {
        return new File(dir(c), "estado.tsv");
    }

    /** Lanza la descarga en segundo plano. retryNone: vuelve a buscar también las que ya dieron «sin letra». */
    static void start(Context ctx, final boolean retryNone) {
        synchronized (LOCK) {
            if (running) {
                return;
            }
            running = true;
        }
        final Context c = ctx.getApplicationContext();
        final List<Player.Track> list = new ArrayList<Player.Track>(Player.I.tracks);
        cancel = false;
        total = list.size();
        done = 0;
        ok = 0;
        embedded = 0;
        none = 0;
        errors = 0;
        skipped = 0;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    loadState(c);
                    log(c, TAG_RUN, "canciones=" + list.size() + " reintentar_sin_letra=" + retryNone);
                    for (Player.Track t : list) {
                        if (cancel) {
                            break;
                        }
                        try {
                            one(c, t, retryNone);
                        } catch (Throwable e) {
                            setStatus(c, t, LyricsPlan.ERROR, 0, "excepción " + e.getClass().getSimpleName());
                            log(c, "ERROR", label(t) + " — excepción " + e);
                            errors++;
                        }
                        done++;
                    }
                    compact(c);
                    log(c, "FIN", "descargadas=" + ok + " ya_tenian=" + embedded + " sin_letra=" + none
                            + " errores=" + errors + (cancel ? " (parada por el usuario)" : ""));
                    writeChecklist(c, list);
                } catch (Throwable e) {
                    log(c, "ERROR", "la descarga se paró: " + e);
                } finally {
                    running = false;
                }
            }
        }, "letras-en-bloque").start();
    }

    private static void one(Context c, Player.Track t, boolean retryNone) throws IOException {
        Uri u = t.uri;
        String key = u.toString();
        LyricsPlan.Entry e = entry(key);
        if (e != null && (LyricsPlan.OK.equals(e.status) || LyricsPlan.EMBEBIDA.equals(e.status))) {
            skipped++;
            return;
        }
        if (e != null && LyricsPlan.NONE.equals(e.status) && !retryNone) {
            skipped++;
            return;
        }
        if (LyricsStore.hasOwn(c, u) || !LyricsStore.embeddedOnly(c, u).isEmpty()) {
            setStatus(c, t, LyricsPlan.EMBEBIDA, 0, "");
            embedded++;
            return;
        }
        String artist = Groups.artistOf(t.artist, t.name);
        String title = Groups.titleOf(t.title, t.name);
        if (artist.length() == 0 || title.length() == 0) {
            setStatus(c, t, LyricsPlan.NONE, 0, "sin artista o título");
            log(c, "SIN_LETRA", label(t) + " — no hay artista o título");
            none++;
            return;
        }
        int tries = e == null ? 0 : e.tries;
        for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
            if (cancel) {
                return; // queda como estaba: se retomará en la próxima descarga
            }
            try {
                String text = lookup(title, artist, t.album, (int) (t.durMs / 1000));
                tries++;
                if (text != null) {
                    LyricsStore.save(c, u, text);
                    boolean synced = LyricsReader.parseLrc(text).size() > 0;
                    setStatus(c, t, LyricsPlan.OK, tries, synced ? "sincronizada" : "sin tiempos");
                    log(c, "OK", label(t) + " — " + (synced ? "con tiempos" : "sin tiempos"));
                    ok++;
                } else {
                    setStatus(c, t, LyricsPlan.NONE, tries, "lrclib no tiene letra");
                    log(c, "SIN_LETRA", label(t));
                    none++;
                }
                pause();
                return;
            } catch (Retry r) {
                log(c, "REINTENTO", label(t) + " — " + r.getMessage() + " (intento " + attempt + " de " + MAX_TRIES + ")");
                if (attempt == MAX_TRIES) {
                    tries++;
                    setStatus(c, t, LyricsPlan.ERROR, tries, r.getMessage());
                    log(c, "ERROR", label(t) + " — " + r.getMessage());
                    errors++;
                    return;
                }
                sleepCancellable(r.code == 429 ? 60000 : (attempt == 1 ? 5000 : 20000));
            } catch (IOException ex) {
                log(c, "REINTENTO", label(t) + " — sin conexión o tiempo agotado (intento " + attempt + ")");
                if (attempt == MAX_TRIES) {
                    tries++;
                    setStatus(c, t, LyricsPlan.ERROR, tries, "sin conexión");
                    log(c, "ERROR", label(t) + " — sin conexión");
                    errors++;
                    return;
                }
                sleepCancellable(attempt == 1 ? 5000 : 20000);
            }
        }
    }

    /** Un intento de búsqueda. Devuelve la letra o null si lrclib no tiene. Lanza Retry para reintentar. */
    private static String lookup(String title, String artist, String album, int durSec) throws IOException {
        List<String> titles = LyricsPlan.titleCandidates(title);
        List<String> artists = LyricsPlan.artistCandidates(artist);
        for (String ti : titles) {
            for (String ar : artists) {
                StringBuilder q = new StringBuilder("https://lrclib.net/api/get?track_name=");
                q.append(enc(ti)).append("&artist_name=").append(enc(ar));
                if (album.length() > 0) {
                    q.append("&album_name=").append(enc(album));
                }
                if (durSec > 0) {
                    q.append("&duration=").append(durSec);
                }
                Resp r = get(q.toString());
                if (r.code == 200) {
                    String text = textOf(parseObject(r.body));
                    if (text != null) {
                        return text;
                    }
                } else if (LyricsPlan.retryableCode(r.code)) {
                    throw new Retry(r.code, "lrclib respondió " + r.code);
                }
            }
        }
        // Búsqueda libre, con el primer nombre que se tenga; se elige el resultado de la duración correcta.
        Resp r = get("https://lrclib.net/api/search?q=" + enc(artists.get(0) + " " + titles.get(0)));
        if (LyricsPlan.retryableCode(r.code)) {
            throw new Retry(r.code, "búsqueda: lrclib respondió " + r.code);
        }
        if (r.code != 200) {
            return null;
        }
        JSONArray arr;
        try {
            arr = new JSONArray(r.body);
        } catch (JSONException ex) {
            throw new IOException("respuesta no válida de lrclib");
        }
        List<LyricsPlan.Cand> cands = new ArrayList<LyricsPlan.Cand>();
        List<JSONObject> objs = new ArrayList<JSONObject>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            objs.add(o);
            cands.add(new LyricsPlan.Cand(o.optDouble("duration", 0), textOf(o) != null
                    && o.optString("syncedLyrics", "").length() > 0, o.optString("plainLyrics", "").length() > 0));
        }
        int idx = LyricsPlan.pick(cands, durSec);
        return idx < 0 ? null : textOf(objs.get(idx));
    }

    private static JSONObject parseObject(String body) throws IOException {
        try {
            return new JSONObject(body);
        } catch (JSONException ex) {
            throw new IOException("respuesta no válida de lrclib");
        }
    }

    private static String textOf(JSONObject o) {
        String s = o.optString("syncedLyrics", "");
        if (s.length() > 0 && !"null".equals(s)) {
            return s;
        }
        s = o.optString("plainLyrics", "");
        return s.length() > 0 && !"null".equals(s) ? s : null;
    }

    private static final class Resp {
        final int code;
        final String body;

        Resp(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /** Error que merece reintentar (límite de peticiones o servidor). */
    private static final class Retry extends IOException {
        final int code;

        Retry(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    private static Resp get(String url) throws IOException {
        pace();
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setRequestProperty("User-Agent", UA);
        try {
            int code = h.getResponseCode();
            if (code != 200) {
                return new Resp(code, null);
            }
            return new Resp(code, new String(readAll(h.getInputStream()), "UTF-8"));
        } finally {
            h.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                o.write(b, 0, n);
                if (o.size() > (2 << 20)) {
                    throw new IOException("respuesta demasiado grande");
                }
            }
            return o.toByteArray();
        } finally {
            in.close();
        }
    }

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static void pace() {
        sleepCancellable(PAUSE_MS);
    }

    private static void pause() {
        sleepCancellable(PAUSE_MS);
    }

    private static void sleepCancellable(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!cancel && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(200, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException ex) {
                return;
            }
        }
    }

    // ---------- estado: diario de solo añadir ----------

    private static void loadState(Context c) {
        synchronized (LOCK) {
            state = new HashMap<String, LyricsPlan.Entry>();
            File f = stateFile(c);
            if (!f.exists()) {
                return;
            }
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
                try {
                    String line;
                    while ((line = r.readLine()) != null) {
                        LyricsPlan.Entry e = LyricsPlan.fromLine(line);
                        if (e != null) {
                            state.put(e.key, e); // la última línea de cada canción gana
                        }
                    }
                } finally {
                    r.close();
                }
            } catch (IOException ex) {
                log(c, "ERROR", "no se pudo leer estado.tsv: " + ex);
            }
        }
    }

    private static LyricsPlan.Entry entry(String key) {
        synchronized (LOCK) {
            return state == null ? null : state.get(key);
        }
    }

    private static void setStatus(Context c, Player.Track t, String status, int tries, String note) {
        LyricsPlan.Entry e = new LyricsPlan.Entry(t.uri.toString(), status, tries, System.currentTimeMillis(),
                label(t), note == null ? "" : note);
        synchronized (LOCK) {
            if (state == null) {
                state = new HashMap<String, LyricsPlan.Entry>();
            }
            state.put(e.key, e);
            try {
                java.io.Writer w = new OutputStreamWriter(new FileOutputStream(stateFile(c), true), "UTF-8");
                try {
                    w.write(LyricsPlan.toLine(e));
                    w.write('\n');
                } finally {
                    w.close();
                }
            } catch (IOException ex) {
                log(c, "ERROR", "no se pudo guardar el estado: " + ex);
            }
        }
    }

    /** Reescribe estado.tsv con una línea por canción (al terminar). */
    private static void compact(Context c) {
        synchronized (LOCK) {
            if (state == null) {
                return;
            }
            File tmp = new File(dir(c), "estado.tmp");
            try {
                Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
                try {
                    for (LyricsPlan.Entry e : state.values()) {
                        w.write(LyricsPlan.toLine(e));
                        w.write('\n');
                    }
                } finally {
                    w.close();
                }
                File f = stateFile(c);
                f.delete();
                tmp.renameTo(f);
            } catch (IOException ex) {
                log(c, "ERROR", "no se pudo compactar el estado: " + ex);
            }
        }
    }

    // ---------- registro y lista de comprobación ----------

    static synchronized void log(Context c, String tag, String msg) {
        try {
            File f = logFile(c);
            if (f.length() > LOG_MAX) {
                File old = new File(dir(c), "registro.1.txt");
                old.delete();
                f.renameTo(old);
            }
            String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            Writer w = new OutputStreamWriter(new FileOutputStream(f, true), "UTF-8");
            try {
                w.write(stamp + " " + tag + " " + msg + "\n");
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
        }
    }

    /** Escribe la lista de comprobación de todas las canciones de la pasada. */
    static void writeChecklist(Context c, List<Player.Track> list) {
        int nOk = 0;
        int nEmb = 0;
        int nNone = 0;
        int nErr = 0;
        int nPend = 0;
        StringBuilder body = new StringBuilder();
        for (Player.Track t : list) {
            LyricsPlan.Entry e = entry(t.uri.toString());
            String st;
            String note = "";
            if (e != null) {
                st = e.status;
                note = e.note;
            } else if (LyricsStore.hasOwn(c, t.uri)) {
                st = LyricsPlan.EMBEBIDA;
            } else {
                st = LyricsPlan.PENDIENTE;
            }
            if (LyricsPlan.OK.equals(st)) {
                nOk++;
            } else if (LyricsPlan.EMBEBIDA.equals(st)) {
                nEmb++;
            } else if (LyricsPlan.NONE.equals(st)) {
                nNone++;
            } else if (LyricsPlan.ERROR.equals(st)) {
                nErr++;
            } else {
                nPend++;
            }
            body.append(LyricsPlan.checkLine(st, label(t), note)).append('\n');
        }
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder out = new StringBuilder();
        out.append("Lista de letras · ").append(stamp).append('\n');
        out.append("Total ").append(list.size()).append(" · descargadas ").append(nOk)
                .append(" · ya tenían ").append(nEmb).append(" · sin letra ").append(nNone)
                .append(" · errores ").append(nErr).append(" · pendientes ").append(nPend).append('\n');
        out.append("[x] con letra  [ ] sin letra en lrclib  [!] error (se reintenta)  [·] pendiente\n\n");
        out.append(body);
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(checklistFile(c)), "UTF-8");
            try {
                w.write(out.toString());
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
        }
    }

    /** Texto para compartir: la lista de comprobación y el final del registro. */
    static String shareText(Context c) {
        List<Player.Track> snapshot = new ArrayList<Player.Track>(Player.I.tracks);
        writeChecklist(c, snapshot);
        StringBuilder sb = new StringBuilder();
        try {
            java.io.Reader r = new java.io.InputStreamReader(new FileInputStream(checklistFile(c)), "UTF-8");
            try {
                char[] b = new char[8192];
                int n;
                while ((n = r.read(b)) > 0) {
                    sb.append(b, 0, n);
                }
            } finally {
                r.close();
            }
        } catch (IOException ignored) {
        }
        sb.append("\n\n--- REGISTRO (final) ---\n");
        File f = logFile(c);
        try {
            if (f.exists()) {
                RandomAccessFile raf = new RandomAccessFile(f, "r");
                try {
                    long start = Math.max(0, raf.length() - SHARE_LOG_MAX);
                    raf.seek(start);
                    byte[] bytes = new byte[(int) (raf.length() - start)];
                    raf.readFully(bytes);
                    sb.append(new String(bytes, "UTF-8"));
                } finally {
                    raf.close();
                }
            } else {
                sb.append("(sin registro todavía)\n");
            }
        } catch (IOException ignored) {
        }
        return sb.toString();
    }

    private static String label(Player.Track t) {
        String artist = Groups.artistOf(t.artist, t.name);
        String title = Groups.titleOf(t.title, t.name);
        return (artist.length() == 0 ? "?" : artist) + " - " + (title.length() == 0 ? t.name : title);
    }

    /** Resumen de la biblioteca según el estado guardado (sin volver a leer los archivos). */
    static String summary(Context c) {
        int ok2 = 0;
        int emb = 0;
        int none2 = 0;
        int err = 0;
        int pend = 0;
        for (Player.Track t : Player.I.tracks) {
            LyricsPlan.Entry e = entry(t.uri.toString());
            if (e == null) {
                if (LyricsStore.hasOwn(c, t.uri)) {
                    emb++;
                } else {
                    pend++;
                }
            } else if (LyricsPlan.OK.equals(e.status)) {
                ok2++;
            } else if (LyricsPlan.EMBEBIDA.equals(e.status)) {
                emb++;
            } else if (LyricsPlan.NONE.equals(e.status)) {
                none2++;
            } else if (LyricsPlan.ERROR.equals(e.status)) {
                err++;
            } else {
                pend++;
            }
        }
        return "con letra " + (ok2 + emb) + " · sin letra " + none2 + " · errores " + err + " · pendientes " + pend;
    }
}
