package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Deterministic tests for Java front/back ends; actual ONNX inference is
 * separately opt-in with -Dcomposer.basicPitch.model=/path/to/nmp.onnx. */
public final class BasicPitchRegression {
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static void wav(Path path,int rate)throws Exception{
        byte[] bytes=new byte[rate*4];
        for(int i=0;i<rate;i++){
            double seconds=i/(double)rate;int a=(int)Math.round(32767*.22*Math.sin(2*Math.PI*110*seconds)),b=(int)Math.round(32767*.5*Math.sin(2*Math.PI*220*seconds));
            bytes[4*i]=(byte)a;bytes[4*i+1]=(byte)(a>>8);bytes[4*i+2]=(byte)b;bytes[4*i+3]=(byte)(b>>8);
        }
        try(var in=new AudioInputStream(new ByteArrayInputStream(bytes),new AudioFormat(rate,16,2,true,false),rate)){
            AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());
        }
    }
    public static void main(String[] args)throws Exception{
        float[][] frames=new float[110][88],onsets=new float[110][88];
        for(int t=10;t<35;t++)frames[t][19]=.8f;
        for(int t=36;t<60;t++)frames[t][19]=.9f;
        onsets[10][19]=.9f;onsets[36][19]=.95f;
        for(int t=15;t<50;t++)frames[t][31]=.4f;
        onsets[15][31]=.7f;
        for(int t=75;t<100;t++)frames[t][24]=.8f; // residual energy
        var events=BasicPitchDecoder.decode(frames,onsets,127.7,()->false);
        check(events.stream().filter(e->e.pitch()==40).count()==2,"Repeated same-pitch notes separated: "+events);
        check(events.stream().anyMatch(e->e.pitch()==52),"Overlapping note retained");
        check(events.stream().anyMatch(e->e.pitch()==45),"Residual note recovered");
        var settings=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,0,.008);
        var filtered=BasicPitchDecoder.result(events,30000,settings,.5);
        check(filtered.notes().size()==3&&filtered.notes().stream().noneMatch(n->n.pitch()==52),"Amplitude filtering preserves strong events");
        check(BasicPitchDecoder.decode(new float[4][88],new float[4][88],127.7,()->false).isEmpty(),"Silent posterior");
        check(BasicPitchDecoder.decode(frames,onsets,127.7,.5f,.3f,()->false).equals(events),"Explicit default thresholds");
        check(BasicPitchDecoder.decode(frames,onsets,127.7,1f,1f,()->false).isEmpty(),"Thresholds not applied");
        check(BasicPitchDecoder.sample(172)>BasicPitchDecoder.sample(171)&&BasicPitchDecoder.sample(344)>BasicPitchDecoder.sample(343),"Window correction monotonic");
        check(BasicPitchDecoder.sample(0)==0,"Frame zero alignment");
        try{BasicPitchDecoder.decode(frames,onsets,127.7,()->true);throw new AssertionError("Decoder did not cancel");}catch(CancellationException expected){}
        var mono=BasicPitchDecoder.result(List.of(new BasicPitchDecoder.Event(1,20,40,.9),new BasicPitchDecoder.Event(10,30,52,.8),new BasicPitchDecoder.Event(25,40,45,.8)),30000,
            new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,false,0,.008),0);
        check(mono.notes().size()==2,"Monophonic option removes overlaps");
        float[] input=new float[50000];input[0]=.5f;input[36164]=.8f;
        var first=BasicPitchTranscriber.window(input,-3840);
        check(first[3839]==0&&first[3840]==.5f,"Initial left padding");
        var second=BasicPitchTranscriber.window(input,36164-3840);
        check(second[3840]==.8f&&second[second.length-1]==0,"Overlapping next window and final right padding");
        Path source=Files.createTempFile("composer-basic-pitch-",".wav");
        try{
            for(int rate:new int[]{22050,44100,48000,96000}){
                wav(source,rate);
                byte[] original=Files.readAllBytes(source);
                var data=BasicPitchTranscriber.readAudio(source,1,rate/4,3*rate/4,()->false,p->{});
                check(data.length==11025,"Trim duration at "+rate);
                double error=0;
                for(int i=100;i<data.length-100;i++){
                    double expected=.5*Math.sin(2*Math.PI*220*((rate/4)/(double)rate+i/22050.0));
                    error+=Math.pow(data[i]-expected,2);
                }
                check(Math.sqrt(error/(data.length-200))<.008,"Selected-channel resample accuracy at "+rate);
                check(Arrays.equals(original,Files.readAllBytes(source)),"Source unchanged");
            }
            try{BasicPitchTranscriber.modelBytes(source);throw new AssertionError("Wrong model accepted");}catch(IOException expected){}
            check(BasicPitchTranscriber.modelBytes(null).length==230444,"Bundled model digest/size");
            // Normal Maven regression exercises the actual bundled CPU runtime.
            wav(source,48000);
            var general=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,1,.008);
            try(var comparison=new BasicPitchTranscriber.Comparison()){
                var firstPass=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,BasicPitchTranscriber.Mode.NEURAL,()->false,p->{});
                check(!comparison.reusedInference()&&firstPass.notes().stream().anyMatch(n->n.pitch()==57),"Initial bundled inference");
                var repeat=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,BasicPitchTranscriber.Mode.NEURAL,()->false,p->{});
                check(comparison.reusedInference()&&repeat.equals(firstPass),"Identical cached result");
                var hybrid=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,BasicPitchTranscriber.Mode.HYBRID,()->false,p->{});
                check(comparison.reusedInference()&&!hybrid.notes().isEmpty(),"Hybrid reused neural analysis");
                var slides=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,BasicPitchTranscriber.Mode.CONTOURS,()->false,p->{});
                check(!comparison.reusedInference()&&slides.notes().stream().anyMatch(n->n.pitch()==57),"Contour upgrade");
                for(var mode:List.of(BasicPitchTranscriber.Mode.CONTINUITY_MERGES,BasicPitchTranscriber.Mode.SHORT_TRANSITIONS,BasicPitchTranscriber.Mode.REPEAT_TIMING,
                        BasicPitchTranscriber.Mode.RAPID_REPEATS,BasicPitchTranscriber.Mode.CONTEXT_TRANSITIONS,BasicPitchTranscriber.Mode.PITCH_TRAJECTORIES)){
                    var pass=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,mode,()->false,p->{});
                    check(comparison.reusedInference()&&pass.notes().stream().anyMatch(n->n.pitch()==57),"Cached recovery inference "+mode);
                }
                var back=comparison.translate(source,general,0,Long.MAX_VALUE,null,0,127.7,BasicPitchTranscriber.Mode.NEURAL,()->false,p->{});
                check(comparison.reusedInference()&&back.equals(firstPass),"Contour cache serves earlier modes");
                var trimmed=comparison.translate(source,general,0,24000,null,0,127.7,BasicPitchTranscriber.Mode.NEURAL,()->false,p->{});
                check(!comparison.reusedInference()&&trimmed.sampleCount()==11025,"Trim invalidates cache");
                comparison.clear();
                comparison.translate(source,general,0,24000,null,0,127.7,BasicPitchTranscriber.Mode.NEURAL,()->false,p->{});
                check(!comparison.reusedInference(),"Explicit cache clear");
            }
            String model=System.getProperty("composer.basicPitch.model");
            if(model!=null&&!model.isBlank()){
                wav(source,48000);
                var r=BasicPitchTranscriber.translate(source,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,1,.008),0,Long.MAX_VALUE,Path.of(model),0,127.7,()->false,p->{});
                check(r.sampleRate()==22050&&r.sampleCount()==22050&&r.notes().stream().anyMatch(n->n.pitch()==57),"Actual model detects A3 from selected channel: "+r.notes());
                var contourResult=BasicPitchTranscriber.translate(source,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,1,.008),0,Long.MAX_VALUE,Path.of(model),0,127.7,BasicPitchTranscriber.Mode.CONTOURS,()->false,p->{});
                check(contourResult.sampleRate()==22050&&contourResult.sampleCount()==22050&&contourResult.notes().stream().anyMatch(n->n.pitch()==57),"Actual contour output smoke: "+contourResult.notes());
                System.out.println("Basic Pitch native inference and contour smoke passed");
            }else System.out.println("Bundled Basic Pitch and cache regression passed (no external model)");
        }finally{Files.deleteIfExists(source);}
        System.out.println("BasicPitchRegression passed");
    }
}
