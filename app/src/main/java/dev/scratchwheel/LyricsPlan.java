package dev.scratchwheel;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Lógica pura (sin Android) de la descarga de letras en bloque: qué nombres probar, cómo se guarda el estado de cada
 * canción y cómo se elige el resultado de lrclib. Así se puede probar en la JVM (tools/CheckLyrics.java).
 */
final class LyricsPlan {
    static final String OK = "OK";          // letra guardada (descargada ahora)
    static final String EMBEBIDA = "EMBEBIDA"; // ya traía letra en el archivo o ya estaba guardada
    static final String NONE = "NONE";      // lrclib no tiene letra para esta canción
    static final String ERROR = "ERROR";    // falló por red o servidor; se reintenta
    static final String PENDIENTE = "PENDIENTE";

    private static final Pattern LIVE_SUFFIX = Pattern.compile("(?i)\\s+[-–—]\\s*live.*$");
    private static final Pattern PAREN_FEAT = Pattern.compile("(?i)\\s*[\\(\\[][^\\)\\]]*(feat|ft\\.|featuring|live|remaster)[^\\)\\]]*[\\)\\]]");
    private static final Pattern FEAT_TAIL = Pattern.compile("(?i)\\s+(feat|ft|featuring)\\.?\\s.*$");

    private LyricsPlan() {
    }

    /** Títulos a probar en orden: el original y versiones sin «- Live», «(feat. …)» ni la parte tras « / ». */
    static List<String> titleCandidates(String title) {
        List<String> out = new ArrayList<String>();
        add(out, title);
        String t = title == null ? "" : title.trim();
        String c = PAREN_FEAT.matcher(t).replaceAll("");
        c = LIVE_SUFFIX.matcher(c).replaceAll("");
        c = FEAT_TAIL.matcher(c).replaceAll("");
        add(out, c);
        int slash = c.indexOf(" / ");
        if (slash > 0) {
            add(out, c.substring(0, slash));
        }
        return out;
    }

    /** Artistas a probar en orden: el tal cual, sin «feat.», y la primera parte de «A/B». */
    static List<String> artistCandidates(String artist) {
        List<String> out = new ArrayList<String>();
        String a = artist == null ? "" : artist.trim();
        add(out, a);
        String c = FEAT_TAIL.matcher(a).replaceAll("").trim();
        add(out, c);
        int slash = c.indexOf('/');
        if (slash > 0) {
            add(out, c.substring(0, slash).trim());
        }
        return out;
    }

    private static void add(List<String> out, String s) {
        if (s == null) {
            return;
        }
        String v = s.trim();
        if (v.length() > 0 && !out.contains(v)) {
            out.add(v);
        }
    }

    /** ¿Merece reintentar este código HTTP? 429 (límite) y 5xx (servidor) sí; 404 (no existe) no. */
    static boolean retryableCode(int code) {
        return code == 429 || code >= 500;
    }

    /** Una canción de lrclib con su duración (s; 0 si no la da) y qué tipo de letra trae. */
    static final class Cand {
        final double durSec;
        final boolean synced;
        final boolean plain;

        Cand(double durSec, boolean synced, boolean plain) {
            this.durSec = durSec;
            this.synced = synced;
            this.plain = plain;
        }
    }

    /**
     * Elige el resultado de una búsqueda. Solo cuenta lo que tiene letra. Si se conoce la duración de la canción,
     * solo vale un resultado con ±3 s; si no se conoce, se acepta el primero con letra sincronizada, o sin tiempos.
     * Devuelve el índice o -1.
     */
    static int pick(List<Cand> cands, double wantSec) {
        int bestSync = -1;
        int bestPlain = -1;
        for (int i = 0; i < cands.size(); i++) {
            Cand c = cands.get(i);
            if (!c.synced && !c.plain) {
                continue;
            }
            if (wantSec > 0 && c.durSec > 0 && Math.abs(c.durSec - wantSec) > 3) {
                continue;
            }
            if (c.synced && bestSync < 0) {
                bestSync = i;
            } else if (c.plain && bestPlain < 0) {
                bestPlain = i;
            }
        }
        return bestSync >= 0 ? bestSync : bestPlain;
    }

    /** Una línea del estado de una canción. */
    static final class Entry {
        String key;
        String status;
        int tries;
        long when;
        String label;
        String note;

        Entry(String key, String status, int tries, long when, String label, String note) {
            this.key = key;
            this.status = status;
            this.tries = tries;
            this.when = when;
            this.label = label;
            this.note = note;
        }
    }

    /** Estado → una línea con tabuladores (los tabuladores y saltos de línea dentro de un campo se sustituyen). */
    static String toLine(Entry e) {
        return esc(e.key) + "\t" + e.status + "\t" + e.tries + "\t" + e.when + "\t" + esc(e.label) + "\t" + esc(e.note);
    }

    /** Lo contrario de toLine; null si la línea no es válida (se ignora al leer). */
    static Entry fromLine(String line) {
        String[] p = line.split("\t", -1);
        if (p.length < 6) {
            return null;
        }
        try {
            return new Entry(unesc(p[0]), p[1], Integer.parseInt(p[2]), Long.parseLong(p[3]), unesc(p[4]), unesc(p[5]));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "");
    }

    static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Una línea de la lista de comprobación legible: [x] hecha, [ ] sin letra, [!] error, [·] pendiente. */
    static String checkLine(String status, String label, String note) {
        String box;
        String what;
        if (OK.equals(status)) {
            box = "[x]";
            what = "descargada";
        } else if (EMBEBIDA.equals(status)) {
            box = "[x]";
            what = "ya tenía letra";
        } else if (NONE.equals(status)) {
            box = "[ ]";
            what = "sin letra en lrclib";
        } else if (ERROR.equals(status)) {
            box = "[!]";
            what = "error" + (note == null || note.length() == 0 ? "" : ": " + note);
        } else {
            box = "[·]";
            what = "pendiente";
        }
        return box + " " + label + " — " + what;
    }
}
