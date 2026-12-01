package dev.scratchwheel;

import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * CANCIONES: pestañas ÁLBUMES (rejilla), SINGLES y TODAS, con buscador y orden propio en cada una. Desde la página de
 * un artista se abre solo con lo suyo (VER TODO). Tocar una canción reproduce la lista tal como se ve; mantenerla
 * pulsada abre su artista.
 */
public class SongsActivity extends MusicScreen {
    static final int TAB_ALBUMS = 0;
    static final int TAB_SINGLES = 1;
    static final int TAB_ALL = 2;
    private static final String[] PREF = {"sort_albums", "sort_singles", "sort_songs"};

    private int tab;
    private Catalog.Entry artist;
    private final int[] sorts = new int[3];
    private String query = "";
    private long seed = System.nanoTime();
    private final List<Catalog.Entry> albums = new ArrayList<Catalog.Entry>();
    private final List<Catalog.Song> songs = new ArrayList<Catalog.Song>();
    private BaseAdapter adapter;
    private LinearLayout headerBox;
    private LinearLayout tabs;
    private TextView count;
    private int cell;

    @Override
    View build() {
        tab = getIntent().getIntExtra(EXTRA_TAB, TAB_ALBUMS);
        String ak = getIntent().getStringExtra(EXTRA_ARTIST);
        artist = ak == null ? null : data.artistByKey.get(ak);
        sorts[0] = Lucent.prefs(this).getInt(PREF[0], Catalog.NAME_AZ);
        sorts[1] = Lucent.prefs(this).getInt(PREF[1], Catalog.ADDED);
        sorts[2] = Lucent.prefs(this).getInt(PREF[2], Catalog.NAME_AZ);
        cell = cellPx();

        LinearLayout root = root();
        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(headerBox);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(0, 0, 0, dp(10));
        hs.addView(tabs);
        root.addView(hs);
        root.addView(searchBox(Tr.t("BUSCAR"), new Typed() {
            @Override
            public void on(String q) {
                query = q;
                refilter();
            }
        }));
        count = text("", 10, th.ink2, th.mono);
        count.setLetterSpacing(0.12f);
        count.setPadding(dp(2), 0, 0, dp(6));
        root.addView(count);

        ListView list = listView();
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return tab == TAB_ALBUMS ? (albums.size() + 1) / 2 : songs.size();
            }

            @Override
            public Object getItem(int p) {
                return p;
            }

            @Override
            public long getItemId(int p) {
                return p;
            }

            @Override
            public int getViewTypeCount() {
                return 2;
            }

            @Override
            public int getItemViewType(int p) {
                return tab == TAB_ALBUMS ? 0 : 1;
            }

            @Override
            public View getView(int p, View old, ViewGroup parent) {
                return tab == TAB_ALBUMS ? albumRow(p) : songRowAt(p, old);
            }
        };
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        rebuildTop();
        refilter();
        return root;
    }

    private View albumRow(int p) {
        LinearLayout row = gridRow();
        for (int c = 0; c < 2; c++) {
            int i = p * 2 + c;
            if (i >= albums.size()) {
                addCell(row, spacer(), c);
                continue;
            }
            final Catalog.Entry b = albums.get(i);
            addCell(row, coverCard(b.name, albumSub(b), uri(b.songs.get(0)), cell, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAlbum(SongsActivity.this, b.key);
                }
            }), c);
        }
        return row;
    }

    private View songRowAt(final int p, View old) {
        LinearLayout row = old instanceof LinearLayout && ((LinearLayout) old).getChildCount() == 3
                ? (LinearLayout) old : songRow(false);
        Catalog.Song s = songs.get(p);
        bindSong(row, s, "", songSub(s, artist == null));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                play(new ArrayList<Catalog.Song>(songs), p, false);
            }
        });
        final Catalog.Song fs = s;
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (fs.artistKey.length() > 0) {
                    openArtist(SongsActivity.this, fs.artistKey);
                }
                return true;
            }
        });
        return row;
    }

    private void rebuildTop() {
        String title = artist == null ? Tr.t("CANCIONES") : artistName(artist).toUpperCase(Locale.ROOT);
        int[] opts = tab == TAB_ALBUMS ? Catalog.ALBUM_SORTS : Catalog.SONG_SORTS;
        if (artist != null && tab == TAB_ALBUMS) {
            opts = without(opts, Catalog.ARTIST);
        }
        headerBox.removeAllViews();
        headerBox.addView(header(title, sortChip(opts, sorts[tab], new SortPicked() {
            @Override
            public void on(int s) {
                sorts[tab] = s;
                seed = System.nanoTime();
                Lucent.prefs(SongsActivity.this).edit().putInt(PREF[tab], s).apply();
                rebuildTop();
                refilter();
            }
        })));
        tabs.removeAllViews();
        String[] names = {Tr.t("ÁLBUMES"), Tr.t("SINGLES"), Tr.t("TODAS")};
        for (int i = 0; i < 3; i++) {
            final int t = i;
            TextView c = th.chip(this, names[i], tab == i, 16);
            c.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (tab != t) {
                        tab = t;
                        rebuildTop();
                        refilter();
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44));
            lp.rightMargin = dp(8);
            tabs.addView(c, lp);
        }
        if (tab != TAB_ALBUMS) {
            TextView sh = th.chip(this, Tr.t("ALEATORIO"), false, 16);
            sh.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    play(new ArrayList<Catalog.Song>(songs), 0, true);
                }
            });
            tabs.addView(sh, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)));
        }
    }

    private static int[] without(int[] a, int x) {
        int[] o = new int[a.length - 1];
        int k = 0;
        for (int v : a) {
            if (v != x && k < o.length) {
                o[k++] = v;
            }
        }
        return o;
    }

    private void refilter() {
        albums.clear();
        songs.clear();
        if (tab == TAB_ALBUMS) {
            List<Catalog.Entry> src = artist == null ? data.albums : artist.albums;
            for (Catalog.Entry b : Catalog.sortEntries(src, sorts[0], seed)) {
                if (Catalog.matches(query, b.name, b.artist)) {
                    albums.add(b);
                }
            }
            count.setText(albums.size() + Tr.t(" ÁLBUMES"));
        } else {
            List<Catalog.Song> src = tab == TAB_SINGLES ? (artist == null ? data.singles : artist.singles)
                    : (artist == null ? data.songs : artist.songs);
            long ms = 0;
            for (Catalog.Song s : Catalog.sortSongs(src, sorts[tab], seed)) {
                if (Catalog.matches(query, s.title, s.artist, s.album)) {
                    songs.add(s);
                    ms += s.durMs;
                }
            }
            count.setText(songs.size() + Tr.t(" CANCIONES") + (ms > 0 ? " · " + Catalog.duration(ms, false) : ""));
        }
        adapter.notifyDataSetChanged();
    }
}
