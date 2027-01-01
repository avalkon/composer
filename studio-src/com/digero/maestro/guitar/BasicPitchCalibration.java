package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.BooleanSupplier;

/** BP8: recording-local waveform calibration, not a learned confidence score.
 * Estimate noise only outside padded neural candidates; use strong candidate
 * interiors for signal statistics. Sparse or poorly separated data fall back. */
final class BasicPitchCalibration {
    private static final int BLOCK=441, PAD=3, MIN_QUIET=6, MIN_ACTIVE=8;
    private BasicPitchCalibration(){}
    record Calibration(OfflineTranscriber.Settings settings,double rescueFloor,
            double noiseRms,double activeRms,double dynamicRatio,boolean reliable){}
    static Calibration estimate(float[] audio,List<BasicPitchDecoder.Event> events,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled){
        BasicPitchDecoder.check(cancelled);
        var fallback=new Calibration(settings,.001,0,0,0,false);
        int blocks=audio.length/BLOCK;
        if(blocks<MIN_QUIET+MIN_ACTIVE)return fallback;
        int[] occupied=new int[blocks+1],strong=new int[blocks+1];
        for(var e:events){
            BasicPitchDecoder.check(cancelled);
            long start=BasicPitchDecoder.sample(e.start()),end=Math.min(audio.length,BasicPitchDecoder.sample(e.end()));
            if(end<=start)continue;
            mark(occupied,blocks,start/BLOCK-PAD,Math.ceilDiv(end,BLOCK)+PAD);
            if(e.amplitude()>=.55&&(settings.profile()==OfflineTranscriber.Profile.GENERAL||
                    e.pitch()>=settings.profile().low&&e.pitch()<=settings.profile().high))
                mark(strong,blocks,Math.ceilDiv(start,BLOCK),end/BLOCK);
        }
        double[] quiet=new double[blocks],active=new double[blocks];int nq=0,na=0,cover=0,signal=0;
        for(int b=0;b<blocks;b++){
            if((b&127)==0)BasicPitchDecoder.check(cancelled);
            cover+=occupied[b];signal+=strong[b];
            if(cover!=0&&signal==0)continue;
            double sum=0,power=0;
            for(int i=b*BLOCK;i<(b+1)*BLOCK;i++){double x=audio[i];if(!Double.isFinite(x))return fallback;sum+=x;power+=x*x;}
            double mean=sum/BLOCK,rms=Math.sqrt(Math.max(0,power/BLOCK-mean*mean));
            if(cover==0)quiet[nq++]=rms;
            else if(signal>0)active[na++]=rms;
        }
        BasicPitchDecoder.check(cancelled);
        if(nq<MIN_QUIET||na<MIN_ACTIVE)return fallback;
        Arrays.sort(quiet,0,nq);Arrays.sort(active,0,na);
        double noise=quantile(quiet,nq,.75),level=quantile(active,na,.25),loud=quantile(active,na,.75);
        double dynamics=loud/Math.max(level,1e-9);
        if(level<Math.max(.0005,noise*3))return new Calibration(settings,.001,noise,level,dynamics,false);
        // RMS is not harmonic amplitude. Keep the user's DSP gate as the
        // anchor and avoid interpreting raw level as neural activation.
        double noiseFactor=settings.profile()==OfflineTranscriber.Profile.VOICE?3.5:3;
        double levelFactor=settings.profile()==OfflineTranscriber.Profile.VOICE?.06:.08;
        double target=Math.max(noise*noiseFactor,level*levelFactor);
        double gate=Math.clamp(target,settings.gate()*.5,Math.min(.999999,settings.gate()*2));
        double floor=Math.clamp(noise*1.5,.0005,.006);
        var calibrated=new OfflineTranscriber.Settings(settings.profile(),settings.polyphonic(),settings.channel(),gate);
        BasicPitchDecoder.check(cancelled);
        return new Calibration(calibrated,floor,noise,level,dynamics,true);
    }
    private static void mark(int[] diff,int blocks,long start,long end){
        int a=(int)Math.clamp(start,0,blocks),b=(int)Math.clamp(end,0,blocks);
        if(b>a){diff[a]++;diff[b]--;}
    }
    private static double quantile(double[] sorted,int n,double fraction){
        double index=(n-1)*fraction;int a=(int)index,b=Math.min(n-1,a+1);
        return sorted[a]+(sorted[b]-sorted[a])*(index-a);
    }
}
