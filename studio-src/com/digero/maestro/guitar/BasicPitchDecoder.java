package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;

/*
 * Note extraction adapted from Spotify Basic Pitch v0.4.0, note_creation.py.
 * Copyright 2022 Spotify AB. Licensed under Apache License 2.0.
 * See docs/licenses/Basic-Pitch-LICENSE.txt and docs/Basic-Pitch.md.
 * Java adaptation: bounded frame matrices, finite-value checks, sample
 * coordinates, amplitude filtering, optional profile/monophonic constraints.
 * No contour-to-pitch-bend conversion in this version.
 */
final class BasicPitchDecoder {
    static final int RATE=22050, HOP=256, PITCHES=88, FIRST=21, FRAMES=172;
    record Event(int start,int end,int pitch,double amplitude){}
    private BasicPitchDecoder(){}
    static void check(BooleanSupplier cancelled){
        if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new CancellationException();
    }
    /** Upstream v0.4.0 defaults. Overridable for corpus sweeps only. */
    static final float ONSET_THRESHOLD=.5f, FRAME_THRESHOLD=.3f;
    static List<Event> decode(float[][] frames,float[][] onsets,double minimumMs,BooleanSupplier cancelled){
        return decode(frames,onsets,minimumMs,ONSET_THRESHOLD,FRAME_THRESHOLD,cancelled);
    }
    static List<Event> decode(float[][] frames,float[][] onsets,double minimumMs,float onsetThreshold,float frameThreshold,BooleanSupplier cancelled){
        if(!(onsetThreshold>0&&onsetThreshold<=1&&frameThreshold>0&&frameThreshold<=1))throw new IllegalArgumentException("Invalid decoder threshold");
        int n=frames.length;if(onsets.length!=n)throw new IllegalArgumentException("Mismatched posterior lengths");
        if(!Double.isFinite(minimumMs)||minimumMs<0||minimumMs>2000)throw new IllegalArgumentException("Invalid minimum note duration");
        int min=(int)Math.round(minimumMs*RATE/(1000*HOP));
        float[][] remaining=new float[n][];float maximum=0,riseMax=0;
        for(int t=0;t<n;t++){
            check(cancelled);
            if(frames[t].length!=PITCHES||onsets[t].length!=PITCHES)throw new IllegalArgumentException("Invalid posterior width");
            remaining[t]=frames[t].clone();
            for(int p=0;p<PITCHES;p++){
                float f=frames[t][p],o=onsets[t][p];
                if(!Float.isFinite(f)||!Float.isFinite(o)||f<0||f>1.001f||o<0||o>1.001f)throw new IllegalArgumentException("Invalid posterior probability");
                maximum=Math.max(maximum,o);
                if(t>=2)riseMax=Math.max(riseMax,rise(frames,t,p));
            }
        }
        final float scale=riseMax>0?maximum/riseMax:0;
        var events=new ArrayList<Event>();
        // Later onsets consume energy first; inferred onset evidence is
        // normalized using the global predicted onset peak, as in v0.4.0.
        for(int t=n-2;t>=1;t--){
            check(cancelled);
            for(int p=PITCHES-1;p>=0;p--){
                float o=onset(frames,onsets,t,p,scale);
                if(o<onsetThreshold||o<=onset(frames,onsets,t-1,p,scale)||o<=onset(frames,onsets,t+1,p,scale))continue;
                int end=t+1,gap=0;
                while(end<n-1&&gap<11){gap=remaining[end][p]<frameThreshold?gap+1:0;end++;}
                end-=gap;if(end-t<=min)continue;
                clear(remaining,t,end,p);events.add(event(frames,t,end,p));
            }
        }
        // Residual energy recovery, strongest unused peak first. Per-frame
        // row-major tie order matches numpy argmax.
        // A full heap of individual active cells can be huge; retain only
        // the best remaining cell for each pitch and rescan that column
        // after any neighboring suppression.
        record Peak(int time,int pitch,float value){}
        Comparator<Peak> order=Comparator.<Peak>comparingDouble(x->-x.value()).thenComparingInt(Peak::time).thenComparingInt(Peak::pitch);
        var peaks=new TreeSet<Peak>(order);Peak[] byPitch=new Peak[PITCHES];
        java.util.function.IntConsumer refresh=p->{
            if(p<0||p>=PITCHES)return;if(byPitch[p]!=null)peaks.remove(byPitch[p]);
            float best=frameThreshold;int at=-1;
            for(int t=0;t<n;t++){if((t&4095)==0)check(cancelled);if(remaining[t][p]>best){best=remaining[t][p];at=t;}}
            byPitch[p]=at<0?null:new Peak(at,p,best);if(byPitch[p]!=null)peaks.add(byPitch[p]);
        };
        for(int p=0;p<PITCHES;p++)refresh.accept(p);
        while(!peaks.isEmpty()){
            check(cancelled);var best=peaks.first();int p=best.pitch(),mid=best.time();
            remaining[mid][p]=0;
            int i=mid+1,gap=0;
            while(i<n-1&&gap<11){gap=remaining[i][p]<frameThreshold?gap+1:0;clear(remaining,i,i+1,p);i++;}
            int end=i-1-gap;i=mid-1;gap=0;
            while(i>0&&gap<11){gap=remaining[i][p]<frameThreshold?gap+1:0;clear(remaining,i,i+1,p);i--;}
            int start=i+1+gap;
            if(end-start>min)events.add(event(frames,start,end,p));
            refresh.accept(p-1);refresh.accept(p);refresh.accept(p+1);
        }
        events.sort(Comparator.comparingInt(Event::start).thenComparingInt(Event::pitch));
        return List.copyOf(events);
    }
    private static float rise(float[][] f,int t,int p){
        return t<2?0:Math.max(0,Math.min(f[t][p]-f[t-1][p],f[t][p]-f[t-2][p]));
    }
    private static float onset(float[][] f,float[][] o,int t,int p,float scale){return Math.max(o[t][p],scale*rise(f,t,p));}
    private static void clear(float[][] a,int start,int end,int p){
        for(int t=start;t<end;t++)for(int q=Math.max(0,p-1);q<=Math.min(PITCHES-1,p+1);q++)a[t][q]=0;
    }
    private static Event event(float[][] f,int start,int end,int p){
        double sum=0;for(int t=start;t<end;t++)sum+=f[t][p];return new Event(start,end,p+FIRST,sum/(end-start));
    }
    /** Reproduce the official v0.4.0 frame-time convention for comparison.
     * Not a new timing calibration; physical window alignment is future work. */
    static long sample(int frame){
        double offset=(HOP/(double)RATE)*(FRAMES-43844.0/HOP)+.0018;
        return Math.max(0,Math.round(frame*(double)HOP-(frame/FRAMES)*offset*RATE));
    }
    static OfflineTranscriber.Result result(List<Event> input,long samples,OfflineTranscriber.Settings settings,double threshold){
        if(!Double.isFinite(threshold)||threshold<0||threshold>1)throw new IllegalArgumentException("Invalid minimum note amplitude");
        var candidates=new ArrayList<Event>();
        // General deliberately uses the full model range for comparison.
        for(var e:input)if(e.amplitude()>=threshold&&(settings.profile()==OfflineTranscriber.Profile.GENERAL||
                e.pitch()>=settings.profile().low&&e.pitch()<=settings.profile().high))candidates.add(e);
        if(!settings.polyphonic()){
            candidates.sort(Comparator.comparingDouble(Event::amplitude).reversed().thenComparingInt(Event::start).thenComparingInt(Event::pitch));
            var chosen=new TreeMap<Integer,Event>();
            for(var e:candidates){
                var previous=chosen.floorEntry(e.start());var next=chosen.ceilingEntry(e.start());
                if(previous!=null&&previous.getValue().end()>e.start()||next!=null&&next.getKey()<e.end())continue;
                chosen.put(e.start(),e);
            }
            candidates=new ArrayList<>(chosen.values());
        }
        var notes=new ArrayList<OfflineTranscriber.Note>();
        for(var e:candidates){
            long start=sample(e.start()),end=Math.min(samples,sample(e.end()));
            if(end>start)notes.add(new OfflineTranscriber.Note(e.pitch(),Math.clamp((int)Math.round(e.amplitude()*127),1,127),start,end));
        }
        notes.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        return new OfflineTranscriber.Result(RATE,samples,notes);
    }
}
