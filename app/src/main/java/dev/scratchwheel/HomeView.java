package dev.scratchwheel;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Pantalla de inicio: lo último que escuchaste, tus listas y accesos a todo lo demás. */
final class HomeView extends ScrollView {
    interface Host {
        void play(List<Integer> idxs, int pos);

        /** ALL, FAVS, RECENT, TOP, FOLDERS, MISSING, SHUFFLE o LIST:nombre. */
        void open(String what);
    }

    private final Lucent th;
    private final Host host;
    private final LinearLayout col;
    private String key = "";

    HomeView(Context c, Lucent th, Host host) {
        super(c);
        this.th = th;
        this.host = host;
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
        col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(4), 0, dp(200));
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private int dp(float v) {
        return th.dp(v);
    }

    private TextView text(String s, float sp, int color, Typeface face) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }

    /** Lab: títulos de sección en minúsculas y grandes (antes: etiqueta mono en mayúsculas). */
    private TextView section(String s) {
        TextView t = text(s, 19, th.ink, th.semi);
        t.setPadding(dp(4), dp(28), 0, dp(10));
        return t;
    }

    /** Reconstruye solo si cambió algo que se ve aquí. */
    void refresh() {
        Player p = Player.I;
        StringBuilder k = new StringBuilder();
        k.append(p.tracks.size()).append('|').append(Playlists.I.version).append('|').append(p.index());
        List<Integer> rec = recents(p);
        for (int i = 0; i < Math.min(3, rec.size()); i++) {
            k.append('|').append(rec.get(i));
        }
        String nk = k.toString();
        if (nk.equals(key)) {
            return;
        }
        key = nk;
        col.removeAllViews();

        // Lab: arriba solo un dato útil (minutos escuchados en 30 días, toca para ver tus estadísticas) y los
        // accesos en una fila que se desliza, sin saludo, fecha ni total de canciones
        long since = System.currentTimeMillis() - 30L * 86400000L;
        long secs = 0;
        for (Stats.Entry e : PlayLog.all()) {
            if (e.ts >= since) {
                secs += e.secs;
            }
        }
        LinearLayout stat = new LinearLayout(getContext());
        stat.setOrientation(LinearLayout.VERTICAL);
        stat.setPadding(dp(4), dp(6), dp(4), dp(4));
        DotTextView mins = new DotTextView(getContext(), 5f, th);
        mins.setText(String.valueOf(secs / 60));
        stat.addView(mins);
        TextView ml = text(Tr.t("minutos escuchados en 30 días  ›"), 14, th.ink2, th.regular);
        ml.setPadding(0, dp(6), 0, 0);
        stat.addView(ml);
        stat.setOnClickListener(open("STATS"));
        col.addView(stat);

        HorizontalScrollView qs = new HorizontalScrollView(getContext());
        qs.setHorizontalScrollBarEnabled(false);
        qs.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout qrow = new LinearLayout(getContext());
        qrow.setOrientation(LinearLayout.HORIZONTAL);
        qrow.setPadding(0, dp(16), 0, dp(4));
        String[][] quick = {
            {Tr.t("Artistas"), "ARTISTS", "ARTIST"}, {Tr.t("Álbumes"), "ALBUMS", "COVER"},
            {Tr.t("Singles"), "SINGLES", "DISC"}, {Tr.t("Top"), "TOP", "PITCH"},
            {Tr.t("Recientes"), "RECENT", "QUEUE"}, {Tr.t("Carpetas"), "FOLDERS", "FOLDER"},
            {Tr.t("Para ti"), "SMART", "HEART"}, {Tr.t("Aleatorio"), "SHUFFLE", "SHUFFLE"}};
        for (String[] q : quick) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
            lp.rightMargin = dp(8);
            qrow.addView(quickPill(icon(q[2]), q[0], open(q[1])), lp);
        }
        qs.addView(qrow);
        col.addView(qs);

        if (p.index() >= 0 && p.index() < p.tracks.size()) {
            Player.Track now = p.tracks.get(p.index());
            LinearLayout hero = new LinearLayout(getContext());
            hero.setOrientation(LinearLayout.HORIZONTAL);
            hero.setGravity(Gravity.CENTER_VERTICAL);
            hero.setPadding(dp(16), dp(16), dp(18), dp(16));
            hero.setBackground(th.card(Lucent.R_L));
            android.widget.ImageView heroCover = CoverCache.view(getContext(), 16);
            CoverCache.into(getContext(), heroCover, now.uri);
            hero.addView(heroCover, new LinearLayout.LayoutParams(dp(104), dp(104)));
            LinearLayout body = new LinearLayout(getContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16), 0, 0, 0);
            hero.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout lab = new LinearLayout(getContext());
            lab.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(getContext());
            android.graphics.drawable.GradientDrawable dg = new android.graphics.drawable.GradientDrawable();
            dg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dg.setColor(th.accent);
            dot.setBackground(dg);
            lab.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
            TextView lt = text(Tr.t("Sonando ahora"), 13, th.ink2, th.regular);
            lt.setPadding(dp(10), 0, 0, 0);
            lab.addView(lt);
            body.addView(lab);
            TextView title = text(now.display(), 20, th.ink, th.medium);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, dp(10), 0, 0);
            body.addView(title);
            if (now.artist.length() > 0) {
                TextView ar = text(now.artist, 15, th.ink2, th.regular);
                ar.setSingleLine(true);
                ar.setEllipsize(TextUtils.TruncateAt.END);
                ar.setPadding(0, dp(4), 0, 0);
                body.addView(ar);
            }
            hero.setOnClickListener(open("NOW"));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(16);
            col.addView(hero, hlp);
        }


        col.addView(section(Tr.t("Escuchado hace poco")));
        if (rec.isEmpty()) {
            TextView none = text(Tr.t("Reproduce algo y aparecerá aquí."), 13, th.ink2, th.regular);
            none.setPadding(dp(2), 0, 0, 0);
            col.addView(none);
        } else {
            LinearLayout row = hrow();
            final List<Integer> top = new ArrayList<Integer>(rec.subList(0, Math.min(12, rec.size())));
            for (int i = 0; i < top.size(); i++) {
                final int pos = i;
                final Player.Track t = p.tracks.get(top.get(i));
                row.addView(coverCard(t.display(), t.artist.length() > 0 ? t.artist : t.folder(),
                        top.get(i) == p.index(), new CoverBind() {
                            @Override
                            public void bind(android.widget.ImageView iv) {
                                CoverCache.into(getContext(), iv, t.uri);
                            }
                        }, new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                host.play(top, pos);
                            }
                        }));
            }
        }

        // artistas y álbumes más escuchados (si aún no hay escuchas, los que más canciones tienen)
        Catalog.Data cat = MusicScreen.load();
        List<Catalog.Entry> arts = new ArrayList<Catalog.Entry>();
        for (Catalog.Entry a : Catalog.sortEntries(cat.artists, Catalog.PLAYS, 0)) {
            if (a.key.length() > 0 && arts.size() < 6) {
                arts.add(a);
            }
        }
        if (!arts.isEmpty() && arts.get(0).plays == 0) {
            arts.clear();
            for (Catalog.Entry a : Catalog.sortEntries(cat.artists, Catalog.SONGS, 0)) {
                if (a.key.length() > 0 && arts.size() < 6) {
                    arts.add(a);
                }
            }
        }
        if (!arts.isEmpty()) {
            col.addView(section(Tr.t("Tus artistas")));
            LinearLayout row = hrow();
            for (final Catalog.Entry a : arts) {
                final android.net.Uri cu = a.songs.get(0).idx < p.tracks.size() ? p.tracks.get(a.songs.get(0).idx).uri : null;
                row.addView(artistCard(a.name, MusicScreen.artistLine(a), cu, open("ARTIST:" + a.key)));
            }
            row.addView(moreCard(open("ARTISTS")));
        }
        List<Catalog.Entry> albs = Catalog.sortEntries(cat.albums, Catalog.PLAYS, 0);
        if (!albs.isEmpty() && albs.get(0).plays == 0) {
            albs = Catalog.sortEntries(cat.albums, Catalog.ADDED, 0);
        }
        if (!albs.isEmpty()) {
            col.addView(section(Tr.t("Tus álbumes")));
            LinearLayout row = hrow();
            for (int i = 0; i < Math.min(6, albs.size()); i++) {
                final Catalog.Entry b = albs.get(i);
                final android.net.Uri cu = b.songs.get(0).idx < p.tracks.size() ? p.tracks.get(b.songs.get(0).idx).uri : null;
                row.addView(coverCard(b.name, MusicScreen.albumLine(b), false, new CoverBind() {
                    @Override
                    public void bind(android.widget.ImageView iv) {
                        CoverCache.into(getContext(), iv, cu);
                    }
                }, open("ALBUM:" + b.key)));
            }
            row.addView(moreCard(open("ALBUMS")));
        }

        col.addView(section(Tr.t("Tus listas")));
        LinearLayout lists = hrow();
        final android.net.Uri favFirst = firstFav(p);
        lists.addView(coverCard(Tr.t("Favoritas"), favCount(p) + Tr.t(" canciones"), false, new CoverBind() {
            @Override
            public void bind(android.widget.ImageView iv) {
                CoverCache.into(getContext(), iv, favFirst);
            }
        }, open("FAVS")));
        for (final String name : Playlists.I.names()) {
            lists.addView(coverCard(name, Playlists.I.size(name) + Tr.t(" canciones"), false, new CoverBind() {
                @Override
                public void bind(android.widget.ImageView iv) {
                    CoverCache.intoPlaylist(getContext(), iv, name);
                }
            }, open("LIST:" + name)));
        }

        col.addView(section(Tr.t("Más")));
        int missing = Imports.missing(getContext(), p.tracks).size();
        String[][] tiles = {
            {Tr.t("Todas las canciones"), String.valueOf(p.tracks.size()), "ALL"},
            {Tr.t("Pendientes"), missing > 0 ? String.valueOf(missing) : Tr.t("al día"), "MISSING"},
            {Tr.t("Estadísticas"), "Wrapped", "STATS"},
            {Tr.t("Ajustes"), "", "SETTINGS"}};
        String[][] icons = {{"QUEUE"}, {"DOWN"}, {"PITCH"}, {"MENU"}};
        for (int r = 0; r < tiles.length; r += 2) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                int i = r + c;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(72), 1f);
                lp.setMargins(c == 0 ? 0 : dp(5), dp(5), c == 0 ? dp(5) : 0, 0);
                row.addView(tile(icon(icons[i][0]), tiles[i][0], tiles[i][1], open(tiles[i][2])), lp);
            }
            col.addView(row);
        }
    }

    private static String[] icon(String n) {
        if ("QUEUE".equals(n)) {
            return DotIcons.QUEUE;
        } else if ("SHUFFLE".equals(n)) {
            return DotIcons.SHUFFLE;
        } else if ("PITCH".equals(n)) {
            return DotIcons.PITCH;
        } else if ("DISC".equals(n)) {
            return DotIcons.DISC;
        } else if ("FOLDER".equals(n)) {
            return DotIcons.FOLDER;
        } else if ("ARTIST".equals(n)) {
            return DotIcons.ARTIST;
        } else if ("HEART".equals(n)) {
            return DotIcons.HEART;
        } else if ("COVER".equals(n)) {
            return DotIcons.COVER;
        }
        return DotIcons.DOWN;
    }

    private View.OnClickListener open(final String what) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.open(what);
            }
        };
    }

    /** Carátula de portada para FAVORITAS: la de la primera canción favorita (o null). */
    private android.net.Uri firstFav(Player p) {
        for (int i = 0; i < p.tracks.size(); i++) {
            if (p.isFav(p.tracks.get(i).uri)) {
                return p.tracks.get(i).uri;
            }
        }
        return null;
    }

    private int favCount(Player p) {
        int n = 0;
        for (int i = 0; i < p.tracks.size(); i++) {
            if (p.isFav(p.tracks.get(i).uri)) {
                n++;
            }
        }
        return n;
    }

    /** Canciones escuchadas, de la más reciente a la más antigua. */
    private List<Integer> recents(final Player p) {
        ArrayList<Integer> all = new ArrayList<Integer>();
        for (int i = 0; i < p.tracks.size(); i++) {
            if (Meta.last(p.tracks.get(i).uri.toString()) > 0) {
                all.add(i);
            }
        }
        Collections.sort(all, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                long x = Meta.last(p.tracks.get(a).uri.toString());
                long y = Meta.last(p.tracks.get(b).uri.toString());
                return x == y ? 0 : (x < y ? 1 : -1);
            }
        });
        return all;
    }

    private LinearLayout hrow() {
        HorizontalScrollView hs = new HorizontalScrollView(getContext());
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row);
        col.addView(hs);
        return row;
    }

    /** Pone la imagen de una tarjeta (carátula de canción o portada de lista). */
    private interface CoverBind {
        void bind(android.widget.ImageView iv);
    }

    /** Tarjeta con la carátula arriba, como en un reproductor: imagen cuadrada, título y detalle. */
    private View coverCard(String title, String sub, boolean current, CoverBind cover, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(10), dp(10), dp(10), dp(12));
        c.setBackground(th.card(Lucent.R_CARD));
        android.widget.ImageView iv = CoverCache.view(getContext(), 14);
        cover.bind(iv);
        c.addView(iv, new LinearLayout.LayoutParams(dp(120), dp(120)));
        TextView t = text(current ? "●  " + title : title, 13, th.ink, current ? th.semi : th.regular);
        t.setMaxLines(2);
        t.setMinLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t);
        TextView s = text(sub, 12, th.ink2, th.regular);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(4), 0, 0);
        c.addView(s);
        c.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(140), LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        c.setLayoutParams(lp);
        return c;
    }

    /** Acceso en forma de píldora: icono de puntos y nombre, para la fila que se desliza bajo el dato de arriba. */
    private View quickPill(String[] pattern, String title, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), 0, dp(18), 0);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(th.glass);
        g.setStroke(dp(1), th.glassLine);
        c.setBackground(g);
        DotIconView ic = new DotIconView(getContext(), th);
        ic.set(pattern, th.accent);
        ic.setClickable(false);
        c.addView(ic, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = text(title, 14, th.ink, th.medium);
        t.setSingleLine(true);
        t.setPadding(dp(8), 0, 0, 0);
        c.addView(t);
        c.setOnClickListener(click);
        return c;
    }

    /** Acceso de la rejilla: icono de puntos y su nombre debajo, sin tarjeta propia (toda la celda se puede tocar). */
    private View quickItem(String[] pattern, String title, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        DotIconView ic = new DotIconView(getContext(), th);
        ic.set(pattern, th.accent);
        ic.setClickable(false);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(30), dp(30));
        il.gravity = Gravity.CENTER_HORIZONTAL;
        c.addView(ic, il);
        TextView t = text(title, 13, th.ink, th.medium);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        c.setOnClickListener(click);
        return c;
    }

    /** Tarjeta de artista con la foto redonda. */
    private View artistCard(String name, String sub, final android.net.Uri cover, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(10), dp(12), dp(10), dp(12));
        c.setBackground(th.card(Lucent.R_CARD));
        android.widget.ImageView iv = CoverCache.view(getContext(), 56);
        CoverCache.into(getContext(), iv, cover);
        c.addView(iv, new LinearLayout.LayoutParams(dp(112), dp(112)));
        TextView t = text(name, 13, th.ink, th.semi);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView s = text(sub, 12, th.ink2, th.regular);
        s.setGravity(Gravity.CENTER);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(4), 0, 0);
        c.addView(s, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        c.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(136), LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        c.setLayoutParams(lp);
        return c;
    }

    /** «VER TODOS» al final de un carrusel. */
    private View moreCard(View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(th.card(Lucent.R_CARD));
        DotIconView ic = new DotIconView(getContext(), th);
        ic.set(DotIcons.QUEUE, th.accent);
        c.addView(ic, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView t = text(Tr.t("Ver todos"), 13, th.ink, th.medium);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        c.setOnClickListener(click);
        c.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(190)));
        return c;
    }

    private View tile(String[] pattern, String title, String sub, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(16), 0, dp(14), 0);
        c.setBackground(th.card(Lucent.R_L));
        DotIconView ic = new DotIconView(getContext(), th);
        ic.set(pattern, th.accent);
        c.addView(ic, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout tx = new LinearLayout(getContext());
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(10), 0, 0, 0);
        TextView t = text(title, 12, th.ink, th.semi);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t);
        if (sub.length() > 0) {
            TextView s = text(sub, 12, th.ink2, th.regular);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            tx.addView(s);
        }
        c.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c.setOnClickListener(click);
        return c;
    }
}
