package dev.scratchwheel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Artistas y álbumes de la biblioteca (sin Android, testable). Se agrupa sin mayúsculas, acentos ni signos; si una
 * canción no tiene etiqueta de artista se saca del nombre «Artista - Título.mp3».
 */
final class Groups {
    private Groups() {
    }

    /** Un artista o un álbum. */
    static final class Group {
        final String key;
        String name;
        /** Álbum: su artista (o «VARIOS»). Artista: número de álbumes. */
        String sub = "";
        final List<Integer> tracks = new ArrayList<Integer>();
        private String firstArtist;
        private boolean mixed;

        Group(String key, String name) {
            this.key = key;
            this.name = name;
        }
    }

    /**
     * Artista principal de una canción: la etiqueta o, si no hay, lo que va antes de « - » en el nombre del archivo.
     * Con colaboraciones cuenta solo el primero: se corta por «/», «;» (varios artistas en la etiqueta) y por
     * «feat.» / «ft.» / «featuring». No se corta «AC/DC» (partes de 1–3 letras). Las comas, «&» y «x» solo se cortan
     * con la biblioteca delante ({@link #credit}), para no romper «Tyler, The Creator» o «Simon & Garfunkel».
     */
    static String artistOf(String artist, String file) {
        String raw = rawArtistOf(artist, file);
        return raw.length() == 0 ? "" : hardSplit(mainArtist(raw)).get(0);
    }

    /** La etiqueta de artista tal cual (o lo que va antes de « - » en el nombre del archivo). */
    static String rawArtistOf(String artist, String file) {
        if (artist != null && artist.trim().length() > 0) {
            return artist.trim();
        }
        if (file == null) {
            return "";
        }
        int dash = file.indexOf(" - ");
        return dash > 0 ? file.substring(0, dash).trim() : "";
    }

    private static final java.util.regex.Pattern FEAT = java.util.regex.Pattern.compile(
            "(?i)\\s*[\\(\\[]?\\s*\\b(feat\\.?|ft\\.?|featuring)\\s.*$");
    private static final java.util.regex.Pattern FEAT_GUESTS = java.util.regex.Pattern.compile(
            "(?i)\\b(?:feat\\.?|ft\\.?|featuring)\\s+(.*?)[\\)\\]]?\\s*$");
    /** Separadores «blandos»: solo se cortan si lo de delante ya es un artista de la biblioteca. */
    private static final java.util.regex.Pattern SOFT = java.util.regex.Pattern.compile(
            "\\s*(?:,|&|\\+|\\s[xX]\\s|\\sy\\s|\\sand\\s|\\swith\\s|\\svs\\.?\\s)\\s*");

    /** Quita lo que va desde «feat.», «ft.» o «featuring» (con o sin paréntesis). */
    static String mainArtist(String a) {
        String m = FEAT.matcher(a).replaceFirst("").trim();
        return m.length() > 0 ? m : a;
    }

    /** Parte por «/», «;» y el separador nulo de ID3, salvo nombres como «AC/DC» (todas las partes de 1–3 letras). */
    static List<String> hardSplit(String a) {
        List<String> out = new ArrayList<String>();
        String[] p = a.split("\\s*[/;\\u0000]\\s*");
        boolean shortOnly = p.length > 1;
        for (String x : p) {
            if (x.trim().length() > 3) {
                shortOnly = false;
            }
        }
        if (shortOnly || p.length <= 1) {
            out.add(a.trim());
            return out;
        }
        for (String x : p) {
            if (x.trim().length() > 0) {
                out.add(x.trim());
            }
        }
        if (out.isEmpty()) {
            out.add(a.trim());
        }
        return out;
    }

