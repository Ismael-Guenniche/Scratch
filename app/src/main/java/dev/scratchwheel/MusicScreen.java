package dev.scratchwheel;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Base de las pantallas de música (ARTISTAS, un artista, un álbum y CANCIONES): carga el catálogo de la biblioteca y
 * tiene las piezas comunes con el estilo de la app (cabecera, tarjetas con carátula, mosaico, filas de canciones,
 * botones de reproducir y el menú de ordenar).
 */
public abstract class MusicScreen extends Activity {
    static final String EXTRA_KEY = "key";
    static final String EXTRA_TAB = "tab";
    static final String EXTRA_ARTIST = "artist";

    Lucent th;
    Catalog.Data data;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        th = Lucent.load(this);
        th.apply(this);
        Player.I.init(this);
        data = load();
        show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (th.myStamp != Lucent.stamp) {
            recreate();
            return;
        }
        if (mini != null) {
            mini.start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mini != null) {
            mini.stop();
        }
    }

    MiniBar mini;

    /** La pantalla con la barra de lo que suena siempre abajo. */
    void show() {
        boolean running = mini != null;
        if (running) {
            mini.stop();
        }
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        Lucent.insets(frame, dp(14), dp(8), dp(14), dp(10));
        frame.addView(build(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        mini = new MiniBar(this, th);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(8);
        frame.addView(mini.view, bl);
        setContentView(frame);
        Motion.enter(frame.getChildAt(0));
        if (running) {
            mini.start();
        }
    }

    /** En Windows la misma pantalla arriba se reutiliza: se rehace con lo nuevo que se pide. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        data = load();
        show();
    }

    abstract View build();

    /** El catálogo de la biblioteca de ahora (escuchas y fechas incluidas). */
    static Catalog.Data load() {
        Player p = Player.I;
        List<Catalog.Song> songs = new ArrayList<Catalog.Song>(p.tracks.size());
        for (int i = 0; i < p.tracks.size(); i++) {
            Player.Track t = p.tracks.get(i);
            String u = t.uri.toString();
            songs.add(new Catalog.Song(i, Groups.titleOf(t.title, t.name), Groups.rawArtistOf(t.artist, t.name), t.album,
                    t.durMs, t.modMs, Meta.count(u), Meta.last(u)));
        }
        return Catalog.build(songs);
    }

    int dp(float v) {
        return th.dp(v);
    }

    Uri uri(Catalog.Song s) {
        return s.idx < Player.I.tracks.size() ? Player.I.tracks.get(s.idx).uri : null;
    }

    static ArrayList<Integer> idxs(List<Catalog.Song> songs) {
        ArrayList<Integer> l = new ArrayList<Integer>(songs.size());
        for (Catalog.Song s : songs) {
            l.add(s.idx);
        }
        return l;
    }

    // ------------------------------------------------------------------ abrir

    static void openArtist(Activity a, String key) {
        a.startActivity(new Intent(a, ArtistActivity.class).putExtra(EXTRA_KEY, key));
    }

    static void openAlbum(Activity a, String key) {
        a.startActivity(new Intent(a, AlbumActivity.class).putExtra(EXTRA_KEY, key));
    }

    /** Pantalla CANCIONES en una pestaña (0 álbumes, 1 singles, 2 todas), de un artista o de toda la biblioteca. */
    static void openSongs(Activity a, int tab, String artistKey) {
        Intent i = new Intent(a, SongsActivity.class).putExtra(EXTRA_TAB, tab);
        if (artistKey != null) {
            i.putExtra(EXTRA_ARTIST, artistKey);
        }
        a.startActivity(i);
    }

    // ------------------------------------------------------------------ reproducir

    void play(List<Catalog.Song> songs, int pos, boolean shuffle) {
        if (songs.isEmpty()) {
            return;
        }
        Player.I.setShuffle(shuffle);
        Player.I.playFrom(idxs(songs), shuffle ? new java.util.Random().nextInt(songs.size()) : pos);
        Toast(Tr.t("Reproduciendo"));
    }

    void Toast(String m) {
        android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Fila REPRODUCIR / ALEATORIO. */
    View playButtons(final List<Catalog.Song> songs) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView play = th.chip(this, "▶  " + Tr.t("Reproducir"), true, 16);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                play(songs, 0, false);
            }
        });
        TextView shuf = th.chip(this, Tr.t("Aleatorio"), false, 16);
        shuf.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                play(songs, 0, true);
            }
        });
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, dp(48), 1f);
        a.rightMargin = dp(5);
        row.addView(play, a);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b.leftMargin = dp(5);
        row.addView(shuf, b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        row.setLayoutParams(lp);
        return row;
    }

    // ------------------------------------------------------------------ piezas

    TextView text(String s, float sp, int color, Typeface face) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }

    /** Lab: título de sección grande en minúsculas. */
    TextView section(String s) {
        TextView t = text(s, 19, th.ink, th.semi);
        t.setPadding(dp(2), dp(28), 0, dp(10));
        return t;
    }

    /** Cabecera: atrás, título en puntos y, a la derecha, lo que se pase. */
    LinearLayout header(String title, View... right) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(8));
        DotIconView back = new DotIconView(this, th);
        back.set(DotIcons.DOWN, th.ink);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        // Lab: el título de la pantalla en texto grande (los puntos se quedan para el logo y la rueda)
        TextView t = text(title, 26, th.ink, th.semi);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(6), 0, 0, 0);
        header.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        for (View v : right) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
            lp.leftMargin = dp(6);
            header.addView(v, lp);
        }
        return header;
    }

    LinearLayout root() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        return root;
    }

    interface SortPicked {
        void on(int sort);
    }

    /** Chip «ORDEN: …» que abre la lista de órdenes posibles. */
    TextView sortChip(final int[] sorts, final int current, final SortPicked cb) {
        final TextView t = th.chip(this, "⇅ " + Tr.t(Catalog.sortName(current)), false, 14);
        t.setTypeface(th.medium);
        t.setLetterSpacing(0f);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String[] labels = new String[sorts.length];
                for (int i = 0; i < sorts.length; i++) {
                    labels[i] = (sorts[i] == current ? "● " : "") + Tr.t(Catalog.sortName(sorts[i]));
                }
                DotMenu.show(MusicScreen.this, th, t, labels, new DotMenu.Picked() {
                    @Override
                    public void onPick(int id) {
                        cb.on(sorts[id]);
                    }
                });
            }
        });
        return t;
    }

    /** Mosaico 2×2 de portadas (repite si hay menos de 4). */
    View mosaic(List<Uri> covers, int sizePx) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        int half = sizePx / 2;
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                ImageView iv = CoverCache.view(this, 10);
                if (!covers.isEmpty()) {
                    CoverCache.into(this, iv, covers.get((r * 2 + c) % covers.size()));
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(half - dp(2), half - dp(2));
                lp.setMargins(dp(1), dp(1), dp(1), dp(1));
                row.addView(iv, lp);
            }
            g.addView(row);
        }
        return g;
    }

    /** Fila que se desliza de lado (carrusel); devuelve el contenedor de las tarjetas. */
    LinearLayout carousel(LinearLayout parent) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row);
        parent.addView(hs);
        return row;
    }

    /** Tarjeta con la carátula arriba, título y detalle (como en el inicio). {@code cover} null = sin imagen. */
    LinearLayout coverCard(String title, String sub, Uri cover, int coverPx, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(10), dp(10), dp(10), dp(12));
        c.setBackground(th.card(Lucent.R_CARD));
        ImageView iv = CoverCache.view(this, 14);
        CoverCache.into(this, iv, cover);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(coverPx, coverPx);
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        c.addView(iv, ilp);
        TextView t = text(title, 13, th.ink, th.regular);
        t.setMaxLines(2);
        t.setMinLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t);
        TextView s = text(sub, 12, th.ink2, th.regular);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(2), 0, 0);
        c.addView(s);
        c.setOnClickListener(click);
        Motion.press(c);
        return c;
    }

    /** Tarjeta «VER TODO» al final de un carrusel. */
    View moreCard(int coverPx, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(th.card(Lucent.R_CARD));
        DotIconView ic = new DotIconView(this, th);
        ic.set(DotIcons.QUEUE, th.accent);
        c.addView(ic, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView t = text(Tr.t("Ver todo"), 13, th.ink, th.medium);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        c.setOnClickListener(click);
        Motion.press(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(coverPx + dp(20), coverPx + dp(70));
        c.setLayoutParams(lp);
        return c;
    }

    /** Texto corto de un artista: «12 CANCIONES · 2 ÁLBUMES». */
    static String artistSub(Catalog.Entry a) {
        int n = a.songs.size();
        int al = a.albumCount();
        return n + (n == 1 ? Tr.t(" CANCIÓN") : Tr.t(" CANCIONES"))
                + (al > 0 ? " · " + al + (al == 1 ? Tr.t(" ÁLBUM") : Tr.t(" ÁLBUMES")) : "");
    }

    static String albumSub(Catalog.Entry b) {
        int n = b.songs.size();
        return (b.variousArtists ? Tr.t("VARIOS ARTISTAS") : b.artist.toUpperCase(java.util.Locale.ROOT)) + " · " + n
                + (n == 1 ? Tr.t(" CANCIÓN") : Tr.t(" CANCIONES"));
    }

    /** Lab: «8 canciones, 2 álbumes» (minúsculas, sin puntos medios). */
    static String artistLine(Catalog.Entry a) {
        int n = a.songs.size();
        int al = a.albumCount();
        return n + (n == 1 ? Tr.t(" canción") : Tr.t(" canciones"))
                + (al > 0 ? ", " + al + (al == 1 ? Tr.t(" álbum") : Tr.t(" álbumes")) : "");
    }

    static String albumLine(Catalog.Entry b) {
        return b.variousArtists ? Tr.t("Varios artistas") : b.artist;
    }

    static String artistName(Catalog.Entry a) {
        return a.name.length() == 0 ? Tr.t("Artista desconocido") : a.name;
    }

    /** Dato grande con su etiqueta debajo (para la cabecera de un artista o un álbum). */
    View stat(String value, String label) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        // Lab: los datos sin cajita propia; solo número y nombre
        c.setPadding(dp(4), dp(6), dp(4), dp(6));
        TextView v = text(value, 18, th.ink, th.semi);
        v.setSingleLine(true);
        c.addView(v);
        TextView l = text(label, 12, th.ink2, th.regular);
        l.setSingleLine(true);
        c.addView(l);
        return c;
    }

    /** Fila de datos que se reparte el ancho. */
    LinearLayout stats(View... cells) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < cells.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = i == 0 ? 0 : dp(4);
            lp.rightMargin = i == cells.length - 1 ? 0 : dp(4);
            row.addView(cells[i], lp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        row.setLayoutParams(lp);
        return row;
    }

    static String date(long ms) {
        if (ms <= 0) {
            return "—";
        }
        return new java.text.SimpleDateFormat("d MMM yyyy", Tr.locale()).format(new java.util.Date(ms));
    }

    // ------------------------------------------------------------------ filas de canciones

    /** Fila de canción: carátula (o número), título, detalle y duración. Se rellena con {@link #bindSong}. */
    LinearLayout songRow(boolean numbered) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(8), dp(8), dp(8));
        if (numbered) {
            TextView n = text("", 12, th.ink2, th.mono);
            n.setGravity(Gravity.CENTER);
            row.addView(n, new LinearLayout.LayoutParams(dp(36), dp(44)));
        } else {
            row.addView(CoverCache.view(this, 10), new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(12), 0, 0, 0);
        TextView t = text("", 15, th.ink, th.regular);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t);
        TextView s = text("", 13, th.ink2, th.regular);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(s);
        row.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView d = text("", 11, th.ink2, th.mono);
        d.setPadding(dp(8), 0, 0, 0);
        row.addView(d);
        return row;
    }

    void bindSong(LinearLayout row, Catalog.Song s, String number, String sub) {
        View first = row.getChildAt(0);
        if (first instanceof ImageView) {
            CoverCache.into(this, (ImageView) first, uri(s));
        } else {
            ((TextView) first).setText(number);
        }
        LinearLayout tx = (LinearLayout) row.getChildAt(1);
        boolean now = uri(s) != null && uri(s).equals(Player.I.currentUri());
        TextView t = (TextView) tx.getChildAt(0);
        t.setText(s.title);
        t.setTextColor(now ? th.accent : th.ink);
        TextView st = (TextView) tx.getChildAt(1);
        st.setText(sub);
        st.setVisibility(sub.length() == 0 ? View.GONE : View.VISIBLE);
        ((TextView) row.getChildAt(2)).setText(s.durMs > 0 ? Catalog.duration(s.durMs, true) : "");
    }

    /** Detalle de una canción en las listas: artista · álbum (o SINGLE) y escuchas. */
    static String songSub(Catalog.Song s, boolean withArtist) {
        StringBuilder b = new StringBuilder();
        if (withArtist) {
            b.append(s.artist.length() == 0 ? Tr.t("Artista desconocido") : s.artist);
        }
        String al = s.single ? Tr.t("Single") : s.album;
        if (al.length() > 0) {
            b.append(b.length() > 0 ? " — " : "").append(al);
        }
        return b.toString();
    }

    /** Ancho de una celda de la rejilla de 2 columnas. */
    int cellPx() {
        int w = getResources().getDisplayMetrics().widthPixels - dp(28);
        return Math.max(dp(120), Math.min(dp(260), (w - dp(10)) / 2 - dp(20)));
    }
    interface Typed {
        void on(String q);
    }

    /** Caja de búsqueda en una tarjeta de cristal (filtra mientras escribes). */
    View searchBox(String hint, final Typed cb) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setHint(hint);
        e.setHintTextColor(th.dotOff);
        e.setTextColor(th.ink);
        e.setTextSize(14);
        e.setTypeface(th.regular);
        e.setSingleLine(true);
        e.setBackground(th.card(Lucent.R_M));
        e.setPadding(dp(18), dp(12), dp(18), dp(12));
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                cb.on(s.toString());
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    /** Fila de la rejilla: dos celdas que se reparten el ancho. */
    LinearLayout gridRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));
        return row;
    }

    void addCell(LinearLayout row, View cell, int col) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = col == 0 ? 0 : dp(5);
        lp.rightMargin = col == 0 ? dp(5) : 0;
        row.addView(cell, lp);
    }

    /** Celda vacía para la última fila impar. */
    View spacer() {
        View v = new View(this);
        v.setVisibility(View.INVISIBLE);
        return v;
    }

    android.widget.ListView listView() {
        android.widget.ListView l = new android.widget.ListView(this);
        l.setDivider(null);
        l.setDividerHeight(0);
        l.setSelector(new android.graphics.drawable.ColorDrawable(0));
        l.setVerticalScrollBarEnabled(false);
        l.setOverScrollMode(View.OVER_SCROLL_NEVER);
        l.setClipToPadding(false);
        l.setPadding(0, 0, 0, dp(40));
        return l;
    }
}
