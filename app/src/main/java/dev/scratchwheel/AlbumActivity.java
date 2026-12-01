package dev.scratchwheel;

import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

/**
 * Página de un álbum: portada grande, título, artista (tocarlo abre su página), datos (canciones, duración, escuchas,
 * añadido y última vez), REPRODUCIR / ALEATORIO, las canciones en orden y más álbumes del mismo artista.
 */
public class AlbumActivity extends MusicScreen {
    @Override
    View build() {
        String key = getIntent().getStringExtra(EXTRA_KEY);
        Catalog.Entry found = key == null ? null : data.albumByKey.get(key);
        if (found == null && key != null) {
            found = Catalog.looseAlbum(data, key);
        }
        final Catalog.Entry b = found;
        LinearLayout root = root();
        root.addView(header(Tr.t("ÁLBUM")));
        if (b == null) {
            root.addView(text(Tr.t("Ese álbum ya no está en la biblioteca."), 14, th.ink2, th.regular));
            return root;
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, dp(40));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding(dp(16), dp(16), dp(16), dp(16));
        head.setBackground(th.card(Lucent.R_L));
        int size = Math.min(dp(240), getResources().getDisplayMetrics().widthPixels - dp(60));
        ImageView cover = CoverCache.view(this, 18);
        CoverCache.into(this, cover, uri(b.songs.get(0)));
        head.addView(cover, new LinearLayout.LayoutParams(size, size));
        TextView name = text(b.name, 24, th.ink, th.semi);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(14), 0, 0);
        head.addView(name, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView ar = text(b.variousArtists ? Tr.t("VARIOS ARTISTAS") : b.artist.toUpperCase(Locale.ROOT) + "  ›",
                13, b.variousArtists ? th.ink2 : th.accent, th.semi);
        ar.setGravity(Gravity.CENTER);
        ar.setPadding(0, dp(6), 0, dp(4));
        if (!b.variousArtists) {
            ar.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openArtist(AlbumActivity.this, b.artistKey);
                }
            });
        }
        head.addView(ar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));
        body.addView(head);
        body.addView(stats(stat(String.valueOf(b.songs.size()), Tr.t("CANCIONES")),
                stat(b.durMs > 0 ? Catalog.duration(b.durMs, false) : "—", Tr.t("DURACIÓN")),
                stat(String.valueOf(b.plays), Tr.t("ESCUCHAS"))));
        body.addView(stats(stat(date(b.added), Tr.t("AÑADIDO")), stat(date(b.last), Tr.t("ÚLTIMA VEZ"))));
        body.addView(playButtons(b.songs));

        body.addView(section(Tr.t("CANCIONES")));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(6), dp(4), dp(6), dp(4));
        card.setBackground(th.card(Lucent.R_L));
        final List<Catalog.Song> songs = b.songs;
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            Catalog.Song s = songs.get(i);
            LinearLayout r = songRow(true);
            String sub = (b.variousArtists ? s.artist.toUpperCase(Locale.ROOT) : "")
                    + (s.plays > 0 ? (b.variousArtists ? " · " : "") + s.plays + "×" : "");
            bindSong(r, s, String.valueOf(i + 1), sub);
            r.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    play(songs, pos, false);
                }
            });
            card.addView(r);
        }
        body.addView(card);

        // más del mismo artista
        if (!b.variousArtists) {
            final Catalog.Entry a = data.artistByKey.get(b.artistKey);
            if (a != null && (a.albumCount() > 1 || !a.singles.isEmpty())) {
                body.addView(section(Tr.t("MÁS DE ") + artistName(a).toUpperCase(Locale.ROOT)));
                LinearLayout row = carousel(body);
                int cv = dp(120);
                for (final Catalog.Entry o : Catalog.sortEntries(a.albums, Catalog.PLAYS, 0)) {
                    if (o == b) {
                        continue;
                    }
                    LinearLayout c = coverCard(o.name, o.songs.size() + Tr.t(" CANCIONES"), uri(o.songs.get(0)), cv,
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    openAlbum(AlbumActivity.this, o.key);
                                }
                            });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(140), LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(8);
                    row.addView(c, lp);
                }
                row.addView(moreCard(cv, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openArtist(AlbumActivity.this, a.key);
                    }
                }));
            }
        }
        return root;
    }
}
