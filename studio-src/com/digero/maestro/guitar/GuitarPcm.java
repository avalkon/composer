package com.digero.maestro.guitar;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import java.util.*;

/** PCM format negotiation and channel extraction, independent of real audio devices. */
final class GuitarPcm {
    static final int MAX_CHANNELS = 64;
    private static final int[] RATES = {48000, 44100, 96000, 88200};
    private static final int[] CHANNEL_COUNTS = {1, 2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 24, 32, 48, 64};

    static int factor(float rate) {
        if (rate == 44100 || rate == 48000) return 2;
        if (rate == 88200 || rate == 96000) return 4;
        throw new IllegalArgumentException("Unsupported capture sample rate: " + rate);
    }

    static boolean supported(AudioFormat f, int channel) {
        int ch = f.getChannels(), bits = f.getSampleSizeInBits(), stride = f.getFrameSize();
        if (channel < 0 || channel >= ch || ch > MAX_CHANNELS || stride <= 0 || stride % ch != 0) return false;
        float rate = f.getSampleRate();
        if (rate != 44100 && rate != 48000 && rate != 88200 && rate != 96000) return false;
        int bytes = stride / ch;
        if (f.getEncoding().equals(AudioFormat.Encoding.PCM_FLOAT))
            return (bits == 32 && bytes == 4) || (bits == 64 && bytes == 8);
        if (!f.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) && !f.getEncoding().equals(AudioFormat.Encoding.PCM_UNSIGNED)) return false;
        // Packed integers and ALSA's low-aligned 24-bit samples in 32-bit words.
        return bits >= 8 && bits <= 32 && (bytes == (bits + 7) / 8 || bits == 24 && bytes == 4);
    }

    private static void add(Map<String, AudioFormat> out, AudioFormat f, int channel) {
        if (supported(f, channel)) out.putIfAbsent(f.toString(), f);
    }

    /**
     * Expand unspecified Java Sound capabilities into concrete formats, keeping the
     * driver's actual storage size. For a named device prefer the full advertised
     * interleaved stream instead of a driver-created mono mix or stereo pair.
     */
    static List<AudioFormat> candidates(List<AudioFormat> advertised, int channel, boolean namedDevice) {
        if (channel < 0 || channel >= MAX_CHANNELS) throw new IllegalArgumentException("Invalid audio channel");
        Map<String, AudioFormat> concrete = new LinkedHashMap<>();
        SortedSet<Integer> counts = new TreeSet<>();
        for (AudioFormat f : advertised)
            if (f.getChannels() > channel && f.getChannels() <= MAX_CHANNELS) counts.add(f.getChannels());
        if (counts.isEmpty()) {
            counts.add(channel + 1);
            for (int c : CHANNEL_COUNTS) if (c > channel) counts.add(c);
        }
        for (AudioFormat f : advertised) {
            var encoding = f.getEncoding();
            boolean floating = encoding.equals(AudioFormat.Encoding.PCM_FLOAT);
            if (!floating && !encoding.equals(AudioFormat.Encoding.PCM_SIGNED) && !encoding.equals(AudioFormat.Encoding.PCM_UNSIGNED)) continue;
            int[] bits = f.getSampleSizeInBits() == AudioSystem.NOT_SPECIFIED
                    ? (floating ? new int[]{32, 64} : new int[]{32, 24, 16, 8})
                    : new int[]{f.getSampleSizeInBits()};
            var channels = f.getChannels() == AudioSystem.NOT_SPECIFIED ? counts
                    : new TreeSet<>(List.of(f.getChannels()));
            for (int rate : RATES) {
                if (f.getSampleRate() != AudioSystem.NOT_SPECIFIED && f.getSampleRate() != rate) continue;
                for (int c : channels) {
                    if (c <= channel || c > MAX_CHANNELS) continue;
                    for (int b : bits) {
                        if (b <= 0 || b > 64) continue;
                        int stride = f.getFrameSize() == AudioSystem.NOT_SPECIFIED
                                ? c * ((b + 7) / 8) : f.getFrameSize();
                        add(concrete, new AudioFormat(encoding, rate, b, c, stride, rate, f.isBigEndian()), channel);
                    }
                }
            }
        }
        List<AudioFormat> sorted = new ArrayList<>(concrete.values());
        // When a provider reports only a wildcard, do not assume 64 channels
        // exist. A concrete channel count is stronger evidence than a wildcard.
        boolean knownChannels = advertised.stream().anyMatch(f -> f.getChannels() > channel && f.getChannels() <= MAX_CHANNELS);
        Comparator<AudioFormat> order = Comparator.comparingInt(AudioFormat::getChannels);
        if (namedDevice && knownChannels) order = order.reversed();
        sorted.sort(order.thenComparingInt(f -> rateOrder(f.getSampleRate()))
                .thenComparingInt(f -> f.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) ? 0 : 1)
                .thenComparing(Comparator.comparingInt(AudioFormat::getSampleSizeInBits).reversed())
                .thenComparing(AudioFormat::isBigEndian));
        // Some providers omit supported formats or only report a generic line.
        // Preserve a conventional fallback and a limited set of common hardware
        // channel counts. These are attempted only after advertised candidates.
        Map<String, AudioFormat> all = new LinkedHashMap<>();
        sorted.forEach(f -> add(all, f, channel));
        Set<Integer> fallbackChannels = new LinkedHashSet<>(counts);
        fallbackChannels.add(channel + 1);
        for (int c : CHANNEL_COUNTS) if (c > channel) fallbackChannels.add(c);
        for (int c : fallbackChannels) {
            for (int rate : RATES) {
                for (int b : new int[]{16, 32, 24}) {
                    add(all, new AudioFormat(rate, b, c, true, false), channel);
                    if (b == 24) add(all, new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, b, c, c * 4, rate, false), channel);
                }
            }
        }
        return List.copyOf(all.values());
    }

    private static int rateOrder(float rate) {
        for (int i = 0; i < RATES.length; i++) if (rate == RATES[i]) return i;
        return RATES.length;
    }

    /** Extract exactly one channel, normalizing before averaging consecutive frames. */
    static final class Decoder {
        private final int stride, sampleBytes, offset, bits, factor;
        private final boolean bigEndian, signed, floating;
        private double sum;
        private int pending;

        Decoder(AudioFormat format, int channel) {
            if (!supported(format, channel)) throw new IllegalArgumentException("Unsupported PCM format/channel: " + format);
            stride = format.getFrameSize();
            sampleBytes = stride / format.getChannels();
            offset = channel * sampleBytes;
            bits = format.getSampleSizeInBits();
            factor = GuitarPcm.factor(format.getSampleRate());
            bigEndian = format.isBigEndian();
            signed = format.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED);
            floating = format.getEncoding().equals(AudioFormat.Encoding.PCM_FLOAT);
        }

        int stride() { return stride; }
        int factor() { return factor; }

        private double sample(byte[] bytes, int start) {
            long raw = 0;
            for (int j = 0; j < sampleBytes; j++)
                raw = (raw << 8) | (bytes[start + (bigEndian ? j : sampleBytes - 1 - j)] & 0xffL);
            if (floating) {
                double value = bits == 32 ? Float.intBitsToFloat((int)raw) : Double.longBitsToDouble(raw);
                return Double.isFinite(value) ? Math.max(-1, Math.min(1, value)) : 0;
            }
            long midpoint = 1L << (bits - 1), range = midpoint << 1;
            raw &= range - 1; // discard any padding above the significant bits
            if (signed) { if ((raw & midpoint) != 0) raw -= range; }
            else raw -= midpoint;
            return raw / (double)midpoint;
        }

        /** Whole PCM frames only; the averaging phase survives short reads. */
        int decode(byte[] bytes, int length, float[] out) {
            Objects.checkFromIndexSize(0, length, bytes.length);
            if (length % stride != 0) throw new IllegalArgumentException("Incomplete PCM frame");
            int expected = (pending + length / stride) / factor;
            if (expected > out.length) throw new IllegalArgumentException("PCM output buffer too small");
            int n = 0;
            for (int frame = 0; frame < length; frame += stride) {
                sum += sample(bytes, frame + offset);
                if (++pending == factor) {
                    out[n++] = (float)(sum / factor);
                    sum = 0; pending = 0;
                }
            }
            return n;
        }
    }
}
