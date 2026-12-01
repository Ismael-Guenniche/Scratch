package dev.scratchwheel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Artistas, álbumes y singles de la biblioteca con sus datos (canciones, duración, escuchas, fecha) y los órdenes de
 * las pantallas ARTISTAS y CANCIONES. Sin Android: se prueba en tools/CheckLists.java.
 *
 * Un single es una canción sin álbum, con un álbum de una sola canción en toda la biblioteca o con el mismo nombre que
 * la canción (Groups.isSingle). Los álbumes se juntan sin mayúsculas, acentos ni signos, igual que la pestaña ÁLBUMES.
 */
final class Catalog {
    private Catalog() {
    }

    /** Una canción de la biblioteca ({@code idx} es su posición en Player.tracks). */
    static final class Song {
        final int idx;
        final String title;
        final String artist;
        final String album;
        final long durMs;
        final long added;
        final long plays;
        final long last;
        String artistKey;
        /** Artista principal (sin invitados). */
        String mainArtist = "";
        /** Claves de los invitados («feat.», «/», «, »…). */
        final List<String> guestKeys = new ArrayList<String>();
        String albumKey;
        boolean single;

        Song(int idx, String title, String artist, String album, long durMs, long added, long plays, long last) {
            this.idx = idx;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album.trim();
            this.durMs = durMs;
            this.added = added;
            this.plays = plays;
            this.last = last;
        }
    }

    /** Un artista o un álbum. */
    static final class Entry {
        final String key;
        String name;
        /** Álbum: su artista («» si hay varios). */
        String artist = "";
        String artistKey = "";
        boolean variousArtists;
        final List<Song> songs = new ArrayList<Song>();
        /** Artista: sus álbumes y sus singles. */
        final List<Entry> albums = new ArrayList<Entry>();
        final List<Song> singles = new ArrayList<Song>();
        /** Artista: canciones de otros en las que sale como invitado. */
        final List<Song> appearsOn = new ArrayList<Song>();
        long durMs;
        long added;
        long plays;
        long last;

        Entry(String key, String name) {
            this.key = key;
            this.name = name;
        }

        int albumCount() {
            return albums.size();
        }

        /** Canciones ordenadas de más a menos escuchadas (solo las escuchadas alguna vez). */
        List<Song> top(int max) {
            List<Song> l = new ArrayList<Song>();
            for (Song s : songs) {
                if (s.plays > 0) {
                    l.add(s);
                }
            }
            Collections.sort(l, new Comparator<Song>() {
                @Override
                public int compare(Song a, Song b) {
                    return Long.compare(b.plays, a.plays);
                }
            });
            return l.size() > max ? new ArrayList<Song>(l.subList(0, max)) : l;
        }

        private void add(Song s) {
            songs.add(s);
            durMs += s.durMs;
            added = Math.max(added, s.added);
            plays += s.plays;
            last = Math.max(last, s.last);
        }
    }

    /** Todo lo calculado de una vez. */
    static final class Data {
        final List<Song> songs;
        final List<Entry> artists = new ArrayList<Entry>();
        final List<Entry> albums = new ArrayList<Entry>();
        final List<Song> singles = new ArrayList<Song>();
        final Map<String, Entry> artistByKey = new HashMap<String, Entry>();
        final Map<String, Entry> albumByKey = new HashMap<String, Entry>();

        Data(List<Song> songs) {
            this.songs = songs;
        }
    }

