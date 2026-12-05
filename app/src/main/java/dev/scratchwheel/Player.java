package dev.scratchwheel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import java.io.File;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.List;
import java.util.Random;

/**
 * Estado global del reproductor: vive mientras viva el proceso, así que la música
 * sigue aunque se cierre la pantalla. Todos los métodos públicos se llaman desde el hilo principal.
 */
final class Player {
    static final Player I = new Player();

    interface Listener {
        void onChanged();
    }

    static final class Track {
        final Uri uri;
        final String name;
        String lower;
        String title = "";
        String artist = "";
        String album = "";
        /** Fecha de modificación del archivo (ms; 0 si el proveedor no la da). La usan las listas inteligentes. */
        long modMs;
        /** Duración en milisegundos (0 si aún no se ha leído). */
        long durMs;
        /** Etiquetas originales del archivo (sin los nombres editados); las usa la importación de listas. */
        String tagTitle = "";
        String tagArtist = "";
        /** Palabras para la búsqueda inteligente (se rehacen al cambiar las etiquetas). */
        private SmartSearch.Entry se;

        Track(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
            this.lower = name.toLowerCase(java.util.Locale.ROOT);
        }

        /** Título para mostrar: la etiqueta si existe, si no el nombre del archivo. */
        String display() {
            return title.length() > 0 ? title : name;
        }

        void setMeta(String t, String ar, String al) {
            tagTitle = t == null ? "" : t;
            tagArtist = ar == null ? "" : ar;
            title = tagTitle;
            artist = tagArtist;
            album = al == null ? "" : al;
            String[] e = TrackEdits.I.get(uri.toString());
            if (e != null) {
                if (e[0].length() > 0) {
                    title = e[0];
                }
                if (e[1].length() > 0) {
                    artist = e[1];
                }
            }
            lower = (name + " " + title + " " + artist + " " + album).toLowerCase(java.util.Locale.ROOT);
            se = null;
        }

        SmartSearch.Entry searchEntry() {
            SmartSearch.Entry e = se;
            if (e == null) {
                e = new SmartSearch.Entry(title, artist, album, folder(), name);
                se = e;
            }
            return e;
        }

        /** Nombre de la carpeta que contiene la pista ("" si no se puede saber). Hace de lista de reproducción. */
        String folder() {
            String seg = uri.getLastPathSegment();
            if (seg == null) {
                return "";
            }
            int last = seg.lastIndexOf('/');
            if (last <= 0) {
                return "";
            }
            int prev = seg.lastIndexOf('/', last - 1);
            String f = seg.substring(prev + 1, last);
            int colon = f.indexOf(':');
            return colon >= 0 ? f.substring(colon + 1) : f;
        }
    }

    private static final int BLOCK = 256;
    private static final int IDLE_BLOCKS = 120;

    final ScratchEngine engine = new ScratchEngine();
    final List<Track> tracks = new ArrayList<Track>();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<Listener>();
    private final Random rnd = new Random();
    private final Object audioLock = new Object();

    private Context app;
    private AudioManager am;
    private SharedPreferences prefs;
    private PowerManager.WakeLock wake;
    private MediaSession session;
    private boolean initialized;
    private int outRate = 48000;
    /** Ráfaga nativa del dispositivo (frames por búfer del HAL); 0 si no se sabe. */
    private int burst;

    private AudioTrack track;
    private boolean audioRunning;
    /** T12: el hilo de audio está dormido con el AudioTrack en pausa (se despierta sin crear otro). */
    private boolean audioPaused;
    /** Tras tanto tiempo en pausa sin uso, el AudioTrack se libera del todo (ms). */
    private static final long AUDIO_PARK_MS = 60_000;

    private int index = -1;
    private String title = "";
    private Uri currentUri;
    private boolean loading;
    private boolean playWhenReady;
    private boolean truncated;
    private int loadGen;

    // ---- BPM y sincronía
    private double bpmRaw;
    private double bpmOffset;
    private double bpmScale = 1;
    private boolean bpmReady;

    /** BPM de la pista actual (0 = aún sin calcular o sin pulso claro). */
    double bpm() {
        return bpmReady ? bpmRaw * bpmScale : 0;
    }

    double beatOffset() {
        return bpmOffset;
    }

    /** BPM efectivo con el pitch aplicado. */
    double effectiveBpm() {
        return bpm() * pitch();
    }

    boolean syncOn() {
        return prefs != null && prefs.getBoolean("sync_on", false);
    }

    void setSync(boolean on) {
        SharedPreferences.Editor e = prefs.edit().putBoolean("sync_on", on);
        if (on && bpm() > 0) {
            e.putFloat("sync_master", (float) effectiveBpm());
        }
        e.apply();
        changed();
    }

    /** ×2 o ×0,5 cuando el detector se ha quedado con el doble o la mitad. */
    void scaleBpm(double mult) {
        if (!bpmReady) {
            return;
        }
        double nb = bpmRaw * bpmScale * mult;
        if (nb < 50 || nb > 220) {
            return;
        }
        bpmScale *= mult;
        storeBpm();
        applySync();
        changed();
    }

    private void storeBpm() {
        if (currentUri != null) {
            app.getSharedPreferences("bpm", 0).edit().putString(currentUri.toString(),
                    bpmRaw + "|" + bpmOffset + "|" + bpmScale).apply();
        }
    }

    /** Tonalidad de la pista actual (0..23, ver KeyDetect) o -1 si aún no se sabe. */
    private int keyIdx = -1;

    int keyIndex() {
        return keyIdx;
    }

    /** «8A · Am», con el desplazamiento del fader PITCH aplicado; "" si aún no se sabe. */
    String keyLabel() {
        int k = keyIdx;
        if (k < 0) {
            return "";
        }
        int sh = (int) Math.round(engine.getPitchShiftSemitones());
        return KeyDetect.camelot(k, sh) + " · " + KeyDetect.name(k, sh);
    }

