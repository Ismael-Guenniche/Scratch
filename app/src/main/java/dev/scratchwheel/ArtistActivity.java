package dev.scratchwheel;

import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Página de un artista: mosaico con las portadas de sus álbumes, nombre, datos (canciones, álbumes, singles,
 * duración, escuchas, última vez y fecha), REPRODUCIR / ALEATORIO, carrusel de ÁLBUMES y de SINGLES con VER TODO, sus
 * canciones más escuchadas y el acceso a la lista completa (que se puede ordenar).
 */
public class ArtistActivity extends MusicScreen {
    private Catalog.Entry artist;

    @Override
    View build() {
        String key = getIntent().getStringExtra(EXTRA_KEY);
        artist = key == null ? null : data.artistByKey.get(key);
        LinearLayout root = root();
        if (artist == null) {
            root.addView(header(Tr.t("Artista")));
            root.addView(text(Tr.t("Ese artista ya no está en la biblioteca."), 14, th.ink2, th.regular));
            return root;
        }
        root.addView(header(Tr.t("Artista")));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, dp(40));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        fill(body);
        return root;
    }

    private void fill(LinearLayout body) {
        final Catalog.Entry a = artist;
        // ---- cabecera: mosaico + nombre + datos
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding(dp(16), dp(16), dp(16), dp(16));
        head.setBackground(th.card(Lucent.R_L));
        int size = Math.min(dp(240), getResources().getDisplayMetrics().widthPixels - dp(60));
        head.addView(mosaic(covers(a), size), new LinearLayout.LayoutParams(size, size));
        TextView name = text(artistName(a), 26, th.ink, th.semi);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(14), 0, 0);
        head.addView(name, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        List<Catalog.Song> top1 = a.top(1);
        if (!top1.isEmpty()) {
            TextView best = text(Tr.t("Tu favorita: ") + top1.get(0).title, 14, th.ink2, th.regular);
            best.setGravity(Gravity.CENTER);
            best.setPadding(0, dp(4), 0, 0);
            head.addView(best);
        }
        body.addView(head);
        body.addView(stats(stat(String.valueOf(a.songs.size()), Tr.t("canciones")),
                stat(String.valueOf(a.albumCount()), Tr.t("álbumes")),
                stat(String.valueOf(a.singles.size()), Tr.t("singles"))));
        body.addView(stats(stat(a.durMs > 0 ? Catalog.durationText(a.durMs) : "—", Tr.t("duración")),
                stat(String.valueOf(a.plays), Tr.t("escuchas")),
                stat(date(a.last), Tr.t("última vez"))));
        body.addView(playButtons(a.songs));

        final int cover = dp(120);
        // ---- álbumes
        if (a.albumCount() > 0) {
            body.addView(section(Tr.t("Álbumes")));
            LinearLayout row = carousel(body);
            List<Catalog.Entry> albums = Catalog.sortEntries(a.albums, Catalog.PLAYS, 0);
            for (int i = 0; i < Math.min(10, albums.size()); i++) {
                final Catalog.Entry b = albums.get(i);
                row.addView(cardLp(coverCard(b.name, b.songs.size() + Tr.t(" canciones"), uri(b.songs.get(0)), cover,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                openAlbum(ArtistActivity.this, b.key);
                            }
                        })));
            }
            row.addView(moreCard(cover, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openSongs(ArtistActivity.this, SongsActivity.TAB_ALBUMS, a.key);
                }
            }));
        }
        // ---- singles
        if (!a.singles.isEmpty()) {
            body.addView(section(Tr.t("Singles")));
            LinearLayout row = carousel(body);
            final List<Catalog.Song> singles = Catalog.sortSongs(a.singles, Catalog.PLAYS, 0);
            for (int i = 0; i < Math.min(10, singles.size()); i++) {
                final int pos = i;
                Catalog.Song s = singles.get(i);
                row.addView(cardLp(coverCard(s.title, s.durMs > 0 ? Catalog.duration(s.durMs, true) : Tr.t("Single"),
                        uri(s), cover, new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                play(singles, pos, false);
                            }
                        })));
            }
            row.addView(moreCard(cover, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openSongs(ArtistActivity.this, SongsActivity.TAB_SINGLES, a.key);
                }
            }));
        }
        // ---- aparece en (colaboraciones de otros artistas)
        if (!a.appearsOn.isEmpty()) {
            body.addView(section(Tr.t("Aparece en")));
            LinearLayout row = carousel(body);
            final List<Catalog.Song> feats = Catalog.sortSongs(a.appearsOn, Catalog.PLAYS, 0);
            for (int i = 0; i < Math.min(15, feats.size()); i++) {
                final int pos = i;
                final Catalog.Song s = feats.get(i);
                LinearLayout card = coverCard(s.title, s.mainArtist, uri(s), cover,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                play(feats, pos, false);
                            }
                        });
                card.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        openArtist(ArtistActivity.this, s.artistKey);
                        return true;
                    }
                });
                row.addView(cardLp(card));
            }
        }
        // ---- más escuchadas
        final List<Catalog.Song> top = a.top(5);
        if (!top.isEmpty()) {
            body.addView(section(Tr.t("Las que más escuchas")));
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(6), dp(4), dp(6), dp(4));
            card.setBackground(th.card(Lucent.R_L));
            for (int i = 0; i < top.size(); i++) {
                final int pos = i;
                LinearLayout r = songRow(false);
                bindSong(r, top.get(i), "", songSub(top.get(i), false));
                r.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        play(top, pos, false);
                    }
                });
                card.addView(r);
            }
            body.addView(card);
        }
        // ---- todas
        body.addView(section(Tr.t("Todas sus canciones")));
        TextView all = th.chip(this, Tr.t("Ver las ") + a.songs.size() + Tr.t(" canciones"), false, 16);
        all.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSongs(ArtistActivity.this, SongsActivity.TAB_ALL, a.key);
            }
        });
        body.addView(all, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
    }

    private View cardLp(LinearLayout c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(140), LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        c.setLayoutParams(lp);
        return c;
    }

    /** Portadas del mosaico: la primera canción de sus álbumes más escuchados y, si faltan, de sus singles. */
    private List<Uri> covers(Catalog.Entry a) {
        List<Uri> l = new ArrayList<Uri>();
        for (Catalog.Entry b : Catalog.sortEntries(a.albums, Catalog.PLAYS, 0)) {
            if (l.size() < 4) {
                l.add(uri(b.songs.get(0)));
            }
        }
        for (Catalog.Song s : Catalog.sortSongs(a.singles, Catalog.PLAYS, 0)) {
            if (l.size() < 4) {
                l.add(uri(s));
            }
        }
        for (Catalog.Song s : a.songs) {
            if (l.size() < 4 && !l.contains(uri(s))) {
                l.add(uri(s));
            }
        }
        return l;
    }
}