    static Data build(List<Song> songs) {
        Data d = new Data(songs);
        Map<String, Integer> perAlbum = new HashMap<String, Integer>();
        List<String> raws = new ArrayList<String>(songs.size());
        for (Song s : songs) {
            raws.add(s.artist);
        }
        java.util.Set<String> known = Groups.known(raws);
        for (Song s : songs) {
            Groups.Credit cr = Groups.credit(s.artist, known);
            s.mainArtist = cr.main;
            s.artistKey = SmartSearch.norm(cr.main);
            s.guestKeys.clear();
            for (String g : cr.guests) {
                String gk = SmartSearch.norm(g);
                if (gk.length() > 0 && !gk.equals(s.artistKey) && !s.guestKeys.contains(gk)) {
                    s.guestKeys.add(gk);
                }
            }
            s.albumKey = SmartSearch.norm(s.album);
            if (s.albumKey.length() > 0) {
                Integer c = perAlbum.get(s.albumKey);
                perAlbum.put(s.albumKey, c == null ? 1 : c + 1);
            }
        }
        Map<String, Entry> ar = new LinkedHashMap<String, Entry>();
        Map<String, Entry> al = new LinkedHashMap<String, Entry>();
        for (Song s : songs) {
            Integer n = perAlbum.get(s.albumKey);
            s.single = Groups.isSingle(s.album, s.title, n == null ? 0 : n);
            Entry a = ar.get(s.artistKey);
            if (a == null) {
                a = new Entry(s.artistKey, s.mainArtist);
                ar.put(s.artistKey, a);
            }
            a.add(s);
            if (s.single) {
                d.singles.add(s);
                a.singles.add(s);
            } else {
                Entry b = al.get(s.albumKey);
                if (b == null) {
                    b = new Entry(s.albumKey, s.album);
                    b.artist = a.name;
                    b.artistKey = a.key;
                    al.put(s.albumKey, b);
                } else if (!b.artistKey.equals(a.key)) {
                    b.variousArtists = true;
                }
                b.add(s);
            }
        }
        for (Entry b : al.values()) {
            if (b.variousArtists) {
                b.artist = "";
                // el álbum sale en la página de cada artista que tiene canciones en él
                java.util.Set<String> seen = new java.util.HashSet<String>();
                for (Song s : b.songs) {
                    if (seen.add(s.artistKey)) {
                        ar.get(s.artistKey).albums.add(b);
                    }
                }
            } else {
                ar.get(b.artistKey).albums.add(b);
            }
        }
        // APARECE EN: solo para invitados que también son artistas de la biblioteca
        for (Song s : songs) {
            for (String gk : s.guestKeys) {
                Entry g = ar.get(gk);
                if (g != null) {
                    g.appearsOn.add(s);
                }
            }
        }
        d.artists.addAll(ar.values());
        d.albums.addAll(al.values());
        d.artistByKey.putAll(ar);
        d.albumByKey.putAll(al);
        return d;
    }

    /**
     * Un «álbum» que no cuenta como tal (todas sus canciones son singles, p. ej. un álbum de una canción): para poder
     * abrir su página igualmente desde la pestaña ÁLBUMES de la biblioteca. null si no hay canciones con esa clave.
     */
    static Entry looseAlbum(Data d, String key) {
        Entry b = null;
        for (Song s : d.songs) {
            if (s.albumKey.equals(key) && key.length() > 0) {
                if (b == null) {
                    b = new Entry(key, s.album);
                    b.artist = s.mainArtist;
                    b.artistKey = s.artistKey;
                } else if (!b.artistKey.equals(s.artistKey)) {
                    b.variousArtists = true;
                    b.artist = "";
                }
                b.add(s);
            }
        }
        return b;
    }

    // ---------------------------------------------------------------- órdenes

    static final int NAME_AZ = 0;
    static final int NAME_ZA = 1;
    static final int ARTIST = 2;
    static final int ALBUM = 3;
    static final int SONGS = 4;
    static final int ALBUMS = 5;
    static final int ADDED = 6;
    static final int OLDEST = 7;
    static final int PLAYS = 8;
    static final int LAST = 9;
    static final int LONGEST = 10;
    static final int SHORTEST = 11;
    static final int RANDOM = 12;

    /** Nombre de cada orden (se traduce con Tr). */
    static String sortName(int s) {
        switch (s) {
            case NAME_AZ: return "Nombre (A-Z)";
            case NAME_ZA: return "Nombre (Z-A)";
            case ARTIST: return "Artista";
            case ALBUM: return "Álbum";
            case SONGS: return "Más canciones";
            case ALBUMS: return "Más álbumes";
            case ADDED: return "Añadidos hace poco";
            case OLDEST: return "Añadidos hace más";
            case PLAYS: return "Más escuchados";
            case LAST: return "Escuchados hace poco";
            case LONGEST: return "Más largos";
            case SHORTEST: return "Más cortos";
            default: return "Aleatorio";
        }
    }

