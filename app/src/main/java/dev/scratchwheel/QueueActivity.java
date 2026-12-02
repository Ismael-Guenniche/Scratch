package dev.scratchwheel;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

/** Cola de reproducción: lo que suena ahora y lo que viene a continuación. */
public class QueueActivity extends Activity {
    private Lucent th;
    private TextView nowView;
    private TextView emptyView;
    private BaseAdapter adapter;

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onChanged() {
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        th = Lucent.load(this);
        th.apply(this);
        Player.I.init(this);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (th.myStamp != Lucent.stamp) {
            recreate();
            return;
        }
        Player.I.addListener(listener);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Player.I.removeListener(listener);
    }

    private int dp(float v) {
        return th.dp(v);
    }

    private TextView text(float sp, int color, Typeface face) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        if (face == th.mono) {
            t.setLetterSpacing(0.04f);
            t.setLineSpacing(0, 1.25f);
        }
        return t;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Lucent.insets(root, dp(14), dp(8), dp(14), dp(10));

        // Lab: título en texto grande
        TextView title = th.pageTitle(this, Tr.t("COLA"));
        title.setPadding(dp(8), 0, 0, 0);
        root.addView(title);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        // Lab: sin tarjeta alrededor, como la biblioteca
        panel.setPadding(dp(4), dp(10), dp(4), dp(8));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        plp.topMargin = dp(12);

