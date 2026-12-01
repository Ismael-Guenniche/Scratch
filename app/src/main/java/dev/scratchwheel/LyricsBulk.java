package dev.scratchwheel;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Descarga en bloque de letras (Ajustes → LETRAS): busca en lrclib.net la letra de cada canción de la biblioteca que
 * no tenga ninguna (ni guardada ni incrustada) y la guarda en la app. Artista y título salen de las etiquetas o, si no
 * hay, del nombre del archivo («Artista - Título.mp3»). Las que no se encuentran se apuntan para no buscarlas otra vez
 * (salvo que se pida reintentar). Solo se envía título, artista, álbum y duración.
 */
final class LyricsBulk {
    private static volatile boolean running;
    private static volatile boolean cancel;
    static volatile int total;
    static volatile int done;
    static volatile int found;
    static volatile int had;
    static volatile int missed;
    static volatile int errors;

    private LyricsBulk() {
    }

    static boolean running() {
        return running;
    }

    static void stop() {
        cancel = true;
    }

    private static File notFoundFile(Context c) {
        return new File(new File(c.getFilesDir(), "lyrics"), "no-encontradas.txt");
    }

    /** Cuántas se apuntaron como no encontradas en descargas anteriores. */
    static int notFoundCount(Context c) {
        return readSet(notFoundFile(c)).size();
    }

    static synchronized void start(Context ctx, final boolean retryMissing) {
        if (running) {
            return;
        }
        final Context c = ctx.getApplicationContext();
        final List<Player.Track> list = new ArrayList<Player.Track>(Player.I.tracks);
        running = true;
        cancel = false;
        total = list.size();
        done = 0;
        found = 0;
        had = 0;
        missed = 0;
        errors = 0;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Set<String> notFound = retryMissing ? new HashSet<String>() : readSet(notFoundFile(c));
                try {
                    // 3 a la vez: rápido sin abusar del servidor de lrclib
                    java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(3);
                    for (final Player.Track t : list) {
                        ex.execute(new Runnable() {
                            @Override
                            public void run() {
                                if (!cancel) {
                                    one(c, t, notFound);
                                }
                                synchronized (LyricsBulk.class) {
                                    done++;
                                }
                            }
                        });
                    }
                    ex.shutdown();
                    ex.awaitTermination(1, java.util.concurrent.TimeUnit.DAYS);
                } catch (InterruptedException ignored) {
                } finally {
                    synchronized (notFound) {
                        writeSet(notFoundFile(c), notFound);
                    }
                    running = false;
                }
            }
        }, "letras-en-bloque").start();
    }

    private static void one(Context c, Player.Track t, Set<String> notFound) {
        Uri u = t.uri;
        String key = u.toString();
        synchronized (notFound) {
            if (notFound.contains(key)) {
                count(3);
                return;
            }
        }
        if (LyricsStore.hasOwn(c, u) || !LyricsStore.embeddedOnly(c, u).isEmpty()) {
            count(2);
            return;
        }
        String artist = Groups.artistOf(t.artist, t.name);
        String title = Groups.titleOf(t.title, t.name);
        if (artist.length() == 0 || title.length() == 0) {
            synchronized (notFound) {
                notFound.add(key);
            }
            count(3);
            return;
        }
        try {
            String l = LyricsStore.fetchOnline(title, artist, t.album, (int) (t.durMs / 1000));
            if (l != null) {
                LyricsStore.save(c, u, l);
                count(1);
            } else {
                synchronized (notFound) {
                    notFound.add(key);
                }
                count(3);
            }
        } catch (Exception e) {
            count(4); // sin conexión o error del servidor: no se apunta, se reintentará la próxima vez
        }
    }

    private static synchronized void count(int what) {
        if (what == 1) {
            found++;
        } else if (what == 2) {
            had++;
        } else if (what == 3) {
            missed++;
        } else {
            errors++;
        }
    }

    private static Set<String> readSet(File f) {
        Set<String> s = new HashSet<String>();
        if (!f.exists()) {
            return s;
        }
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.length() > 0) {
                        s.add(line);
                    }
                }
            } finally {
                r.close();
            }
        } catch (java.io.IOException ignored) {
        }
        return s;
    }

    private static void writeSet(File f, Set<String> s) {
        try {
            f.getParentFile().mkdirs();
            java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), "UTF-8");
            try {
                for (String k : s) {
                    w.write(k);
                    w.write('\n');
                }
            } finally {
                w.close();
            }
        } catch (java.io.IOException ignored) {
        }
    }
}
