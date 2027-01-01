package com.digero.maestro.noteedit;

import java.nio.file.*;
import java.util.*;
import java.util.prefs.Preferences;

/** Catalog recovery and preference identity without a physical audio device. */
public final class StudioRawAudioTakesRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void fixture(Path dir,String id,String tracks,String state,long frames,long created,boolean file)throws Exception{
        var p=new Properties();
        p.setProperty("name",id);p.setProperty("tracks",tracks);p.setProperty("state",state);
        p.setProperty("startTick","1920");p.setProperty("rate","48000");p.setProperty("frames",Long.toString(frames));p.setProperty("createdMillis",Long.toString(created));
        if(state.equals("incomplete"))p.setProperty("failure","Interrupted");
        try(var out=Files.newOutputStream(dir.resolve(id+".properties"))){p.store(out,"test fixture");}
        if(file)Files.createFile(dir.resolve(id+".wav"));
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("composer-raw-catalog-");
        var prefs=Preferences.userRoot().node("composer-raw-test-"+UUID.randomUUID());
        try{
            var config=new StudioAudioInstruments(prefs);String source="@live-bass";
            check(!config.recordAudio(source),"Existing instruments default to live MIDI");
            config.recordAudio(source,true);
            check(new StudioAudioInstruments(prefs).recordAudio(source),"Raw capture mode persists");
            check(!config.recordAudio("@live-guitar"),"Independent source settings");
            check(config.rawLatency(source)==0,"Default raw correction is zero");
            config.rawLatency(source,125);
            check(new StudioAudioInstruments(prefs).rawLatency(source)==125&&config.rawLatency("@live-guitar")==0,"Raw correction persists independently per source");
            config.rawLatency(source,-40);
            check(new StudioAudioInstruments(prefs).rawLatency(source)==-40,"Signed correction persists");
            try{config.rawLatency(source,501);throw new AssertionError("Out of range raw correction accepted");}catch(IllegalArgumentException expected){}
            config.forget(source);check(!new StudioAudioInstruments(prefs).recordAudio(source)&&new StudioAudioInstruments(prefs).rawLatency(source)==0,"Forgotten source loses capture mode and raw calibration");
            UUID first=UUID.randomUUID(),second=UUID.randomUUID();
            fixture(dir,"old",first+","+second,"ready",48000,100,true);
            String named=StudioRawAudioTakes.fileStem("My/Song","Bass: 1","Electric bass",200,UUID.fromString("12345678-1234-1234-1234-123456789abc"));
            check(named.startsWith("My_Song - Bass_ 1 - Electric bass - ")&&named.endsWith("- 12345678"),"Readable portable recording name");
            check(!named.contains("/")&&!named.contains(":"),"No reserved path punctuation");
            String longName=StudioRawAudioTakes.fileStem("楽".repeat(100),"楽".repeat(100),"楽".repeat(100),200,UUID.randomUUID());
            check((longName+".properties").getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=255,"Portable filename byte limit");
            fixture(dir,named,first.toString(),"incomplete",24000,200,true);
            Path sidecar=dir.resolve(named+".properties");var trimmed=new Properties();
            try(var in=Files.newInputStream(sidecar)){trimmed.load(in);}
            trimmed.setProperty("from","4800");trimmed.setProperty("to","19200");
            try(var out=Files.newOutputStream(sidecar)){trimmed.store(out,"trimmed capture");}
            fixture(dir,"pending",first.toString(),"recording",48000,300,true);
            fixture(dir,"missing",first.toString(),"ready",48000,400,false);
            fixture(dir,"empty",first.toString(),"ready",0,500,true);
            var reopened=new StudioRawAudioTakes(dir);var takes=reopened.forTrack(first);
            check(takes.size()==2&&takes.getFirst().complete()&&!takes.getLast().complete(),"Ready and recoverable partial takes, chronological order");
            check(takes.getFirst().tick()==1920&&takes.getFirst().frames()==48000&&takes.getFirst().from()==0&&takes.getFirst().to()==48000,"Legacy whole-source catalog range retained");
            check(takes.getLast().from()==4800&&takes.getLast().to()==19200&&takes.getLast().frames()==24000,"Synchronized source slice restored without losing original frames");
            check(takes.getLast().failure().equals("Interrupted")&&takes.getLast().path().getFileName().toString().equals(named+".wav"),"Incomplete reason and named sidecar lookup persisted");
            check(reopened.forTrack(second).size()==1,"One recorded source can feed multiple armed destinations");
            check(reopened.forTrack(UUID.randomUUID()).isEmpty(),"No unrelated project tracks");
        }finally{
            prefs.removeNode();
            try(var files=Files.list(dir)){for(var file:files.toList())Files.deleteIfExists(file);}
            Files.deleteIfExists(dir);
        }
        System.out.println("StudioRawAudioTakesRegression passed");
    }
}
