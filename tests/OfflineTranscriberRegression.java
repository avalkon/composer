package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

public final class OfflineTranscriberRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void tone(byte[] data,int rate,double from,double to,int pitch,int ch,double amp){
        for(int i=(int)(rate*from);i<(int)(rate*to);i++){
            double p=2*Math.PI*440*Math.pow(2,(pitch-69)/12.0)*i/rate;
            int k=i*4+ch*2;int old=(short)((data[k]&255)|(data[k+1]<<8));
            int v=old+(int)(32767*amp*(Math.sin(p)+.6*Math.sin(2*p)+.3*Math.sin(3*p)));
            data[k]=(byte)v;data[k+1]=(byte)(v>>8);
        }
    }
    private static void wav(Path path,byte[] b,int rate)throws Exception{
        try(var in=new AudioInputStream(new ByteArrayInputStream(b),new AudioFormat(rate,16,2,true,false),b.length/4L)){
            AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());
        }
    }
    private static OfflineTranscriber.Result run(Path path,int channel,boolean poly,OfflineTranscriber.Profile profile)throws Exception{
        return OfflineTranscriber.translate(path,new OfflineTranscriber.Settings(profile,poly,channel,.008),()->false,p->{});
    }
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempFile("composer-offline-regression-",".wav");
        try{
            for(int rate:new int[]{44100,48000}){
                byte[] pcm=new byte[rate*4*3];tone(pcm,rate,.3,1.25,28,0,.08);tone(pcm,rate,.7,1.6,33,0,.07);tone(pcm,rate,1.9,2.5,64,0,.06);tone(pcm,rate,.15,2.8,69,1,.08);wav(path,pcm,rate);
                byte[] original=Files.readAllBytes(path);
                var left=run(path,0,true,OfflineTranscriber.Profile.BASS);var notes=left.notes();
                check(left.sampleRate()==rate/2&&left.sampleCount()==rate*3L/2,"Sample rate and duration");
                check(notes.stream().map(OfflineTranscriber.Note::pitch).toList().equals(List.of(28,33,64)),"Independent pitches without harmonic extras: "+notes);
                double[] starts={.3,.7,1.9};double[] ends={1.25,1.6,2.5};
                for(int i=0;i<notes.size();i++){var n=notes.get(i);check(Math.abs(left.seconds(n.startSample())-starts[i])<.04,"Centred attack placement "+n);check(Math.abs(left.seconds(n.endSample())-ends[i])<.05,"Independent release "+n);}
                check(notes.get(1).startSample()<notes.get(0).endSample(),"Overlapping bass notes retained");
                var right=run(path,1,false,OfflineTranscriber.Profile.GENERAL);
                check(right.notes().size()==1&&right.notes().getFirst().pitch()==69,"Channel isolation / monophonic path");
                check(run(path,0,true,OfflineTranscriber.Profile.BASS).equals(left),"Deterministic retranscription");
                check(Arrays.equals(original,Files.readAllBytes(path)),"Source audio unchanged");
                try{run(path,2,true,OfflineTranscriber.Profile.GENERAL);throw new AssertionError("Unavailable channel accepted");}catch(IllegalArgumentException expected){}
                try{OfflineTranscriber.translate(path,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,0,.008),()->true,p->{});throw new AssertionError("Cancellation ignored");}catch(CancellationException expected){}
                wav(path,new byte[rate*4/2],rate);check(run(path,0,true,OfflineTranscriber.Profile.GENERAL).notes().isEmpty(),"Silence rejected");
                wav(path,new byte[0],rate);check(run(path,0,true,OfflineTranscriber.Profile.GENERAL).notes().isEmpty(),"Empty source rejected safely");
            }
        }finally{Files.deleteIfExists(path);}
        System.out.println("OfflineTranscriberRegression passed");
    }
}
