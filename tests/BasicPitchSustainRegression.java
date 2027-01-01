package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchSustainRegression {
    private static final int RATE=22050;
    private static final OfflineTranscriber.Settings GUITAR=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
    private static long at(double s){return Math.round(s*RATE);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static OfflineTranscriber.Note note(int pitch,double start,double end){return new OfflineTranscriber.Note(pitch,90,at(start),at(end));}
    private static float[] audio(int kind){
        float[] a=new float[RATE*3];
        for(int i=(int)at(.1);i<at(1.5);i++){
            double t=i/(double)RATE,phase=2*Math.PI*220*t;
            double level=kind==1&&t>=.6?0:kind==2&&t>=.6?.20:.10;
            double shift=kind==3&&t>=.6?2:kind==6&&t>=.6?2*Math.PI*15*(t-.6):0;
            double partial=kind==4&&t>=.6?.025:.005;
            a[i]=(float)(level*Math.sin(phase+shift)+(level>0?partial*Math.sin(2*phase):0)+(t>=(kind==5?.2:.6)?.04*Math.sin(2*Math.PI*329.6275569*t):0));
        }
        return a;
    }
    private static OfflineTranscriber.Result run(List<OfflineTranscriber.Note> notes,float[] audio,OfflineTranscriber.Settings settings,BasicPitchDiagnostics diag){
        var progress=new ArrayList<Integer>();var in=new OfflineTranscriber.Result(RATE,audio.length,notes);
        var out=BasicPitchSustainRefiner.refine(in,audio,settings,()->false,progress::add,diag);
        check(progress.getLast()==100,"progress incomplete");for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"progress backwards");return out;
    }
    public static void main(String[] args){
        var lower=note(57,.1,.6);var upper=note(64,.6,1.5);var notes=List.of(lower,upper);
        float[] a=audio(0),copy=a.clone();var diag=new BasicPitchDiagnostics();var out=run(notes,a,GUITAR,diag);
        var restored=out.notes().getFirst();check(out.notes().size()==2&&out.notes().getLast().equals(upper),"other note changed");
        check(restored.startSample()==lower.startSample()&&restored.velocity()==lower.velocity()&&restored.pitch()==lower.pitch(),"identity changed");
        check(restored.endSample()>at(1.3)&&restored.endSample()<=at(1.52),"sustain not restored or release overshot: "+restored);
        check(diag.rows().stream().anyMatch(r->r.reason().equals("extended")),"missing diagnostic");
        check(out.equals(run(notes,a,GUITAR,null))&&Arrays.equals(a,copy),"diagnostics or PCM changed");
        for(int kind=1;kind<=4;kind++)check(run(notes,audio(kind),GUITAR,null).notes().equals(notes),"genuine release or reattack extended: "+kind);
        var sustainedUpper=note(64,.2,1.5);
        var sustained=run(List.of(lower,sustainedUpper),audio(5),GUITAR,null);
        check(sustained.notes().getFirst().endSample()>at(1.3),"sustained context not restored");
        check(run(notes,audio(6),GUITAR,null).notes().equals(notes),"pitch change extended");
        check(run(List.of(lower),a,GUITAR,null).notes().equals(List.of(lower)),"isolated decay extended");
        var repeat=note(57,.9,1.5);var repeated=run(List.of(lower,upper,repeat),a,GUITAR,null);
        check(repeated.notes().getFirst().endSample()<=repeat.startSample()&&repeated.notes().contains(repeat),"next same-pitch crossed");
        var interferer=note(45,.65,1.5);var blocked=run(List.of(lower,upper,interferer),a,GUITAR,null);
        check(blocked.notes().getFirst().endSample()<=interferer.startSample(),"lower harmonic interference ignored");
        check(run(notes,a,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,false,0,.008),null).notes().equals(notes),"mono changed");
        check(run(notes,a,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008),null).notes().equals(notes),"bass changed");
        try{BasicPitchSustainRefiner.refine(new OfflineTranscriber.Result(RATE,a.length,notes),a,GUITAR,()->true,p->{},null);throw new AssertionError("cancellation ignored");}catch(CancellationException expected){}
        System.out.println("BasicPitchSustainRegression passed");
    }
}
