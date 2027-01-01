package com.digero.maestro.guitar;

import java.util.HashSet;

public final class BasicPitchCorpusBenchmarkRegression {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args){
        check(BasicPitchCorpusBenchmark.profile("auto","Live Bass MIDI.wav")==OfflineTranscriber.Profile.BASS,"bass filename");
        check(BasicPitchCorpusBenchmark.profile("auto","Carvin.wav")==OfflineTranscriber.Profile.GUITAR,"guitar filename");
        check(BasicPitchCorpusBenchmark.profile("auto","unknown.wav")==OfflineTranscriber.Profile.GENERAL,"unknown profile");
        check(BasicPitchCorpusBenchmark.profile("general","Carvin.wav")==OfflineTranscriber.Profile.GENERAL,"explicit override");
        var order=BasicPitchCorpusBenchmark.order();
        check(order.getFirst()==BasicPitchTranscriber.Mode.CONTOURS&&new HashSet<>(order).size()==BasicPitchTranscriber.Mode.values().length,"cache-compatible order");
        check(BasicPitchCorpusBenchmark.csv("a,b\"c").equals("\"a,b\"\"c\""),"CSV escaping");
        check(BasicPitchCorpusBenchmark.agreement(3,4,6)==.6&&BasicPitchCorpusBenchmark.agreement(0,0,0)==1,"agreement calculation");
        System.out.println("BasicPitchCorpusBenchmarkRegression passed");
    }
}
