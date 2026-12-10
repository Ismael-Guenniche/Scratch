package dev.scratchwheel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Pruebas de LyricsPlan (descarga de letras en bloque). Sin Android: se ejecuta en la JVM. */
public final class CheckLyrics {
    private static int fails;

    private static void ok(boolean cond, String what) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + what);
        }
    }

    public static void main(String[] args) {
        // Títulos: «- Live», «(feat…)» y «/» se prueban también sin esa parte.
        List<String> t1 = LyricsPlan.titleCandidates("Numb / Encore - Live");
        ok(t1.get(0).equals("Numb / Encore - Live"), "el título original va primero");
        ok(t1.contains("Numb / Encore"), "quita «- Live»");
        ok(t1.contains("Numb"), "prueba la parte antes de «/»");
        List<String> t2 = LyricsPlan.titleCandidates("Red to Black (feat. Kenna, Jonah Matranga)");
        ok(t2.contains("Red to Black"), "quita «(feat. …)»");
        List<String> t3 = LyricsPlan.titleCandidates("From the Inside - Live");
        ok(t3.contains("From the Inside"), "quita «- Live» sin paréntesis");
        List<String> t4 = LyricsPlan.titleCandidates("Battle Symphony");
        ok(t4.size() == 1 && t4.get(0).equals("Battle Symphony"), "título normal: una sola versión");
        List<String> t5 = LyricsPlan.titleCandidates("Angry Again");
        ok(t5.size() == 1, "sin cambios no duplica");
        List<String> t6 = LyricsPlan.titleCandidates("Song (Live at Madison Square Garden)");
        ok(t6.contains("Song"), "quita «(Live …)»");
        List<String> t7 = LyricsPlan.titleCandidates("");
        ok(t7.size() == 0 || t7.get(0).isEmpty() == false, "título vacío no rompe");

        // Artistas: «feat.», «A/B» y primera parte.
        List<String> a1 = LyricsPlan.artistCandidates("JAY-Z/Linkin Park");
        ok(a1.contains("JAY-Z/Linkin Park") && a1.contains("JAY-Z"), "artista A/B prueba la primera parte");
        List<String> a2 = LyricsPlan.artistCandidates("Fort Minor feat. Kenna");
        ok(a2.contains("Fort Minor"), "artista quita «feat.»");
        List<String> a3 = LyricsPlan.artistCandidates("YOASOBI");
        ok(a3.size() == 1, "artista simple: una sola versión");

        // Códigos: solo 429 y 5xx se reintentan; 404 no.
        ok(LyricsPlan.retryableCode(429), "429 se reintenta");
        ok(LyricsPlan.retryableCode(500) && LyricsPlan.retryableCode(503), "5xx se reintenta");
        ok(!LyricsPlan.retryableCode(404), "404 no se reintenta (no existe)");
        ok(!LyricsPlan.retryableCode(200), "200 no se reintenta");

        // Elección de resultado con la duración.
        List<LyricsPlan.Cand> c = new ArrayList<LyricsPlan.Cand>();
        c.add(new LyricsPlan.Cand(200, true, false));  // duración lejana
        c.add(new LyricsPlan.Cand(241, false, true));  // duración buena, solo texto plano
        c.add(new LyricsPlan.Cand(242, true, false));  // duración buena, con tiempos
        ok(LyricsPlan.pick(c, 241) == 2, "con duración: elige la buena y prefiere la sincronizada");
        ok(LyricsPlan.pick(c, 100) == -1, "con duración muy distinta: no elige ninguna");
        List<LyricsPlan.Cand> c2 = new ArrayList<LyricsPlan.Cand>();
        c2.add(new LyricsPlan.Cand(0, false, true));
        ok(LyricsPlan.pick(c2, 0) == 0, "sin duración conocida: acepta texto plano");
        List<LyricsPlan.Cand> c3 = new ArrayList<LyricsPlan.Cand>();
        c3.add(new LyricsPlan.Cand(0, false, false));
        ok(LyricsPlan.pick(c3, 200) == -1, "resultado sin letra no cuenta");

        // Estado: ida y vuelta con tabuladores, saltos de línea y barras.
        LyricsPlan.Entry e = new LyricsPlan.Entry("content://x/1", LyricsPlan.ERROR, 2, 1700000000000L,
                "AC/DC\tTrack", "sin\nconexión\\x");
        String line = LyricsPlan.toLine(e);
        ok(line.split("\t", -1).length == 6, "una línea por canción (6 campos)");
        ok(!line.contains("\n"), "sin saltos de línea reales");
        LyricsPlan.Entry back = LyricsPlan.fromLine(line);
        ok(back != null && back.key.equals(e.key) && back.status.equals(ERRS())
                && back.tries == 2 && back.when == e.when && back.label.equals(e.label)
                && back.note.equals(e.note), "ida y vuelta del estado");
        ok(LyricsPlan.fromLine("basura") == null, "línea inválida se ignora");
        ok(LyricsPlan.fromLine("a\tOK\tno-numero\t0\tx\ty") == null, "número inválido se ignora");

        // Lista legible.
        ok(LyricsPlan.checkLine(LyricsPlan.OK, "A - B", "").startsWith("[x]"), "hecha → [x]");
        ok(LyricsPlan.checkLine(LyricsPlan.EMBEBIDA, "A - B", "").startsWith("[x]"), "ya tenía → [x]");
        ok(LyricsPlan.checkLine(LyricsPlan.NONE, "A - B", "").startsWith("[ ]"), "sin letra → [ ]");
        ok(LyricsPlan.checkLine(LyricsPlan.ERROR, "A - B", "sin conexión").startsWith("[!]"), "error → [!]");
        ok(LyricsPlan.checkLine(LyricsPlan.PENDIENTE, "A - B", "").startsWith("[·]"), "pendiente → [·]");
        ok(LyricsPlan.checkLine(LyricsPlan.ERROR, "A - B", "x").contains("error: x"), "error incluye el motivo");

        System.out.println(fails == 0 ? "LETRAS OK" : "LETRAS CON " + fails + " FALLOS");
        if (fails != 0) {
            System.exit(1);
        }
    }

    private static String ERRS() {
        return LyricsPlan.ERROR;
    }
}
