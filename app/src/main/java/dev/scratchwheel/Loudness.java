package dev.scratchwheel;

/**
 * Sonoridad integrada de una pista (ITU-R BS.1770 / EBU R128: filtro K, bloques de 400 ms, puertas de -70 LUFS y
 * -10 LU) y su pico. Sirve para nivelar el volumen entre canciones con una ganancia fija por pista: no comprime
 * ni toca la dinámica, solo sube o baja la canción entera. Sin Android.
 */
public final class Loudness {
    /** Objetivo de nivelado (el mismo que Spotify o YouTube). */
    public static final double TARGET = -14.0;
    /** Margen bajo 0 dBFS que se deja al subir una canción floja (así nunca satura). */
    public static final double HEADROOM = 1.0;
    /** Lo máximo que se sube o se baja una canción. */
    public static final double MAX = 12.0;

    private Loudness() {
    }

    /** {sonoridad en LUFS, pico 0..1}, o null si la pista es demasiado corta o es silencio. */
    public static double[] measure(PcmData pcm) {
        if (pcm == null || pcm.frames < pcm.sampleRate / 2) {
            return null;
        }
        int sr = pcm.sampleRate;
        double[] f1 = shelf(sr);
        double[] f2 = highpass(sr);
        int hop = Math.max(1, sr / 10); // 100 ms: bloques de 400 ms con 75 % de solape
        int nh = pcm.frames / hop;
        if (nh < 4) {
            return null;
        }
        double[] hopSum = new double[nh];
        double[] l = new double[4];
        double[] r = new double[4];
        int peak = 0;
        for (int h = 0; h < nh; h++) {
            double s = 0;
            int end = (h + 1) * hop;
            for (int i = h * hop; i < end; i++) {
                int a = pcm.sample(2 * i);
                int b = pcm.sample(2 * i + 1);
                int pa = a < 0 ? -a : a;
                int pb = b < 0 ? -b : b;
                if (pa > peak) {
                    peak = pa;
                }
                if (pb > peak) {
                    peak = pb;
                }
                double yl = biquad(f2, l, 2, biquad(f1, l, 0, a / 32768.0));
                double yr = biquad(f2, r, 2, biquad(f1, r, 0, b / 32768.0));
                s += yl * yl + yr * yr;
            }
            hopSum[h] = s;
        }
        int nb = nh - 3;
        double[] block = new double[nb];
        double blockLen = 4.0 * hop;
        for (int k = 0; k < nb; k++) {
            block[k] = (hopSum[k] + hopSum[k + 1] + hopSum[k + 2] + hopSum[k + 3]) / blockLen;
        }
        double abs = Math.pow(10, (-70 + 0.691) / 10);
        double sum = 0;
        int cnt = 0;
        for (double z : block) {
            if (z > abs) {
                sum += z;
                cnt++;
            }
        }
        if (cnt == 0) {
            return null;
        }
        double rel = sum / cnt * Math.pow(10, -10 / 10.0);
        double gate = Math.max(abs, rel);
        sum = 0;
        cnt = 0;
        for (double z : block) {
            if (z > gate) {
                sum += z;
                cnt++;
            }
        }
        if (cnt == 0) {
            return null;
        }
        return new double[] {-0.691 + 10 * Math.log10(sum / cnt), peak / 32768.0};
    }

    /**
     * Ganancia en dB para llevar la pista al objetivo. Bajar no tiene límite (hasta {@link #MAX}); subir, solo
     * hasta que el pico quede {@link #HEADROOM} dB por debajo del máximo, para que no haya que comprimir ni limitar.
     */
    public static double gainDb(double lufs, double peak) {
        double g = TARGET - lufs;
        if (g > 0) {
            g = peak > 0 ? Math.max(0, Math.min(g, -20 * Math.log10(peak) - HEADROOM)) : 0;
        }
        return Math.max(-MAX, Math.min(MAX, g));
    }

    private static double biquad(double[] c, double[] z, int o, double x) {
        // forma directa II transpuesta; c = {b0, b1, b2, a1, a2}
        double y = c[0] * x + z[o];
        z[o] = c[1] * x - c[3] * y + z[o + 1];
        z[o + 1] = c[2] * x - c[4] * y;
        return y;
    }

    /** Primera etapa del filtro K: estante de agudos de +4 dB (1,5 kHz). */
    static double[] shelf(int sr) {
        double gain = 3.99984385397;
        double q = 0.7071752369554193;
        double fc = 1681.9744509555319;
        double a = Math.pow(10, gain / 40);
        double w = 2 * Math.PI * fc / sr;
        double cs = Math.cos(w);
        double alpha = Math.sin(w) / (2 * q);
        double sa = 2 * Math.sqrt(a) * alpha;
        double b0 = a * ((a + 1) + (a - 1) * cs + sa);
        double b1 = -2 * a * ((a - 1) + (a + 1) * cs);
        double b2 = a * ((a + 1) + (a - 1) * cs - sa);
        double a0 = (a + 1) - (a - 1) * cs + sa;
        double a1 = 2 * ((a - 1) - (a + 1) * cs);
        double a2 = (a + 1) - (a - 1) * cs - sa;
        return new double[] {b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
    }

    /** Segunda etapa: paso alto (~38 Hz). */
    static double[] highpass(int sr) {
        double q = 0.5003270373253953;
        double fc = 38.13547087613982;
        double w = 2 * Math.PI * fc / sr;
        double cs = Math.cos(w);
        double alpha = Math.sin(w) / (2 * q);
        double a0 = 1 + alpha;
        return new double[] {1 / a0, -2 / a0, 1 / a0, -2 * cs / a0, (1 - alpha) / a0};
    }
}
