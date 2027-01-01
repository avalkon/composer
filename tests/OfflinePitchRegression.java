package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

public final class OfflinePitchRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static OfflineTranscriber.Note note(int rate,int pitch,double start,double end){
        return new OfflineTranscriber.Note(pitch,80,Math.round(rate*start),Math.round(rate*end));
    }
    private static double[] signal(int rate,boolean independent){
        double[] x=new double[rate];
        for(int i=0;i<x.length;i++){
            double t=i/(double)rate;if(t<.2||t>=.72)continue;
            double phase=2*Math.PI*440*Math.pow(2,(40-69)/12.0)*t;
            x[i]=.12*Math.sin(phase)+.045*Math.sin(2*phase)+.025*Math.sin(3*phase);
            if(independent&&t<.28)x[i]+=.18*Math.sin(2*phase);
        }
        return x;
    }
    private static OfflineTranscriber.Result run(OfflineTranscriber.Result candidates,double[] audio)throws Exception{
        int[] at={0};var progress=new ArrayList<Integer>();
        var r=OfflinePitchRefiner.refine(candidates,()->at[0]<audio.length?audio[at[0]++]:Double.NaN,.008,()->false,progress::add);
        check(progress.getLast()==100,"Cleanup completes progress");
        for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"Monotonic progress");
        return r;
    }
    public static void main(String[] args)throws Exception{
        for(int rate:new int[]{22050,24000}){
            var lower=note(rate,40,.2,.72);var octave=note(rate,52,.2,.28);var fifth=note(rate,59,.2,.28);
            var candidates=new OfflineTranscriber.Result(rate,rate,List.of(lower,octave,fifth));
            check(run(candidates,signal(rate,false)).notes().equals(List.of(lower)),"Persistent lower harmonics are not independent short releases");
            check(run(candidates,signal(rate,true)).notes().equals(List.of(lower,octave)),"Genuine short upper note with distinct release survives");
            var repeat=note(rate,52,.31,.42);
            var repeated=new OfflineTranscriber.Result(rate,rate,List.of(lower,octave,repeat));
            check(run(repeated,signal(rate,false)).notes().contains(octave),"Subsequent same-pitch attack does not invalidate earlier note");
            var sustained=note(rate,52,.2,.5);
            var longer=new OfflineTranscriber.Result(rate,rate,List.of(lower,sustained));
            check(run(longer,signal(rate,false)).equals(longer),"Long upper notes outside cleanup scope");
            var shortLower=note(rate,40,.2,.31);
            var insufficient=new OfflineTranscriber.Result(rate,rate,List.of(shortLower,octave));
            check(run(insufficient,signal(rate,false)).equals(insufficient),"Insufficient later evidence preserves candidate");
            try{OfflinePitchRefiner.refine(candidates,()->0,.008,()->true,p->{});throw new AssertionError("Cancellation ignored");}catch(CancellationException expected){}
            try{OfflinePitchRefiner.refine(candidates,()->Double.NaN,.008,()->false,p->{});throw new AssertionError("Shortened source accepted");}catch(IOException expected){}
            Path wav=Files.createTempFile("composer-pitch-cleanup-",".wav");
            try{
                double[] samples=signal(rate,false);byte[] bytes=new byte[samples.length*2];
                for(int i=0;i<samples.length;i++){int v=(int)Math.round(samples[i]*32767);bytes[2*i]=(byte)v;bytes[2*i+1]=(byte)(v>>8);}
                try(var in=new AudioInputStream(new ByteArrayInputStream(bytes),new AudioFormat(rate,16,1,true,false),rate)){AudioSystem.write(in,AudioFileFormat.Type.WAVE,wav.toFile());}
                byte[] original=Files.readAllBytes(wav);
                var settings=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
                var refined=OfflineTranscriber.translate(wav,settings,0,Long.MAX_VALUE,OfflineTranscriber.Quality.ATTACK_REFINED,()->false,p->{});
                var progress=new ArrayList<Integer>();
                var cleaned=OfflineTranscriber.translate(wav,settings,0,Long.MAX_VALUE,OfflineTranscriber.Quality.PITCH_REFINED,()->false,progress::add);
                check(cleaned.sampleCount()==rate&&cleaned.sampleRate()==rate&&cleaned.notes().stream().anyMatch(n->n.pitch()==40),"Full three-pass path retains root and sample coordinates");
                check(refined.notes().containsAll(cleaned.notes()),"Cleanup never shifts or invents notes");
                for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"Three-pass monotonic progress");
                check(progress.getLast()==100&&Arrays.equals(original,Files.readAllBytes(wav)),"Source immutable and completion reported");
            }finally{Files.deleteIfExists(wav);}
        }
        System.out.println("OfflinePitchRegression passed");
    }
}
