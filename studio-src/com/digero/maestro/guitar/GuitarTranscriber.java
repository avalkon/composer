package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/**
 * Streaming, dependency-free pitch-to-MIDI front end. One instance belongs to
 * one audio thread. Samples are normalized mono PCM at 22050 or 24000 Hz.
 * No audio playback, device access or Composer state in this class.
 */
public final class GuitarTranscriber {
    public enum Mode {
        MONO("Single notes"), POLY("Chords (experimental)"), HYBRID("Chords (harmonic-aware, experimental)"), STATEFUL("Chords (stateful, experimental)"), TIMED("Chords (attack-timed, experimental)"), ADAPTIVE("Chords (pitch-timed, experimental)"), VOCAL("Vocals (monophonic, experimental)"), BASS("Bass (monophonic, experimental)"), VOCAL_TIMED("Vocals (attack-timed, experimental)"), BASS_TIMED("Bass (attack-timed, experimental)"), BASS_STATEFUL("Bass chords (attack-timed, experimental)");
        private final String label;
        Mode(String label) { this.label = label; }
        @Override public String toString() { return label; }
        /** Legacy FFT/hybrid modes remain available to replay and regressions only. */
        public static Mode[] selectable() { return new Mode[]{MONO, STATEFUL, TIMED, ADAPTIVE}; }
        /** Preserve receipt-time recording semantics when loading retired profiles. */
        public Mode selectableReplacement() { return this==POLY||this==HYBRID?STATEFUL:this; }
    }
    public static final int HOP = 256;
    private static final int MIN_NOTE = 35, MAX_NOTE = 88;
    private static final int FFT = 8192;
    private static final int ATTACK = 2, RELEASE = 3;
    // A partially filled spectrum at a pick attack can briefly hide the root.
    private static final int HYBRID_SINGLE_ATTACK = 3, HYBRID_CHORD_ATTACK = 6;
    private final Mode mode;
    private final StatefulGuitarTracker stateful;
    private final VocalPitchTracker monophonicInstrument;
    private final int rate, channel, length;
    private final double gate;
    private final Consumer<ShortMessage> output;
    private final double[] ring, frame, window, re = new double[FFT], im = new double[FFT];
    private final double[] yin, strength = new double[128];
    private final int[] seen = new int[128], missed = new int[128];
    private final boolean[] held = new boolean[128];
    private int cursor, filled, since;
    private boolean hybridSingle;

    private double previous; // DC blocker input
    private double highPassed;

    public GuitarTranscriber(Mode mode, int rate, int channel, double gate, Consumer<ShortMessage> output) {
        this(mode, rate, channel, gate, StatefulGuitarTracker.Options.DEFAULT, output);
    }
    GuitarTranscriber(Mode mode, int rate, int channel, double gate, StatefulGuitarTracker.Options options, Consumer<ShortMessage> output) {
        this(mode,rate,channel,gate,options,(m,age)->output.accept(m));
    }
    GuitarTranscriber(Mode mode, int rate, int channel, double gate, StatefulGuitarTracker.Options options, BiConsumer<ShortMessage,Long> timedOutput) {
        if (rate != 22050 && rate != 24000) throw new IllegalArgumentException("Unsupported analysis sample rate");
        if (channel < 0 || channel > 15 || !Double.isFinite(gate) || gate <= 0 || gate >= 1)
            throw new IllegalArgumentException("Invalid MIDI channel or noise gate");
        this.mode = Objects.requireNonNull(mode);
        this.rate = rate;
        this.channel = channel;
        this.gate = gate;
        Objects.requireNonNull(timedOutput);
        this.output = m -> timedOutput.accept(m,0L);
        stateful = mode == Mode.STATEFUL || mode == Mode.TIMED || mode == Mode.ADAPTIVE || mode == Mode.BASS_STATEFUL ? new StatefulGuitarTracker(rate, channel, gate, options, mode!=Mode.STATEFUL, mode==Mode.ADAPTIVE, mode==Mode.BASS_STATEFUL, timedOutput) : null;
        boolean voice=mode==Mode.VOCAL||mode==Mode.VOCAL_TIMED,bass=mode==Mode.BASS||mode==Mode.BASS_TIMED;
        monophonicInstrument = voice||bass?new VocalPitchTracker(rate,channel,gate,options,timedOutput,bass,mode==Mode.VOCAL_TIMED||mode==Mode.BASS_TIMED):null;
        length = mode == Mode.MONO ? 1024 : 2048;
        ring = new double[length]; frame = new double[length]; window = new double[length];
        yin = new double[(int)(rate / frequency(MIN_NOTE)) + 3];
        for (int i = 0; i < length; i++) window[i] = .5 - .5 * Math.cos(2 * Math.PI * i / (length - 1));
    }

