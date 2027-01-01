package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;
import com.digero.maestro.guitar.OfflineTranscriber.*;
import com.digero.maestro.guitar.BasicPitchOnsetRefiner.Evidence;
import com.digero.maestro.guitar.BasicPitchTranscriber.Mode;
import static com.digero.maestro.guitar.BasicPitchDecoder.*;

public final class BasicPitchTrajectoryRegression {
    private static final Settings GUITAR=new Settings(Profile.GUITAR,true,0,.008);
    private static final int LENGTH=2*RATE;
    private static final double MIN=127.7;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Note note(int pitch,int a,int b){return new Note(pitch,88,sample(a),sample(b));}
    private static Result result(Note... notes){return new Result(RATE,LENGTH,List.of(notes));}
    private static List<Integer> pitches(Result r){return r.notes().stream().map(Note::pitch).toList();}
    private static final class Fixture {
        final float[][] frames=new float[150][PITCHES],onsets=new float[150][PITCHES];
        final byte[][] contours=new byte[150][264];
        final float[] audio=new float[LENGTH];
        void pitch(int p,int from,int to,float activation,float raw,double level){
            onsets[from][p-FIRST]=raw;
            for(int i=from;i<to;i++){
                frames[i][p-FIRST]=activation;
                contours[i][3*(p-FIRST)]=(byte)205;
            }
            double omega=2*Math.PI*BasicPitchOnsetRefiner.hz(p)/RATE;
            for(int i=(int)sample(from);i<sample(to);i++)audio[i]+=(float)(level*Math.sin(i*omega));
        }
        Evidence evidence(){return new Evidence(frames,onsets,()->false);}
        Result repeat(Result input,boolean restricted){
            return BasicPitchRepeatRefiner.refine(input,audio,GUITAR,evidence(),MIN,()->false,p->{},null,restricted);
        }
        Result context(Result input){
            return BasicPitchSlideRefiner.context(input,audio,GUITAR,evidence(),decode(frames,onsets,12,()->false),.5,MIN,()->false,p->{},null);
        }
        Result path(Result input){
            return BasicPitchSlideRefiner.trajectories(input,audio,GUITAR,evidence(),contours,()->false,p->{},null);
        }
        Result pipeline(Mode mode)throws Exception{
            var log=new ArrayList<Integer>();
            var decoded=decode(frames,onsets,MIN,()->false);
            var diag=new BasicPitchDiagnostics();var out=BasicPitchTranscriber.postprocess(decoded,audio,GUITAR,.5,mode,contours,frames,onsets,MIN,()->false,log::add,diag);
            check(log.getLast()==100,"incomplete "+mode);
            for(int i=1;i<log.size();i++)check(log.get(i)>=log.get(i-1),"progress reversed "+mode);
            return out;
        }
    }
    private static void repeats(){
        var f=new Fixture();
        f.pitch(57,10,35,.8f,.9f,.05);f.pitch(57,35,90,.8f,0,.16);
        var rapid=result(note(57,10,30),note(57,30,90));
        var moved=f.repeat(rapid,true);
        check(moved.notes().size()==2&&Math.abs(moved.notes().getLast().startSample()-sample(35))<RATE/100,"rapid repeat lost");
        var slow=result(note(57,10,38),note(57,38,90));
        check(!f.repeat(slow,false).equals(slow)&&f.repeat(slow,true).equals(slow),"slow boundary moved");
        var held=result(note(57,10,90));
        check(f.repeat(held,false).notes().size()==2&&f.repeat(held,true).equals(held),"ringing string split");
        var ambiguous=new Fixture();
        ambiguous.pitch(57,10,27,.8f,.9f,.04);ambiguous.pitch(57,27,30,.8f,0,.14);
        ambiguous.pitch(57,30,33,.8f,0,.04);ambiguous.pitch(57,33,90,.8f,0,.14);
        check(ambiguous.repeat(rapid,true).equals(rapid),"competing attacks moved a boundary");
    }
    private static void contextual()throws Exception{
        var f=new Fixture();
        f.pitch(60,10,40,.8f,.9f,.1);f.pitch(61,40,43,.43f,.83f,.1);f.pitch(62,43,80,.8f,.9f,.1);
        var base=result(note(60,10,40),note(62,43,80));
        var found=f.context(base);
        check(pitches(found).equals(List.of(60,61,62))&&found.notes().get(1).startSample()==sample(40)
                &&found.notes().get(1).endSample()==sample(43),"weak bridge "+found);
        check(f.context(found).equals(found),"duplicate transition");
        var isolated=result(note(60,10,40));
        check(f.context(isolated).equals(isolated),"one-sided weak pitch");
        var interference=result(note(49,5,100),note(60,10,40),note(62,43,80));
        check(f.context(interference).equals(interference),"harmonic veto missed");
        check(pitches(f.pipeline(Mode.RAPID_REPEATS)).equals(List.of(60,62)),"ACC7a changed weak pitch admission");
        check(pitches(f.pipeline(Mode.CONTEXT_TRANSITIONS)).equals(List.of(60,61,62)),"ACC7b integration");
        f.onsets[40][61-FIRST]=.55f;
        check(f.context(base).equals(base),"weak onset recovery");
        f.onsets[40][61-FIRST]=.83f;
        Arrays.fill(f.audio,0);
        check(f.context(base).equals(base),"no PCM");
        var hammer=new Fixture();
        hammer.pitch(57,10,40,.8f,.9f,.08);hammer.pitch(59,40,48,.68f,.88f,.11);hammer.pitch(57,48,85,.8f,.9f,.08);
        var overlap=result(note(57,10,48),note(57,48,85));
        check(pitches(hammer.context(overlap)).equals(List.of(57,59,57)),"neighbor overlap hid hammer-on");
    }
    private static void path(int dir)throws Exception{
        int start=64;
        var f=new Fixture();
        f.pitch(start,10,40,.85f,.9f,.12);
        f.pitch(start+dir,40,43,0,0,.1);f.pitch(start+2*dir,43,46,0,0,.1);
        f.pitch(start+3*dir,46,85,.85f,.9f,.12);
        var anchor=result(note(start,10,40),note(start+3*dir,46,85));
        var expected=List.of(start,start+dir,start+dir*2,start+dir*3);
        var contours=Arrays.stream(f.contours).map(byte[]::clone).toArray(byte[][]::new);
        var audio=f.audio.clone();
        var found=f.path(anchor);
        check(pitches(found).equals(expected),"trajectory "+found);
        check(found.notes().get(1).startSample()==sample(40)&&found.notes().get(2).endSample()==sample(46),"trajectory timing");
        check(f.path(found).equals(found),"duplicate trajectory");
        check(f.pipeline(Mode.CONTEXT_TRANSITIONS).notes().size()==2,"contour-only events decoded too early");
        var full=f.pipeline(Mode.PITCH_TRAJECTORIES);
        check(pitches(full).equals(expected),"ACC7c integration "+full);
        for(int i=1;i<full.notes().size();i++)check(full.notes().get(i-1).endSample()<=full.notes().get(i).startSample(),"overlapping slide steps");
        check(Arrays.deepEquals(contours,f.contours)&&Arrays.equals(audio,f.audio),"mutated cache");
        var mono=new Settings(Profile.GUITAR,false,0,.008);
        check(BasicPitchSlideRefiner.trajectories(anchor,f.audio,mono,f.evidence(),f.contours,()->false,p->{},null).equals(anchor),"mono changed");
        check(BasicPitchSlideRefiner.trajectories(anchor,f.audio,GUITAR,f.evidence(),null,()->false,p->{},null).equals(anchor),"missing contours");
        try{BasicPitchSlideRefiner.trajectories(anchor,f.audio,GUITAR,f.evidence(),f.contours,()->true,p->{},null);throw new AssertionError("cancellation ignored");}catch(CancellationException expectedCancellation){}
        f.contours[42][3*(start-FIRST)]=(byte)200;
        check(f.path(anchor).equals(anchor),"competing ridge");
        f.contours[42]=contours[42].clone();
        Arrays.fill(f.contours[41],(byte)0);
        check(f.path(anchor).equals(anchor),"missing ridge invented");
        f.contours[41]=contours[41].clone();
        Arrays.fill(f.audio,0);
        check(f.path(anchor).equals(anchor),"trajectory without PCM");
    }
    private static Result context(Fixture f,Result base,Mode mode){
        return BasicPitchSlideRefiner.context(base,f.audio,GUITAR,f.evidence(),decode(f.frames,f.onsets,12,()->false),.5,MIN,()->false,p->{},null,mode);
    }
    private static void ringingAndBends(){
        var f=new Fixture();
        f.pitch(60,10,40,.8f,.9f,.1);f.pitch(61,40,44,.44f,.85f,.1);f.pitch(62,44,80,.8f,.9f,.1);
        var base=result(note(50,5,100),note(60,10,40),note(62,44,80));
        double omega=4*Math.PI*BasicPitchOnsetRefiner.hz(50)/RATE;
        for(int i=0;i<LENGTH;i++)f.audio[i]+=(float)(.08*Math.sin(i*omega));
        check(f.context(base).equals(base),"legacy ringing guard changed");
        check(pitches(context(f,base,Mode.RINGING_STRINGS)).equals(List.of(50,60,61,62)),"residual step missing");
        for(int i=0;i<LENGTH;i++)f.audio[i]=(float)(.08*Math.sin(i*omega));
        check(context(f,base,Mode.RINGING_STRINGS).equals(base),"harmonic alone admitted");
        var bend=new Fixture();
        bend.pitch(60,10,40,.8f,.9f,.1);bend.pitch(61,40,47,.75f,.86f,.1);bend.pitch(60,47,80,.8f,.9f,.1);
        var pair=result(note(60,10,47),note(60,47,80));
        check(context(bend,pair,Mode.RINGING_STRINGS).notes().size()==3,"missing comparison excursion");
        check(context(bend,pair,Mode.BEND_GUARD).equals(pair),"unarticulated bend admitted");
        for(int i=(int)sample(40);i<sample(47);i++)bend.audio[i]*=2;
        check(context(bend,pair,Mode.BEND_GUARD).notes().size()==3,"articulated semitone suppressed");
    }
    private static void localSteps(){
        var f=new Fixture();
        f.pitch(60,10,40,.8f,.9f,.1);f.pitch(61,40,43,0,0,.1);f.pitch(62,43,46,0,0,.1);f.pitch(63,46,80,.8f,.9f,.1);
        Arrays.fill(f.contours[44],(byte)0);
        var base=result(note(60,10,40),note(63,46,80));
        check(f.path(base).equals(base),"ACC7 gap handling changed");
        var recovered=BasicPitchSlideRefiner.trajectories(base,f.audio,GUITAR,f.evidence(),f.contours,()->false,p->{},null,Mode.LOCAL_STEPS);
        check(pitches(recovered).equals(List.of(60,61,63)),"missing step interpolated or valid step lost "+recovered);
    }
    public static void main(String[] args)throws Exception{
        ringingAndBends();localSteps();repeats();contextual();path(1);path(-1);
        System.out.println("BasicPitchTrajectoryRegression passed");
    }
}
