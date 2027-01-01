package com.digero.maestro.noteedit;

import javax.sound.midi.*;
import java.util.concurrent.*;

/** Unrestricted takes grow beyond the former 16-bar or backing-track limit.
 * Verify the private playback clock and future metronome events without audio hardware. */
public final class StudioOpenRecordingRegression {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        var p=StudioProject.blank();var t=p.tracks.getFirst();long previousEnd=p.songEnd();
        var range=StudioRecording.captureRange(0,null);
        check(range.end()==StudioProject.MAX_TICK,"Unrestricted recording uses only project safety limit");
        var take=p.addClip(t,"Test take",range.start(),StudioRecording.initialTakeEnd(p,range,false));
        check(take.end<previousEnd,"No huge placeholder clip");
        var rec=new StudioRecording(p,t,take,range,StudioRecording.Mode.OVERDUB,130);
        long later=p.bar()*32;
        check(rec.growTake(later)&&take.end>later,"Grow beyond former limit");
        rec.accept(new StudioRecording.Edge(0,50,80,true),later);
        rec.accept(new StudioRecording.Edge(0,50,0,false),later+480);
        rec.finish(later+960);
        check(take.notes.size()==1&&take.notes.getFirst().start()>previousEnd&&take.end<StudioProject.MAX_TICK,"Late note retained and clip trimmed");
        p.validate();
        var timedTake=p.addClip(t,"Timed",0,3840);
        var timed=new StudioRecording(p,t,timedTake,new StudioRecording.Range(0,3840),StudioRecording.Mode.OVERDUB,10);
        timed.accept(new StudioRecording.Edge(0,53,80,true),960,50_000_000);
        timed.accept(new StudioRecording.Edge(0,53,0,false),1440,50_000_000);
        timed.finish(1920);
        var timedNote=timedTake.notes.getFirst();
        check(timedNote.start()==845&&timedNote.end()==1325,"DSP age and residual latency applied once; duration retained: "+timedNote);
        var before=p.addClip(t,"Before take",960,3840);
        var bounded=new StudioRecording(p,t,before,new StudioRecording.Range(960,3840),StudioRecording.Mode.OVERDUB,0);
        bounded.accept(new StudioRecording.Edge(0,54,80,true),1000,50_000_000);
        bounded.accept(new StudioRecording.Edge(0,54,0,false),1440,0);
        bounded.finish(1920);
        check(!t.clips.contains(before),"Estimated onset before take not recorded");
        var punch=new StudioRecording.Range(0,3840);
        var fixed=p.addClip(t,"Punch",0,punch.end());
        var pr=new StudioRecording(p,t,fixed,punch,StudioRecording.Mode.OVERDUB,130);
        pr.accept(new StudioRecording.Edge(0,52,80,true),punch.end());
        pr.accept(new StudioRecording.Edge(0,52,0,false),punch.end());
        pr.finish(punch.end());
        check(!t.clips.contains(fixed),"Frozen end tick must not generate collapsed notes despite latency compensation");

        var q=StudioProject.blank();q.tracks.getFirst().clips.getFirst().end=240;
        var sequence=StudioIO.playbackSequence(q,false,false,0,0);
        StudioIO.extendRecordingClock(sequence,StudioProject.MAX_TICK);
        check(sequence.getTickLength()==StudioProject.MAX_TICK&&q.songEnd()==240,"Private clock extends without changing project");
        var clicks=new CountDownLatch(2);
        StudioIO.addMetronome(q,sequence,0,480);
        try(var player=MidiSystem.getSequencer(false)){
            player.open();player.setSequence(sequence);
            player.addMetaEventListener(m->{if(m.getType()==0x7f&&StudioMetronome.isEvent(m.getData()))clicks.countDown();});
            player.start();long timeout=System.nanoTime()+2_000_000_000L;
            while(player.getTickPosition()<360&&System.nanoTime()<timeout)Thread.sleep(5);
            check(player.isRunning()&&player.getTickPosition()>240,"Clock continues beyond backing sequence");
            StudioIO.addMetronome(q,sequence,960,1440);
            check(clicks.await(2,TimeUnit.SECONDS),"Future metronome event dispatched without restarting sequencer");
            player.stop();
        }
        System.out.println("StudioOpenRecordingRegression passed");
    }
}
