package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchFragmentRegression {
    private static final int RATE=22050;
    private static final OfflineTranscriber.Settings GUITAR=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static long at(double s){return Math.round(s*RATE);}
    private static OfflineTranscriber.Note note(int pitch,int velocity,double a,double b){return new OfflineTranscriber.Note(pitch,velocity,at(a),at(b));}
    private static float[] audio(int kind){
        float[] data=new float[RATE*2];
        for(int i=(int)at(.1);i<at(1.5);i++){
            double t=i/(double)RATE,angle=2*Math.PI*220*t;
            boolean after=t>=.6;
            double level=kind==1&&after?.21:.10;
            double phase=kind==2&&after?2:0;
            double harmonic=kind==3&&after?.018:.005;
            double value=level*Math.sin(angle+phase)+harmonic*Math.sin(2*angle);
            if(kind==4&&Math.abs(t-.6)<.025)value=0;
            if(t>=.6&&t<1.4)value+=.045*Math.sin(2*Math.PI*329.6275569*t);
            data[i]=(float)value;
        }
        return data;
    }
    private static OfflineTranscriber.Result run(List<OfflineTranscriber.Note> notes,float[] audio,OfflineTranscriber.Settings settings,BasicPitchDiagnostics diag){
        var progress=new ArrayList<Integer>();var input=new OfflineTranscriber.Result(RATE,audio.length,notes);
        var result=BasicPitchFragmentRefiner.refine(input,audio,settings,()->false,progress::add,diag);
        check(progress.getLast()==100,"incomplete progress");for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"progress backwards");return result;
    }
    public static void main(String[] args){
        var a=note(57,96,.1,.6);var b=note(57,72,.6,1.5);var upper=note(64,90,.6,1.4);
        var notes=List.of(a,b,upper);float[] continuous=audio(0);float[] copy=continuous.clone();var diag=new BasicPitchDiagnostics();
        var expected=List.of(note(57,96,.1,1.5),upper);
        var result=run(notes,continuous,GUITAR,diag);
        check(result.notes().equals(expected),"continuous lower note not merged: "+result.notes());
        check(diag.rows().stream().anyMatch(r->r.reason().equals("merged")),"missing merge diagnostic");
        check(result.equals(run(notes,continuous,GUITAR,null)),"diagnostics changed output");
        check(Arrays.equals(copy,continuous),"source PCM modified");
        for(int kind=1;kind<=4;kind++)check(run(notes,audio(kind),GUITAR,null).notes().equals(notes),"genuine reattack/gap merged: "+kind);
        check(run(List.of(a,b),continuous,GUITAR,null).notes().equals(List.of(a,b)),"no upper attack");
        var previousUpper=note(64,80,.3,.6);var repeatedUpper=List.of(a,previousUpper,b,upper);
        check(run(repeatedUpper,continuous,GUITAR,null).notes().equals(repeatedUpper),"upper continuation merged lower note");
        var interfering=note(45,80,.2,1.0);var interference=List.of(a,interfering,b,upper);
        check(run(interference,continuous,GUITAR,null).notes().equals(interference),"lower harmonic interference ignored");
        check(run(notes,continuous,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,false,0,.008),null).notes().equals(notes),"mono changed");
        check(run(notes,continuous,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008),null).notes().equals(notes),"bass changed");
        var wideGap=note(57,72,.68,1.5);var laterUpper=note(64,90,.68,1.4);
        check(run(List.of(a,wideGap,laterUpper),continuous,GUITAR,null).notes().equals(List.of(a,wideGap,laterUpper)),"long gap bridged");
        try{BasicPitchFragmentRefiner.refine(new OfflineTranscriber.Result(RATE,continuous.length,notes),continuous,GUITAR,()->true,p->{},null);throw new AssertionError("cancellation ignored");}catch(CancellationException expectedCancellation){}
        System.out.println("BasicPitchFragmentRegression passed");
    }
}
