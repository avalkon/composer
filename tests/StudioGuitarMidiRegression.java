package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.GuitarTranscriber;
import javax.sound.midi.ShortMessage;
import java.util.*;

/** Deterministic PCM tests; deliberately no physical audio or MIDI device. */
public final class StudioGuitarMidiRegression {
    static final int RATE = 24000;
    static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    static double hz(int n) { return 440 * Math.pow(2, (n - 69) / 12.0); }
    static void feed(GuitarTranscriber t, int rate, double seconds, int... notes) {
        int total = (int)(rate * seconds);
        for (int at = 0; at < total;) {
            float[] samples = new float[Math.min(137, total - at)];
            for (int i = 0; i < samples.length; i++) {
                double time = (at + i) / (double)rate;
                for (int n : notes) {
                    double phase = 2 * Math.PI * hz(n) * time;
                    samples[i] += (float)(.22 / notes.length * (Math.sin(phase) + .36 * Math.sin(2 * phase) + .18 * Math.sin(3 * phase)));
                }
            }
            t.accept(samples, samples.length); at += samples.length;
        }
    }
    static Set<Integer> active(List<ShortMessage> messages) {
        Set<Integer> held = new TreeSet<>();
        for (var m : messages) {
            check(m.getChannel() == 2, "MIDI channel");
            int pitch = m.getData1();
            if (m.getCommand() == ShortMessage.NOTE_ON) {
                check(m.getData2() > 0 && held.add(pitch), "Duplicate/invalid note-on: " + pitch);
            } else check(m.getCommand() == ShortMessage.NOTE_OFF && held.remove(pitch), "Unmatched note-off: " + pitch);
        }
        return held;
    }
    static void testMono(int rate) {
        var messages = new ArrayList<ShortMessage>();
        var t = new GuitarTranscriber(GuitarTranscriber.Mode.MONO, rate, 2, .01, messages::add);
        feed(t, rate, .2);
        check(messages.isEmpty(), "Silence emitted MIDI");
        for (int pitch : new int[]{35,38,40,45,50,55,59,64,76,88}) {
            int before = messages.size();
            feed(t, rate, .25, pitch);
            check(active(messages).equals(Set.of(pitch)), "Mono " + pitch + ": " + active(messages));
            check(messages.size() == before + 1, "Extra note events for steady pitch " + pitch);
            feed(t, rate, .16);
            check(active(messages).isEmpty(), "Mono release");
            check(messages.size() == before + 2, "Extra note events during release " + pitch);
        }
        feed(t, rate, .2, 52); feed(t,rate,.2,57);
        check(active(messages).equals(Set.of(57)), "Legato change");
        t.reset();
        check(active(messages).isEmpty(), "Reset release");
        t.reset();
        check(active(messages).isEmpty(), "Idempotent reset");
    }
    static void testPoly(int rate) {
        var messages = new ArrayList<ShortMessage>();
        var t = new GuitarTranscriber(GuitarTranscriber.Mode.POLY, rate, 2, .01, messages::add);
        feed(t, rate, .25, 40);
        check(active(messages).equals(Set.of(40)), "Harmonics mistaken for notes: " + active(messages));
        check(messages.size() == 1, "Extra harmonic note events");
        feed(t, rate, .2);
        check(active(messages).isEmpty(), "Poly release");
        check(messages.size() == 2, "Spurious note during poly release");
        feed(t, rate, .3, 48, 52, 55);
        check(active(messages).equals(Set.of(48,52,55)), "C major triad: " + active(messages));
        feed(t,rate,.3, 48,55);
        check(active(messages).equals(Set.of(48,55)), "Partial chord release: "+active(messages));
        t.reset();
        check(active(messages).isEmpty(), "Poly reset release");
    }
    // Independent synthetic guitar-like partials: an octave and third
    // harmonic louder than the fundamental, as found with bridge pickups.
    static void feedRich(GuitarTranscriber t, int rate, double seconds, int... notes) {
        int total = (int)(rate * seconds);
        for (int at = 0; at < total;) {
            float[] samples = new float[Math.min(137, total-at)];
            for (int i=0;i<samples.length;i++) {
                for (int n:notes) {
                    double phase = 2 * Math.PI * hz(n) * (at+i) / rate;
                    samples[i] += (float)(.16 / notes.length * (
                        .42*Math.sin(phase) + Math.sin(2*phase) + .95*Math.sin(3*phase)
                        + .57*Math.sin(4*phase) + .29*Math.sin(5*phase)));
                }
            }
            t.accept(samples,samples.length); at+=samples.length;
        }
    }
    static void testHybrid(int rate) {
        var messages = new ArrayList<ShortMessage>();
        var t = new GuitarTranscriber(GuitarTranscriber.Mode.HYBRID,rate,2,.01,messages::add);
        for (int pitch:new int[]{35,40,45,50,55,59,64}) {
            int before=messages.size();
            feedRich(t,rate,.4,pitch);
            check(active(messages).equals(Set.of(pitch)), "Hybrid rich " + pitch + ": " + active(messages));
            check(messages.size()==before+1,"Hybrid spurious attack "+pitch+": "+messages.subList(before,messages.size()).stream().map(m->m.getCommand()+":"+m.getData1()).toList());
            feed(t,rate,.2);
            check(active(messages).isEmpty(),"Hybrid release");
        }
        feedRich(t,rate,.4,45,50);
        check(active(messages).equals(Set.of(45,50)),"Hybrid A2+D3: "+active(messages));
        feed(t,rate,.2);
        check(active(messages).isEmpty(),"Hybrid chord release");
        feed(t,rate,.4,48,52,55);
        check(active(messages).equals(Set.of(48,52,55)),"Hybrid triad: "+active(messages));
        feed(t,rate,.4,48,55);
        check(active(messages).equals(Set.of(48,55)),"Hybrid partial release: "+active(messages));
        t.reset();
        check(active(messages).isEmpty(),"Hybrid reset");
    }
    static void testBelowGate(int rate, GuitarTranscriber.Mode mode) {
        var messages = new ArrayList<ShortMessage>();
        var t = new GuitarTranscriber(mode, rate, 2, .012, messages::add);
        var random = new Random(7);
        float[] noise = new float[rate / 2];
        for (int i = 0; i < noise.length; i++) noise[i] = random.nextFloat() * .01f - .005f;
        t.accept(noise, noise.length);
        check(messages.isEmpty(), "Noise below gate emitted notes");
    }
    public static void main(String[] args) {
        for (int rate : new int[]{22050,RATE}) { testMono(rate); testPoly(rate); testHybrid(rate);
            for (var mode : GuitarTranscriber.Mode.values()) testBelowGate(rate, mode); }
        System.out.println("StudioGuitarMidiRegression passed");
    }
}