    /**
     * Artistas «sueltos» de la biblioteca (claves): los que aparecen solos en alguna canción, sin «/», «;» ni «feat.».
     * Sirven para decidir si «Estopa, Rosalía» es una colaboración de Estopa (sí, si Estopa sale sola en otra canción)
     * o un nombre con coma como «Tyler, The Creator» (que también sale solo y se deja entero).
     */
    static java.util.Set<String> known(Iterable<String> rawArtists) {
        java.util.Set<String> k = new java.util.HashSet<String>();
        for (String r : rawArtists) {
            if (r == null || r.trim().length() == 0) {
                continue;
            }
            String m = mainArtist(r.trim());
            if (m.equals(r.trim()) && hardSplit(m).size() == 1) {
                k.add(SmartSearch.norm(m));
            }
        }
        return k;
    }

    /** Créditos de una canción: el artista principal y los invitados. */
    static final class Credit {
        final String main;
        final List<String> guests;

        Credit(String main, List<String> guests) {
            this.main = main;
            this.guests = guests;
        }
    }

    /** Separa el artista principal de los invitados con ayuda de los artistas sueltos de la biblioteca. */
    static Credit credit(String raw, java.util.Set<String> known) {
        List<String> guests = new ArrayList<String>();
        if (raw == null || raw.trim().length() == 0) {
            return new Credit("", guests);
        }
        raw = raw.trim();
        java.util.regex.Matcher fm = FEAT_GUESTS.matcher(raw);
        if (fm.find()) {
            addSoft(guests, fm.group(1));
        }
        List<String> parts = hardSplit(mainArtist(raw));
        String main = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            addSoft(guests, parts.get(i));
        }
        // «Estopa, Rosalía» / «Estopa & X» / «Estopa x X»: solo si «Estopa» sale sola en otra canción. «Tyler, The
        // Creator» no se corta porque «Tyler» no es un artista suelto.
        if (known != null) {
            java.util.regex.Matcher sm = SOFT.matcher(main);
            if (sm.find() && sm.start() > 0) {
                String head = main.substring(0, sm.start()).trim();
                if (known.contains(SmartSearch.norm(head))) {
                    addSoft(guests, main.substring(sm.end()));
                    main = head;
                }
            }
        }
        return new Credit(main, guests);
    }

    private static void addSoft(List<String> out, String s) {
        for (String x : s.split("\\s*(?:,|&|/|;|\\s[xX]\\s|\\sy\\s|\\sand\\s)\\s*")) {
            if (x.trim().length() > 0 && !out.contains(x.trim())) {
                out.add(x.trim());
            }
        }
    }

    /**
     * Título para buscar la letra o enviar la escucha: la etiqueta o, si no hay, lo que va después de « - » en el
     * nombre del archivo, sin la extensión.
     */
    static String titleOf(String title, String file) {
        if (title != null && title.trim().length() > 0) {
            return title.trim();
        }
        if (file == null) {
            return "";
        }
        String f = file.replaceFirst("\\.[A-Za-z0-9]{2,4}$", "");
        int dash = f.indexOf(" - ");
        return (dash > 0 ? f.substring(dash + 3) : f).trim();
    }

    /** Clave de artista (la misma que usa la pestaña ARTISTAS). */
    static String artistKey(String artist, String file) {
        return SmartSearch.norm(artistOf(artist, file));
    }

    /**
     * ¿Es un single? Sin álbum en las etiquetas, con el mismo nombre que la canción o un álbum con una sola canción
     * en la biblioteca.
     */
    static boolean isSingle(String album, String title, int tracksInAlbum) {
        String a = SmartSearch.norm(album == null ? "" : album);
        return a.length() == 0 || tracksInAlbum <= 1 || a.equals(SmartSearch.norm(title == null ? "" : title));
    }

    /**
     * Orden de la página de un artista: primero sus álbumes (por nombre, cada uno con sus canciones en el orden de
     * la biblioteca) y después los singles. {@code albums} y {@code titles} van en paralelo a toda la biblioteca.
     * Devuelve también, en {@code counts}, [álbumes, singles] si no es null.
     */
    static List<Integer> artistPage(List<Integer> tracks, final List<String> albums, List<String> titles, int[] counts) {
        final Map<String, Integer> per = new java.util.HashMap<String, Integer>();
        for (int i : tracks) {
            String k = SmartSearch.norm(albums.get(i) == null ? "" : albums.get(i));
            Integer c = per.get(k);
            per.put(k, c == null ? 1 : c + 1);
        }
        List<Integer> alb = new ArrayList<Integer>();
        List<Integer> sing = new ArrayList<Integer>();
        java.util.Set<String> albumKeys = new java.util.HashSet<String>();
        for (int i : tracks) {
            String k = SmartSearch.norm(albums.get(i) == null ? "" : albums.get(i));
            if (isSingle(albums.get(i), titles.get(i), per.get(k))) {
                sing.add(i);
            } else {
                alb.add(i);
                albumKeys.add(k);
            }
        }
        // orden estable: por nombre de álbum, y dentro de cada álbum como venían
        Collections.sort(alb, new Comparator<Integer>() {
            @Override
            public int compare(Integer x, Integer y) {
                return SmartSearch.norm(albums.get(x)).compareTo(SmartSearch.norm(albums.get(y)));
            }
        });
        if (counts != null && counts.length >= 2) {
            counts[0] = albumKeys.size();
            counts[1] = sing.size();
        }
        alb.addAll(sing);
        return alb;
    }

    /**
     * Agrupa. {@code artists}, {@code albums} y {@code files} van en paralelo (una entrada por canción).
     * Por artista: las canciones sin artista van a un grupo «» al final. Por álbum: las que no tienen álbum, igual.
     */
    static List<Group> build(List<String> artists, List<String> albums, List<String> files, boolean byAlbum) {
        Map<String, Group> m = new LinkedHashMap<String, Group>();
        Map<String, java.util.Set<String>> albumsOfArtist = new java.util.HashMap<String, java.util.Set<String>>();
        List<String> raws = new ArrayList<String>(files.size());
        for (int i = 0; i < files.size(); i++) {
            raws.add(rawArtistOf(artists.get(i), files.get(i)));
        }
        java.util.Set<String> known = known(raws);
        for (int i = 0; i < files.size(); i++) {
            String ar = credit(raws.get(i), known).main;
            String al = albums.get(i) == null ? "" : albums.get(i).trim();
            String name = byAlbum ? al : ar;
            String key = SmartSearch.norm(name);
            Group g = m.get(key);
            if (g == null) {
                g = new Group(key, name);
                m.put(key, g);
            }
            g.tracks.add(i);
            if (byAlbum) {
                String ak = SmartSearch.norm(ar);
                if (g.firstArtist == null) {
                    g.firstArtist = ar;
                } else if (!SmartSearch.norm(g.firstArtist).equals(ak)) {
                    g.mixed = true;
                }
            } else if (al.length() > 0) {
                java.util.Set<String> s = albumsOfArtist.get(key);
                if (s == null) {
                    s = new java.util.HashSet<String>();
                    albumsOfArtist.put(key, s);
                }
                s.add(SmartSearch.norm(al));
            }
        }
        List<Group> out = new ArrayList<Group>(m.values());
        for (Group g : out) {
            if (byAlbum) {
                g.sub = g.mixed ? "*" : (g.firstArtist == null ? "" : g.firstArtist);
            } else {
                java.util.Set<String> s = albumsOfArtist.get(g.key);
                g.sub = String.valueOf(s == null ? 0 : s.size());
            }
        }
        Collections.sort(out, new Comparator<Group>() {
            @Override
            public int compare(Group a, Group b) {
                boolean ea = a.key.length() == 0;
                boolean eb = b.key.length() == 0;
                if (ea != eb) {
                    return ea ? 1 : -1;
                }
                return a.key.compareTo(b.key);
            }
        });
        return out;
    }
}
