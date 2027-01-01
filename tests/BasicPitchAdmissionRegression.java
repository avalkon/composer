package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchAdmissionRegression {
    private static final int RATE=BasicPitchDecoder.RATE;
    private static final OfflineTranscriber.Settings BASS=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
    private static final OfflineTranscriber.Settings GUITAR=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
    private static BasicPitchDecoder.Event event(int start,int end,int pitch,double amp){return new BasicPitchDecoder.Event(start,end,pitch,amp);}
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void tone(float[] audio,int start,int end,int pitch,double gain){
        double f=440*Math.pow(2,(pitch-69)/12.0);
        for(int i=(int)BasicPitchDecoder.sample(start);i<Math.min(audio.length,BasicPitchDecoder.sample(end));i++)
            audio[i]+=(float)(gain*Math.sin(2*Math.PI*f*i/RATE));
    }
    private static List<BasicPitchDecoder.Event> run(List<BasicPitchDecoder.Event> events,float[] audio,OfflineTranscriber.Settings settings){
        int[] progress={0};
        var out=BasicPitchAdmission.select(events,audio,settings,.5,()->false,p->{check(p>=progress[0],"progress backwards");progress[0]=p;});
        check(progress[0]==100,"progress incomplete");return out;
    }
    public static void main(String[] args)throws Exception{
        var low=event(10,70,45,.43);var strong=event(80,145,45,.85);
        var harmonic=event(80,145,57,.53);var unsupported=event(150,200,50,.43);
        float[] audio=new float[RATE*3];tone(audio,10,70,45,.003);tone(audio,80,145,45,.15);tone(audio,80,145,57,.045);
        var input=List.of(low,strong,harmonic,unsupported);var before=audio.clone();
        check(run(input,audio,BASS).equals(List.of(low,strong)),"quiet rescue / overtone veto / unsupported rejection");
        check(Arrays.equals(before,audio),"source modified");
        check(run(input,audio,GUITAR).equals(List.of(low,strong,harmonic)),"polyphonic guitar baseline octave preserved");
        var late=event(100,145,57,.53);check(run(List.of(strong,late),audio,BASS).contains(late),"independent onset vetoed");
        var high=event(80,145,57,.65);check(run(List.of(strong,high),audio,BASS).contains(high),"strong neural candidate vetoed");
        var lowHarmonic=event(80,145,57,.43);check(!run(List.of(strong,lowHarmonic),audio,BASS).contains(lowHarmonic),"weak overtone recovered");
        var shortNote=event(80,87,57,.53);check(run(List.of(strong,shortNote),audio,BASS).contains(shortNote),"uncertain short note vetoed");
        var variable=audio.clone();tone(variable,120,145,57,.10);check(run(List.of(strong,harmonic),variable,BASS).contains(harmonic),"independently changing octave vetoed");
        check(run(input,audio,BASS).equals(run(input,audio,BASS)),"nondeterministic");
        check(BasicPitchAdmission.select(input,audio,BASS,0,()->false,p->{}).equals(input),"zero threshold not bypassed");
        try { BasicPitchAdmission.select(input,audio,BASS,.5,()->true,p->{});throw new AssertionError("cancel ignored"); } catch(CancellationException expected){}
        // BP6: persistent second and third partials, no fundamental.
        var root=event(10,100,45,.43);var octave=event(10,100,57,.8);
        float[] missing=new float[RATE*2];tone(missing,10,100,57,.06);tone(missing,10,100,64,.045);
        var voice=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.VOICE,true,0,.008);
        check(!run(List.of(root),missing,BASS).contains(root),"BP5 baseline unexpectedly recovered missing root");
        check(BasicPitchAdmission.select(List.of(root),missing,BASS,.5,true,()->false,p->{}).contains(root),"BP6 bass missing root");
        check(!BasicPitchAdmission.select(List.of(root),missing,GUITAR,.5,true,()->false,p->{}).contains(root),"Guitar missing root inferred");
        check(!BasicPitchAdmission.select(List.of(root),missing,voice,.5,true,()->false,p->{}).contains(root),"Voice requires extra partial");
        float[] vowel=missing.clone();tone(vowel,10,100,69,.035);
        check(BasicPitchAdmission.select(List.of(root),vowel,voice,.5,true,()->false,p->{}).contains(root),"Voice harmonic stack not recovered");
        float[] single=new float[RATE*2];tone(single,10,100,57,.06);
        check(!BasicPitchAdmission.select(List.of(root),single,BASS,.5,true,()->false,p->{}).contains(root),"Single octave recovered as root");
        check(!BasicPitchAdmission.select(List.of(root,octave),missing,BASS,.5,true,()->false,p->{}).contains(root),"Independent polyphonic upper candidate ignored");
        // Compare modes in the same JVM and verify admission happens before
        // timing refinement, without changing the source or candidate pitch.
        var modes=BasicPitchTranscriber.Mode.values();
        for(var mode:modes){
            var progress=new ArrayList<Integer>();
            var result=BasicPitchTranscriber.postprocess(List.of(root),missing,BASS,.5,mode,()->false,progress::add);
            check(result.notes().size()==(mode.spectral()?1:0),"Incorrect per-translation mode "+mode);
            check(progress.getLast()==100,"Mode progress incomplete");
            for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"Mode progress backwards");
            if(!result.notes().isEmpty())check(result.notes().getFirst().pitch()==root.pitch(),"Candidate pitch changed");
        }
        var old=BasicPitchTranscriber.postprocess(List.of(root),missing,BASS,.5,BasicPitchTranscriber.Mode.HYBRID,()->false,p->{});
        check(old.notes().isEmpty(),"BP6 selection leaked into BP4");
        // BP8 integration: a strong note and quiet gaps establish calibration,
        // allowing an extremely quiet but tonal existing neural candidate.
        var anchor=event(45,125,45,.8);var faint=event(165,225,60,.43);
        float[] clean=new float[RATE*3];tone(clean,45,125,45,.02);tone(clean,165,225,60,.0008);
        var bp7=BasicPitchTranscriber.postprocess(List.of(anchor,faint),clean,BASS,.5,BasicPitchTranscriber.Mode.BOUNDARIES,()->false,p->{});
        var progress8=new ArrayList<Integer>();
        var bp8=BasicPitchTranscriber.postprocess(List.of(anchor,faint),clean,BASS,.5,BasicPitchTranscriber.Mode.CALIBRATED,()->false,progress8::add);
        check(bp7.notes().stream().noneMatch(n->n.pitch()==60),"BP7 unexpectedly recovered faint candidate");
        check(bp8.notes().stream().anyMatch(n->n.pitch()==60),"BP8 did not use calibrated rescue floor");
        check(progress8.getLast()==100,"BP8 progress incomplete");
        for(int i=1;i<progress8.size();i++)check(progress8.get(i)>=progress8.get(i-1),"BP8 progress backwards");
        var fallback7=BasicPitchTranscriber.postprocess(List.of(root),missing,BASS,.5,BasicPitchTranscriber.Mode.BOUNDARIES,()->false,p->{});
        var fallback8=BasicPitchTranscriber.postprocess(List.of(root),missing,BASS,.5,BasicPitchTranscriber.Mode.CALIBRATED,()->false,p->{});
        check(fallback7.equals(fallback8),"Unreliable calibration changed BP7 fallback");
        System.out.println("BasicPitchAdmissionRegression passed");
    }
}