    /** Classification of the most recently emitted edge, valid within its callback. */
    String timingSource(){return stateful!=null?stateful.timingSource():monophonicInstrument!=null?monophonicInstrument.timingSource():"legacy";}

    /** Accept consecutive PCM samples (arbitrary chunk sizes). */
    public void accept(float[] samples, int count) {
        if (stateful != null) { stateful.accept(samples, count); return; }
        if (monophonicInstrument != null) { monophonicInstrument.accept(samples,count); return; }
        Objects.checkFromIndexSize(0, count, samples.length);
        for (int i = 0; i < count; i++) {
            double x = Float.isFinite(samples[i]) ? samples[i] : 0;
            highPassed = x - previous + .995 * highPassed;
            previous = x;
            ring[cursor] = highPassed;
            cursor = (cursor + 1) % length;
            filled = Math.min(length, filled + 1);
            if (++since == HOP) {
                since = 0;
                if (filled == length) analyze();
            }
        }
    }

    private void analyze() {
        double energy = 0;
        for (int i = 0; i < length; i++) {
            double x = ring[(cursor + i) % length];
            frame[i] = x; energy += x * x;
        }
        double rms = Math.sqrt(energy / length);
        Arrays.fill(strength, 0);
        hybridSingle = false;
        if (rms >= gate) {
            if (mode == Mode.MONO) mono(rms);
            else if (mode == Mode.POLY) poly();
            else hybrid(rms);
        }
        // Release before starting replacement pitches, and guarantee matching
        // note-offs. No continual note-ons while a pitch remains present.
        for (int note = MIN_NOTE; note <= MAX_NOTE; note++) {
            boolean present = strength[note] > 0;
            if (!present) {
                seen[note] = 0;
                if (held[note] && ++missed[note] >= RELEASE) release(note);
            } else missed[note] = 0;
        }
        for (int note = MIN_NOTE; note <= MAX_NOTE; note++) {
            if (strength[note] == 0 || held[note]) continue;
            if (++seen[note] >= (mode == Mode.HYBRID ? (hybridSingle ? HYBRID_SINGLE_ATTACK : HYBRID_CHORD_ATTACK) : ATTACK)) {
                if (mode == Mode.MONO)
                    for (int old = MIN_NOTE; old <= MAX_NOTE; old++) if (held[old]) release(old);
                held[note] = true;
                emit(ShortMessage.NOTE_ON, note, velocity(strength[note]));
            }
        }
    }

    /** YIN-style cumulative normalized difference, with parabolic lag refinement. */
    private record Estimate(int note, double hz) {}
    private void mono(double rms) {
        Estimate estimate = estimateMono(.18);
        if (estimate != null) strength[estimate.note] = rms;
    }
    private Estimate estimateMono(double threshold) {
        int minimum = Math.max(2, (int)(rate / frequency(MAX_NOTE + 1)));
        int maximum = yin.length - 2;
        int offset = Math.max(0, length - 1024);
        int span = length - offset - maximum - 1;
        double cumulative = 0;
        yin[0] = 1;
        for (int lag = 1; lag <= maximum + 1; lag++) {
            double difference = 0;
            for (int i = 0; i < span; i++) {
                double delta = frame[offset + i] - frame[offset + i + lag];
                difference += delta * delta;
            }
            cumulative += difference;
            yin[lag] = cumulative > 0 ? lag * difference / cumulative : 1;
        }
        for (int lag = minimum; lag <= maximum; lag++) {
            if (yin[lag] >= threshold) continue;
            while (lag < maximum && yin[lag + 1] < yin[lag]) lag++;
            double refined = lag + parabola(yin[lag - 1], yin[lag], yin[lag + 1]);
            double hz = rate / refined;
            int note = note(hz);
            return note >= MIN_NOTE && note <= MAX_NOTE ? new Estimate(note, hz) : null;
        }
        return null;
    }

