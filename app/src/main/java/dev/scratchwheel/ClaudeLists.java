package dev.scratchwheel;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Listas con Claude (solo sabor personal): exportar la biblioteca, mandársela a la app de Claude con un mensaje ya
 * escrito, e importar lo que devuelva (a mano desde un archivo, o compartiendo el archivo o el texto desde Claude a
 * Scratch). Las listas que vienen de Claude se apuntan aparte para enseñarlas detrás de las tuyas en el inicio.
 */
final class ClaudeLists {
    /** Paquete de la app de Claude para Android. */
    static final String CLAUDE_APP = "com.anthropic.claude";
    private static final String PREF = "claude_lists";

    private ClaudeLists() {
    }

    /** Mensaje que acompaña a la biblioteca: qué listas pedir y en qué formato devolverlas. */
    static String prompt() {
        return "Te paso mi biblioteca de música de Scratch (biblioteca-scratch.json). Hazme listas solo con canciones "
                + "de ese archivo:\n"
                + "1) Una lista por cada género grande que haya en mi biblioteca (rock, rap, rumba, pop…).\n"
                + "2) Entre 8 y 12 listas por género y estilo o ambiente (para conducir, para entrenar, tranquilas, "
                + "de fiesta, parecidas a un artista…), de 25 a 50 canciones cada una.\n"
                + "Devuélveme UN solo archivo playlist.json con este formato, usando el id de cada canción:\n"
                + "{\"format\": \"scratch-playlist\", \"version\": 1, \"playlists\": [{\"name\": \"Nombre corto (máx. 40 "
                + "letras)\", \"description\": \"una línea\", \"songs\": [{\"id\": \"...\", \"artist\": \"...\", "
                + "\"title\": \"...\"}]}]}\n"
                + "Sin canciones repetidas dentro de una lista y sin inventar canciones que no estén en el archivo.";
    }

    // ------------------------------------------------------------------ qué listas son de Claude

    private static List<String> stored(Context c) {
        List<String> l = new ArrayList<String>();
        String s = Lucent.prefs(c).getString(PREF, "");
        for (String n : s.split("\n")) {
            if (n.length() > 0 && !l.contains(n)) {
                l.add(n);
            }
        }
        return l;
    }

    /** Listas de Claude que siguen existiendo, de la más nueva a la más antigua. */
    static List<String> names(Context c) {
        List<String> out = new ArrayList<String>();
        List<String> all = stored(c);
        for (int i = all.size() - 1; i >= 0; i--) {
            String f = Playlists.I.find(all.get(i));
            if (f != null && !out.contains(f)) {
                out.add(f);
            }
        }
        return out;
    }

    static boolean is(Context c, String name) {
        return Flavor.PERSONAL && names(c).contains(name);
    }

    static void mark(Context c, String name) {
        List<String> l = stored(c);
        l.remove(name);
        l.add(name);
        StringBuilder sb = new StringBuilder();
        for (String n : l) {
            sb.append(n).append('\n');
        }
        SharedPreferences.Editor e = Lucent.prefs(c).edit();
        e.putString(PREF, sb.toString());
        e.apply();
    }

    static List<PlaylistJson.Song> librarySongs() {
        ArrayList<PlaylistJson.Song> l = new ArrayList<PlaylistJson.Song>();
        for (Player.Track t : new ArrayList<Player.Track>(Player.I.tracks)) {
            l.add(new PlaylistJson.Song(t.title, t.artist, t.album, t.durMs, t.name, t.folder()));
        }
        return l;
    }

    // ------------------------------------------------------------------ mandar a Claude