    static final int[] ARTIST_SORTS = {NAME_AZ, NAME_ZA, SONGS, ALBUMS, ADDED, OLDEST, PLAYS, LAST, LONGEST, SHORTEST, RANDOM};
    static final int[] ALBUM_SORTS = {NAME_AZ, NAME_ZA, ARTIST, SONGS, ADDED, OLDEST, PLAYS, LAST, LONGEST, SHORTEST, RANDOM};
    static final int[] SONG_SORTS = {NAME_AZ, NAME_ZA, ARTIST, ALBUM, ADDED, OLDEST, PLAYS, LAST, LONGEST, SHORTEST, RANDOM};

    private static int byName(String a, String b) {
        String x = SmartSearch.norm(a);
        String y = SmartSearch.norm(b);
        // lo que no tiene nombre (artista desconocido) siempre al final
        if (x.isEmpty() != y.isEmpty()) {
            return x.isEmpty() ? 1 : -1;
        }
        return x.compareTo(y);
    }

    /** Ordena artistas o álbumes (copia nueva). {@code seed} fija el orden aleatorio. */
    static List<Entry> sortEntries(List<Entry> in, final int sort, long seed) {
        List<Entry> l = new ArrayList<Entry>(in);
        if (sort == RANDOM) {
            Collections.shuffle(l, new java.util.Random(seed));
            return l;
        }
        Collections.sort(l, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                int c;
                switch (sort) {
                    case NAME_ZA: c = -byName(a.name, b.name); break;
                    case ARTIST: c = byName(a.artist, b.artist); break;
                    case SONGS: c = Integer.compare(b.songs.size(), a.songs.size()); break;
                    case ALBUMS: c = Integer.compare(b.albumCount(), a.albumCount()); break;
                    case ADDED: c = Long.compare(b.added, a.added); break;
                    case OLDEST: c = Long.compare(a.added, b.added); break;
                    case PLAYS: c = Long.compare(b.plays, a.plays); break;
                    case LAST: c = Long.compare(b.last, a.last); break;
                    case LONGEST: c = Long.compare(b.durMs, a.durMs); break;
                    case SHORTEST: c = Long.compare(a.durMs, b.durMs); break;
                    default: c = 0;
                }
                return c != 0 ? c : byName(a.name, b.name);
            }
        });
        return l;
    }

    /** Ordena canciones (copia nueva). */
    static List<Song> sortSongs(List<Song> in, final int sort, long seed) {
        List<Song> l = new ArrayList<Song>(in);
        if (sort == RANDOM) {
            Collections.shuffle(l, new java.util.Random(seed));
            return l;
        }
        Collections.sort(l, new Comparator<Song>() {
            @Override
            public int compare(Song a, Song b) {
                int c;
                switch (sort) {
                    case NAME_ZA: c = -byName(a.title, b.title); break;
                    case ARTIST: c = byName(a.artist, b.artist); break;
                    case ALBUM: c = byName(a.album, b.album); break;
                    case ADDED: c = Long.compare(b.added, a.added); break;
                    case OLDEST: c = Long.compare(a.added, b.added); break;
                    case PLAYS: c = Long.compare(b.plays, a.plays); break;
                    case LAST: c = Long.compare(b.last, a.last); break;
                    case LONGEST: c = Long.compare(b.durMs, a.durMs); break;
                    case SHORTEST: c = Long.compare(a.durMs, b.durMs); break;
                    default: c = 0;
                }
                return c != 0 ? c : byName(a.title, b.title);
            }
        });
        return l;
    }

    /** Solo lo que encaja con lo escrito (sin acentos ni mayúsculas; todas las palabras). */
    static boolean matches(String query, String... fields) {
        String q = SmartSearch.norm(query == null ? "" : query);
        if (q.isEmpty()) {
            return true;
        }
        StringBuilder all = new StringBuilder();
        for (String f : fields) {
            all.append(' ').append(SmartSearch.norm(f == null ? "" : f));
        }
        String hay = all.toString();
        for (String w : q.split(" ")) {
            if (w.length() > 0 && !hay.contains(w)) {
                return false;
            }
        }
        return true;
    }

    /** Lab: «1 h 12 min» / «47 min». */
    static String durationText(long ms) {
        long min = Math.round(ms / 60000.0);
        return min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
    }

    /** «1 H 12 MIN» / «47 MIN» / «3:25». */
    static String duration(long ms, boolean clock) {
        long s = Math.round(ms / 1000.0);
        if (clock) {
            return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
        }
        long min = Math.round(ms / 60000.0);
        return min >= 60 ? (min / 60) + " H " + (min % 60) + " MIN" : min + " MIN";
    }
}
