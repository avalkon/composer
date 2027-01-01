package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Recovery tests use known generated fundamentals, not MIDI timing guesses. */
public final class OfflineFundamentalRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void wav(Path path,int rate,int pitch,double... partials)throws Exception{
        byte[] bytes=new byte[rate*2];double hz=440*Math.pow(2,(pitch-69)/12.0);
        for(int i=0;i<rate;i++){
            double t=i/(double)rate,x=0;
            if(t>=.2&&t<.75){
                double env=Math.min(1,Math.min((t-.2)/.012,(.75-t)/.018));
                for(int h=1;h<=partials.length;h++)x+=env*partials[h-1]*Math.sin(2*Math.PI*hz*h*t+.21*h);
            }
            int v=(int)Math.round(x*32767);bytes[2*i]=(byte)v;bytes[2*i+1]=(byte)(v>>8);
        }
        try(var in=new AudioInputStream(new ByteArrayInputStream(bytes),new AudioFormat(rate,16,1,true,false),rate)){
            AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());
        }
    }
    private static OfflineTranscriber.Result run(Path path,OfflineTranscriber.Quality quality,boolean poly)throws Exception{
        return OfflineTranscriber.translate(path,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,poly,0,.008),0,Long.MAX_VALUE,quality,()->false,p->{});
    }
    private static void one(OfflineTranscriber.Result result,int pitch){
        check(result.notes().size()==1&&result.notes().getFirst().pitch()==pitch,"Expected pitch "+pitch+": "+result.notes());
        check(Math.abs(result.seconds(result.notes().getFirst().startSample())-.2)<.035,"Physical attack remains near original onset");
    }
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempFile("composer-fundamental-",".wav");
        try{
            var old=OfflineTranscriber.Quality.PITCH_REFINED;
            var next=OfflineTranscriber.Quality.FUNDAMENTAL_REFINED;
            for(int rate:new int[]{22050,24000,48000}){
                for(int pitch:new int[]{28,35,40}){
                    for(double fundamental:new double[]{0,.002}){
                        wav(path,rate,pitch,fundamental,.14,.10,.04);
                        byte[] original=Files.readAllBytes(path);
                        check(run(path,old,true).notes().stream().noneMatch(n->n.pitch()==pitch),"Old detector misses weak/absent fundamental fixture");
                        var recovered=run(path,next,true);one(recovered,pitch);
                        check(recovered.sampleCount()==Math.min(rate,24000),"Native rate conversion preserves duration");
                        check(Arrays.equals(original,Files.readAllBytes(path)),"Source remains unchanged");
                    }
                    wav(path,rate,pitch,0,.14,0,.10);
                    one(run(path,next,true),pitch+12); // even-only spectrum does not support lower octave
                    wav(path,rate,pitch,0,0,.18,0);
                    one(run(path,next,true),pitch+19); // single upper tone is not a missing root
                    wav(path,rate,pitch,.10,.05,.04);
                    check(run(path,next,true).equals(run(path,old,true)),"Conventional fundamental unchanged");
                }
            }
            wav(path,48000,28,0,.14,.10,.04);
            one(run(path,next,false),28);
            var settings=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
            var progress=new ArrayList<Integer>();
            var trimmed=OfflineTranscriber.translate(path,settings,4800,43200,next,()->false,progress::add);
            check(trimmed.sampleCount()==19200&&trimmed.notes().size()==1&&trimmed.notes().getFirst().pitch()==28,"Trimmed source recovery");
            check(Math.abs(trimmed.seconds(trimmed.notes().getFirst().startSample())-.1)<.035,"Trim-relative attack coordinate");
            for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"Progress monotonic");
            check(progress.getLast()==100,"Completed progress");
            try{OfflineTranscriber.translate(path,settings,0,Long.MAX_VALUE,next,()->true,p->{});throw new AssertionError("Cancellation ignored");}catch(CancellationException expected){}
        }finally{Files.deleteIfExists(path);}
        System.out.println("OfflineFundamentalRegression passed");
    }
}