        TextView l1 = text(19, th.ink, th.semi);
        l1.setText(Lucent.soft(Tr.t("SUENA AHORA")));
        panel.addView(l1);
        nowView = text(16, th.ink, th.semi);
        nowView.setSingleLine(true);
        nowView.setEllipsize(TextUtils.TruncateAt.END);
        nowView.setPadding(0, dp(4), 0, dp(14));
        panel.addView(nowView);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView l2 = text(19, th.ink, th.semi);
        l2.setText(Lucent.soft(Tr.t("A CONTINUACIÓN")));
        l2.setVisibility(View.INVISIBLE);
        head.addView(l2, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button clear = new Button(this);
        clear.setText(Tr.t("VACIAR"));
        th.style(clear, Lucent.GLASS);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.I.clearQueue();
            }
        });
        Button save = new Button(this);
        save.setText(Tr.t("GUARDAR"));
        th.style(save, Lucent.GLASS);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                java.util.List<String> all = new java.util.ArrayList<String>();
                if (Player.I.currentUri() != null) {
                    all.add(Player.I.currentUri().toString());
                }
                for (Player.Track t : Player.I.queue) {
                    all.add(t.uri.toString());
                }
                if (all.isEmpty()) {
                    return;
                }
                PlaylistUi.createWith(QueueActivity.this, all, null);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(96), dp(36));
        slp.rightMargin = dp(8);
        head.addView(save, slp);
        head.addView(clear, new LinearLayout.LayoutParams(dp(88), dp(36)));
        panel.addView(head);

        emptyView = text(13, th.ink2, th.regular);
        emptyView.setText(Tr.t("La cola está vacía. Mantén pulsada una canción de la biblioteca ")
                + Tr.t("para añadirla."));
        emptyView.setPadding(0, dp(14), 0, 0);
        panel.addView(emptyView);

        ListView list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(th.ghost));
        list.setDividerHeight(1);
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return rowCount();
            }

            @Override
            public Object getItem(int row) {
                return row;
            }

            @Override
            public long getItemId(int row) {
                return row;
            }

            @Override
            public int getViewTypeCount() {
                return 2;
            }

            @Override
            public int getItemViewType(int row) {
                return queuePos(row) < 0 ? 1 : 0;
            }

            @Override
            public boolean isEnabled(int row) {
                return queuePos(row) >= 0;
            }

            @Override
            public View getView(int row, View convert, ViewGroup parent) {
                int pos = queuePos(row);
                if (pos < 0) {
                    // cabecera de bloque: «Tu cola» o «Después»
                    TextView h = convert instanceof TextView ? (TextView) convert : text(15, th.ink, th.semi);
                    boolean mine = pos == HEAD_MINE;
                    h.setText(mine ? Tr.t("Tu cola") : Tr.t("Después"));
                    h.setTextColor(mine ? th.accent : th.ink2);
                    h.setPadding(0, dp(row == 0 ? 6 : 18), 0, dp(6));
                    return h;
                }
                LinearLayout r;
                if (convert instanceof LinearLayout && ((LinearLayout) convert).getChildCount() == 2) {
                    r = (LinearLayout) convert;
                } else {
                    r = new LinearLayout(QueueActivity.this);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    r.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    r.setPadding(0, dp(6), 0, dp(6));
                    r.addView(CoverCache.view(QueueActivity.this, 8), new LinearLayout.LayoutParams(dp(44), dp(44)));
                    TextView tv = text(14, th.ink, th.regular);
                    tv.setPadding(dp(12), 0, 0, 0);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                }
                Player.Track tr = Player.I.queue.get(pos);
                CoverCache.into(QueueActivity.this, (android.widget.ImageView) r.getChildAt(0), tr.uri);
                TextView t = (TextView) r.getChildAt(1);
                SpannableString sp = new SpannableString((pos + 1) + "   " + tr.display());
                int n = String.valueOf(pos + 1).length();
                sp.setSpan(new ForegroundColorSpan(pos < Player.I.prio ? th.accent : th.ink2), 0, n,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                t.setText(sp);
                return r;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int row, long id) {
                int pos = queuePos(row);
                if (pos >= 0) {
                    Player.I.playQueueItem(pos);
                    finish();
                }
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, final View view, int row, long id) {
                final int pos = queuePos(row);
                if (pos < 0) {
                    return false;
                }
                final boolean mine = pos < Player.I.prio;
                String[] opts = mine
                        ? new String[] {Tr.t("AÑADIR A LISTA…"), Tr.t("QUITAR DE TU COLA")}
                        : new String[] {Tr.t("AÑADIR A TU COLA"), Tr.t("AÑADIR A LISTA…"), Tr.t("QUITAR DE LA COLA")};
                DotMenu.show(QueueActivity.this, th, view, opts, new DotMenu.Picked() {
                    @Override
                    public void onPick(int which) {
                        if (!mine) {
                            if (which == 0) {
                                Player.I.promoteInQueue(pos);
                                return;
                            }
                            which--;
                        }
                        if (which == 0) {
                            final java.util.List<String> one = new java.util.ArrayList<String>();
                            one.add(Player.I.queue.get(pos).uri.toString());
                            view.post(new Runnable() {
                                @Override
                                public void run() {
                                    PlaylistUi.pick(QueueActivity.this, th, view, one, null);
                                }
                            });
                        } else {
                            Player.I.removeFromQueue(pos);
                        }
                    }
                });
                return true;
            }
        });
        panel.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView hint = text(11, th.ink2, th.regular);
        hint.setText(Tr.t("Toca para reproducir ya · mantén pulsado para más opciones"));
        hint.setPadding(0, dp(8), 0, dp(4));
        panel.addView(hint);
        root.addView(panel, plp);
        Motion.enter(panel);
        return root;
    }

    private static final int HEAD_MINE = -1;
    private static final int HEAD_REST = -2;

    /** Filas: [«Tu cola», tus canciones] [«Después», el resto]; cada cabecera solo si su bloque tiene algo. */
    private int rowCount() {
        Player p = Player.I;
        int prio = Math.min(p.prio, p.queue.size());
        int rest = p.queue.size() - prio;
        return (prio > 0 ? prio + 1 : 0) + (rest > 0 ? rest + 1 : 0);
    }

    /** Posición en la cola de una fila, o HEAD_MINE / HEAD_REST si es una cabecera. */
    private int queuePos(int row) {
        Player p = Player.I;
        int prio = Math.min(p.prio, p.queue.size());
        if (prio > 0) {
            if (row == 0) {
                return HEAD_MINE;
            }
            if (row <= prio) {
                return row - 1;
            }
            row -= prio + 1;
        }
        return row == 0 ? HEAD_REST : prio + row - 1;
    }

    private void refresh() {
        Player p = Player.I;
        nowView.setText(p.title().length() == 0 ? "—" : p.title());
        emptyView.setVisibility(p.queue.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }
}
