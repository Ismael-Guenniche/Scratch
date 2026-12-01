package dev.scratchwheel;

import android.app.Activity;
import android.widget.Toast;

/**
 * Desde la pantalla del scratch o Big Picture: tocar el título o la portada abre la página del álbum de la canción
 * que suena (o la del artista si es un single); tocar el artista abre la página del artista. Todo local, con las etiquetas y el nombre del archivo («Artista - Título.mp3»).
 */
final class GoTo {
    static final String EXTRA_KEY = "goto_key";
    static final String EXTRA_ALBUM = "goto_album";
    static final String EXTRA_URI = "goto_uri";

    private GoTo() {
    }

    /** La canción que suena, buscada en la biblioteca (null si no está, p. ej. un archivo abierto suelto). */
    static Player.Track current() {
        Player p = Player.I;
        android.net.Uri u = p.currentUri();
        if (u == null) {
            return null;
        }
        String s = u.toString();
        for (Player.Track t : p.tracks) {
            if (t.uri.toString().equals(s)) {
                return t;
            }
        }
        return null;
    }

    /** Nombre del artista de la canción que suena («» si no se puede saber). */
    static String artistName() {
        Player.Track t = current();
        return t == null ? "" : Groups.artistOf(t.artist, t.name);
    }

    static void album(Activity a) {
        Player.Track t = current();
        if (t == null) {
            nothing(a);
            return;
        }
        String ak = SmartSearch.norm(t.album);
        int n = 0;
        if (ak.length() > 0) {
            for (Player.Track x : Player.I.tracks) {
                if (SmartSearch.norm(x.album).equals(ak)) {
                    n++;
                }
            }
        }
        if (!Groups.isSingle(t.album, t.display(), n)) {
            open(a, ak, true, t);
        } else {
            // single: no hay página de un álbum de una canción; se abre la del artista con la canción a la vista
            artist(a);
        }
    }

    static void artist(Activity a) {
        Player.Track t = current();
        String k = "";
        if (t != null) {
            // la misma clave que la pantalla ARTISTAS (colaboraciones juntas en el artista principal)
            int idx = Player.I.tracks.indexOf(t);
            for (Catalog.Song s : MusicScreen.load().songs) {
                if (s.idx == idx) {
                    k = s.artistKey;
                    break;
                }
            }
        }
        if (k.length() == 0) {
            nothing(a);
            return;
        }
        open(a, k, false, t);
    }

    private static void open(Activity a, String key, boolean album, Player.Track t) {
        // páginas propias del artista y del álbum (ArtistActivity / AlbumActivity)
        if (album) {
            MusicScreen.openAlbum(a, key);
        } else {
            MusicScreen.openArtist(a, key);
        }
    }

    private static void nothing(Activity a) {
        Toast.makeText(a, Tr.t("ESTA CANCIÓN NO TIENE ARTISTA NI ÁLBUM"), Toast.LENGTH_SHORT).show();
    }
}
