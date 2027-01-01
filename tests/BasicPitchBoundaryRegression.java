package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchBoundaryRegression {
    private static final int RATE=22050;
    private static final OfflineTranscriber.Settings BASS=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
    private static long at(double t){return Math.round(t*RATE);}
    private static OfflineTranscriber.Note note(int p,double a,double b){return new OfflineTranscriber.Note(p,90,at(a),at(b));}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static void tone(float[] x,int p,double a,double b,double gain){
        double f=440*Math.pow(2,(p-69)/12.0);
        for(int i=(int)at(a);i<at(b);i++)x[i]+=(float)(gain*Math.sin(2*Math.PI*f*(i-at(a))/RATE));
    }
    private static OfflineTranscriber.Result run(float[] x,OfflineTranscriber.Note... notes){
        var progress=new ArrayList<Integer>();var before=x.clone();
        var input=new OfflineTranscriber.Result(RATE,x.length,List.of(notes));
        var out=BasicPitchBoundaryRefiner.refine(input,x,BASS,()->false,progress::add);
        check(Arrays.equals(before,x),"source modified");check(progress.getLast()==100,"progress incomplete");
        for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"progress backwards");
        check(out.equals(BasicPitchBoundaryRefiner.refine(input,x,BASS,()->false,p->{})),"nondeterministic");
        return out;
    }
    public static void main(String[] args){
        var merged=note(33,.2,1.35);float[] x=new float[RATE*2];
        tone(x,33,.2,.65,.13);tone(x,33,.76,1.17,.10);
        var split=run(x,merged).notes();check(split.size()==2,"repeated attack not separated: "+split);
        check(Math.abs(split.get(0).endSample()-at(.65))<at(.04),"first release: "+split);
        check(Math.abs(split.get(1).startSample()-at(.76))<at(.04),"repeat onset: "+split);
        check(Math.abs(split.get(1).endSample()-at(1.17))<at(.05),"final release: "+split);
        check(split.getFirst().startSample()==merged.startSample()&&split.stream().allMatch(n->n.pitch()==33&&n.velocity()==90),"identity changed");
        float[] sustained=new float[RATE*2];tone(sustained,33,.2,1.35,.13);
        check(run(sustained,merged).notes().equals(List.of(merged)),"sustained note changed");
        float[] soft=new float[RATE*2];tone(soft,33,.2,1.17,.001);
        check(run(soft,merged).notes().equals(List.of(merged)),"weak note shortened");
        var octave=note(45,.3,1.2);check(run(x,merged,octave).notes().equals(List.of(merged,octave)),"ambiguous octave modified");
        float[] brief=new float[RATE*2];tone(brief,33,.2,.65,.13);tone(brief,33,.66,1.35,.13);
        check(run(brief,merged).notes().equals(List.of(merged)),"short dip split");
        check(run(new float[RATE*2],merged).notes().equals(List.of(merged)),"silence changed candidate");
        check(run(x).notes().isEmpty(),"empty candidate list changed");
        try{BasicPitchBoundaryRefiner.refine(new OfflineTranscriber.Result(RATE,x.length,List.of(merged)),x,BASS,()->true,p->{});throw new AssertionError("cancellation ignored");}catch(CancellationException expected){}
        System.out.println("BasicPitchBoundaryRegression passed");
    }
}
