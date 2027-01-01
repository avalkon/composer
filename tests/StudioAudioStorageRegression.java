package com.digero.maestro.noteedit;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Portable project copy, interrupted native WAV recovery and catalog archival. */
public final class StudioAudioStorageRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void le(DataOutputStream out,long v,int n)throws IOException{for(int i=0;i<n;i++)out.write((int)(v>>>(8*i))&255);}
    private static void raw(Path p,boolean floating,int bits,int frames,boolean partial)throws IOException{
        int stride=bits/8;
        try(var out=new DataOutputStream(Files.newOutputStream(p))){
            out.writeBytes("RIFF");le(out,0,4);out.writeBytes("WAVEfmt ");le(out,floating?18:16,4);
            le(out,floating?3:1,2);le(out,1,2);le(out,48000,4);le(out,48000*stride,4);le(out,stride,2);le(out,bits,2);
            if(floating){le(out,0,2);out.writeBytes("fact");le(out,4,4);le(out,0,4);}
            out.writeBytes("data");le(out,0,4);
            for(int i=0;i<frames;i++)le(out,floating?(bits==32?Float.floatToRawIntBits(.125f):Double.doubleToRawLongBits(.125)):i*12345L,stride);
            if(partial)out.writeByte(17);
        }
    }
    private static void clean(Path root)throws IOException{
        try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("composer-audio-storage-");
        try{
            Path catalog=Files.createDirectory(dir.resolve("catalog"));
            Path interrupted=catalog.resolve("interrupted.wav");raw(interrupted,false,32,48000,true);
            byte[] original=Files.readAllBytes(interrupted);
            var props=new Properties();props.setProperty("state","recording");props.setProperty("name","Bass");
            try(var out=Files.newOutputStream(catalog.resolve("interrupted.properties"))){props.store(out,"fixture");}
            var library=new StudioRawAudioTakes(catalog);
            var p=new StudioProject();p.title="Portable song";var track=p.addTrack("Bass",false);
            check(library.inventory(Set.of()).getFirst().state().equals("recording"),"Interrupted take discoverable");
            try(var locked=new RandomAccessFile(interrupted.toFile(),"rw");var held=locked.getChannel().lock()){
                try{StudioAudioRecovery.recover(interrupted,catalog.resolve("locked.wav"));throw new AssertionError("Active recording recovered");}
                catch(IOException expected){}
            }
            check(!Files.exists(catalog.resolve("locked.wav")),"No output on active recording rejection");
            var take=library.recover(interrupted,track.id,960,p.title,track.name);
            check(take.frames()==48000&&take.rate()==48000&&!take.complete()&&take.tick()==960,"Recovered whole frames with explicit cursor placement");
            check(Arrays.equals(original,Files.readAllBytes(interrupted)),"Interrupted original retained byte for byte");
            try(var in=AudioSystem.getAudioInputStream(take.path().toFile())){check(in.getFrameLength()==48000&&in.getFormat().getSampleSizeInBits()==32,"Repaired native integer WAV readable");}
            for(int bits:new int[]{32,64}){
                Path broken=dir.resolve("float"+bits+".wav"),fixed=dir.resolve("fixed"+bits+".wav");raw(broken,true,bits,21,true);
                var recovered=StudioAudioRecovery.recover(broken,fixed);check(recovered.frames()==21&&recovered.bits()==bits,"Floating point header repair");
                try(var in=AudioSystem.getAudioInputStream(fixed.toFile())){check(in.getFrameLength()==21&&in.getFormat().getSampleSizeInBits()==bits,"Recovered float WAV readable");}
            }
            Path empty=dir.resolve("empty.wav");raw(empty,false,32,0,false);
            try{StudioAudioRecovery.recover(empty,dir.resolve("empty-fixed.wav"));throw new AssertionError("Empty recovery accepted");}catch(IOException expected){}
            check(library.forTrack(track.id).size()==1,"Recovered catalog entry available on destination");
            library.archive(take.path(),true);
            check(library.forTrack(track.id).isEmpty()&&Files.isRegularFile(take.path()),"Archive hides catalog entry but retains original file");
            check(library.inventory(Set.of(take.path().toString())).stream().anyMatch(e->e.path().equals(take.path())&&e.archived()&&e.referenced()),"Archived referenced recording remains discoverable");
            library.archive(take.path(),false);
            check(library.forTrack(track.id).size()==1&&library.catalogTake(take.path(),1920).tick()==1920,"Restore and explicit add-at-cursor");
            var clip=new StudioAudioClip(UUID.randomUUID(),"Bass",take.path().toAbsolutePath().toString(),48000,48000,2400,24000,960,true);
            track.audioClips.add(clip);track.audioCollapsed=true;p.sourcePaths.add(clip.source());
            var other=p.addTrack("Alternate",false);var tail=new StudioAudioClip(UUID.randomUUID(),"Tail",clip.source(),48000,48000,24000,48000,1920,false);other.audioClips.add(tail);
            byte[] snapshot=StudioIO.bytes(p);
            Path portable=StudioPortableAudio.collect(snapshot,dir,p.title);
            check(Arrays.equals(snapshot,StudioIO.bytes(p)),"Collect never changes the open project");
            check(StudioInputLatencyRegression.magic(Files.readAllBytes(portable)).equals("COMPOSER/13"),"Portable format version");
            var encoded=StudioIO.decode(Files.readAllBytes(portable));
            check(StudioPortableAudio.relative(encoded.tracks.getFirst().audioClips.getFirst().source()),"Collected on-disk references relative");
            try(var files=Files.list(portable.getParent().resolve(StudioPortableAudio.FOLDER))){check(files.count()==1,"Shared source copied only once");}
            Path relocated=dir.resolve("moved-project");Files.move(portable.getParent(),relocated);portable=relocated.resolve(portable.getFileName());
            var reopened=StudioIO.open(portable);var a=reopened.tracks.getFirst().audioClips.getFirst();var b=reopened.tracks.get(1).audioClips.getFirst();
            check(Files.isSameFile(Path.of(a.source()),Path.of(b.source()))&&Files.isRegularFile(a.path())&&a.path().startsWith(relocated.toRealPath()),"Moved folder resolves both references");
            check(a.id().equals(clip.id())&&a.from()==clip.from()&&a.to()==clip.to()&&a.start()==clip.start()&&a.muted()&&reopened.tracks.getFirst().audioCollapsed,"Arrangement edits preserved");
            check(Files.mismatch(a.path(),take.path())==-1,"Copied audio byte identical");
            var loaded=StudioProjectStore.open(portable);
            var saved=StudioProjectStore.save(StudioProjectStore.Snapshot.capture(loaded.project()),portable,loaded.stamp(),1);
            check(StudioPortableAudio.relative(StudioIO.decode(Files.readAllBytes(portable)).tracks.getFirst().audioClips.getFirst().source()),"Normal save retains portable path");
            Path backupAudio=Path.of(StudioIO.open(saved.backup()).tracks.getFirst().audioClips.getFirst().source());
            check(backupAudio.startsWith(relocated.toRealPath())&&Files.isSameFile(backupAudio,Path.of(a.source())),"Backup resolves relative path against project directory");
            Path elsewhere=dir.resolve("elsewhere.cmpsr");StudioIO.save(reopened,elsewhere);
            check(StudioIO.open(elsewhere).tracks.getFirst().audioClips.getFirst().source().equals(a.source()),"Save As outside collection retains absolute source path");
            var recovery=new StudioRecovery(dir.resolve("recovery"));
            try{recovery.save(reopened);check(StudioIO.open(recovery.path()).tracks.getFirst().audioClips.getFirst().source().equals(a.source()),"Recovery snapshot retains absolute source path");}finally{recovery.clear();}
            var invalid=new StudioProject();invalid.addTrack("Invalid",false).audioClips.add(new StudioAudioClip(UUID.randomUUID(),"Invalid","ComposerAudio/../escape.wav",48000,48000,0,48000,0,false));
            try{StudioPortableAudio.resolve(invalid,portable);throw new AssertionError("Traversal accepted");}catch(IOException expected){}
        }finally{clean(dir);}
        System.out.println("StudioAudioStorageRegression passed");
    }
}
