package com.digero.maestro.noteedit;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Source management preserves all arrangement data and never modifies PCM. */
public final class StudioAudioSourcesRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void wav(Path path,int rate,int channels,int frames)throws Exception{
        byte[] pcm=new byte[frames*channels*2];
        for(int i=0;i<pcm.length;i++)pcm[i]=(byte)(i%127);
        try(var in=new AudioInputStream(new ByteArrayInputStream(pcm),new AudioFormat(rate,16,channels,true,false),frames)){
            AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());
        }
    }
    private static void rejects(StudioAudioSources.Source source,Path path)throws Exception{
        try{StudioAudioSources.verify(source,path);throw new AssertionError("Invalid replacement accepted: "+path);}
        catch(IOException|UnsupportedAudioFileException expected){}
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("composer-audio-sources-");
        try{
            Path old=dir.resolve("original.wav"),moved=dir.resolve("relocated.wav"),wrongRate=dir.resolve("rate.wav"),wrongLength=dir.resolve("length.wav"),stereo=dir.resolve("stereo.wav"),truncated=dir.resolve("truncated.wav");
            wav(old,48000,1,48000);byte[] bytes=Files.readAllBytes(old);Files.move(old,moved);
            wav(wrongRate,44100,1,48000);wav(wrongLength,48000,1,47999);wav(stereo,48000,2,48000);
            Files.write(truncated,Arrays.copyOf(bytes,bytes.length-64));
            var p=new StudioProject();var t=p.addTrack("Bass",false);var u=p.addTrack("Alternate",false);
            var a=new StudioAudioClip(UUID.randomUUID(),"First",old.toString(),48000,48000,2400,24000,960,false);
            var b=new StudioAudioClip(UUID.randomUUID(),"Tail",old.toString(),48000,48000,24000,48000,1920,true);
            t.audioClips.add(a);u.audioClips.add(b);p.sourcePaths.add(old.toString());
            var source=StudioAudioSources.list(p).getFirst();
            check(source.clips()==2&&source.tracks().equals(List.of("Bass","Alternate"))&&source.consistent(),"One source across tracks and fragments");
            check(StudioAudioSources.status(source).startsWith("Missing"),"Missing source detected");
            rejects(source,wrongRate);rejects(source,wrongLength);rejects(source,stereo);rejects(source,truncated);rejects(source,old);
            check(t.audioClips.equals(List.of(a))&&u.audioClips.equals(List.of(b)),"Rejected candidates never edit project");
            var verified=StudioAudioSources.verify(source,moved);
            check(StudioAudioSources.relink(p,verified)==2,"Every matching reference relinked");
            var aa=t.audioClips.getFirst();var bb=u.audioClips.getFirst();
            check(aa.equals(new StudioAudioClip(a.id(),a.name(),moved.toRealPath().toString(),a.rate(),a.frames(),a.from(),a.to(),a.start(),a.muted())),"All first clip fields preserved");
            check(bb.equals(new StudioAudioClip(b.id(),b.name(),moved.toRealPath().toString(),b.rate(),b.frames(),b.from(),b.to(),b.start(),b.muted())),"All alternate clip fields preserved");
            check(StudioAudioSources.list(p).size()==1&&StudioAudioSources.status(StudioAudioSources.list(p).getFirst()).startsWith("Present"),"New source available");
            check(Arrays.equals(bytes,Files.readAllBytes(moved)),"Original PCM bytes unchanged");
            var reopened=StudioIO.decode(StudioIO.bytes(p));
            check(reopened.tracks.getFirst().audioClips.equals(List.of(aa))&&reopened.tracks.get(1).audioClips.equals(List.of(bb)),"Relink persists in existing project format");
            check(p.sourcePaths.contains(old.toString())&&p.sourcePaths.contains(moved.toRealPath().toString()),"Both source paths protected");
            p.sourcePaths.clear();
            var snapshot=StudioProjectStore.Snapshot.capture(p);
            check(snapshot.sources.contains(moved.toRealPath().toString()),"Save snapshot protects live audio reference independently of provenance list");
            var stale=StudioAudioSources.verify(StudioAudioSources.list(p).getFirst(),moved);
            Files.write(moved,new byte[]{0},StandardOpenOption.APPEND);
            try{StudioAudioSources.relink(p,stale);throw new AssertionError("Changed candidate accepted");}catch(IOException expected){}
            check(t.audioClips.equals(List.of(aa)),"Stale verification leaves clips intact");
            t.audioClips.add(new StudioAudioClip(UUID.randomUUID(),"Conflicting",aa.source(),44100,48000,0,48000,0,false));
            var inconsistent=StudioAudioSources.list(p).getFirst();
            check(!inconsistent.consistent(),"Conflicting metadata detected");
            rejects(inconsistent,moved);
        }finally{
            try(var files=Files.list(dir)){for(var file:files.toList())Files.deleteIfExists(file);}
            Files.deleteIfExists(dir);
        }
        System.out.println("StudioAudioSourcesRegression passed");
    }
}
