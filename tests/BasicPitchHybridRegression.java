package com.digero.maestro.guitar;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Test the post-inference path without requiring a model or native runtime. */
public final class BasicPitchHybridRegression {
    private static final int RATE=22050;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long at(double seconds){return Math.round(RATE*seconds);}
    private static OfflineTranscriber.Note note(int pitch,int velocity,double start,double end){return new OfflineTranscriber.Note(pitch,velocity,at(start),at(end));}
    private static void tone(float[] x,double from,double to,int pitch,double amp){
        for(int i=(int)at(from);i<at(to);i++){
            double p=2*Math.PI*440*Math.pow(2,(pitch-69)/12.0)*(i-at(from))/RATE;
            x[i]+=(float)(amp*(Math.sin(p)+.6*Math.sin(2*p)+.3*Math.sin(3*p)));
        }
    }
    private static OfflineTranscriber.Settings settings(boolean poly){return new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,poly,0,.008);}
    public static void main(String[] args)throws Exception{
        float[] x=new float[RATE*3];
        tone(x,.3,.8,28,.1);tone(x,.83,1.35,28,.11);
        tone(x,1.55,2.4,33,.08);tone(x,1.9,2.15,57,.08);
        var candidates=List.of(note(28,90,.35,1.35),note(33,80,1.59,2.4),note(57,70,1.86,2.15));
        var input=new OfflineTranscriber.Result(RATE,x.length,candidates);
        var progress=new ArrayList<Integer>();float[] original=x.clone();
        var refined=BasicPitchTranscriber.refine(input,x,settings(true),()->false,progress::add);
        check(refined.notes().size()==candidates.size(),"Hybrid never splits even on a clear repeated attack");
        double[] starts={.3,1.55,1.9};
        for(int i=0;i<starts.length;i++){
            var n=refined.notes().get(i);var old=candidates.get(i);
            check(n.pitch()==old.pitch()&&n.velocity()==old.velocity()&&n.endSample()==old.endSample(),"Pitch, velocity and release preserved");
            check(Math.abs(refined.seconds(n.startSample())-starts[i])<.025,"Attack corrected in either direction: "+n);
            check(Math.abs(n.startSample()-old.startSample())<=at(.075),"Bounded onset correction");
        }
        check(refined.notes().get(0).startSample()<candidates.get(0).startSample()&&refined.notes().get(2).startSample()>candidates.get(2).startSample(),"Earlier and later corrections");
        check(refined.sampleRate()==input.sampleRate()&&refined.sampleCount()==input.sampleCount(),"Exact input coordinates");
        check(Arrays.equals(original,x)&&input.notes().equals(candidates),"PCM and input candidates immutable");
        check(progress.getLast()==100,"Progress completed");for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"Monotonic progress");
        check(refined.equals(BasicPitchTranscriber.refine(input,x,settings(true),()->false,p->{})),"Deterministic");
        check(BasicPitchTranscriber.refine(input,new float[x.length],settings(true),()->false,p->{}).equals(input),"No evidence preserves neural boundaries");
        var mono=new OfflineTranscriber.Result(RATE,x.length,List.of(note(33,80,.1,.32),note(28,90,.35,1.35)));
        var monophonic=BasicPitchTranscriber.refine(mono,x,settings(false),()->false,p->{});
        check(monophonic.notes().get(1).startSample()>=mono.notes().get(0).endSample(),"Monophonic constraint survives earlier attack correction");
        var repeated=new OfflineTranscriber.Result(RATE,x.length,List.of(note(28,90,.35,.85),note(28,90,.88,1.35)));
        var separated=BasicPitchTranscriber.refine(repeated,x,settings(true),()->false,p->{});
        check(separated.notes().size()==2&&separated.notes().get(1).startSample()>=separated.notes().get(0).endSample(),"Existing same-pitch separation preserved");
        var empty=new OfflineTranscriber.Result(RATE,x.length,List.of());progress.clear();
        check(BasicPitchTranscriber.refine(empty,x,settings(true),()->false,progress::add).equals(empty)&&progress.getLast()==100,"Empty result completes safely");
        try{BasicPitchTranscriber.refine(input,x,settings(true),()->true,p->{});throw new AssertionError("Cancellation ignored");}catch(CancellationException expected){}
        try{BasicPitchTranscriber.refine(input,new float[1],settings(true),()->false,p->{});throw new AssertionError("Mismatched audio accepted");}catch(IOException expected){}
        System.out.println("BasicPitchHybridRegression passed");
    }
}
