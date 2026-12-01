package dev.scratchwheel;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Todas las listas que ha hecho Claude (solo sabor personal), con el botón para pedirle listas nuevas. */
public class ClaudeListsActivity extends MusicScreen {
    private final List<String> names = new ArrayList<String>();

    @Override
    View build() {
        names.clear();
        names.addAll(ClaudeLists.names(this));
        LinearLayout root = root();
        TextView ask = th.chip(this, "✦ " + Tr.t("Pedir listas"), true, 16);
        ask.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClaudeLists.send(ClaudeListsActivity.this);
            }
        });
        root.addView(header(Tr.t("Listas de Claude"), ask));
        TextView info = text(names.isEmpty()
                ? Tr.t("Aún no hay listas de Claude. Pulsa «Pedir listas»: se abre la app de Claude con tu biblioteca y, cuando te devuelva el playlist.json, compártelo a Scratch.")
                : names.size() + Tr.t(" listas"), 14, th.ink2, th.regular);
        info.setPadding(dp(4), 0, dp(4), dp(8));
        root.addView(info);
        final int cell = cellPx();
        ListView list = listView();
        list.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return (names.size() + 1) / 2;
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
                    if (i >= names.size()) {
                        addCell(row, spacer(), c);
                        continue;
                    }
                    final String n = names.get(i);
                    LinearLayout card = coverCard(n, Playlists.I.size(n) + Tr.t(" canciones"), null, cell,
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    openList(n);
                                }
                            });
                    CoverCache.intoPlaylist(ClaudeListsActivity.this, (ImageView) card.getChildAt(0), n);
                    addCell(row, card, c);
                }
                return row;
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void openList(String name) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(MainActivity.EXTRA_LIST, name);
        startActivity(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (names.size() != ClaudeLists.names(this).size()) {
            setContentView(build());
        }
    }
}
