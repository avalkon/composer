package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

public final class OfflineAttackRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void tone(double[] x,int rate,double from,double to,int pitch,double amp){
        for(int i=(int)(rate*from);i<(int)(rate*to);i++){
            double p=2*Math.PI*440*Math.pow(2,(pitch-69)/12.0)*(i-(int)(rate*from))/rate;
            x[i]+=amp*(Math.sin(p)+.6*Math.sin(2*p)+.3*Math.sin(3*p));
        }
    }
    private static OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Quality quality,long from,long to,List<Integer> progress)throws Exception{
        return OfflineTranscriber.translate(path,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008),from,to,quality,()->false,progress::add);
    }
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempFile("composer-refined-attack-",".wav");
        try{
            for(int nativeRate:new int[]{44100,48000}){
                int rate=nativeRate/2;
                double[] x=new double[rate*3];
                tone(x,rate,.3,.8,28,.1);tone(x,rate,.83,1.35,28,.11);
                tone(x,rate,1.55,2.4,33,.08);tone(x,rate,1.9,2.15,57,.08);
                var candidates=List.of(new OfflineTranscriber.Note(28,90,Math.round(rate*.35),Math.round(rate*1.35)),new OfflineTranscriber.Note(33,90,Math.round(rate*1.59),Math.round(rate*2.4)),new OfflineTranscriber.Note(57,90,Math.round(rate*1.93),Math.round(rate*2.15)));
                var baseline=new OfflineTranscriber.Result(rate,x.length,candidates);int[] i={0};
                var refined=OfflineAttackRefiner.refine(baseline,()->i[0]<x.length?x[i[0]++]:Double.NaN,.008,()->false,p->{});
                check(refined.notes().stream().map(OfflineTranscriber.Note::pitch).toList().equals(List.of(28,28,33,57)),"Clear repeated pitch split without splitting overlapping held note: "+refined.notes());
                double[] starts={.3,.83,1.55,1.9};
                for(int j=0;j<starts.length;j++)check(Math.abs(refined.seconds(refined.notes().get(j).startSample())-starts[j])<.025,"Independent attack reconstruction: "+refined.notes());
                check(refined.notes().getFirst().endSample()==refined.notes().get(1).startSample(),"Repeated fragments contiguous");
                check(refined.notes().get(1).endSample()==candidates.getFirst().endSample(),"Existing release remains unchanged");
                i[0]=0;
                try{OfflineAttackRefiner.refine(baseline,()->i[0]<x.length?x[i[0]++]:Double.NaN,.008,()->true,p->{});throw new AssertionError("Refinement cancellation ignored");}catch(CancellationException expected){}
                // Native stereo file with only the selected channel containing the fixture.
                byte[] pcm=new byte[nativeRate*4*4];
                for(int k=0;k<x.length;k++)for(int pair=0;pair<2;pair++){
                    int at=(nativeRate/2+k*2+pair)*4;
                    int v=(int)(x[k]*32767);pcm[at]=(byte)v;pcm[at+1]=(byte)(v>>8);
                }
                try(var in=new AudioInputStream(new ByteArrayInputStream(pcm),new AudioFormat(nativeRate,16,2,true,false),pcm.length/4L)){AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());}
                byte[] original=Files.readAllBytes(path);long from=nativeRate/2,to=from+nativeRate*3L;
                var progress=new ArrayList<Integer>();var first=translate(path,OfflineTranscriber.Quality.BASELINE,from,to,new ArrayList<>());
                var second=translate(path,OfflineTranscriber.Quality.ATTACK_REFINED,from,to,progress);
                check(Math.abs(second.seconds(second.notes().getFirst().startSample())-.3)<Math.abs(first.seconds(first.notes().getFirst().startSample())-.3),"Actual WAV attack placement improves");
                check(first.sampleCount()==rate*3L&&second.sampleCount()==first.sampleCount(),"Native trimmed range retained in both passes");
                check(second.equals(translate(path,OfflineTranscriber.Quality.ATTACK_REFINED,from,to,new ArrayList<>())),"Deterministic two-pass translation");
                check(second.notes().stream().map(OfflineTranscriber.Note::pitch).allMatch(p->first.notes().stream().anyMatch(n->n.pitch()==p)),"Refinement admits no new pitch classes");
                check(progress.getLast()==100,"Progress completes");for(int k=1;k<progress.size();k++)check(progress.get(k)>=progress.get(k-1),"Monotonic two-pass progress");
                check(Arrays.equals(original,Files.readAllBytes(path)),"Original WAV unchanged");
            }
        }finally{Files.deleteIfExists(path);}
        System.out.println("OfflineAttackRegression passed");
    }
}
