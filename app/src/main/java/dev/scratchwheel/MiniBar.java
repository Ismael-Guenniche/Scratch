package dev.scratchwheel;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Barra de lo que suena (portada, título, tiempo, anterior / play / siguiente y línea de progreso). Es la misma en
 * el inicio y en las páginas de artistas, álbumes, canciones y listas: tocarla abre la vista de scratch.
 */
final class MiniBar {
    private final Activity a;
    private final Lucent th;
    private final Handler ui = new Handler(Looper.getMainLooper());
    final LinearLayout view;
    private final ImageView cover;
    private final TextView title;
    private final TextView time;
    private final DotIconView play;
    private final LineView line;
    private String coverKey = "";
    private int lastSec = -1;
    private boolean on;

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onChanged() {
            refresh();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            ui.postDelayed(this, Player.I.isPlayingOrPending() ? 120 : 1000);
        }
    };

    MiniBar(final Activity a, Lucent th) {
        this.a = a;
        this.th = th;
        view = new LinearLayout(a);
        view.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Lucent.withAlpha(th.solid, 0.96f));
        bg.setCornerRadius(dp(Lucent.R_L));
        bg.setStroke(dp(1), th.glassLine);
        view.setBackground(bg);
        view.setElevation(dp(8));
        view.setPadding(dp(12), dp(8), dp(10), dp(12));
        view.setClickable(true);
        Motion.press(view);
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.startActivity(new Intent(a, ScratchActivity.class));
                a.overridePendingTransition(0, 0);
            }
        });

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        cover = CoverCache.view(a, 16);
        CoverCache.into(a, cover, null);
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(dp(48), dp(48));
        bcp.rightMargin = dp(12);
        row.addView(cover, bcp);
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = text(14, th.ink, th.semi);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        time = text(11, th.ink2, th.mono);
        time.setLetterSpacing(0.04f);
        time.setSingleLine(true);
        texts.addView(title);
        texts.addView(time);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        DotIconView prev = new DotIconView(a, th);
        prev.set(DotIcons.PREV, th.ink);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.I.prev();
            }
        });
        play = new DotIconView(a, th).ghost(false);
        play.set(DotIcons.PLAY, th.accent);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.I.toggle();
            }
        });
        DotIconView next = new DotIconView(a, th);
        next.set(DotIcons.NEXT, th.ink);
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.I.next();
            }
        });
        row.addView(prev, new LinearLayout.LayoutParams(dp(44), dp(44)));
        row.addView(play, new LinearLayout.LayoutParams(dp(52), dp(52)));
        row.addView(next, new LinearLayout.LayoutParams(dp(44), dp(44)));
        view.addView(row);

        line = new LineView(a, th.ghost, th.accent);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
        lp.topMargin = dp(4);
        lp.rightMargin = dp(8);
        view.addView(line, lp);
    }

    /** En onResume: escucha al reproductor y mueve la línea. */
    void start() {
        if (on) {
            return;
        }
        on = true;
        Player.I.addListener(listener);
        refresh();
        ui.post(ticker);
    }

    /** En onPause. */
    void stop() {
        if (!on) {
            return;
        }
        on = false;
        Player.I.removeListener(listener);
        ui.removeCallbacks(ticker);
    }

    void refresh() {
        Player p = Player.I;
        // el nombre se ve siempre; que está cargando se dice en la línea del tiempo
        title.setText(p.title().toUpperCase(Locale.ROOT));
        play.set(p.isPlayingOrPending() ? DotIcons.PAUSE : DotIcons.PLAY, th.accent);
        Uri cu = p.currentUri();
        String ck = cu == null ? "" : cu.toString();
        if (!ck.equals(coverKey)) {
            boolean first = coverKey.length() == 0;
            coverKey = ck;
            CoverCache.into(a, cover, cu);
            if (!first) {
                Motion.blink(cover);
                Motion.blink(title);
            }
        }
        lastSec = -1;
        tick();
    }

    private void tick() {
        ScratchEngine e = Player.I.engine;
        double pos = e.getPositionSeconds();
        double total = e.getDurationSeconds();
        line.set(total > 0 ? (float) (pos / total) : 0f);
        int sec = (int) pos;
        if (Player.I.isLoading()) {
            if (lastSec != -2) {
                lastSec = -2;
                time.setText(Lucent.soft(Tr.t("CARGANDO…")));
            }
        } else if (sec != lastSec) {
            lastSec = sec;
            time.setText(fmt(sec) + " / " + fmt((int) total));
        }
    }

    private static String fmt(int s) {
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private TextView text(float sp, int color, Typeface face) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }

    private int dp(float v) {
        return th.dp(v);
    }

    /** Línea fina de progreso. */
    private static final class LineView extends View {
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float frac;

        LineView(android.content.Context c, int backColor, int fillColor) {
            super(c);
            back.setColor(backColor);
            fill.setColor(fillColor);
        }

        void set(float f) {
            if (f != frac) {
                frac = f;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = getHeight() / 2f;
            c.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, back);
            if (frac > 0) {
                c.drawRoundRect(0, 0, getWidth() * Math.min(1f, frac), getHeight(), r, r, fill);
            }
        }
    }
}
