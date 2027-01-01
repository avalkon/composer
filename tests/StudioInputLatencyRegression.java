package com.digero.maestro.noteedit;

import java.io.*;
import java.util.*;
import java.util.prefs.Preferences;

public final class StudioInputLatencyRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static String magic(byte[] data)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(data))){return in.readUTF();}
    }
    static void note(StudioRecording rec,StudioMusicalRouting.Source source,int pitch,long start,long end,long age){
        rec.accept(source,new StudioRecording.Edge(0,pitch,80,true),start,age);
        rec.accept(source,new StudioRecording.Edge(0,pitch,0,false),end,age);
    }
    static void placement(StudioRecording rec,int pitch,long start,long end){
        check(rec.take.notes.stream().anyMatch(n->n.pitch()==pitch&&n.start()==start&&n.end()==end),
            "Placement for "+pitch+": expected "+start+".."+end+" got "+rec.take.notes);
    }
    public static void main(String[] args)throws Exception{
        var p=StudioProject.blank();var t=p.tracks.getFirst();var layer=p.addTrack("Layer",false);
        var legacy=StudioIO.bytes(p);
        check(magic(legacy).equals("COMPOSER/8"),"Default routes retain v8 compatibility");
        check(StudioIO.decode(legacy).tracks.stream().allMatch(x->x.musicalInput.equals(StudioMusicalRouting.Filter.ANY)),"Old projects default Any/Omni");
        t.musicalInput=new StudioMusicalRouting.Filter(StudioMusicalRouting.GUITAR,0);t.armed=true;
        layer.musicalInput=new StudioMusicalRouting.Filter("missing-hardware",9);layer.armed=true;
        var routed=StudioIO.bytes(p);
        check(magic(routed).equals("COMPOSER/9"),"Explicit routes use v9");
        var restored=StudioIO.decode(routed);
        check(restored.tracks.getFirst().musicalInput.equals(t.musicalInput)&&restored.tracks.getFirst().armed,"Guitar filter round trip");
        check(restored.tracks.get(1).musicalInput.equals(layer.musicalInput)&&restored.tracks.get(1).armed,"Unavailable hardware filter preserved");
        check(Arrays.equals(routed,StudioIO.bytes(restored)),"Deterministic routed round trip");
        check(StudioIO.decode(legacy).tracks.getFirst().musicalInput.equals(StudioMusicalRouting.Filter.ANY),"Undo snapshot defaults");
        check(StudioIO.decode(routed).tracks.getFirst().musicalInput.equals(t.musicalInput),"Redo snapshot restores route");
        var copy=restored.duplicateTrack(restored.tracks.getFirst());
        check(copy.musicalInput.equals(t.musicalInput)&&!copy.armed,"Duplicated track copies filter but is not armed");
        try{new StudioMusicalRouting.Filter("bad",16);throw new AssertionError("Invalid channel accepted");}catch(IllegalArgumentException expected){}
        try{new StudioMusicalRouting.Filter("bad\nsource",0);throw new AssertionError("Invalid source accepted");}catch(IllegalArgumentException expected){}

        var root=Preferences.userRoot().node("composer-tests/input-latency-"+UUID.randomUUID());
        try{
            var prefs=new StudioInputLatency(root);
            prefs.set(StudioMusicalRouting.GUITAR,10);prefs.set("keys",0);prefs.set("drums",-20);
            var reload=new StudioInputLatency(root);
            check(reload.override("keys")==0&&reload.override("unconfigured")==null,"Explicit zero distinct from inherit");
            var offsets=reload.snapshot(List.of(StudioMusicalRouting.GUITAR,"keys","drums","unconfigured"));
            check(offsets.size()==3&&offsets.get("drums")==-20,"Offsets snapshot");
            try{prefs.set("keys",501);throw new AssertionError("Invalid offset accepted");}catch(IllegalArgumentException expected){}
            reload.set("keys",null);check(prefs.override("keys")==null,"Clear override");
            reload.set(StudioMusicalRouting.GUITAR,200);check(offsets.get(StudioMusicalRouting.GUITAR)==10,"Active snapshot immutable");

            var q=StudioProject.blank();var dest=q.tracks.getFirst();var second=q.addTrack("Second",false);
            var pass=new StudioRecordingPass(q,List.of(dest,second),new StudioRecording.Range(0,7680),true,StudioRecording.Mode.OVERDUB,130,Map.of(),offsets);
            var guitar=new StudioMusicalRouting.Source("guitar-ephemeral-a",1,StudioMusicalRouting.GUITAR);
            var keys=new StudioMusicalRouting.Source("keys",2,"keys");
            var drums=new StudioMusicalRouting.Source("drums",3,"drums");
            var unknown=new StudioMusicalRouting.Source("unknown",4,"unknown");
            for(var rec:pass.takes){
                note(rec,guitar,50,960,1440,50_000_000L);
                note(rec,keys,60,960,1440,0);
                note(rec,drums,36,960,1440,0);
                note(rec,unknown,64,960,1440,0);
                placement(rec,50,845,1325);placement(rec,60,960,1440);
                placement(rec,36,998,1478);placement(rec,64,710,1190);
                check(rec.compensated(new StudioMusicalRouting.Source("guitar-ephemeral-b",5,StudioMusicalRouting.GUITAR),960,50_000_000L)==845,"Stable guitar alias across generations");
            }
            pass.finish(2000);q.validate();

            var tempo=StudioProject.blank();tempo.tempo(1920,60);
            var track=tempo.tracks.getFirst();var take=tempo.addClip(track,"Tempo crossing",0,3840);
            var rec=new StudioRecording(tempo,track,take,new StudioRecording.Range(0,3840),StudioRecording.Mode.OVERDUB,0,Map.of("keys",100));
            check(rec.compensated(keys,2000,0)==1888,"Compensation crosses tempo boundary in seconds");
            var bounded=tempo.addClip(track,"Punch",960,3840);
            var punch=new StudioRecording(tempo,track,bounded,new StudioRecording.Range(960,3840),StudioRecording.Mode.OVERDUB,0,Map.of("keys",100));
            note(punch,keys,65,1000,1400,0);
            punch.finish(1500);check(!track.clips.contains(bounded),"Compensated onset before punch rejected");
        }finally{root.removeNode();root.flush();}
        System.out.println("StudioInputLatencyRegression passed");
    }
}
