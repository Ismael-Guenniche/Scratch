package dev.scratchwheel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * Forma de onda de la pista que hace de barra de progreso: lo escuchado se pinta en color, lo que falta atenuado, y
 * tocar o arrastrar salta a esa posición. La usan Big Picture y la pantalla del scratch.
 */
public final class WaveSeekView extends View {
    private float[] peaks = new float[0];
    private String key = "";
    private float frac;
    private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean computing;

    private final Lucent th;
    /** Mientras se arrastra no se mueve con la reproducción. */
    boolean dragging;
    private android.net.Uri dragUri;
    private boolean dragDead;

    private static boolean same(android.net.Uri a, android.net.Uri b) {
        return a == null ? b == null : a.equals(b);
    }

    public WaveSeekView(Context c, Lucent th) {
        super(c);
        this.th = th;
        on.setColor(th.ink);
        off.setColor(Lucent.withAlpha(th.ink, 0.28f));
        head.setColor(th.accent);
        on.setStrokeCap(Paint.Cap.ROUND);
        off.setStrokeCap(Paint.Cap.ROUND);
        on.setStrokeWidth(dp(2.5f));
        off.setStrokeWidth(dp(2.5f));
        head.setStrokeWidth(dp(2.5f));
    }

    void update() {
        ScratchEngine.Snap s = Player.I.engine.snap();
        double dur = Player.I.engine.getDurationSeconds();
        if (dragging) {
            return;
        }
        frac = dur > 0 ? (float) Math.max(0, Math.min(1, Player.I.engine.getPositionSeconds() / dur)) : 0f;
        String k = System.identityHashCode(s.peaks != null ? (Object) s.peaks : (Object) s.data) + ":" + s.frames
                + ":" + s.partial;
        if (!k.equals(key) && s.peaks != null) {
            // pista en disco: la forma de onda ya viene calculada (o de la caché)
            peaks = s.peaks;
            key = k;
        } else if (!k.equals(key) && !computing && s.frames > 0 && s.have >= s.frames) {
            computing = true;
            final ScratchEngine.Snap fs = s;
            final String fk = k;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final float[] pk = Waveform.peaks(fs.data, fs.frames, 480);
                    post(new Runnable() {
                        @Override
                        public void run() {
                            peaks = pk;
                            key = fk;
                            computing = false;
                            invalidate();
                        }
                    });
                }
            }, "wave").start();
        }
        invalidate();
    }

    private float[] bars = new float[0];
    private float[] barsOf;

    /**
     * Alto (0..1) de cada una de las {@code n} barras. Antes era el pico de cada tramo y en los temas masterizados
     * fuertes salía al máximo en todo el tema (plano menos el principio y el final). Ahora: nivel medio de cada
     * barra en dB, estirado entre lo más flojo (percentil 5) y lo más fuerte del propio tema, con un recorrido de
     * 6 a 24 dB (ni exagera temas sin cambios ni aplasta todo por un silencio largo).
     */
    static float[] shape(float[] peaks, int n) {
        float[] out = new float[n];
        if (peaks.length == 0) {
            java.util.Arrays.fill(out, 0.06f);
            return out;
        }
        float[] db = new float[n];
        for (int i = 0; i < n; i++) {
            int a = i * peaks.length / n;
            int b = Math.max(a + 1, (i + 1) * peaks.length / n);
            double sum = 0;
            int cnt = 0;
            for (int j = a; j < b && j < peaks.length; j++) {
                sum += peaks[j];
                cnt++;
            }
            double m = cnt > 0 ? sum / cnt : 0;
            db[i] = (float) Math.max(-60, 20 * Math.log10(m + 1e-6));
        }
        float[] sorted = db.clone();
        java.util.Arrays.sort(sorted);
        float hi = sorted[n - 1];
        float lo = sorted[(int) (n * 0.05f)];
        lo = Math.max(hi - 24f, Math.min(lo, hi - 6f));
        for (int i = 0; i < n; i++) {
            float v = Math.max(0f, Math.min(1f, (db[i] - lo) / (hi - lo)));
            out[i] = 0.06f + 0.94f * (float) Math.pow(v, 1.6);
        }
        return out;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        float cy = getPaddingTop() + h / 2f;
        float step = dp(5);
        int n = Math.max(1, (int) (w / step));
        if (bars.length != n || barsOf != peaks) {
            bars = shape(peaks, n);
            barsOf = peaks;
        }
        for (int i = 0; i < n; i++) {
            float x = getPaddingLeft() + (i + 0.5f) * (w / n);
            float half = bars[i] * h / 2f;
            c.drawLine(x, cy - half, x, cy + half, (i + 0.5f) / n <= frac ? on : off);
        }
        float hx = getPaddingLeft() + frac * w;
        c.drawLine(hx, getPaddingTop(), hx, getPaddingTop() + h, head);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            dragUri = Player.I.currentUri();
            dragDead = false;
        }
        // Si la canción termina (o cambia) con el dedo aún en la barra, se deja de arrastrar: la siguiente empieza
        // desde el principio y no se salta canciones de la cola.
        if (!dragDead && act == MotionEvent.ACTION_MOVE && !same(dragUri, Player.I.currentUri())) {
            dragDead = true;
        }
        if ((act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) && !dragDead) {
            float f = (e.getX() - getPaddingLeft()) / Math.max(1f, w);
            Player.I.seekFraction(Math.max(0f, Math.min(1f, f)));
            frac = Math.max(0f, Math.min(1f, f));
            invalidate();
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            Player.I.savePos();
        }
        dragging = !dragDead && (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE);
        return true;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
