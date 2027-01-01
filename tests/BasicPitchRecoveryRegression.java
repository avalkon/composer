package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;
import com.digero.maestro.guitar.OfflineTranscriber.*;
import com.digero.maestro.guitar.BasicPitchTranscriber.Mode;
import com.digero.maestro.guitar.BasicPitchOnsetRefiner.Evidence;
import static com.digero.maestro.guitar.BasicPitchDecoder.*;

/** Model-free post-inference fixtures. All edges are in source samples. */
public final class BasicPitchRecoveryRegression {
    private static final Settings GUITAR=new Settings(Profile.GUITAR,true,0,.008);
    private static final int LENGTH=2*RATE, PITCH=57, EDGE=50;
    private static final double MIN=127.7;
    private static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Note note(int pitch,int a,int b){return new Note(pitch,93,sample(a),sample(b));}
    private static Result result(Note... notes){return new Result(RATE,LENGTH,List.of(notes));}
    private static void tone(float[] audio,int pitch,int a,int b,double level){
        double omega=2*Math.PI*BasicPitchOnsetRefiner.hz(pitch)/RATE;
        for(int i=(int)sample(a);i<sample(b);i++)audio[i]+=(float)(level*Math.sin(i*omega));
    }
    private static float[] attack(double before,double after){
        float[] audio=new float[LENGTH];
        tone(audio,PITCH,10,EDGE,before);tone(audio,PITCH,EDGE,100,after);
        return audio;
    }
    private static float[][] copy(float[][] source){return Arrays.stream(source).map(float[]::clone).toArray(float[][]::new);}
    private static final class Fixture {
        final float[][] frames=new float[170][PITCHES],onsets=new float[170][PITCHES];
        void event(int pitch,int a,int b,float value){
            for(int i=a;i<b;i++)frames[i][pitch-FIRST]=value;
            onsets[a][pitch-FIRST]=.84f;
        }
        Evidence evidence(){return new Evidence(frames,onsets,()->false);}
    }
    private static void continuity(){
        var f=new Fixture();f.event(PITCH,10,100,.72f);f.onsets[EDGE][PITCH-FIRST]=.2f;
        var pair=result(note(PITCH,10,EDGE),note(PITCH,EDGE,100));
        var flat=attack(.1,.1);
        var d=new BasicPitchDiagnostics();
        require(BasicPitchOnsetRefiner.refine(pair,flat,GUITAR,f.evidence(),MIN,false,()->false,p->{},null).equals(pair),"ACC5c changed");
        var joined=BasicPitchOnsetRefiner.continuity(pair,flat,GUITAR,f.evidence(),()->false,p->{},d);
        require(joined.equals(result(note(PITCH,10,100)))&&d.counts().containsKey(new BasicPitchDiagnostics.Key("continuity_merge","merged")),"continuous note ignored");
        var harmonic=flat.clone();tone(harmonic,69,EDGE,100,.035);
        for(var audio:List.of(attack(.08,.17),harmonic,new float[LENGTH])){
            require(BasicPitchOnsetRefiner.continuity(pair,audio,GUITAR,f.evidence(),()->false,p->{},null).equals(pair),"waveform veto bypassed");
        }
        f.onsets[EDGE][PITCH-FIRST]=.24f;
        require(BasicPitchOnsetRefiner.continuity(pair,flat,GUITAR,f.evidence(),()->false,p->{},null).equals(pair),"moderate onset merged");
        f.onsets[EDGE][PITCH-FIRST]=0;f.frames[EDGE][PITCH-FIRST]=.3f;
        require(BasicPitchOnsetRefiner.continuity(pair,flat,GUITAR,f.evidence(),()->false,p->{},null).equals(pair),"activation gap ignored");
    }
    private static Result recover(Result base,float[] audio,Fixture f,double min,BasicPitchDiagnostics d){
        return BasicPitchTransitionRefiner.refine(base,audio,GUITAR,f.evidence(),.50,min,()->false,p->{},d);
    }
    private static void transitions()throws Exception{
        var f=new Fixture();f.event(57,10,40,.8f);f.event(58,40,43,.75f);f.event(59,43,46,.8f);
        f.event(73,110,113,.94f);
        float[] audio=new float[LENGTH];tone(audio,57,10,40,.1);tone(audio,58,40,43,.1);tone(audio,59,43,46,.1);tone(audio,73,110,113,.1);
        var frames=copy(f.frames);var onsets=copy(f.onsets);var pcm=audio.clone();
        var original=decode(f.frames,f.onsets,MIN,()->false);
        require(original.size()==1,"primary minimum changed");
        var base=result(note(57,10,40));
        var d=new BasicPitchDiagnostics();
        var out=recover(base,audio,f,MIN,d);
        require(out.notes().stream().map(Note::pitch).toList().equals(List.of(57,58,59)),"short steps or isolated candidate: "+out.notes());
        require(out.notes().get(1).startSample()==sample(40)&&out.notes().get(1).endSample()==sample(43),"transition timing altered");
        require(out.equals(recover(base,audio,f,MIN,null))&&out.equals(recover(out,audio,f,MIN,null)),"duplicate recovery or diagnostics changed output");
        require(recover(base,audio,f,15,null).equals(base),"short primary duration overridden");
        require(recover(base,new float[LENGTH],f,MIN,null).equals(base),"silent PCM admitted");
        var wrong=new float[LENGTH];tone(wrong,57,40,46,.1);
        require(recover(base,wrong,f,MIN,null).equals(base),"adjacent sustained pitch admitted as step");
        var blocked=result(note(46,5,90),note(57,10,40));
        require(recover(blocked,audio,f,MIN,null).equals(blocked),"lower harmonic interference ignored");
        var backwards=result(note(60,46,96));
        require(recover(backwards,audio,f,MIN,null).notes().size()==3,"backward recovery from retained note failed");
        for(var mode:List.of(Mode.NEURAL_SEGMENTATION,Mode.CONTINUITY_MERGES,Mode.SHORT_TRANSITIONS,Mode.REPEAT_TIMING)){
            var progress=new ArrayList<Integer>();
            var actual=BasicPitchTranscriber.postprocess(original,audio,GUITAR,.50,mode,new byte[170][264],f.frames,f.onsets,MIN,()->false,progress::add,null);
            require(progress.getLast()==100,"progress incomplete");
            for(int i=1;i<progress.size();i++)require(progress.get(i)>=progress.get(i-1),"progress decreased");
            require(actual.notes().size()==(mode.shortTransitions()?3:1),"mode wiring "+mode+" "+actual.notes());
        }
        require(Arrays.deepEquals(frames,f.frames)&&Arrays.deepEquals(onsets,f.onsets)&&Arrays.equals(pcm,audio),"cache or PCM mutated");
        for(var s:List.of(new Settings(Profile.GUITAR,false,0,.008),new Settings(Profile.BASS,true,0,.008),new Settings(Profile.VOICE,true,0,.008))){
            require(BasicPitchTransitionRefiner.refine(base,audio,s,f.evidence(),.50,MIN,()->false,p->{},null).equals(base),"profile bypass");
        }
        try{BasicPitchTransitionRefiner.refine(base,audio,GUITAR,f.evidence(),.5,MIN,()->true,p->{},null);throw new AssertionError("transition cancellation ignored");}catch(CancellationException expected){}
    }
    private static Result repeat(Result base,float[] audio,Fixture f,double min,BasicPitchDiagnostics d){
        return BasicPitchRepeatRefiner.refine(base,audio,GUITAR,f.evidence(),min,()->false,p->{},d);
    }
    private static void repeats(){
        var f=new Fixture();f.event(PITCH,10,100,.72f);
        var flat=attack(.1,.1);var audio=attack(.05,.15);
        var whole=result(note(PITCH,10,100));
        var trace=new BasicPitchDiagnostics();
        var split=repeat(whole,audio,f,MIN,trace);
        require(split.notes().size()==2&&Math.abs(split.notes().getLast().startSample()-sample(EDGE))<RATE/100,"missed weak-onset attack "+split);
        require(split.notes().getFirst().endSample()==split.notes().getLast().startSample()&&split.notes().getLast().endSample()==sample(100),"split bounds");
        for(int old:new int[]{EDGE-5,EDGE+5}){
            var pair=result(note(PITCH,10,old),new Note(PITCH,71,sample(old),sample(100)));
            var moved=repeat(pair,audio,f,MIN,trace);
            var notes=moved.notes();
            require(notes.size()==2&&Math.abs(notes.getLast().startSample()-sample(EDGE))<RATE/100,"repeat timing "+old+" "+notes);
            require(notes.getFirst().endSample()==notes.getLast().startSample()&&notes.getLast().velocity()==71,"shared boundary/velocity changed");
            require(repeat(pair,flat,f,MIN,null).equals(pair),"fixed shift on flat signal");
        }
        require(trace.counts().containsKey(new BasicPitchDiagnostics.Key("repeat_timing","moved_earlier"))
                &&trace.counts().containsKey(new BasicPitchDiagnostics.Key("repeat_timing","moved_later")),"timing diagnostics");
        require(repeat(whole,flat,f,MIN,null).equals(whole)&&repeat(whole,audio,f,600,null).equals(whole),"sustain or minimum not protected");
        var blocked=result(note(PITCH,10,100),note(45,30,80));
        require(repeat(blocked,audio,f,MIN,null).equals(blocked),"harmonic triggered repeat");
        require(repeat(whole,audio,new Fixture(),MIN,null).equals(whole),"no activation split");
        var ramp=flat.clone();for(int i=0;i<ramp.length;i++)ramp[i]*=.25f+2f*i/LENGTH;
        require(repeat(whole,ramp,f,MIN,null).equals(whole),"crescendo split");
        // A lower string with no silence at the attack and limited room
        // before the first repeat. The configured minimum still applies.
        var low=new Fixture();low.event(50,10,44,.74f);
        float[] lowAudio=new float[LENGTH];tone(lowAudio,50,10,23,.04);tone(lowAudio,50,23,44,.13);
        var shortHold=result(note(50,10,44));
        var recovered=repeat(shortHold,lowAudio,low,MIN,null);
        require(recovered.notes().size()==2&&Math.abs(recovered.notes().getLast().startSample()-sample(23))<RATE/100,"low repeat near minimum");
        require(repeat(shortHold,lowAudio,low,170,null).equals(shortHold),"split violated requested minimum");
        var separated=result(note(PITCH,10,44),note(PITCH,45,100));
        var adjusted=repeat(separated,audio,f,MIN,null);
        require(adjusted.notes().getFirst().equals(separated.notes().getFirst())&&adjusted.notes().getLast().startSample()>sample(45),"gap filled when moving later");
        var mono=new Settings(Profile.GUITAR,false,0,.008);
        require(BasicPitchRepeatRefiner.refine(whole,audio,mono,f.evidence(),MIN,()->false,p->{},null).equals(whole),"mono repeat changed");
        try{BasicPitchRepeatRefiner.refine(whole,audio,GUITAR,f.evidence(),MIN,()->true,p->{},null);throw new AssertionError("repeat cancellation ignored");}catch(CancellationException expected){}
    }
    public static void main(String[] args)throws Exception{
        continuity();transitions();repeats();
        System.out.println("BasicPitchRecoveryRegression passed");
    }
}
