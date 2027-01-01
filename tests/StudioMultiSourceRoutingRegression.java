package com.digero.maestro.noteedit;

import java.util.*;

public final class StudioMultiSourceRoutingRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var guitar=new StudioMusicalRouting.Source("guitar-session",1,StudioMusicalRouting.GUITAR);
        var keys=new StudioMusicalRouting.Source("keys",2,"keys");
        var drums=new StudioMusicalRouting.Source("drums",3,"drums");
        var g=new StudioMusicalRouting.Filter(StudioMusicalRouting.GUITAR,0);
        var k=new StudioMusicalRouting.Filter("keys",2);
        var overlap=new StudioMusicalRouting.Filter("keys",-1);
        var single=StudioMusicalRouting.combine(List.of(g,g));
        check(single.equals(g),"Duplicate rules normalize to single filter");
        try{StudioMusicalRouting.combine(List.of());throw new AssertionError("Empty rule accepted");}catch(IllegalArgumentException expected){}
        var rule=StudioMusicalRouting.combine(List.of(g,k,overlap,k));
        check(rule.filters().size()==3&&rule.matches(guitar,0)&&rule.matches(keys,2)&&rule.matches(keys,15),"Union and Omni");
        check(!rule.matches(guitar,1)&&!rule.matches(drums,9),"Unlisted devices and channels excluded");
        var p=StudioProject.blank();var t=p.tracks.getFirst();var layer=p.addTrack("Layer",false);
        t.musicalInput=g;byte[] v9=StudioIO.bytes(p);
        check(StudioInputLatencyRegression.magic(v9).equals("COMPOSER/9"),"Single filters preserve v9");
        t.musicalInput=rule;t.armed=true;layer.musicalInput=g;layer.armed=true;
        byte[] v10=StudioIO.bytes(p);
        check(StudioInputLatencyRegression.magic(v10).equals("COMPOSER/10"),"Multiple filters use v10");
        var decoded=StudioIO.decode(v10);
        check(decoded.tracks.getFirst().musicalInput.equals(rule)&&decoded.tracks.getFirst().armed,"Multi-source round trip");
        check(decoded.tracks.get(1).musicalInput.equals(g),"Single-filter track in v10");
        check(Arrays.equals(v10,StudioIO.bytes(decoded)),"Deterministic serialization");
        check(StudioIO.decode(v9).tracks.getFirst().musicalInput.equals(g),"Older format still readable");
        check(decoded.duplicateTrack(decoded.tracks.getFirst()).musicalInput.equals(rule),"Duplicate preserves selection");
        var pass=new StudioRecordingPass(p,List.of(t,layer),new StudioRecording.Range(0,3840),true,StudioRecording.Mode.OVERDUB,0,
            StudioMusicalRouting.snapshot(p),Map.of(StudioMusicalRouting.GUITAR,10,"keys",0));
        t.musicalInput=StudioMusicalRouting.Filter.ANY; // pass must retain original filter set
        check(pass.destinations(guitar,0).size()==2,"Guitar fans out");
        check(pass.destinations(keys,2).size()==1,"Overlapping filters do not duplicate a take");
        check(pass.destinations(drums,9).isEmpty(),"Snapshot excludes unlisted input");
        for(var take:pass.destinations(guitar,0))StudioInputLatencyRegression.note(take,guitar,50,960,1440,0);
        for(var take:pass.destinations(keys,2))StudioInputLatencyRegression.note(take,keys,60,960,1440,0);
        pass.finish(1920);
        check(pass.takes.getFirst().take.notes.size()==2&&pass.takes.get(1).take.notes.size()==1,"Exactly one note per destination");
        StudioInputLatencyRegression.placement(pass.takes.getFirst(),50,941,1421);
        StudioInputLatencyRegression.placement(pass.takes.getFirst(),60,960,1440);
        p.validate();
        // A mixed Replace pass must not delete written MIDI on a raw destination.
        var rawNote=p.addClip(t,"Preserved MIDI",0,3840);rawNote.notes.add(EditableNote.create(48,80,p.channel(t),960,1440));
        var oldMidi=p.addClip(layer,"Replaced MIDI",0,3840);oldMidi.notes.add(EditableNote.create(48,80,p.channel(layer),960,1440));
        var replace=new StudioRecordingPass(p,List.of(t,layer),new StudioRecording.Range(0,1920),true,StudioRecording.Mode.REPLACE,0,
            StudioMusicalRouting.snapshot(p),Map.of(),Set.of(),Set.of(t.id));
        check(replace.takes.getFirst().mode==StudioRecording.Mode.OVERDUB&&replace.takes.getLast().mode==StudioRecording.Mode.REPLACE,"Raw destinations preserve MIDI independently of normal Replace");
        replace.finish(1920);
        check(rawNote.notes.size()==1&&oldMidi.notes.isEmpty(),"Raw recording cannot erase previously translated MIDI");
        p.validate();
        System.out.println("StudioMultiSourceRoutingRegression passed");
    }
}
