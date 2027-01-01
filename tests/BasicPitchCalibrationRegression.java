package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchCalibrationRegression {
    private static final int RATE=22050;
    private static final OfflineTranscriber.Settings BASS=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,2,.008);
    private static final List<BasicPitchDecoder.Event> EVENTS=List.of(new BasicPitchDecoder.Event(45,125,45,.8));
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static float[] recording(double noise,double gain){
        float[] x=new float[RATE*3];var random=new Random(42);
        for(int i=0;i<x.length;i++)x[i]=(float)((random.nextDouble()*2-1)*noise);
        var e=EVENTS.getFirst();
        for(int i=(int)BasicPitchDecoder.sample(e.start());i<BasicPitchDecoder.sample(e.end());i++)x[i]+=(float)(gain*Math.sin(2*Math.PI*110*i/RATE));
        return x;
    }
    private static BasicPitchCalibration.Calibration run(float[] x,List<BasicPitchDecoder.Event> events){
        var before=x.clone();var result=BasicPitchCalibration.estimate(x,events,BASS,()->false);
        check(Arrays.equals(x,before),"source modified");
        check(result.equals(BasicPitchCalibration.estimate(x,events,BASS,()->false)),"nondeterministic");
        check(result.settings().profile()==BASS.profile()&&result.settings().polyphonic()==BASS.polyphonic()&&result.settings().channel()==BASS.channel(),"routing changed");
        return result;
    }
    public static void main(String[] args){
        var clean=run(recording(.0001,.02),EVENTS);
        check(clean.reliable()&&clean.settings().gate()==.004&&clean.rescueFloor()==.0005,"quiet clean calibration: "+clean);
        var noisy=run(recording(.012,.12),EVENTS);
        check(noisy.reliable()&&noisy.settings().gate()==.016&&noisy.rescueFloor()==.006,"noisy calibration: "+noisy);
        check(noisy.noiseRms()>clean.noiseRms()&&noisy.activeRms()>clean.activeRms(),"statistics not responsive");
        check(!run(recording(.05,.02),EVENTS).reliable(),"poor SNR calibrated");
        check(!run(new float[RATE*3],EVENTS).reliable(),"silence calibrated");
        check(!run(new float[441],EVENTS).reliable(),"short clip calibrated");
        check(!run(recording(.0001,.02),List.of()).reliable(),"no evidence calibrated");
        var covered=List.of(new BasicPitchDecoder.Event(0,260,45,.8));
        check(!run(recording(.0001,.02),covered).reliable(),"no candidate-free noise estimate");
        var weak=List.of(new BasicPitchDecoder.Event(45,125,45,.43));
        check(!run(recording(.0001,.02),weak).reliable(),"weak candidate used as strong signal");
        // A quiet candidate must not be included in the background estimate.
        float[] extra=recording(.0001,.02);var quiet=new BasicPitchDecoder.Event(165,225,48,.43);
        for(int i=(int)BasicPitchDecoder.sample(quiet.start());i<BasicPitchDecoder.sample(quiet.end());i++)extra[i]+=(float)(.06*Math.sin(2*Math.PI*130.81*i/RATE));
        var protectedNoise=run(extra,List.of(EVENTS.getFirst(),quiet));
        check(protectedNoise.reliable()&&protectedNoise.noiseRms()<.0001,"quiet candidate polluted noise estimate");
        try{BasicPitchCalibration.estimate(extra,EVENTS,BASS,()->true);throw new AssertionError("cancellation ignored");}catch(CancellationException expected){}
        System.out.println("BasicPitchCalibrationRegression passed");
    }
}