    private void analyzeKey(final Uri uri, final PcmData pcm) {
        keyIdx = -1;
        if (uri == null || pcm == null) {
            return;
        }
        final int gen = loadGen;
        final SharedPreferences kp = app.getSharedPreferences("key", 0);
        int cached = kp.getInt(uri.toString(), -1);
        if (cached >= 0 && cached < 24) {
            keyIdx = cached;
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                double[] r = null;
                try {
                    r = KeyDetect.detect(pcm);
                } catch (RuntimeException ignored) {
                }
                final double[] fr = r;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGen || fr == null) {
                            return;
                        }
                        keyIdx = (int) fr[0];
                        kp.edit().putInt(uri.toString(), keyIdx).apply();
                        changed();
                    }
                });
            }
        }, "key").start();
    }

    private void analyzeBpm(final Uri uri, final PcmData pcm) {
        bpmReady = false;
        bpmRaw = 0;
        bpmScale = 1;
        bpmOffset = 0;
        if (uri == null || pcm == null) {
            return;
        }
        final int gen = loadGen;
        String c = app.getSharedPreferences("bpm", 0).getString(uri.toString(), null);
        if (c != null) {
            try {
                String[] p = c.split("\\|");
                bpmRaw = Double.parseDouble(p[0]);
                bpmOffset = Double.parseDouble(p[1]);
                bpmScale = Double.parseDouble(p[2]);
                bpmReady = bpmRaw > 0;
                applySync();
                return;
            } catch (RuntimeException ignored) {
                bpmReady = false;
            }
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                double[] r = null;
                try {
                    r = BpmDetect.detect(pcm);
                } catch (RuntimeException ignored) {
                }
                final double[] fr = r;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGen || fr == null) {
                            return;
                        }
                        bpmRaw = fr[0];
                        bpmOffset = fr[1];
                        bpmScale = 1;
                        bpmReady = true;
                        storeBpm();
                        applySync();
                        changed();
                    }
                });
            }
        }, "bpm").start();
    }

    /** Con SYNC activo, cada pista se ajusta de pitch (±20 %) al tempo maestro; si no cabe, a 1,0. */
    private void applySync() {
        if (!syncOn() || bpm() <= 0) {
            return;
        }
        double master = prefs.getFloat("sync_master", 0f);
        if (master <= 0) {
            return;
        }
        double best = 1.0;
        double bestDist = 9;
        double[] mults = {1, 2, 0.5};
        for (double m : mults) {
            double p = master / (bpm() * m);
            if (p >= 0.8 && p <= 1.2 && Math.abs(p - 1) < bestDist) {
                best = p;
                bestDist = Math.abs(p - 1);
            }
        }
        engine.setPitch(best);
        prefs.edit().putFloat("pitch", (float) best).apply();
    }

    // ---- reproducción sin huecos: se decodifica la siguiente pista y el motor la empalma al terminar
    private PcmData prepPcm;
    private Track prepTrack;
    private String prepKey;
    private String prepFailed;
    private int prepGen;
    private boolean prepScheduled;
    private volatile boolean swapPosted;
    private final Runnable prepRun = new Runnable() {
        @Override
        public void run() {
            prepScheduled = false;
            prepNext();
            refillCache();
        }
    };
    // ---- caché de precarga: las próximas N pistas ya decodificadas en memoria (se cargan de una en una)
    private final LinkedHashMap<String, PcmData> cache = new LinkedHashMap<String, PcmData>();
    private final HashSet<String> cacheFailed = new HashSet<String>();
    private String cacheJobKey;
    private AtomicBoolean cacheJobCancel;
    private int cacheGen;
    private long cacheCapOom = Long.MAX_VALUE;
    private AtomicBoolean loadCancel = new AtomicBoolean();
    /** true mientras el motor solo tiene el principio de la pista actual. */
    private boolean partialLive;

    int precacheCount() {
        return prefs == null ? 5 : Lucent.prefs(app).getInt("precache", 5);
    }

    /** Se llama al cambiar el ajuste de precarga. */
    void precacheChanged() {
        main.post(new Runnable() {
            @Override
            public void run() {
                refillCache();
            }
        });
    }

    private long cacheBytes() {
        long b = 0;
        for (PcmData d : cache.values()) {
            b += d.heapBytes(); // las pistas en disco no ocupan heap
        }
        return b;
    }

    /** Tope de disco temporal para la precarga (las pistas en disco no gastan RAM, pero sí almacenamiento). */
    private static final long PRECACHE_DISK_MAX = 600L << 20;

    private long cacheDiskBytes() {
        long b = 0;
        for (PcmData d : cache.values()) {
            if (d.mapped()) {
                b += 4L * d.frames;
            }
        }
        return b;
    }

    /** Las pistas que sonarán a continuación (cola, aleatorio o siguiente de la lista), hasta n. */
    private List<Track> upcoming(int n) {
        ArrayList<Track> out = new ArrayList<Track>();
        for (Track q : queue) {
            if (out.size() >= n) {
                return out;
            }
            out.add(q);
        }
        int sz = tracks.size();
        if (repeat == 2 || index < 0 || sz < 2) {
            return out;
        }
        if (shuffle) {
            ensureOrder();
            for (int k = orderPos + 1; order != null && k < order.length && out.size() < n; k++) {
                out.add(tracks.get(order[k]));
            }
            return out;
        }
        int i = index;
        while (out.size() < n) {
            i++;
            if (i >= sz) {
                if (repeat != 1) {
                    break;
                }
                i = 0;
            }
            if (i == index) {
                break;
            }
            out.add(tracks.get(i));
        }
        return out;
    }

    private void cancelCacheJob() {
        if (cacheJobKey != null) {
            cacheJobCancel.set(true);
            cacheJobKey = null;
            cacheGen++;
        }
    }

    /** Mantiene en memoria las próximas N pistas, cargando una cada vez. */
    private void refillCache() {
        int n = precacheCount();
        if (n <= 0) {
            cancelCacheJob();
            cache.clear();
            return;
        }
        if (loading) {
            return;
        }
        List<Track> up = upcoming(n);
        HashSet<String> want = new HashSet<String>();
        for (Track t : up) {
            want.add(t.uri.toString());
        }
        java.util.Iterator<String> it = cache.keySet().iterator();
        while (it.hasNext()) {
            if (!want.contains(it.next())) {
                it.remove();
            }
        }
        if (cacheJobKey != null) {
            if (want.contains(cacheJobKey)) {
                return;
            }
            cancelCacheJob();
        }
        long cap = Math.min(Runtime.getRuntime().maxMemory() * 45 / 100, cacheCapOom);
        long used = cacheBytes();
        for (Track t : up) {
            String key = t.uri.toString();
            if (cache.containsKey(key) || cacheFailed.contains(key)) {
                continue;
            }
            if (used > cap || cacheDiskBytes() > PRECACHE_DISK_MAX) {
                return;
            }
            startCacheJob(t.uri, key);
            return;
        }
    }

    private void startCacheJob(final Uri u, final String key) {
        final int g = ++cacheGen;
        final AtomicBoolean cancel = new AtomicBoolean();
        cacheJobKey = key;
        cacheJobCancel = cancel;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                } catch (RuntimeException ignored) {
                }
                PcmData pcm = null;
                boolean oom = false;
                try {
                    pcm = AudioLoader.load(app, u, null, cancel);
                    measureLoudness(u, pcm);
                } catch (OutOfMemoryError e) {
                    oom = true;
                } catch (Throwable ignored) {
                }
                final PcmData fp = pcm;
                final boolean fo = oom;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (g != cacheGen) {
                            return;
                        }
                        cacheJobKey = null;
                        if (fo) {
                            // sin memoria: no se guarda más de lo que ya hay
                            cacheCapOom = Math.max(cacheBytes(), 1);
                        } else if (fp == null) {
                            cacheFailed.add(key);
                        } else {
                            cache.put(key, fp);
                        }
                        refillCache();
                    }
                });
            }
        }, "precache").start();
    }

    private int errorStreak;
    private boolean shuffle;
    private int repeat;
    private int[] order;
    private int orderPos;
    private final ArrayList<Integer> history = new ArrayList<Integer>();
    private final HashSet<String> favs = new HashSet<String>();
    /** Máximo de canciones en la cola; al añadir con la cola llena se descarta la última. */
    static final int QUEUE_MAX = 1000;
    final List<Track> queue = new ArrayList<Track>();
    /**
     * «Tu cola» (la prioritaria): las primeras {@code prio} canciones de {@link #queue} son las que has añadido tú.
     * Cada una nueva va al final de ese bloque y todo el bloque suena (y se precarga) antes que el resto de la cola
     * (lo que sigue de la lista o de la biblioteca). Al poner otra lista a sonar, tu cola se mantiene.
     */
    int prio;
    /** La lista que se puso a sonar (en su orden), para rebarajar o reordenar el resto de la cola con el aleatorio. */
    private List<Track> context;
    /** Canciones que la app ha puesto sola en la cola para que nunca se quede vacía (se rehacen al cambiar el aleatorio). */
    private final java.util.Set<Track> autoQueued =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Track, Boolean>());
    private static final int QUEUE_FILL = 30;

    /**
     * La cola nunca se queda vacía: si no queda nada, se llena con lo que viene después en la biblioteca (o en el orden
     * aleatorio), así siempre hay siguientes canciones que precargar.
     */
    private void ensureQueue() {
        int sz = tracks.size();
        if (sz < 2 || queue.size() >= 5) {
            return;
        }
        for (Track q : queue) {
            if (autoQueued.contains(q)) {
                return;
            }
        }
        autoQueued.clear();
        Uri cur = currentUri;
        int want = queue.size() + Math.min(QUEUE_FILL, sz - 1);
        int guard = 0;
        if (shuffle) {
            ensureOrder();
            while (queue.size() < want && guard++ < sz * 3) {
                orderPos++;
                if (orderPos >= order.length) {
                    buildOrder(-1);
                }
                Track t = tracks.get(order[orderPos]);
                if ((cur != null && t.uri.equals(cur)) || queue.contains(t)) {
                    continue;
                }
                queue.add(t);
                autoQueued.add(t);
            }
        } else {
            int i = index;
            while (queue.size() < want && guard++ < sz * 2) {
                i = (i + 1 + sz) % sz;
                Track t = tracks.get(i);
                if (i == index || (cur != null && t.uri.equals(cur)) || queue.contains(t)) {
                    continue;
                }
                queue.add(t);
                autoQueued.add(t);
            }
        }
    }

    /**
     * Al cambiar el aleatorio con una lista sonando: el resto de la cola (no «Tu cola») se rehace con esa lista,
     * barajada sin la que suena, o en su orden desde la que suena.
     */
    private void reorderContext() {
        while (queue.size() > prio) {
            queue.remove(queue.size() - 1);
        }
        autoQueued.clear();
        int at = -1;
        for (int k = 0; k < context.size(); k++) {
            if (currentUri != null && context.get(k).uri.equals(currentUri)) {
                at = k;
                break;
            }
        }
        ArrayList<Track> rest = new ArrayList<Track>();
        java.util.Set<Track> mine = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Track, Boolean>());
        mine.addAll(queue.subList(0, prio));
        for (int k = 0; k < context.size(); k++) {
            if ((shuffle ? k != at : k > at) && !mine.contains(context.get(k))) {
                rest.add(context.get(k));
            }
        }
        if (shuffle) {
            java.util.Collections.shuffle(rest, rnd);
        }
        for (int k = 0; k < rest.size() && queue.size() < QUEUE_MAX; k++) {
            queue.add(rest.get(k));
        }
        ensureQueue();
        refillCache();
    }

    /** Quita lo que puso la app sola en la cola (lo que añadiste tú se queda) y vuelve a llenarla. */
    private void refillAutoQueue() {
        for (int k = queue.size() - 1; k >= prio; k--) {
            if (autoQueued.contains(queue.get(k))) {
                queue.remove(k);
            }
        }
        autoQueued.clear();
        ensureQueue();
    }
    private int sleepIdx;
    private long sleepEnd;
    private Runnable sleepTask;
    private boolean resumeAfterFocus;
    private boolean noisyOn;

    private volatile android.graphics.Bitmap cover = Covers.placeholder();
    private boolean scanning;
    private int scanCount;
    private String libraryLabel = "";

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(final int change) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            onFocus(change);
                        }
                    });
                }
            };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            pause();
        }
    };

    private Player() {
    }

    // ------------------------------------------------------------------ init

    void init(Context ctx) {
        if (initialized) {
            return;
        }
        initialized = true;
        app = ctx.getApplicationContext();
        am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        prefs = app.getSharedPreferences("scratch", Context.MODE_PRIVATE);
        shuffle = prefs.getBoolean("shuffle", false);
        repeat = prefs.getInt("repeat", 0);
        loadFavs();
        Playlists.I.init(new java.io.File(app.getFilesDir(), "playlists.txt"));
        TrackEdits.I.init(new java.io.File(app.getFilesDir(), "edits.txt"));
        CoverCache.init(app);
        try {
            String r = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE);
            if (r != null) {
                outRate = Integer.parseInt(r.trim());
            }
        } catch (RuntimeException ignored) {
        }
        if (outRate < 8000 || outRate > 192000) {
            outRate = 48000;
        }
        try {
            String fb = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER);
            if (fb != null) {
                burst = Integer.parseInt(fb.trim());
            }
        } catch (RuntimeException ignored) {
        }
        engine.setOutputRate(outRate);
        applyCrossfade();
        engine.setPitch(prefs.getFloat("pitch", 1f));
        applyWheelPrefs();
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scratch:play");
        wake.setReferenceCounted(false);
        initSession();

        String label = Library.load(app, tracks);
        libraryLabel = label == null ? "" : label;
        Meta.init(app, tracks);
        PlayLog.init(app);
        startMetaScan();
        int last = prefs.getInt("index", -1);
        if (last >= 0 && last < tracks.size()) {
            load(tracks.get(last).uri, tracks.get(last).display(), last, false,
                    prefs.getFloat("pos", 0f));
        } else {
            load(null, Tr.t("DEMO · BEAT DE PRUEBA"), -1, false, 0);
        }
    }

    // ------------------------------------------------------------- listeners

    void addListener(Listener l) {
        if (!listeners.contains(l)) {
            listeners.add(l);
        }
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Tras editar el nombre de una canción: actualiza el título que suena y avisa a las pantallas y a la notificación. */
    void metaEdited(Track t) {
        if (t.uri.equals(currentUri)) {
            title = t.display();
        }
        for (Listener l : new ArrayList<Listener>(listeners)) {
            l.onChanged();
        }
    }

    private void changed() {
        if (!prepScheduled) {
            prepScheduled = true;
            main.postDelayed(prepRun, 1500);
        }
        for (Listener l : new ArrayList<Listener>(listeners)) {
            l.onChanged();
        }
    }

    // ---------------------------------------------------------------- sin huecos

    private Track peekNext() {
        if (!queue.isEmpty()) {
            return queue.get(0);
        }
        int n = tracks.size();
        if (repeat == 2 || index < 0 || n < 2) {
            return null;
        }
        if (shuffle) {
            ensureOrder();
            int k = orderPos + 1;
            return order != null && k < order.length ? tracks.get(order[k]) : null;
        }
        int i = index + 1;
        if (i >= n) {
            if (repeat != 1) {
                return null;
            }
            i = 0;
        }
        return tracks.get(i);
    }

    private void dropPrep() {
        prepGen++;
        prepPcm = null;
        prepTrack = null;
        prepKey = null;
        engine.clearNext();
    }

    private void prepNext() {
        if (loading || engine.getDurationSeconds() <= 0) {
            return;
        }
        if (engine.consumeSwapped()) {
            onGapless();
        }
        Track t = peekNext();
        if (t == null || t.uri == null) {
            if (prepKey != null) {
                dropPrep();
            }
            return;
        }
        final String key = t.uri.toString();
        if (key.equals(prepKey) || key.equals(prepFailed)) {
            return;
        }
        dropPrep();
        prepKey = key;
        prepTrack = t;
        PcmData hit = cache.get(key);
        if (hit != null) {
            prepFailed = null;
            prepPcm = hit;
            engine.queueNext(hit);
            return;
        }
        final int g = prepGen;
        final Uri u = t.uri;
        new Thread(new Runnable() {
            @Override
            public void run() {
                PcmData pcm = null;
                try {
                    pcm = AudioLoader.load(app, u);
                    measureLoudness(u, pcm);
                } catch (Throwable ignored) {
                }
                final PcmData fp = pcm;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (g != prepGen) {
                            return;
                        }
                        if (fp == null) {
                            prepFailed = key;
                            prepKey = null;
                            prepTrack = null;
                            return;
                        }
                        prepFailed = null;
                        prepPcm = fp;
                        if (precacheCount() > 0) {
                            cache.put(key, fp);
                        }
                        engine.queueNext(fp);
                    }
                });
            }
        }, "prep").start();
    }

    /** El motor ya está sonando la pista encolada: se pone al día la lista, el título y la notificación. */
    private void onGapless() {
        Track t = prepTrack;
        PcmData pcm = prepPcm;
        prepTrack = null;
        prepPcm = null;
        prepKey = null;
        prepGen++;
        if (t == null || pcm == null) {
            return;
        }
        pushHistory();
        if (!queue.isEmpty() && queue.get(0).uri.equals(t.uri)) {
            queue.remove(0);
            if (prio > 0) {
                prio--;
            }
        }
        int idx = indexOf(t.uri);
        if (shuffle && idx >= 0 && order != null) {
            for (int k = 0; k < order.length; k++) {
                if (order[k] == idx) {
                    orderPos = k;
                }
            }
        }
        index = idx;
        title = t.display();
        currentUri = t.uri;
        ensureQueue();
        truncated = pcm.truncated;
        startListen(t.uri);
        loadCoverAsync(++loadGen);
        applyReplayGain(t.uri);
        analyzeBpm(t.uri, pcm);
        analyzeKey(t.uri, pcm);
        analyzeLoudness(t.uri, pcm);
        savePos();
        updateSession();
        syncService();
        changed();
        refillCache();
    }

    void applyCrossfade() {
        engine.setCrossfade(prefs == null ? 0 : Lucent.prefs(app).getInt("crossfade", 0));
    }

    /** Nivelar volumen (Ajustes → AUDIO, activado por defecto). */
    boolean levelOn() {
        return prefs != null && Lucent.prefs(app).getBoolean("replaygain", true);
    }

    /** Sonoridad medida de la pista ({LUFS, pico}) o null si aún no se ha medido. */
    private double[] loudOf(Uri u) {
        String c = app.getSharedPreferences("loud", 0).getString(u.toString(), null);
        if (c == null) {
            return null;
        }
        try {
            String[] p = c.split("\\|");
            return new double[] {Double.parseDouble(p[0]), Double.parseDouble(p[1])};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Mide y guarda la sonoridad de una pista entera (desde un hilo de fondo; no hace nada si ya está). */
    private void measureLoudness(Uri u, PcmData pcm) {
        if (u == null || pcm == null || pcm.partial || app == null || loudOf(u) != null) {
            return;
        }
        double[] m;
        try {
            m = Loudness.measure(pcm);
        } catch (RuntimeException e) {
            return;
        }
        if (m != null) {
            app.getSharedPreferences("loud", 0).edit()
                    .putString(u.toString(), String.format(java.util.Locale.US, "%.2f|%.4f", m[0], m[1])).apply();
        }
    }

    /** La pista que suena se mide en segundo plano si no lo estaba, y al acabar se le aplica la ganancia. */
    private void analyzeLoudness(final Uri u, final PcmData pcm) {
        if (u == null || pcm == null || pcm.partial || !levelOn() || loudOf(u) != null) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                } catch (RuntimeException ignored) {
                }
                measureLoudness(u, pcm);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (u.equals(currentUri)) {
                            applyReplayGain(u);
                        }
                    }
                });
            }
        }, "loud").start();
    }

    /**
     * Nivelar volumen: una ganancia fija por canción para que todas suenen a la misma sonoridad (-14 LUFS). No
     * comprime ni limita, así que no cambia la dinámica: las fuertes se bajan y las flojas solo se suben hasta
     * donde su pico lo permite sin saturar. Sin medir aún, vale el ReplayGain del archivo (solo para bajar).
     */
    void applyReplayGain(final Uri u) {
        if (u == null || !levelOn()) {
            engine.setTrackGain(1f);
            return;
        }
        double[] m = loudOf(u);
        if (m != null) {
            engine.setTrackGain((float) Math.pow(10, Loudness.gainDb(m[0], m[1]) / 20.0));
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                double g = LyricsStore.gainDb(app, u);
                // el ReplayGain apunta a -18 LUFS; el nivelado, a -14
                final float lin = Double.isNaN(g) ? 1f : (float) Math.pow(10, Math.min(0, g + 4) / 20.0);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (u.equals(currentUri) && loudOf(u) == null) {
                            engine.setTrackGain(lin);
                        }
                    }
                });
            }
        }, "rgain").start();
    }

    private void toast(String msg) {
        try {
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------------------ etiquetas y reproducciones

    private boolean metaRunning;

    /** Lee título/artista/álbum de las pistas nuevas en segundo plano (con caché en meta.txt). */
    private void startMetaScan() {
        if (metaRunning) {
            return;
        }
        final List<Track> snapshot = new ArrayList<Track>(tracks);
        metaRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean any = Meta.scan(app, snapshot);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        metaRunning = false;
                        if (any) {
                            changed();
                        }
                    }
                });
            }
        }, "meta").start();
    }

    // ------------------------------------------------------- historial de escucha

    private String listenUri;
    private double listenSecs;
    private boolean listenCounted;
    private boolean listenReported;
    private boolean listenTicking;

    private final Runnable listenTick = new Runnable() {
        @Override
        public void run() {
            listenTicking = false;
            if (listenUri != null && engine.isPlaying() && !engine.isScratching()
                    && engine.getDurationSeconds() > 0) {
                listenSecs += 1;
                double need = Math.min(Stats.PLAY_SECS, engine.getDurationSeconds() / 2);
                if (!listenCounted && listenSecs >= need) {
                    listenCounted = true;
                    countPlay(listenUri);
                }
            }
            if (listenUri != null) {
                listenTicking = true;
                main.postDelayed(listenTick, 1000);
            }
        }
    };

    /** Guarda en el historial lo escuchado de la canción actual (si llega a 10 s). */
    private void flushListen(boolean trackChanged) {
        if (listenUri != null && listenSecs >= 10) {
            final String u = listenUri;
            final int s = (int) listenSecs;
            final long ts = System.currentTimeMillis();
            final boolean played = listenCounted && !listenReported;
            if (played) {
                listenReported = true;
            }
            io().post(new Runnable() {
                @Override
                public void run() {
                    PlayLog.add(ts, u, s, played);
                }
            });
            listenSecs = 0;
        }
        if (trackChanged) {
            listenSecs = 0;
            listenCounted = false;
            listenReported = false;
        }
    }

    private void startListen(Uri u) {
        flushListen(true);
        listenUri = u == null ? null : u.toString();
        if (listenUri != null && !listenTicking) {
            listenTicking = true;
            main.postDelayed(listenTick, 1000);
        }
    }

    private void countPlay(final String uri) {
        io().post(new Runnable() {
            @Override
            public void run() {
                Meta.countPlay(app, uri);
                scrobble(uri);
            }
        });
    }

    // --------------------------------------------------------------- scrobbling (ListenBrainz)

    static File scrobbleQueue(Context c) {
        return new File(c.getFilesDir(), "scrobble.txt");
    }

    /** Se llama en el hilo de E/S cuando una reproducción cuenta (30 s o media canción). */
    private void scrobble(String uri) {
        android.content.SharedPreferences sp = Lucent.prefs(app);
        String token = sp.getString("lb_token", "");
        if (!sp.getBoolean("lb_on", false) || token.length() == 0) {
            return;
        }
        Track t = null;
        for (Track x : tracks) {
            if (x.uri.toString().equals(uri)) {
                t = x;
                break;
            }
        }
        if (t == null) {
            return;
        }
        // a ListenBrainz va el artista completo de la etiqueta (con sus «feat.»); sin etiqueta, el del archivo
        String artist = t.artist.trim().length() > 0 ? t.artist.trim() : Groups.artistOf("", t.name);
        String title = t.title.length() > 0 ? t.title : t.name;
        if (t.title.length() == 0 && t.artist.length() == 0) {
            int dash = t.name.indexOf(" - ");
            if (dash > 0) {
                title = t.name.substring(dash + 3);
            }
        }
        final File q = scrobbleQueue(app);
        Scrobble.enqueue(q, new Scrobble.Listen(System.currentTimeMillis(), artist, title, t.album, t.durMs));
        final String tk = token;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Scrobble.flush(q, tk);
                } catch (java.io.IOException ignored) {
                    // sin conexión o el servidor no responde: se queda en la cola para la próxima
                }
            }
        }, "scrobble").start();
    }

    // --------------------------------------------------------------- getters

    String title() {
        return title;
    }

    int index() {
        return index;
    }

    int count() {
        return tracks.size();
    }

    boolean isLoading() {
        return loading;
    }

    boolean isShuffle() {
        return shuffle;
    }

    boolean isScanning() {
        return scanning;
    }

    int scanCount() {
        return scanCount;
    }

    String libraryLabel() {
        return libraryLabel;
    }

    boolean isTruncated() {
        return truncated;
    }

    boolean isPlayingOrPending() {
        return engine.isPlaying() || playWhenReady;
    }

    MediaSession.Token sessionToken() {
        return session == null ? null : session.getSessionToken();
    }

    // --------------------------------------------------------------- loading

    void openTrack(int i, boolean autoplay, double startSec) {
        if (i < 0 || i >= tracks.size()) {
            return;
        }
        Track t = tracks.get(i);
        load(t.uri, t.display(), i, autoplay, startSec);
    }

    void openSingle(Uri uri, String name) {
        load(uri, name, -1, false, 0);
    }

    private void load(final Uri uri, final String name, final int idx, boolean autoplay,
                      final double startSec) {
        if (engine.consumeSwapped()) {
            onGapless();
        }
        PcmData ru = null;
        if (uri != null) {
            String k = uri.toString();
            ru = prepPcm != null && k.equals(prepKey) ? prepPcm : cache.get(k);
        }
        // la carga de la pista que se pide va primero: se para la precarga y se retoma al terminar
        cancelCacheJob();
        final PcmData reuse = ru;
        dropPrep();
        loadCancel.set(true);
        loadCancel = new AtomicBoolean();
        final AtomicBoolean cancel = loadCancel;
        partialLive = false;
        final int gen = ++loadGen;
        playWhenReady = autoplay;
        loading = true;
        index = idx;
        title = name;
        startListen(uri);
        currentUri = uri;
        ensureQueue();
        changed();
        if (reuse != null) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    finishLoad(gen, reuse, null, name, startSec);
                }
            });
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                PcmData pcm = null;
                Throwable err = null;
                try {
                    // Arranque rápido: en cuanto están los primeros segundos se empieza a sonar y el resto
                    // se completa detrás (hasta entonces el scratch solo llega a ese fragmento).
                    AudioLoader.Early early = startSec >= 5 ? null : new AudioLoader.Early() {
                        @Override
                        public void onEarly(final PcmData part) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    finishLoad(gen, part, null, name, startSec);
                                }
                            });
                        }

                        @Override
                        public void onGrow(final PcmData part) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (gen == loadGen && partialLive) {
                                        engine.growPartial(part);
                                    }
                                }
                            });
                        }
                    };
                    pcm = uri == null ? DemoTrack.generate() : AudioLoader.load(app, uri, early, cancel);
                } catch (Throwable e) {
                    err = e;
                }
                final PcmData fp = pcm;
                final Throwable fe = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishFull(gen, fp, fe, name, startSec);
                    }
                });
            }
        }, "loader").start();
    }

    /** Llega la pista entera: si el motor tenía solo el principio, se completa en caliente. */
    private void finishFull(int gen, PcmData pcm, Throwable err, String name, double startSec) {
        if (gen != loadGen) {
            return;
        }
        if (!partialLive) {
            finishLoad(gen, pcm, err, name, startSec);
            return;
        }
        partialLive = false;
        if (err != null || pcm == null) {
            engine.finishPartial();
            toast(Tr.t("La canción no se cargó entera: el scratch no estará disponible"));
            changed();
            return;
        }
        engine.replaceData(pcm);
        truncated = pcm.truncated;
        analyzeBpm(currentUri, pcm);
        analyzeKey(currentUri, pcm);
        analyzeLoudness(currentUri, pcm);
        changed();
        refillCache();
    }

    private void finishLoad(int gen, PcmData pcm, Throwable err, String name, double startSec) {
        if (gen != loadGen) {
            return;
        }
        loading = false;
        if (err != null || pcm == null) {
            String m = err == null ? null : err.getMessage();
            toast(Tr.t("No se pudo abrir: ") + name + (m == null ? "" : " (" + m + ")"));
            if (playWhenReady && tracks.size() > 1 && ++errorStreak <= 5) {
                next();
                return;
            }
            errorStreak = 0;
            playWhenReady = false;
            changed();
            return;
        }
        errorStreak = 0;
        engine.load(pcm);
        engine.seekTo(startSec);
        if (pcm.partial) {
            partialLive = true;
        } else {
            analyzeBpm(currentUri, pcm);
            analyzeKey(currentUri, pcm);
            analyzeLoudness(currentUri, pcm);
            truncated = pcm.truncated;
        }
        loadCoverAsync(gen);
        applyReplayGain(currentUri);
        if (playWhenReady) {
            playWhenReady = false;
            play();
        } else {
            releasePlaybackResources();
            updateSession();
            syncService();
            changed();
        }
        savePos();
        if (!pcm.partial) {
            refillCache();
        }
    }

    android.graphics.Bitmap cover() {
        return cover;
    }

    /** Carátula para la notificación y la pantalla de bloqueo; mientras llega, la rueda de puntos. */
    private void loadCoverAsync(final int gen) {
        cover = Covers.placeholder();
        final Uri u = currentUri;
        if (u == null) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final android.graphics.Bitmap b = Covers.embedded(app, u);
                if (b == null) {
                    return;
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGen) {
                            return;
                        }
                        cover = b;
                        updateSession();
                        syncService();
                    }
                });
            }
        }, "cover").start();
    }

    // ------------------------------------------------------------- transport

    void play() {
        if (loading) {
            playWhenReady = true;
            changed();
            return;
        }
        if (engine.getDurationSeconds() <= 0) {
            return;
        }
        // Lo que se oye y se ve va primero; las llamadas al sistema (foco, sesión, servicio) salen del hilo
        // principal para que la rueda no dé tirones al arrancar.
        engine.setVolume(1f);
        engine.setPlaying(true);
        ensureAudio();
        changed();
        io().post(new Runnable() {
            @Override
            public void run() {
                int r = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
                if (r != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            toast(Tr.t("Otra app está usando el audio"));
                            pauseInternal(false);
                        }
                    });
                    return;
                }
                if (!wake.isHeld()) {
                    wake.acquire(4L * 60 * 60 * 1000);
                }
                registerNoisy();
                updateSession();
            }
        });
        syncServiceLater();
    }

    void pause() {
        pauseInternal(true);
    }

    private void pauseInternal(final boolean abandonFocus) {
        flushListen(false);
        playWhenReady = false;
        engine.setPlaying(false);
        changed();
        io().post(new Runnable() {
            @Override
            public void run() {
                releasePlaybackResources();
                if (abandonFocus) {
                    am.abandonAudioFocus(focusListener);
                }
                savePos();
                updateSession();
            }
        });
        syncServiceLater();
    }

    private HandlerThread ioThread;
    private Handler ioHandler;

    private synchronized Handler io() {
        if (ioHandler == null) {
            ioThread = new HandlerThread("player-io");
            ioThread.start();
            ioHandler = new Handler(ioThread.getLooper());
        }
        return ioHandler;
    }

    /** El servicio y su notificación se actualizan con un pequeño retraso, cuando el plato ya casi ha terminado de moverse. */
    private void syncServiceLater() {
        main.removeCallbacks(syncTask);
        main.postDelayed(syncTask, 600);
    }

    private final Runnable syncTask = new Runnable() {
        @Override
        public void run() {
            syncService();
        }
    };

    void toggle() {
        if (isPlayingOrPending()) {
            pause();
        } else {
            play();
        }
    }

    void next() {
        goNext(true);
    }

    private void goNext(boolean manual) {
        if (!queue.isEmpty()) {
            Track q = queue.remove(0);
            if (prio > 0) {
                prio--;
            }
            pushHistory();
            load(q.uri, q.display(), indexOf(q.uri), true, 0);
            return;
        }
        int n = tracks.size();
        if (n == 0) {
            engine.seekTo(0);
            if (!manual) {
                pause();
            }
            return;
        }
        int i;
        if (shuffle && n > 1) {
            ensureOrder();
            orderPos++;
            if (orderPos >= order.length) {
                if (!manual && repeat != 1) {
                    stopAtEnd();
                    return;
                }
                buildOrder(-1);
            }
            i = order[orderPos];
        } else {
            i = index + 1;
            if (i >= n) {
                if (!manual && repeat != 1) {
                    stopAtEnd();
                    return;
                }
                i = 0;
            }
        }
        pushHistory();
        openTrack(i, true, 0);
    }

    /** Fin de la lista sin repetir: se queda parado en la primera canción. */
    private void stopAtEnd() {
        pause();
        int first = 0;
        if (shuffle && tracks.size() > 1) {
            buildOrder(-1);
            first = order[0];
        }
        openTrack(first, false, 0);
    }

    void prev() {
        int n = tracks.size();
        if (n == 0 || index < 0 || engine.getPositionSeconds() > 3.0) {
            engine.seekTo(0);
            changed();
            return;
        }
        int i;
        if (!history.isEmpty()) {
            i = history.remove(history.size() - 1);
            if (i >= n) {
                i = (index - 1 + n) % n;
            }
            // La canción de la que se vuelve atrás pasa a ser la siguiente: A → B → (atrás) A → (siguiente) B.
            if (index >= 0 && index < n && index != i) {
                queue.add(0, tracks.get(index));
                prio++;
            }
            if (shuffle) {
                ensureOrder();
                for (int k = 0; k < order.length; k++) {
                    if (order[k] == i) {
                        orderPos = k;
                        break;
                    }
                }
            }
        } else {
            i = (index - 1 + n) % n;
        }
        openTrack(i, true, 0);
    }

    /** Reproduce idxs[pos] y deja el resto de la lista en la cola, para que "siguiente" siga en esa lista. */
    void playFrom(List<Integer> idxs, int pos) {
        if (pos < 0 || pos >= idxs.size()) {
            return;
        }
        ArrayList<Integer> rest = new ArrayList<Integer>();
        for (int k = 0; k < idxs.size(); k++) {
            if (k > pos || (shuffle && k != pos)) {
                rest.add(idxs.get(k));
            }
        }
        if (shuffle) {
            java.util.Collections.shuffle(rest, rnd);
        }
        ArrayList<Track> ctx = new ArrayList<Track>();
        for (int k = 0; k < idxs.size(); k++) {
            int r = idxs.get(k);
            if (r >= 0 && r < tracks.size()) {
                ctx.add(tracks.get(r));
            }
        }
        // tu cola se queda delante; solo se cambia el resto
        while (queue.size() > prio) {
            queue.remove(queue.size() - 1);
        }
        autoQueued.clear();
        for (int k = 0; k < rest.size() && queue.size() < QUEUE_MAX; k++) {
            int r = rest.get(k);
            if (r >= 0 && r < tracks.size()) {
                queue.add(tracks.get(r));
            }
        }
        choose(idxs.get(pos));
        context = ctx;
    }

    /** Índices de una lista navegable (Android Auto): ALL, FAV, REC o PL:nombre. */
    List<Integer> listFor(String folder) {
        final ArrayList<Integer> out = new ArrayList<Integer>();
        if ("ALL".equals(folder)) {
            for (int i = 0; i < tracks.size(); i++) {
                out.add(i);
            }
        } else if ("FAV".equals(folder)) {
            for (int i = 0; i < tracks.size(); i++) {
                if (favs.contains(tracks.get(i).uri.toString())) {
                    out.add(i);
                }
            }
        } else if ("REC".equals(folder)) {
            for (int i = 0; i < tracks.size(); i++) {
                if (Meta.count(tracks.get(i).uri.toString()) > 0) {
                    out.add(i);
                }
            }
            java.util.Collections.sort(out, new java.util.Comparator<Integer>() {
                @Override
                public int compare(Integer a, Integer b) {
                    long x = Meta.last(tracks.get(a).uri.toString());
                    long y = Meta.last(tracks.get(b).uri.toString());
                    return x == y ? 0 : (x < y ? 1 : -1);
                }
            });
        } else if (folder != null && (folder.startsWith("AR:") || folder.startsWith("AL:"))) {
            boolean ar = folder.startsWith("AR:");
            String want = folder.substring(3);
            for (int i = 0; i < tracks.size(); i++) {
                Track t = tracks.get(i);
                if (safeId(ar ? t.artist : t.album).equalsIgnoreCase(want)) {
                    out.add(i);
                }
            }
        } else if (folder != null && folder.startsWith("PL:")) {
            java.util.HashMap<String, Integer> idx = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < tracks.size(); i++) {
                idx.put(tracks.get(i).uri.toString(), i);
            }
            for (String u : Playlists.I.uris(folder.substring(3))) {
                Integer k = idx.get(u);
                if (k != null) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    /** Los ids de carpeta usan '|' como separador: se cambia en los nombres. */
    static String safeId(String s) {
        return s == null ? "" : s.replace('|', '/');
    }

    /** Nombres distintos de artistas (o álbumes) de la biblioteca, ordenados sin distinguir mayúsculas. */
    List<String> distinctNames(boolean artists) {
        java.util.TreeMap<String, String> m = new java.util.TreeMap<String, String>();
        for (Track t : tracks) {
            String n = (artists ? t.artist : t.album).trim();
            if (n.length() > 0) {
                m.put(n.toLowerCase(java.util.Locale.ROOT), n);
            }
        }
        return new ArrayList<String>(m.values());
    }

    /** Opciones de Ajustes → BÚSQUEDA. */
    static SmartSearch.Opts searchOpts(Context c) {
        android.content.SharedPreferences sp = Lucent.prefs(c);
        SmartSearch.Opts o = new SmartSearch.Opts();
        o.tol = Math.max(0, Math.min(2, sp.getInt("s_tol", SmartSearch.TOL_NORMAL)));
        o.fields = sp.getInt("s_fields", SmartSearch.F_ALL) & SmartSearch.F_ALL;
        if (o.fields == 0) {
            o.fields = SmartSearch.F_ALL;
        }
        o.inside = sp.getBoolean("s_inside", true);
        o.relevance = sp.getBoolean("s_rel", true);
        return o;
    }

    final SmartSearch.Lookup searchLookup = new SmartSearch.Lookup() {
        @Override
        public SmartSearch.Entry get(int i) {
            return tracks.get(i).searchEntry();
        }
    };

    /** Búsqueda por voz o texto (Android Auto, vista previa del coche): la búsqueda inteligente, por relevancia. */
    List<Integer> search(String q) {
        SmartSearch.Opts o = searchOpts(app);
        o.relevance = true;
        SmartSearch.Query sq = SmartSearch.query(q, o);
        if (sq == null) {
            return new ArrayList<Integer>();
        }
        ArrayList<Integer> all = new ArrayList<Integer>(tracks.size());
        for (int i = 0; i < tracks.size(); i++) {
            all.add(i);
        }
        return SmartSearch.filter(all, sq, searchLookup);
    }

    /** Reproduce un id "carpeta|uri" elegido desde el coche; "siguiente" sigue en esa carpeta. */
    void playMediaId(String id) {
        int bar = id == null ? -1 : id.indexOf('|');
        if (bar < 0) {
            return;
        }
        List<Integer> l = listFor(id.substring(0, bar));
        int idx = indexOf(Uri.parse(id.substring(bar + 1)));
        int pos = l.indexOf(idx);
        if (pos >= 0) {
            playFrom(l, pos);
        } else if (idx >= 0) {
            choose(idx);
        }
    }

    /** El usuario elige una canción de la biblioteca. */
    void choose(int i) {
        if (i < 0 || i >= tracks.size()) {
            return;
        }
        context = null;
        pushHistory();
        if (shuffle && tracks.size() > 1) {
            buildOrder(i);
        }
        openTrack(i, true, 0);
        // eliges una canción: lo que la app había puesto sola en la cola se rehace a partir de ella
        refillAutoQueue();
    }

    private void pushHistory() {
        if (index >= 0) {
            history.add(index);
            if (history.size() > 300) {
                history.remove(0);
            }
        }
    }

    private void ensureOrder() {
        if (order == null || order.length != tracks.size()) {
            buildOrder(index);
        }
    }

    private void buildOrder(int first) {
        order = ShuffleOrder.build(tracks.size(), first, index, rnd);
        orderPos = 0;
    }

    private int indexOf(Uri u) {
        for (int k = 0; k < tracks.size(); k++) {
            if (tracks.get(k).uri.equals(u)) {
                return k;
            }
        }
        return -1;
    }

    /** 1,0 = velocidad original; la rueda y los botones de avance rápido no se ven afectados. */
    void setPitch(double p) {
        engine.setPitch(p);
        prefs.edit().putFloat("pitch", (float) p).apply();
        if (syncOn() && bpm() > 0) {
            prefs.edit().putFloat("sync_master", (float) (bpm() * p)).apply();
        }
    }

    double pitch() {
        return prefs == null ? 1.0 : prefs.getFloat("pitch", 1f);
    }

    void seekFraction(double f) {
        engine.seekTo(engine.getDurationSeconds() * Math.max(0.0, Math.min(1.0, f)));
    }

    void setShuffle(boolean on) {
        shuffle = on;
        order = null;
        if (on && tracks.size() > 1) {
            ensureOrder();
        }
        if (context != null) {
            reorderContext();
        } else {
            refillAutoQueue();
        }
        prefs.edit().putBoolean("shuffle", on).apply();
        changed();
    }

    private void onEnded() {
        if (repeat == 2) {
            engine.seekTo(0);
            play();
        } else if (!queue.isEmpty() || (tracks.size() > 1 && index >= 0)) {
            goNext(false);
        } else {
            pause();
        }
    }

    // ------------------------------------------------- rueda y avance rápido

    /** Lee los ajustes de la rueda (Ajustes → Rueda) y los aplica al motor. */
    void applyWheelPrefs() {
        android.content.SharedPreferences sp = Lucent.prefs(app);
        engine.setKeyLock(sp.getBoolean("keylock", false));
        boolean eqOn = sp.getBoolean("eq_on", false);
        double[] eqDb = new double[5];
        for (int i = 0; i < 5; i++) {
            eqDb[i] = eqOn ? sp.getInt("eq" + i, 0) : 0;
        }
        engine.setGraphicEq(eqDb);
        int sens = sp.getInt("wsens", 1);
        engine.setSecondsPerRev(sens == 0 ? 3.6 : sens == 2 ? 0.9 : ScratchEngine.SECONDS_PER_REV);
        engine.setInvert(sp.getBoolean("winvert", false));
        int fr = sp.getInt("wfric", 1);
        engine.setInertia(sp.getBoolean("inertia", true), fr == 0 ? 0.6 : fr == 2 ? 3.0 : 1.5);
        engine.setPhysics(sp.getInt("wphys", ScratchEngine.PHYSICS_CLASSIC));
        engine.setVinyl(sp.getBoolean("vinyl", false) ? 1.0 : 0.0);
        engine.setTape(Flavor.PERSONAL && sp.getBoolean("tape", false));
        AudioTune.compensate = sp.getInt("latcomp", 1) == 1;
        AudioTune.trimSec = (sp.getInt("lattrim", 2) - 2) * 0.020;
        AudioTune.apply(engine);
    }

    void touchDown() {
        engine.touchDown();
        ensureAudio();
    }

    void rotate(double radians) {
        // Con la hora del evento el motor estima la velocidad del dedo (ver ScratchEngine.rotateAt).
        engine.rotateAt(radians, System.nanoTime());
    }

    void touchUp() {
        engine.touchUp();
    }

    void vinylStop(double secs) {
        if (engine.isPlaying()) {
            engine.armVinylStop(secs);
            pause();
        }
    }

    void seekSpeed(double mag) {
        engine.setSeekSpeed(mag);
    }

    void seekHold(int dir) {
        engine.setSeek(dir);
        if (dir != 0) {
            ensureAudio();
        }
    }

    // ---------------------------------------------------------- hilo de audio

    private void ensureAudio() {
        synchronized (audioLock) {
            if (audioRunning) {
                if (audioPaused) {
                    // despierta el hilo de audio: reanuda el mismo AudioTrack (sin crearlo de nuevo)
                    audioPaused = false;
                    audioLock.notifyAll();
                }
                return;
            }
            int minBuf = AudioTrack.getMinBufferSize(outRate, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            final int block = BufferTuner.blockFor(burst);
            int bytes = Math.max(minBuf, block * 4 * 2);
            AudioTrack.Builder tb = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(outRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(bytes)
                    .setTransferMode(AudioTrack.MODE_STREAM);
            if (Build.VERSION.SDK_INT >= 26) {
                tb.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            }
            final AudioTrack t;
            try {
                t = tb.build();
                t.play();
            } catch (RuntimeException e) {
                toast(Tr.t("No se pudo iniciar el audio"));
                return;
            }
            track = t;
            audioRunning = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    audioLoop(t, block);
                }
            }, "audio").start();
        }
    }

    // ------------------------------------------------------------- grabación

    private volatile WavRecorder recorder;

    boolean isRecording() {
        return recorder != null;
    }

    /** Empieza a grabar lo que suena (rueda, efectos y todo) a un WAV temporal. Devuelve false si no se pudo. */
    boolean startRecording() {
        if (recorder != null) {
            return true;
        }
        try {
            File dir = new File(app.getCacheDir(), "rec");
            dir.mkdirs();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            WavRecorder r = new WavRecorder(new File(dir, "Scratch_" + stamp + ".wav"), outRate);
            r.start();
            recorder = r;
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    interface RecDone {
        void onDone(String where);
    }

    /** Para la grabación y la guarda en Música/Scratch. onDone recibe el sitio o null si falló. */
    void stopRecording(final RecDone cb) {
        final WavRecorder r = recorder;
        recorder = null;
        if (r == null) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                String where = null;
                try {
                    long n = r.stop();
                    if (n > 0) {
                        where = saveRecording(r.file());
                    }
                } catch (java.io.IOException ignored) {
                }
                r.file().delete();
                final String w = where;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) {
                            cb.onDone(w);
                        }
                    }
                });
            }
        }, "rec-save").start();
    }

    private String saveRecording(File src) throws java.io.IOException {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, src.getName());
            v.put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/wav");
            v.put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, "Music/Scratch");
            v.put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1);
            android.content.ContentResolver cr = app.getContentResolver();
            Uri u = cr.insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
            if (u == null) {
                return null;
            }
            java.io.OutputStream o = cr.openOutputStream(u);
            java.io.FileInputStream in = new java.io.FileInputStream(src);
            try {
                byte[] b = new byte[65536];
                int k;
                while ((k = in.read(b)) > 0) {
                    o.write(b, 0, k);
                }
            } finally {
                in.close();
                if (o != null) {
                    o.close();
                }
            }
            v.clear();
            v.put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0);
            cr.update(u, v, null, null);
            return "Music/Scratch/" + src.getName();
        }
        File dir = app.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC);
        if (dir == null) {
            return null;
        }
        dir.mkdirs();
        File dst = new File(dir, src.getName());
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        java.io.FileOutputStream o = new java.io.FileOutputStream(dst);
        try {
            byte[] b = new byte[65536];
            int k;
            while ((k = in.read(b)) > 0) {
                o.write(b, 0, k);
            }
        } finally {
            in.close();
            o.close();
        }
        return dst.getPath();
    }

    private void audioLoop(AudioTrack t, int block) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        short[] buf = new short[block * 2];
        // El búfer efectivo empieza en dos bloques y solo crece si el móvil da underruns (ver BufferTuner).
        BufferTuner tuner = AudioTune.start(t, block, burst, outRate);
        final int idleBlocks = Math.max(8, IDLE_BLOCKS * BLOCK / block);
        int idle = 0;
        int errors = 0;
        try {
            while (true) {
                engine.syncClock(System.nanoTime());
                engine.render(buf, block);
                WavRecorder wr = recorder;
                if (wr != null) {
                    wr.feed(buf, buf.length);
                }
                if (t.write(buf, 0, buf.length) < 0) {
                    if (++errors > 20) {
                        break;
                    }
                } else {
                    errors = 0;
                }
                AudioTune.step(t, tuner, outRate, block, engine);
                if (engine.hasSwapped() && !swapPosted) {
                    swapPosted = true;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            swapPosted = false;
                            if (engine.consumeSwapped()) {
                                onGapless();
                            }
                        }
                    });
                }
                if (engine.consumeEnded()) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            onEnded();
                        }
                    });
                }
                if (engine.isIdle()) {
                    if (++idle > idleBlocks) {
                        // T12: en reposo el AudioTrack se pausa (no se destruye) y el hilo duerme; al volver a
                        // sonar se reanuda al instante. Solo si pasa un minuto sin uso se libera del todo.
                        boolean release = false;
                        synchronized (audioLock) {
                            if (engine.isIdle()) {
                                try {
                                    t.pause();
                                    t.flush();
                                } catch (RuntimeException ignored) {
                                }
                                audioPaused = true;
                                long until = android.os.SystemClock.uptimeMillis() + AUDIO_PARK_MS;
                                while (audioPaused) {
                                    long left = until - android.os.SystemClock.uptimeMillis();
                                    if (left <= 0) {
                                        break;
                                    }
                                    try {
                                        audioLock.wait(left);
                                    } catch (InterruptedException ie) {
                                        break;
                                    }
                                }
                                if (audioPaused) {
                                    audioPaused = false;
                                    audioRunning = false;
                                    release = true;
                                }
                            }
                        }
                        if (release) {
                            break;
                        }
                        t.play();
                        idle = 0;
                    }
                } else {
                    idle = 0;
                }
            }
        } catch (RuntimeException ignored) {
            // el AudioTrack dejó de ser válido: se limpia abajo
        } finally {
            try {
                t.stop();
            } catch (RuntimeException ignored) {
            }
            t.release();
            synchronized (audioLock) {
                if (track == t) {
                    track = null;
                    audioRunning = false;
                    audioPaused = false;
                }
            }
        }
    }

    // ------------------------------------------------------- foco y auriculares

    private void onFocus(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                resumeAfterFocus = false;
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                resumeAfterFocus = engine.isPlaying();
                pauseInternal(false);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                engine.setVolume(0.25f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                engine.setVolume(1f);
                if (resumeAfterFocus) {
                    resumeAfterFocus = false;
                    play();
                }
                break;
            default:
                break;
        }
    }

    private synchronized void registerNoisy() {
        if (!noisyOn) {
            try {
                app.registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
                noisyOn = true;
            } catch (RuntimeException ignored) {
            }
        }
    }

    private synchronized void releasePlaybackResources() {
        if (wake != null && wake.isHeld()) {
            wake.release();
        }
        if (noisyOn) {
            try {
                app.unregisterReceiver(noisy);
            } catch (RuntimeException ignored) {
            }
            noisyOn = false;
        }
    }

    // ---------------------------------------------------- sesión y notificación

    private void initSession() {
        try {
            session = new MediaSession(app, "Scratch");
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    play();
                }

                @Override
                public void onPause() {
                    pause();
                }

                @Override
                public void onStop() {
                    pause();
                }

                @Override
                public void onSkipToNext() {
                    next();
                }

                @Override
                public void onSkipToPrevious() {
                    prev();
                }

                @Override
                public void onPlayFromMediaId(String mediaId, android.os.Bundle extras) {
                    playMediaId(mediaId);
                }

                @Override
                public void onPlayFromSearch(String query, android.os.Bundle extras) {
                    if (query == null || query.trim().length() == 0) {
                        // "Pon música": biblioteca entera en aleatorio
                        List<Integer> all = listFor("ALL");
                        if (!all.isEmpty()) {
                            setShuffle(true);
                            playFrom(all, new java.util.Random().nextInt(all.size()));
                        }
                        return;
                    }
                    List<Integer> hits = search(query);
                    if (!hits.isEmpty()) {
                        playFrom(hits, 0);
                    }
                }

                @Override
                public void onSeekTo(long pos) {
                    engine.seekTo(pos / 1000.0);
                    updateSession();
                }

                @Override
                public void onSkipToQueueItem(long id) {
                    if (id >= 0 && id < queue.size()) {
                        playQueueItem((int) id);
                    }
                }

                @Override
                public void onCustomAction(String action, android.os.Bundle extras) {
                    if ("dev.scratchwheel.SHUFFLE".equals(action)) {
                        setShuffle(!shuffle);
                    } else if ("dev.scratchwheel.REPEAT".equals(action)) {
                        cycleRepeat();
                    }
                }
            }, main);
            session.setActive(true);
        } catch (RuntimeException e) {
            session = null;
        }
    }

    private void updateSession() {
        if (session == null) {
            return;
        }
        try {
            boolean pl = engine.isPlaying();
            PlaybackState.Builder b = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP
                            | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH
                            | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM)
                    .addCustomAction("dev.scratchwheel.SHUFFLE",
                            shuffle ? "Aleatorio: sí" : "Aleatorio: no", android.R.drawable.ic_menu_rotate)
                    .addCustomAction("dev.scratchwheel.REPEAT",
                            repeat == 0 ? "Repetir: no" : repeat == 1 ? "Repetir: lista" : "Repetir: canción",
                            android.R.drawable.ic_menu_revert)
                    .setState(pl ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            (long) (engine.getPositionSeconds() * 1000), pl ? 1f : 0f);
            session.setPlaybackState(b.build());
            ArrayList<MediaSession.QueueItem> qi = new ArrayList<MediaSession.QueueItem>();
            for (int k = 0; k < queue.size() && k < 30; k++) {
                Track qt = queue.get(k);
                qi.add(new MediaSession.QueueItem(new android.media.MediaDescription.Builder()
                        .setMediaId("Q|" + k).setTitle(qt.display())
                        .setSubtitle(qt.artist.length() > 0 ? qt.artist : null).build(), k));
            }
            session.setQueue(qi);
            session.setQueueTitle(Tr.t("Cola"));
            Track cur = index >= 0 && index < tracks.size() ? tracks.get(index) : null;
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, cur == null ? "" : cur.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, cur == null ? "" : cur.album)
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
                    .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, cover)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,
                            (long) (engine.getDurationSeconds() * 1000))
                    .build());
        } catch (RuntimeException ignored) {
        }
    }

    private void syncService() {
        try {
            boolean playing = engine.isPlaying() || playWhenReady;
            if (!playing && !PlayerService.active) {
                return;
            }
            Intent i = new Intent(app, PlayerService.class);
            if (playing && Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(i);
            } else {
                app.startService(i);
            }
        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------------------------ repetir, cola, favoritas

    int repeat() {
        return repeat;
    }

    void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        prefs.edit().putInt("repeat", repeat).apply();
        changed();
    }

    /**
     * Añade a «Tu cola»: al final de tu cola (o al principio con {@code atFront}, «Reproducir a continuación»).
     * Suena antes que el resto de la cola; si la canción ya estaba en el resto, se quita de ahí.
     */
    void addToQueue(int libIdx, boolean atFront) {
        if (libIdx < 0 || libIdx >= tracks.size()) {
            return;
        }
        Track t = tracks.get(libIdx);
        for (int k = queue.size() - 1; k >= prio; k--) {
            if (queue.get(k) == t) {
                queue.remove(k);
            }
        }
        autoQueued.remove(t);
        // Cola llena (p. ej. tras reproducir una lista larga): en vez de rechazar, se cae la última para hacer sitio.
        while (queue.size() >= QUEUE_MAX) {
            queue.remove(queue.size() - 1);
            prio = Math.min(prio, queue.size());
        }
        if (atFront) {
            queue.add(0, t);
            prio++;
            toast(Tr.t("Suena a continuación"));
        } else {
            queue.add(prio, t);
            prio++;
            toast(Tr.t("Añadida a tu cola (") + prio + ")");
        }
        queueChanged();
    }

    /** Varias canciones al final de «Tu cola», en orden (selección en masa). */
    void addAllToQueue(List<Integer> idxs) {
        int n = 0;
        for (int libIdx : idxs) {
            if (libIdx < 0 || libIdx >= tracks.size() || queue.size() >= QUEUE_MAX) {
                continue;
            }
            Track t = tracks.get(libIdx);
            for (int k = queue.size() - 1; k >= prio; k--) {
                if (queue.get(k) == t) {
                    queue.remove(k);
                }
            }
            autoQueued.remove(t);
            queue.add(prio, t);
            prio++;
            n++;
        }
        toast(n + Tr.t(" añadidas a tu cola"));
        queueChanged();
    }

    /** Pasa una canción del resto de la cola al final de «Tu cola». */
    void promoteInQueue(int pos) {
        if (pos < prio || pos >= queue.size()) {
            return;
        }
        Track t = queue.remove(pos);
        autoQueued.remove(t);
        queue.add(prio, t);
        prio++;
        toast(Tr.t("Añadida a tu cola (") + prio + ")");
        queueChanged();
    }

    /** Tras tocar la cola: se rellena si hace falta y se precarga lo que ahora va primero. */
    private void queueChanged() {
        ensureQueue();
        changed();
        refillCache();
    }

    void removeFromQueue(int pos) {
        if (pos >= 0 && pos < queue.size()) {
            queue.remove(pos);
            if (pos < prio) {
                prio--;
            }
            queueChanged();
        }
    }

    /** Mueve una canción dentro de su bloque («Tu cola» o «Después»); no cambia de bloque. */
    void moveInQueue(int from, int to) {
        if (from < 0 || from >= queue.size() || to < 0 || to >= queue.size() || from == to) {
            return;
        }
        if ((from < prio) != (to < prio)) {
            return;
        }
        Track t = queue.remove(from);
        queue.add(to, t);
        queueChanged();
    }

    void clearQueue() {
        queue.clear();
        prio = 0;
        context = null;
        autoQueued.clear();
        ensureQueue();
        changed();
        refillCache();
    }

    void playQueueItem(int pos) {
        if (pos < 0 || pos >= queue.size()) {
            return;
        }
        Track q = queue.remove(pos);
        if (pos < prio) {
            prio--;
        }
        pushHistory();
        load(q.uri, q.display(), indexOf(q.uri), true, 0);
    }

    boolean isFav(Uri u) {
        return u != null && favs.contains(u.toString());
    }

    Uri currentUri() {
        return currentUri;
    }

    boolean currentFav() {
        return isFav(currentUri);
    }

    int favCount() {
        return favs.size();
    }

    void toggleFav(Uri u) {
        if (u == null) {
            toast(Tr.t("Esta pista no se puede guardar en favoritas"));
            return;
        }
        String k = u.toString();
        if (!favs.remove(k)) {
            favs.add(k);
        }
        saveFavs();
        changed();
    }

    private void loadFavs() {
        java.io.File f = new java.io.File(app.getFilesDir(), "favs.txt");
        if (!f.exists()) {
            return;
        }
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.length() > 0) {
                        favs.add(line);
                    }
                }
            } finally {
                r.close();
            }
        } catch (java.io.IOException ignored) {
        }
    }

    private void saveFavs() {
        final String[] copy = favs.toArray(new String[0]);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.io.File tmp = new java.io.File(app.getFilesDir(), "favs.tmp");
                    java.io.Writer w = new java.io.OutputStreamWriter(
                            new java.io.FileOutputStream(tmp), "UTF-8");
                    try {
                        for (String s : copy) {
                            w.write(s);
                            w.write('\n');
                        }
                    } finally {
                        w.close();
                    }
                    tmp.renameTo(new java.io.File(app.getFilesDir(), "favs.txt"));
                } catch (java.io.IOException ignored) {
                }
            }
        }, "favs").start();
    }

    // ---------------------------------------------------------- temporizador

    private static final int[] SLEEP_MIN = {0, 15, 30, 60, 90};

    /** Minutos que faltan para que se apague (0 = desactivado). */
    int sleepMinutes() {
        if (sleepIdx == 0) {
            return 0;
        }
        return (int) Math.max(1, (sleepEnd - System.currentTimeMillis() + 59999) / 60000);
    }

    /** Programa el apagado en {@code minutes} (0 = desactivar). */
    void setSleepMinutes(int minutes) {
        if (sleepTask != null) {
            main.removeCallbacks(sleepTask);
        }
        sleepIdx = minutes > 0 ? 1 : 0;
        if (minutes > 0) {
            sleepEnd = System.currentTimeMillis() + minutes * 60000L;
            sleepTask = new Runnable() {
                @Override
                public void run() {
                    fadeOutAndPause(20);
                }
            };
            main.postDelayed(sleepTask, minutes * 60000L);
        }
        changed();
    }

    void cycleSleep() {
        if (sleepTask != null) {
            main.removeCallbacks(sleepTask);
        }
        sleepIdx = (sleepIdx + 1) % SLEEP_MIN.length;
        if (sleepIdx > 0) {
            sleepEnd = System.currentTimeMillis() + SLEEP_MIN[sleepIdx] * 60000L;
            sleepTask = new Runnable() {
                @Override
                public void run() {
                    fadeOutAndPause(20);
                }
            };
            main.postDelayed(sleepTask, SLEEP_MIN[sleepIdx] * 60000L);
        }
        changed();
    }

    private void fadeOutAndPause(final int steps) {
        if (steps <= 0) {
            sleepIdx = 0;
            pause();
            engine.setVolume(1f);
            return;
        }
        engine.setVolume(steps / 20f);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                fadeOutAndPause(steps - 1);
            }
        }, 150);
    }

    // ------------------------------------------------------------ persistencia

    void savePos() {
        if (prefs == null || index < 0) {
            return;
        }
        prefs.edit().putInt("index", index)
                .putFloat("pos", (float) engine.getPositionSeconds()).apply();
    }

    // ------------------------------------------------------------- biblioteca

    void scan(final Uri tree) {
        if (scanning) {
            return;
        }
        scanning = true;
        scanCount = 0;
        prefs.edit().putString("tree", tree.toString()).apply();
        changed();
        final String label = Library.labelFor(tree);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Track> got;
                try {
                    got = Library.scan(app, tree, new Library.Progress() {
                    @Override
                    public void onCount(final int n) {
                        if (n % 50 == 0) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    scanCount = n;
                                    changed();
                                }
                            });
                        }
                    }
                    });
                } catch (Throwable t) {
                    Library.fail(t);
                    Library.buildReport(tree, 0, 0);
                    got = new ArrayList<Track>();
                }
                final List<Track> found = got;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishScan(found, label);
                    }
                });
            }
        }, "scan").start();
    }

    /** Escanea una carpeta propia de una lista, suma sus canciones a la biblioteca y las pone en la lista. */
    void addFolder(final Uri tree, final String listName) {
        if (scanning) {
            toast(Tr.t("Espera a que termine el escaneo"));
            return;
        }
        scanning = true;
        scanCount = 0;
        changed();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Track> got;
                try {
                    got = Library.scan(app, tree, new Library.Progress() {
                        @Override
                        public void onCount(final int n) {
                            if (n % 50 == 0) {
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        scanCount = n;
                                        changed();
                                    }
                                });
                            }
                        }
                    });
                } catch (Throwable t) {
                    Library.fail(t);
                    got = new ArrayList<Track>();
                }
                final List<Track> found = got;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishAddFolder(found, tree, listName);
                    }
                });
            }
        }, "scan-list").start();
    }

    /** Vuelve a leer la carpeta enlazada a la lista (añade las canciones nuevas). */
    void refreshListFolder(String listName) {
        String s = Playlists.I.folder(listName);
        if (s != null) {
            addFolder(Uri.parse(s), listName);
        }
    }

    private void finishAddFolder(List<Track> found, Uri tree, String listName) {
        scanning = false;
        scanCount = found.size();
        if (found.isEmpty()) {
            toast(Tr.t("No se encontró audio en esa carpeta"));
            changed();
            return;
        }
        HashSet<String> have = new HashSet<String>();
        for (Track t : tracks) {
            have.add(t.uri.toString());
        }
        ArrayList<String> uris = new ArrayList<String>();
        int added = 0;
        for (Track t : found) {
            String u = t.uri.toString();
            uris.add(u);
            if (have.add(u)) {
                tracks.add(t);
                added++;
            }
        }
        if (added > 0) {
            order = null;
            Library.save(app, libraryLabel, tracks);
            Meta.apply(tracks);
            startMetaScan();
            Imports.resync(app, tracks);
        }
        Playlists.I.setFolder(listName, tree.toString());
        int n = Playlists.I.add(listName, uris);
        toast(Tr.t("Carpeta enlazada: ") + n + Tr.t(" canciones nuevas en la lista"));
        changed();
    }

    void rescan() {
        String s = prefs.getString("tree", null);
        if (s != null) {
            scan(Uri.parse(s));
        }
    }

    boolean hasLibraryFolder() {
        return prefs != null && prefs.getString("tree", null) != null;
    }

    private void finishScan(List<Track> found, String label) {
        scanning = false;
        scanCount = found.size();
        if (found.isEmpty()) {
            toast(Tr.t("No se encontró audio · mira MENÚ → DIAGNÓSTICO"));
            changed();
            return;
        }
        // las canciones de listas con carpeta propia no deben desaparecer al escanear la carpeta madre
        HashSet<String> mine = Playlists.I.linkedUris();
        if (!mine.isEmpty()) {
            HashSet<String> inNew = new HashSet<String>();
            for (Track t : found) {
                inNew.add(t.uri.toString());
            }
            ArrayList<Track> merged = new ArrayList<Track>(found);
            for (Track t : tracks) {
                String u = t.uri.toString();
                if (mine.contains(u) && inNew.add(u)) {
                    merged.add(t);
                }
            }
            found = merged;
        }
        cacheFailed.clear();
        tracks.clear();
        tracks.addAll(found);
        order = null;
        history.clear();
        queue.clear();
        prio = 0;
        context = null;
        autoQueued.clear();
        libraryLabel = label;
        Library.save(app, label, tracks);
        Meta.apply(tracks);
        startMetaScan();
        Imports.resync(app, tracks);
        index = -1;
        if (currentUri != null) {
            for (int i = 0; i < tracks.size(); i++) {
                if (tracks.get(i).uri.equals(currentUri)) {
                    index = i;
                    break;
                }
            }
        }
        changed();
    }
}
