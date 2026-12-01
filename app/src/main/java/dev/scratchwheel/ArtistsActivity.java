package dev.scratchwheel;

import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** ARTISTAS: todos los artistas en rejilla con su portada, buscador y orden (nombre, canciones, álbumes, fecha…). */
public class ArtistsActivity extends MusicScreen {
    private final List<Catalog.Entry> shown = new ArrayList<Catalog.Entry>();
    private int sort;
    private String query = "";
    private long seed = System.nanoTime();
    private BaseAdapter adapter;
    private TextView count;
    private LinearLayout headerBox;

    @Override
    View build() {
        final SharedPreferences prefs = Lucent.prefs(this);
        sort = prefs.getInt("sort_artists", Catalog.NAME_AZ);
        LinearLayout root = root();
        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(headerBox);
        rebuildHeader();
        root.addView(searchBox(Tr.t("BUSCAR ARTISTA"), new Typed() {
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
        final int cell = cellPx();
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return (shown.size() + 1) / 2;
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
            public View getView(int p, View old, ViewGroup parent) {
                LinearLayout row = gridRow();
                for (int c = 0; c < 2; c++) {
                    int i = p * 2 + c;
                    if (i >= shown.size()) {
                        addCell(row, spacer(), c);
                        continue;
                    }
                    final Catalog.Entry a = shown.get(i);
                    addCell(row, coverCard(artistName(a), artistSub(a), uri(a.songs.get(0)), cell,
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    openArtist(ArtistsActivity.this, a.key);
                                }
                            }), c);
                }
                return row;
            }
        };
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        refilter();
        return root;
    }

    private void rebuildHeader() {
        headerBox.removeAllViews();
        headerBox.addView(header(Tr.t("ARTISTAS"), sortChip(Catalog.ARTIST_SORTS, sort, new SortPicked() {
            @Override
            public void on(int s) {
                sort = s;
                seed = System.nanoTime();
                Lucent.prefs(ArtistsActivity.this).edit().putInt("sort_artists", s).apply();
                rebuildHeader();
                refilter();
            }
        })));
    }

    private void refilter() {
        shown.clear();
        for (Catalog.Entry a : Catalog.sortEntries(data.artists, sort, seed)) {
            if (Catalog.matches(query, a.name)) {
                shown.add(a);
            }
        }
        count.setText(shown.size() + Tr.t(" ARTISTAS"));
        adapter.notifyDataSetChanged();
    }
}