    private record Peak(double hz, double amplitude, int note) {}
    /** Windowed FFT, interpolated spectral peaks, and conservative harmonic
     * rejection. This is not source separation: octave doublings and weak
     * fundamentals can be ambiguous on a mixed pickup signal. */
    private void poly() {
        Arrays.fill(re, 0); Arrays.fill(im, 0);
        for (int i = 0; i < length; i++) re[i] = frame[i] * window[i];
        fft(re, im);
        int lower = Math.max(2, (int)(frequency(MIN_NOTE - 1) * FFT / rate));
        int upper = Math.min(FFT / 2 - 2, (int)(frequency(MAX_NOTE + 1) * FFT / rate) + 1);
        for (int i = lower - 1; i <= upper + 1; i++) re[i] = Math.hypot(re[i], im[i]) * 4 / length;
        double max = 0;
        for (int i = lower; i <= upper; i++) max = Math.max(max, re[i]);
        double threshold = Math.max(gate * .7, max * .09);
        List<Peak> peaks = new ArrayList<>();
        for (int i = lower; i <= upper; i++) {
            if (re[i] < threshold || re[i] <= re[i - 1] || re[i] <= re[i + 1]) continue;
            double delta = parabola(Math.log(Math.max(1e-12, re[i - 1])), Math.log(re[i]), Math.log(Math.max(1e-12, re[i + 1])));
            double hz = (i + delta) * rate / FFT;
            int n = note(hz);
            if (n < MIN_NOTE || n > MAX_NOTE || Math.abs(12 * Math.log(hz / frequency(n)) / Math.log(2)) > .45) continue;
            peaks.add(new Peak(hz, re[i], n));
        }
        List<Peak> accepted = new ArrayList<>();
        for (Peak candidate : peaks) { // ascending frequency
            boolean harmonic = false;
            for (Peak fundamental : accepted) {
                double ratio = candidate.hz / fundamental.hz;
                long multiple = Math.round(ratio);
                if (multiple >= 2 && multiple <= 8 && Math.abs(ratio / multiple - 1) < .025
                        && candidate.amplitude <= fundamental.amplitude * (multiple == 2 ? 1.25 : .9)) {
                    harmonic = true; break;
                }
            }
            if (!harmonic) accepted.add(candidate);
        }
        // A normal guitar has no more than six simultaneous strings.
        accepted.sort(Comparator.comparingDouble(Peak::amplitude).reversed());
        for (int i = 0; i < Math.min(6, accepted.size()); i++) {
            Peak p = accepted.get(i);
            strength[p.note] = Math.max(strength[p.note], p.amplitude / Math.sqrt(2));
        }
    }

