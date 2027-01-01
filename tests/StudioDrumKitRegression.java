package com.digero.maestro.noteedit;

import java.util.*;
import java.util.prefs.Preferences;
import javax.sound.midi.ShortMessage;

public final class StudioDrumKitRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var kit=new StudioDrumKits.Kit(Map.of(new StudioDrumKits.Hit(16,36),56,new StudioDrumKits.Hit(9,38),56,
            new StudioDrumKits.Hit(0,36),-1,new StudioDrumKits.Hit(9,42),46));
        check(kit.destination(9,36)==56&&kit.destination(0,36)==-1&&kit.destination(8,38)==-1,"Exact/wildcard and ignore");
        check(kit.equals(StudioDrumKits.Kit.decode(kit.encode())),"Round trip");
        try{new StudioDrumKits.Kit(Map.of(new StudioDrumKits.Hit(9,36),127));throw new AssertionError("Unplayable accepted");}catch(IllegalArgumentException expected){}
        var root=Preferences.userRoot().node("composer-tests/live-kit-"+UUID.randomUUID());
        try{
            var prefs=new StudioDrumKits(root);prefs.set("stable-pad",kit);prefs.save("Folk",kit);
            var restored=new StudioDrumKits(root);
            check(restored.get("stable-pad").equals(kit)&&restored.load("Folk").equals(kit),"Device and preset persistence");
            check(restored.get("other")==null,"Separate pads");
            restored.forget("stable-pad");check(restored.get("stable-pad")==null&&restored.load("Folk").equals(kit),"Forget pad retains preset");
        }finally{root.removeNode();root.flush();}
        var source=new StudioMusicalRouting.Source("physical",3,"stable-pad");
        var state=new StudioMusicalRouting.InputState();var p=StudioProject.blank();var track=p.addTrack("Drum",true);
        var range=new StudioRecording.Range(0,3840);var take=p.addClip(track,"Pad",0,3840);
        var recording=new StudioRecording(p,track,take,range,StudioRecording.Mode.OVERDUB,0);
        int[] pitches={36,38,38,36};int[] velocities={90,74,0,0};long[] times={100,200,300,400};
        for(int i=0;i<4;i++){
            var m=new ShortMessage(ShortMessage.NOTE_ON,9,pitches[i],velocities[i]);
            var e=kit.map(state.accept(source,m).getFirst());
            check(e.pitch()==56&&e.physicalPitch()==pitches[i]&&e.velocity()==velocities[i],"Mapped pitch and physical hit");
            check(state.monitor(source,track.id,e)==(i==0||i==3),"Shared monitor release counts");
            recording.accept(source,e,times[i],0);
        }
        recording.finish(600);
        check(take.notes.size()==2&&take.notes.stream().anyMatch(n->n.pitch()==56&&n.start()==100&&n.end()==400&&n.velocity()==90)
            &&take.notes.stream().anyMatch(n->n.pitch()==56&&n.start()==200&&n.end()==316&&n.velocity()==74),"Reverse release pairs correctly; short drum gate extended");
        p.validate();
        var melodic=p.tracks.getFirst();var pass=new StudioRecordingPass(p,List.of(melodic,track),range,true,StudioRecording.Mode.OVERDUB,0,Map.of(),Map.of(),Set.of("stable-pad"));
        check(pass.destinations(source,9).size()==1&&pass.destinations(source,9).getFirst().track==track,"Pad routes only to Basic Drum");
        var keys=new StudioMusicalRouting.Source("keys",4,"keys");
        check(pass.destinations(keys,0).size()==2,"Ordinary MIDI unaffected");pass.abort();
        shortHits();
        System.out.println("StudioDrumKitRegression passed");
    }
    private static void instant(StudioRecording recording,int pitch,long tick){
        recording.accept(new StudioRecording.Edge(9,pitch,91,true),tick);
        recording.accept(new StudioRecording.Edge(9,pitch,0,false),tick);
    }
    private static void shortHits(){
        var p=StudioProject.blank();
        var melodic=p.tracks.getFirst();
        var drums=p.addTrack("LOTRO drum",false);
        drums.lotro=com.digero.common.abc.LotroInstrument.BASIC_DRUM.name();
        p.tempo(1000,60);
        var tempo=new StudioTempoMap(p);
        var range=StudioRecording.captureRange(0,null);
        var take=p.addClip(drums,"Hits",0,3840);
        var rec=new StudioRecording(p,drums,take,range,StudioRecording.Mode.OVERDUB,0);
        instant(rec,56,960); // length crosses tempo change
        instant(rec,57,960); // simultaneous chord
        instant(rec,56,1100);
        rec.finish(1101); // synthetic final gate may ring past normal Stop
        check(take.notes.size()==3&&take.notes.stream().allMatch(n->n.velocity()==91),"All drum hits and dynamics retained");
        check(take.notes.getFirst().start()==960&&take.notes.getFirst().end()==1038,"Round up across tempo change");
        for(var n:take.notes)
            check(tempo.microsAt(n.end())-tempo.microsAt(n.start())>=60_000,"Written drum gate at least 60ms");
        check(take.notes.getLast().start()==1100&&take.notes.getLast().end()>1101,"Final hit not cut to zero");
        check(StudioDiagnostics.timing(drums.name,take.notes,p.bar(),tempo::microsAt,drums.id).isEmpty(),"No false timing warning");

        var tight=p.addClip(drums,"Rapid / punch",1920,2120);
        var punch=new StudioRecording.Range(1920,2120);
        var roll=new StudioRecording(p,drums,tight,punch,StudioRecording.Mode.OVERDUB,0);
        instant(roll,56,2000);instant(roll,56,2020);instant(roll,57,2100);
        roll.finish(punch.end());
        check(tight.notes.getFirst().end()==2020,"Do not overlap next same-pitch hit");
        check(tight.notes.getLast().end()==2120,"Respect hard punch end");
        var issues=StudioDiagnostics.timing(drums.name,tight.notes,p.bar(),tempo::microsAt,drums.id);
        check(issues.stream().anyMatch(i->i.kind()==StudioDiagnostics.Kind.RAPID_ATTACK)
            &&issues.stream().anyMatch(i->i.kind()==StudioDiagnostics.Kind.SHORT_NOTE),"Incompatible rapid attacks and bounded gates still warn");

        var keys=p.addClip(melodic,"Keys",0,3840);
        var keyRec=new StudioRecording(p,melodic,keys,range,StudioRecording.Mode.OVERDUB,0);
        instant(keyRec,56,960);keyRec.finish(1200);
        check(keys.notes.getFirst().end()==961,"Ordinary short melodic notes unchanged");

        var old=p.addClip(drums,"Old pads",3840,4600);
        var chosen=EditableNote.create(56,77,p.channel(drums),3900,3901);
        var other=EditableNote.create(57,65,p.channel(drums),4000,4001);
        old.notes.addAll(List.of(chosen,other));
        check(StudioNoteTools.extendShortDrumHits(drums,old,Set.of(chosen.id()),tempo,old.end)==1,"Repair selected old hit");
        var repaired=old.notes.getFirst();
        check(repaired.id().equals(chosen.id())&&repaired.start()==chosen.start()&&repaired.velocity()==77&&old.notes.getLast().equals(other),"Repair preserves identity, onset, velocity and unselected notes");
        check(StudioNoteTools.extendShortDrumHits(melodic,keys,Set.of(),tempo,keys.end)==0,"Repair skips melodic tracks");
        p.validate();
    }
}
