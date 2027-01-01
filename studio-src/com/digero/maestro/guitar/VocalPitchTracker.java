package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import javax.sound.midi.InvalidMidiDataException;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Shared monophonic periodic-pitch strategy, with instrument-specific range and window. */
final class VocalPitchTracker {
    private static final int HOP=256;
    private final int window,minNote,maxNote;
    private final int rate,channel,maxLag,minLag,span;
    private final double gate;
    private final StatefulGuitarTracker.Options options;
    private final BiConsumer<ShortMessage,Long> sink;
    private final MonophonicAttackTiming timing;
    private String timingSource="legacy";
    private static final MonophonicAttackTiming.Placement LEGACY=new MonophonicAttackTiming.Placement(0,"legacy");
    String timingSource(){return timingSource;}
    private final double[] ring,frame,yin;
    private int cursor,filled,since,held=-1,candidate=-1,seen,missing;
    private double previous,dc,peak;
    VocalPitchTracker(int rate,int channel,double gate,StatefulGuitarTracker.Options options,Consumer<ShortMessage> sink){
        this(rate,channel,gate,options,sink,false);
    }
    VocalPitchTracker(int rate,int channel,double gate,StatefulGuitarTracker.Options options,Consumer<ShortMessage> sink,boolean bass){
        this(rate,channel,gate,options,(m,age)->sink.accept(m),bass,false);
    }
    VocalPitchTracker(int rate,int channel,double gate,StatefulGuitarTracker.Options options,BiConsumer<ShortMessage,Long> sink,boolean bass,boolean timed){
        this.rate=rate;this.channel=channel;this.gate=gate;this.options=options;this.sink=sink;
        window=bass?2560:1536;minNote=bass?23:36;maxNote=bass?64:84;
        timing=timed?new MonophonicAttackTiming(rate,window,HOP,gate,options.retriggerRatio(),bass,options.tuningCents()):null;
        ring=new double[window];frame=new double[window];
        minLag=Math.max(2,(int)(rate/(bass?420.0:1250.0)));maxLag=(int)(rate/(bass?27.0:55.0));span=window-maxLag-1;yin=new double[maxLag+2];
    }
    void accept(float[] samples,int count){
        Objects.checkFromIndexSize(0,count,samples.length);
        for(int i=0;i<count;i++){
            double x=Float.isFinite(samples[i])?samples[i]:0;
            dc=x-previous+.995*dc;previous=x;
            if(timing!=null)timing.accept(dc);
            ring[cursor]=dc;cursor=(cursor+1)%window;filled=Math.min(window,filled+1);
            if(++since==HOP){since=0;if(filled==window)analyze();}
        }
    }
    private void analyze(){
        double recent=0;
        for(int i=0;i<window;i++){
            frame[i]=ring[(cursor+i)%window];
            if(i>=window-512)recent+=frame[i]*frame[i];
        }
        double rms=Math.sqrt(recent/512);
        double pitch=rms>=gate*(held<0?1:.7)?estimate():Double.NaN;
        int note=Double.isFinite(pitch)?(int)Math.round(pitch):-1;
        if(note<minNote||note>maxNote){
            candidate=-1;seen=0;peak=0;
            if(held>=0&&++missing>=options.release())off(timing==null?LEGACY:timing.release(missing));
            return;
        }
        missing=0;
        // Retain the current note through ordinary vibrato.
        if(held>=0&&Math.abs(pitch-held)<=.65||note==held){candidate=-1;seen=0;peak=0;return;}
        if(note!=candidate){candidate=note;seen=0;peak=0;}
        peak=Math.max(peak,rms);
        if(++seen>=options.singleAttack()){
            var placement=timing==null?LEGACY:timing.attack(seen,held<0,held,pitch);
            off(placement);held=note;
            int velocity=Math.clamp((int)Math.round(127*Math.pow(Math.min(1,peak/options.fullVelocityRms()),options.velocityCurve())),1,127);
            emit(ShortMessage.NOTE_ON,held,velocity,placement);
            candidate=-1;seen=0;peak=0;
        }
    }
    private double estimate(){
        double sum=0;yin[0]=1;
        for(int lag=1;lag<=maxLag+1;lag++){
            double diff=0;for(int i=0;i<span;i++){double d=frame[i]-frame[i+lag];diff+=d*d;}
            sum+=diff;yin[lag]=sum>1e-15?lag*diff/sum:1;
        }
        // A pronounced periodic minimum is required: do not guess noise pitch.
        for(int lag=minLag;lag<=maxLag;lag++)if(yin[lag]<.12){
            while(lag<maxLag&&yin[lag+1]<yin[lag])lag++;
            double a=yin[lag-1],b=yin[lag],c=yin[lag+1],d=a-2*b+c;
            double refined=lag+(Math.abs(d)<1e-12?0:Math.clamp(.5*(a-c)/d,-.5,.5));
            return 69+12*Math.log(rate/refined/440)/Math.log(2)-options.tuningCents()/100;
        }
        return Double.NaN;
    }
    private void emit(int command,int pitch,int velocity,MonophonicAttackTiming.Placement placement){
        timingSource=placement.source();
        try{sink.accept(new ShortMessage(command,channel,pitch,velocity),placement.ageNanos());}
        catch(InvalidMidiDataException ex){throw new AssertionError(ex);}
    }
    private void off(MonophonicAttackTiming.Placement placement){if(held>=0){emit(ShortMessage.NOTE_OFF,held,0,placement);held=-1;}}
    void reset(){
        off(timing==null?LEGACY:timing.resetEdge());Arrays.fill(ring,0);cursor=filled=since=seen=missing=0;
        if(timing!=null)timing.reset();timingSource="legacy";
        candidate=-1;previous=dc=peak=0;
    }
}