    /** Independent harmonic-family detector. Strong periodicity can resolve weak
     * fundamentals, but independent spectral evidence retains chord mode. */
    private void hybrid(double rms) {
        double tailEnergy = 0;
        for (int i = length - 2 * HOP; i < length; i++) tailEnergy += frame[i] * frame[i];
        if (tailEnergy < gate * gate * 2 * HOP) return;
        Estimate estimate = estimateMono(.15);
        Arrays.fill(re, 0); Arrays.fill(im, 0);
        for (int i = 0; i < length; i++) re[i] = frame[i] * window[i];
        fft(re, im);
        int lower = Math.max(2, (int)(frequency(MIN_NOTE - 1) * FFT / rate));
        int upper = Math.min(FFT / 2 - 2, (int)(frequency(MAX_NOTE) * 6 * FFT / rate));
        double max = 0;
        for (int i = lower - 1; i <= upper + 1; i++) {
            re[i] = Math.hypot(re[i], im[i]) * 4 / length;
            if (i >= lower && i <= upper) max = Math.max(max, re[i]);
        }
        double threshold = Math.max(gate * .4, max * .08);
        List<Peak> peaks = new ArrayList<>();
        for (int i = lower; i <= upper; i++) {
            if (re[i] < threshold || re[i] <= re[i - 1] || re[i] <= re[i + 1]) continue;
            double delta = parabola(Math.log(Math.max(1e-12,re[i-1])), Math.log(re[i]), Math.log(Math.max(1e-12,re[i+1])));
            double hz = (i + delta) * rate / FFT;
            peaks.add(new Peak(hz, re[i], note(hz)));
        }
        if (estimate != null) {
            double explained = 0, total = 0;
            int rootBin = (int)Math.round(estimate.hz * FFT / rate);
            boolean rootPresent = false;
            for (int bin = Math.max(lower,rootBin-1); bin <= Math.min(upper,rootBin+1); bin++)
                if (re[bin] >= max * .04 && re[bin] > re[bin-1] && re[bin] >= re[bin+1])
                    rootPresent = true;
            for (Peak p : peaks) {
                double energy = p.amplitude * p.amplitude;
                total += energy;
                if (sameFamily(estimate.hz, p.hz)) explained += energy;

            }
            // Require energy at the estimated root as well as periodicity.
            // A fifth can be periodic at a virtual bass note an octave below
            // its lower played pitch, even with no energy at that bass note.
            if (rootPresent && total > 0 && explained >= total * .90) {
                hybridSingle = true;
                strength[estimate.note] = rms;
                return;
            }
        }
        // Enumerate root candidates from low to high. A partial already
        // explained by a lower root is not a new note, irrespective of its
        // amplitude. Octave doublings remain ambiguous on a mixed pickup.
        List<Peak> accepted = new ArrayList<>();
        for (Peak p : peaks) {
            if (p.note < MIN_NOTE || p.note > MAX_NOTE
                    || Math.abs(12 * Math.log(p.hz / frequency(p.note)) / Math.log(2)) > .40) continue;
            if (p.amplitude < max * .12) continue;
            boolean explained = false;
            for (Peak root : accepted)
                if (sameFamily(root.hz, p.hz)) { explained = true; break; }
            if (explained) continue;
            int partials = 0;
            double energy = p.amplitude * p.amplitude;
            for (Peak other : peaks) {
                if (other.hz <= p.hz || !sameFamily(p.hz, other.hz)) continue;
                boolean already = false;
                for (Peak root : accepted)
                    if (sameFamily(root.hz, other.hz)) { already = true; break; }
                if (!already) { partials++; energy += other.amplitude * other.amplitude; }
            }
            if (partials == 0 && p.amplitude < max * .35) continue;
            accepted.add(p);
            strength[p.note] = Math.sqrt(energy / 2);
            if (accepted.size() >= 7) break;
        }
    }
    /** Interpolation tolerance accounts for the finite FFT window and tuning. */
    private static boolean sameFamily(double base, double hz) {
        double ratio = hz / base;
        int partial = (int)Math.round(ratio);
        return partial >= 1 && partial <= 16 && Math.abs(hz - partial * base) <= Math.max(3.5, .017 * partial * base);
    }

    private static double parabola(double a, double b, double c) {
        double denominator = a - 2 * b + c;
        return Math.abs(denominator) < 1e-12 ? 0 : Math.max(-.5, Math.min(.5, .5 * (a - c) / denominator));
    }
    static double frequency(int note) { return 440 * Math.pow(2, (note - 69) / 12.0); }
    private static int note(double hz) { return (int)Math.round(69 + 12 * Math.log(hz / 440) / Math.log(2)); }
    private static int velocity(double amplitude) {
        return Math.max(1, Math.min(127, (int)Math.round(127 * Math.sqrt(Math.min(1, amplitude)))));
    }
    private void emit(int command, int pitch, int velocity) {
        try { output.accept(new ShortMessage(command, channel, pitch, velocity)); }
        catch (javax.sound.midi.InvalidMidiDataException impossible) { throw new AssertionError(impossible); }
    }
    private void release(int note) {
        held[note] = false; missed[note] = 0; seen[note] = 0;
        emit(ShortMessage.NOTE_OFF, note, 0);
    }
    /** Flush all active notes and reset history before another stream. */
    public void reset() {
        if (stateful != null) { stateful.reset(); return; }
        if (monophonicInstrument != null) { monophonicInstrument.reset(); return; }
        for (int n = MIN_NOTE; n <= MAX_NOTE; n++) if (held[n]) release(n);
        Arrays.fill(seen, 0); Arrays.fill(missed, 0); Arrays.fill(ring, 0);
        cursor = filled = since = 0; previous = highPassed = 0;
    }
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double v = re[i]; re[i] = re[j]; re[j] = v; }
        }
        for (int size = 2; size <= n; size <<= 1) {
            double angle = -2 * Math.PI / size;
            double wr = Math.cos(angle), wi = Math.sin(angle);
            for (int start = 0; start < n; start += size) {
                double r = 1, q = 0;
                for (int j = 0; j < size / 2; j++) {
                    int a = start + j, b = a + size / 2;
                    double tr = r * re[b] - q * im[b], ti = r * im[b] + q * re[b];
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                    double next = r * wr - q * wi; q = r * wi + q * wr; r = next;
                }
            }
        }
    }
}
