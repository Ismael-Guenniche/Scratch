package dev.scratchwheel;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Biblioteca → Listas: todas juntas (Favoritas, las tuyas, las de Claude y las inteligentes ✦), con «Crear lista» y,
 * en el sabor personal, «Pedir a Claude» arriba.
 */
public class ListsActivity extends MusicScreen {
    /** Lo que abre cada tarjeta en el inicio (MainActivity.EXTRA_OPEN). */
    private final List<String[]> items = new ArrayList<String[]>();
    private int version = -1;

    @Override
    View build() {
        version = Playlists.I.version;
        load(items);
        LinearLayout root = root();
        root.addView(header(Tr.t("Listas")));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, 0, 0, dp(12));
        TextView create = th.chip(this, "+ " + Tr.t("Crear lista"), true, 16);
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlaylistUi.promptName(ListsActivity.this, new PlaylistUi.Name() {
                    @Override
                    public void onName(String name) {
                        if (Playlists.I.create(name)) {
                            open("LIST:" + name);
                        }
                    }
                });
            }
        });
        acts.addView(create);
        if (Flavor.PERSONAL) {
            TextView ask = th.chip(this, "✦ " + Tr.t("Pedir a Claude"), false, 16);
            ask.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ClaudeLists.send(ListsActivity.this);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(8);
            acts.addView(ask, lp);
        }
        hs.addView(acts);
        root.addView(hs);

        final int cell = cellPx();
        ListView list = listView();
        list.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return (items.size() + 1) / 2;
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
                    if (i >= items.size()) {
                        addCell(row, spacer(), c);
                        continue;
                    }
                    final String[] it = items.get(i);
                    LinearLayout card = coverCard(it[0], it[1], null, cell, new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            open(it[2]);
                        }
                    });
                    if (it[2].startsWith("LIST:")) {
                        CoverCache.intoPlaylist(ListsActivity.this, (ImageView) card.getChildAt(0),
                                it[2].substring(5));
                    }
                    addCell(row, card, c);
                }
                return row;
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    /** {título, detalle, qué abrir}: Favoritas, tus listas, las de Claude y las inteligentes. */
    private void load(List<String[]> out) {
        out.clear();
        out.add(new String[] {Tr.t("Favoritas"), Player.I.favCount() + Tr.t(" canciones"), "FAVS"});
        List<String> claude = new ArrayList<String>();
        for (String n : Playlists.I.names()) {
            if (ClaudeLists.is(this, n)) {
                claude.add(n);
            } else {
                out.add(new String[] {n, Playlists.I.size(n) + Tr.t(" canciones"), "LIST:" + n});
            }
        }
        for (String n : claude) {
            out.add(new String[] {"✦ " + n, Tr.t("De Claude") + " · " + Playlists.I.size(n) + Tr.t(" canciones"),
                    "LIST:" + n});
        }
        for (int k = 0; k < SmartLists.COUNT; k++) {
            out.add(new String[] {"✦ " + Lucent.soft(Tr.t(SmartLists.name(k))), Tr.t("Lista inteligente"),
                    "SMART:" + k});
        }
    }

    private void open(String what) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(MainActivity.EXTRA_OPEN, what);
        startActivity(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (version != Playlists.I.version) {
            show();
        }
    }
}
