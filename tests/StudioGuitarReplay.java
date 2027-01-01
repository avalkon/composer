package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import javax.sound.sampled.AudioSystem;
import java.io.File;
import java.util.Locale;

/** Headless offline replay of an uncompressed PCM WAV through the live decoder
 * and transcriber. CSV timestamps are emitted sample positions, not wall time. */
public final class StudioGuitarReplay {
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 7) {
            System.err.println("Usage: StudioGuitarReplay input.wav MONO|POLY|HYBRID|STATEFUL|TIMED|ADAPTIVE|VOCAL|BASS|VOCAL_TIMED|BASS_TIMED|BASS_STATEFUL [input-channel=1] [gate=0.012] [tuning-cents=0] [full-velocity-rms=0.12] [retrigger-ratio=2]");
            System.exit(2);
        }
        var mode = GuitarTranscriber.Mode.valueOf(args[1].toUpperCase(Locale.ROOT));
        int channel = args.length >= 3 ? Integer.parseInt(args[2]) - 1 : 0;
        double gate = args.length >= 4 ? Double.parseDouble(args[3]) : .012;
        var options = new StatefulGuitarTracker.Options(args.length >= 5 ? Double.parseDouble(args[4]) : 0,
                args.length >= 6 ? Double.parseDouble(args[5]) : .12, .5, 3, 6, 3,
                args.length >= 7 ? Double.parseDouble(args[6]) : 2);
        try (var audio = AudioSystem.getAudioInputStream(new File(args[0]))) {
            var format = audio.getFormat();
            var decoder = new GuitarPcm.Decoder(format, channel);
            int rate = (int)format.getSampleRate() / decoder.factor();
            long[] samplesRead = {0};
            GuitarTranscriber[] tracker = new GuitarTranscriber[1];
            var transcriber = tracker[0] = new GuitarTranscriber(mode, rate, 0, gate, options, (message,age) -> {
                String command = message.getCommand() == ShortMessage.NOTE_ON ? "on" : "off";
                System.out.printf(Locale.ROOT, "%d,%.6f,%s,%d,%d,%.6f,%.3f,%s%n",
                        samplesRead[0], samplesRead[0] / (double)rate, command,
                        message.getData1(), message.getData2(), samplesRead[0]/(double)rate-age/1e9,age/1e6,tracker[0].timingSource());
            });
            byte[] bytes = new byte[GuitarTranscriber.HOP * decoder.factor() * decoder.stride()];
            float[] samples = new float[GuitarTranscriber.HOP];
            float[] one = new float[1];
            System.out.println("sample,time_seconds,command,note,velocity,estimated_time_seconds,estimated_age_ms,timing_source");
            int length;
            while ((length = audio.read(bytes)) != -1) {
                int count = decoder.decode(bytes, length, samples);
                for (int i = 0; i < count; i++) {
                    one[0] = samples[i];
                    samplesRead[0]++;
                    transcriber.accept(one, 1);
                }
            }
            transcriber.reset();
        }
    }
}
