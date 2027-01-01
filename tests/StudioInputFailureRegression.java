package com.digero.maestro.noteedit;

import java.util.*;
import javax.sound.midi.ShortMessage;

public final class StudioInputFailureRegression {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        var lost=new StudioMusicalRouting.Source("guitar",1,StudioMusicalRouting.GUITAR);
        var stale=new StudioMusicalRouting.Source("guitar",0,StudioMusicalRouting.GUITAR);
        var keys=new StudioMusicalRouting.Source("keys",2,"keys");
        var state=new StudioMusicalRouting.InputState();
        var track=UUID.randomUUID();var solo=UUID.randomUUID();
        var a=new ShortMessage(ShortMessage.NOTE_ON,0,60,80);
        var b=new ShortMessage(ShortMessage.NOTE_ON,0,65,80);
        state.accept(lost,a);state.accept(keys,a);state.accept(lost,b);
        check(state.monitor(lost,track,new StudioRecording.Edge(0,60,80,true)),"First monitor");
        check(!state.monitor(keys,track,new StudioRecording.Edge(0,60,80,true)),"Shared monitor");
        check(state.monitor(lost,solo,new StudioRecording.Edge(0,65,80,true)),"Exclusive monitor");
        state.accept(lost,new ShortMessage(ShortMessage.CONTROL_CHANGE,0,64,127));
        state.accept(keys,new ShortMessage(ShortMessage.CONTROL_CHANGE,0,64,127));
        check(state.releaseSource(stale).isEmpty(),"Stale generation must not release voices");
        check(state.releaseSource(lost).equals(List.of(new StudioMusicalRouting.MonitorRelease(solo,65))),"Only exclusive note releases");
        check(state.releaseSource(lost).isEmpty(),"Duplicate failure is harmless");
        var off=new ShortMessage(ShortMessage.NOTE_OFF,0,60,0);
        check(state.accept(keys,off).isEmpty(),"Healthy pedal retained");
        var released=state.accept(keys,new ShortMessage(ShortMessage.CONTROL_CHANGE,0,64,0)).getFirst();
        check(state.monitor(keys,track,released),"Healthy note releases normally");

        var p=StudioProject.blank();var shared=p.tracks.getFirst();var exclusive=p.addTrack("Guitar only",false);
        exclusive.musicalInput=new StudioMusicalRouting.Filter(StudioMusicalRouting.GUITAR,0);
        var range=new StudioRecording.Range(0,3840);
        var pass=new StudioRecordingPass(p,List.of(shared,exclusive),range,true,StudioRecording.Mode.OVERDUB,0,
            StudioMusicalRouting.snapshot(p),Map.of(StudioMusicalRouting.GUITAR,50));
        var on=new StudioRecording.Edge(0,60,80,true);var end=new StudioRecording.Edge(0,60,0,false);
        for(var take:pass.destinations(lost,0))take.accept(lost,on,960,0);
        for(var take:pass.destinations(keys,0))take.accept(keys,on,1100,0);
        check(pass.releaseSource(stale,1200)==0,"Stale generation recording isolation");
        check(pass.releaseSource(lost,1440)==2,"Finalize failed source across takes");
        check(pass.releaseSource(lost,1500)==0,"No duplicate releases");
        check(pass.canContinueAfterFailure(lost,List.of(keys)),"Healthy route continues overdub");
        check(!pass.canContinueAfterFailure(lost,List.of()),"No remaining input stops take");
        for(var take:pass.destinations(keys,0))take.accept(keys,end,1920,0);
        pass.finish(2400);
        StudioInputLatencyRegression.placement(pass.takes.getFirst(),60,864,1440);
        StudioInputLatencyRegression.placement(pass.takes.getFirst(),60,1100,1920);
        StudioInputLatencyRegression.placement(pass.takes.get(1),60,864,1440);
        check(pass.takes.getFirst().take.notes.size()==2&&pass.takes.get(1).take.notes.size()==1,"All releases independent");
        p.validate();
        var replace=new StudioRecordingPass(p,List.of(shared,exclusive),range,true,StudioRecording.Mode.REPLACE,0,StudioMusicalRouting.snapshot(p));
        check(!replace.canContinueAfterFailure(lost,List.of(keys)),"Replace stops if exclusive destination lost");
        check(replace.canContinueAfterFailure(keys,List.of(lost)),"Replace continues with all destinations still reachable");
        replace.abort();

        var inbox=new StudioMidiInbox<String>(4);
        inbox.offer("note-on");inbox.offer("note-off");inbox.offer("failure");inbox.offer("healthy");
        check(inbox.take().events().equals(List.of("note-on","note-off","failure","healthy")),"Failure marker ordered behind prior note edges");
        var device=new StudioMusicalRoutingRegression.Device("Keys");
        var port=new StudioMidiPorts.Port("keys","Keys",device.info);
        try(var ports=new StudioMidiPorts(x->device)){
            ports.connect(port,null,true,e->{});
            check(ports.closedMusicalInputs().isEmpty(),"Healthy endpoint");
            device.close();
            check(ports.closedMusicalInputs().size()==1,"Closed endpoint detected");
        }
        System.out.println("StudioInputFailureRegression passed");
    }
}