    /**
     * Prepara biblioteca-scratch.json y abre la app de Claude con el archivo y el mensaje (si no está instalada, el
     * menú de compartir de Android).
     */
    static void send(final Activity a) {
        if (Player.I.count() == 0) {
            android.widget.Toast.makeText(a, Tr.t("La biblioteca está vacía"), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        android.widget.Toast.makeText(a, Tr.t("Preparando la biblioteca…"), android.widget.Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                try {
                    File dir = new File(a.getCacheDir(), "share");
                    dir.mkdirs();
                    String v = "?";
                    try {
                        v = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
                    } catch (Exception ignored) {
                    }
                    String date = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                            .format(new java.util.Date());
                    java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir, "biblioteca-scratch.json"));
                    try {
                        o.write(PlaylistJson.exportLibrary(librarySongs(), v, date).getBytes("UTF-8"));
                    } finally {
                        o.close();
                    }
                } catch (Exception e) {
                    err = Tr.t("No se pudo exportar la biblioteca");
                }
                final String fe = err;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (fe != null) {
                            android.widget.Toast.makeText(a, fe, android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        Uri u = Uri.parse("content://" + a.getPackageName() + ".share/biblioteca-scratch.json");
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType("application/json");
                        i.putExtra(Intent.EXTRA_STREAM, u);
                        i.putExtra(Intent.EXTRA_TEXT, prompt());
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        Intent direct = new Intent(i);
                        direct.setPackage(CLAUDE_APP);
                        try {
                            a.startActivity(direct);
                        } catch (Exception notInstalled) {
                            a.startActivity(Intent.createChooser(i, Tr.t("Mandar la biblioteca a…")));
                        }
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------ importar lo que devuelve Claude

    /** Lo que llega compartido a Scratch (archivo o texto desde la app de Claude). true si había algo que leer. */
    static boolean fromShare(Activity a, Lucent th, Intent in) {
        if (in == null || !Flavor.PERSONAL || !Intent.ACTION_SEND.equals(in.getAction())) {
            return false;
        }
        List<Uri> uris = new ArrayList<Uri>();
        Object s = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (s instanceof Uri) {
            uris.add((Uri) s);
        }
        String text = in.getStringExtra(Intent.EXTRA_TEXT);
        in.setAction(null);
        if (uris.isEmpty() && (text == null || text.trim().length() == 0)) {
            return false;
        }
        importAll(a, th, uris, uris.isEmpty() ? text : null);
        return true;
    }

    /** Importa archivos y/o un texto con JSON de listas; las marca como de Claude y enseña el resumen. */
    static void importAll(final Activity a, final Lucent th, final List<Uri> uris, final String text) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder report = new StringBuilder();
                List<String> sources = new ArrayList<String>();
                for (Uri u : uris) {
                    try {
                        sources.add(read(a, u));
                    } catch (Exception e) {
                        report.append(Tr.t("No se pudo leer el archivo.")).append("\n\n");
                    }
                }
                if (text != null) {
                    sources.add(text);
                }
                List<PlaylistJson.Song> lib = librarySongs();
                List<Player.Track> tr = new ArrayList<Player.Track>(Player.I.tracks);
                int made = 0;
                for (String src : sources) {
                    List<PlaylistJson.Playlist> lists;
                    try {
                        lists = PlaylistJson.parse(src);
                    } catch (IllegalArgumentException e) {
                        report.append("library".equals(e.getMessage())
                                ? Tr.t("Ese archivo es la biblioteca exportada, no una lista de Claude.")
                                : Tr.t("El archivo no es un JSON válido.")).append("\n\n");
                        continue;
                    } catch (Exception e) {
                        report.append(Tr.t("No se pudo leer el archivo.")).append("\n\n");
                        continue;
                    }
                    for (PlaylistJson.Playlist pl : lists) {
                        PlaylistJson.Match m = PlaylistJson.match(pl, lib);
                        if (m.found.isEmpty()) {
                            report.append("«").append(pl.name).append("»: ")
                                    .append(Tr.t("ninguna canción encontrada")).append("\n\n");
                            continue;
                        }
                        String name = uniqueName(pl.name);
                        ArrayList<String> us = new ArrayList<String>();
                        for (int idx : m.found) {
                            us.add(tr.get(idx).uri.toString());
                        }
                        Playlists.I.create(name);
                        Playlists.I.add(name, us);
                        mark(a, name);
                        made++;
                        report.append("«").append(name).append("»: ").append(m.found.size()).append(Tr.t(" canciones"));
                        if (!m.missing.isEmpty()) {
                            report.append(", ").append(m.missing.size()).append(Tr.t(" no encontradas"));
                            for (int k = 0; k < Math.min(5, m.missing.size()); k++) {
                                report.append("\n– ").append(m.missing.get(k));
                            }
                            if (m.missing.size() > 5) {
                                report.append("\n…");
                            }
                        }
                        report.append("\n\n");
                    }
                }
                final int fm = made;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (a.isFinishing()) {
                            return;
                        }
                        new DotDialog(a, th)
                                .title(fm > 0 ? (fm == 1 ? Tr.t("Lista creada") : fm + Tr.t(" listas creadas"))
                                        : Tr.t("NO SE CREÓ NINGUNA LISTA"))
                                .message(report.toString().trim())
                                .button("OK", Lucent.ACCENT, null).show();
                    }
                });
            }
        }).start();
    }

    private static String read(Context c, Uri u) throws java.io.IOException {
        java.io.InputStream in = c.getContentResolver().openInputStream(u);
        if (in == null) {
            throw new java.io.IOException("null");
        }
        try {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 8 * 1024 * 1024) {
                    throw new java.io.IOException("big");
                }
            }
            return new String(b.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    /** Nombre libre para la lista: si ya existe, «Nombre (2)», «Nombre (3)»… (máx. 40 letras). */
    static String uniqueName(String base) {
        String b = base.replace('\n', ' ').replace('\t', ' ').trim();
        if (b.length() == 0) {
            b = "Claude";
        }
        if (b.length() > 40) {
            b = b.substring(0, 40).trim();
        }
        if (Playlists.I.find(b) == null) {
            return b;
        }
        for (int n = 2; n < 1000; n++) {
            String suf = " (" + n + ")";
            String c = (b.length() + suf.length() > 40 ? b.substring(0, 40 - suf.length()).trim() : b) + suf;
            if (Playlists.I.find(c) == null) {
                return c;
            }
        }
        return b;
    }
}
