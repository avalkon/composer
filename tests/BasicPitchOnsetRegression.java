package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchOnsetRegression {
    private static final int RATE=22050, JOIN=52;
    private static final OfflineTranscriber.Settings GUITAR=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static long at(int frame){return BasicPitchDecoder.sample(frame);}
    private static OfflineTranscriber.Note note(int pitch,int a,int b){return new OfflineTranscriber.Note(pitch,90,at(a),at(b));}
    private static float[][] matrix(float value){float[][] a=new float[180][88];for(var row:a)Arrays.fill(row,value);return a;}
    private static float[] audio(int kind){
        float[] a=new float[RATE*2];
        for(int i=(int)at(10);i<at(145);i++){
            double t=i/(double)RATE,phase=2*Math.PI*220*t;boolean after=i>=at(JOIN);
            double level=kind==1&&after?.20:.10,shift=kind==2&&after?2:0,harmonic=kind==3&&after?.025:.005;
            a[i]=(float)(level*Math.sin(phase+shift)+harmonic*Math.sin(phase*2)+(after?.04*Math.sin(2*Math.PI*329.6275569*t):0));
        }
        return a;
    }
    private static OfflineTranscriber.Result run(List<OfflineTranscriber.Note> notes,float[] audio,float[][] frames,float[][] onsets,boolean split,double minimum,BasicPitchDiagnostics diag){
        var input=new OfflineTranscriber.Result(RATE,audio.length,notes);var progress=new ArrayList<Integer>();
        var evidence=new BasicPitchOnsetRefiner.Evidence(frames,onsets,()->false);
        var out=BasicPitchOnsetRefiner.refine(input,audio,GUITAR,evidence,minimum,split,()->false,progress::add,diag);
        check(progress.getLast()==100,"progress incomplete");for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"progress backwards");return out;
    }
    public static void main(String[] args){
        var lower=note(57,10,JOIN);var tail=note(57,JOIN,145);var upper=note(64,JOIN,145);var notes=List.of(lower,tail,upper);var whole=note(57,10,145);
        var frames=matrix(.7f);var onsets=matrix(0);onsets[JOIN][64-21]=.8f;
        frames[JOIN-2][57-21]=.4f;frames[JOIN-1][57-21]=.4f;
        var ev=new BasicPitchOnsetRefiner.Evidence(frames,onsets,()->false).signal(57,at(JOIN)-1000,at(JOIN)+1000);
        check(ev.raw()==0&&ev.inferred()>.79,"raw/inferred evidence confused");
        var a=audio(0);var copy=a.clone();var frameCopy=Arrays.stream(frames).map(float[]::clone).toArray(float[][]::new);var onsetCopy=Arrays.stream(onsets).map(float[]::clone).toArray(float[][]::new);var trace=new BasicPitchDiagnostics();var out=run(notes,a,frames,onsets,false,127.7,trace);
        check(out.notes().equals(List.of(whole,upper)),"false fragment not merged: "+out.notes());
        check(out.equals(run(notes,a,frames,onsets,false,127.7,null))&&Arrays.equals(a,copy)&&Arrays.deepEquals(frames,frameCopy)&&Arrays.deepEquals(onsets,onsetCopy),"diagnostics, PCM or matrices mutated");
        for(int k=1;k<=3;k++)check(run(notes,audio(k),frames,onsets,false,127.7,null).notes().equals(notes),"genuine attack merged: "+k);
        onsets[JOIN][57-21]=.85f;
        check(run(notes,a,frames,onsets,false,127.7,null).notes().equals(notes),"strong explicit attack merged");
        var sustained=List.of(whole,upper);
        check(run(sustained,audio(1),frames,onsets,true,127.7,null).notes().equals(notes),"corroborated missing attack not split");
        check(run(sustained,a,frames,onsets,true,127.7,null).notes().equals(sustained),"raw peak alone split sustain");
        check(run(sustained,audio(1),frames,onsets,true,600,null).notes().equals(sustained),"minimum duration ignored");
        var interferer=note(45,30,100);var ambiguous=List.of(whole,interferer,upper);
        check(run(ambiguous,audio(1),frames,onsets,true,127.7,null).notes().equals(ambiguous),"lower harmonic interference ignored");
        onsets[JOIN][57-21]=0;
        check(run(sustained,audio(1),frames,onsets,true,127.7,null).notes().equals(sustained),"waveform alone split sustain");
        onsets[JOIN][64-21]=0;
        check(run(notes,a,frames,onsets,false,127.7,null).notes().equals(notes),"no cross onset still merged");
        var input=new OfflineTranscriber.Result(RATE,a.length,notes);
        check(BasicPitchOnsetRefiner.refine(input,a,GUITAR,null,127.7,false,()->false,p->{},null).equals(input),"missing matrices changed output");
        var mono=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,false,0,.008);
        check(BasicPitchOnsetRefiner.refine(input,a,mono,new BasicPitchOnsetRefiner.Evidence(frames,onsets,()->false),127.7,true,()->false,p->{},null).equals(input),"mono changed");
        try{new BasicPitchOnsetRefiner.Evidence(frames,onsets,()->true);throw new AssertionError("cancel ignored");}catch(CancellationException expected){}
        System.out.println("BasicPitchOnsetRegression passed");
    }
}
