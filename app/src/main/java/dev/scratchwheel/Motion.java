package dev.scratchwheel;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/**
 * Animaciones sutiles de la app: entrar con un fundido y un desplazamiento corto, hundirse un poco al tocar y
 * fundidos al cambiar de canción. Cortas (≤ 260 ms) y sin rebotes, para que no estorben.
 */
final class Motion {
    private Motion() {
    }

    private static final DecelerateInterpolator EASE = new DecelerateInterpolator(2f);

    /** Aparece desde un poco más abajo con un fundido. */
    static void enter(View v, long delay) {
        if (v == null) {
            return;
        }
        float dy = v.getResources().getDisplayMetrics().density * 14;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setTranslationY(dy);
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(260).setInterpolator(EASE).start();
    }

    static void enter(View v) {
        enter(v, 0);
    }

    /** Los hijos de un grupo entran uno detrás de otro (de los primeros {@code max}; el resto ya están). */
    static void stagger(ViewGroup g, int max) {
        if (g == null) {
            return;
        }
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (i < max) {
                enter(c, 40L * i);
            } else {
                c.animate().cancel();
                c.setAlpha(1f);
                c.setTranslationY(0f);
            }
        }
    }

    /** Al tocarlo se hunde un poco (96 %) y vuelve al soltar; no cambia lo que hace el toque. */
    static void press(View v) {
        if (v == null) {
            return;
        }
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.96f).scaleY(0.96f).setStartDelay(0).setDuration(90)
                            .setInterpolator(EASE).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(160)
                            .setInterpolator(EASE).start();
                }
                return false;
            }
        });
    }

    /** {@link #press} en todo lo que se puede tocar dentro de un grupo (sin listas ni campos de texto). */
    static void pressAll(View v) {
        if (v instanceof android.widget.AbsListView || v instanceof android.widget.EditText) {
            return;
        }
        if (v.isClickable()) {
            press(v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                pressAll(g.getChildAt(i));
            }
        }
    }

    /** Fundido corto para un cambio de contenido (p. ej. otra canción en la barra). */
    static void blink(View v) {
        if (v == null) {
            return;
        }
        v.animate().cancel();
        v.setAlpha(0.15f);
        v.animate().alpha(1f).setStartDelay(0).setDuration(220).setInterpolator(EASE).start();
    }
}
