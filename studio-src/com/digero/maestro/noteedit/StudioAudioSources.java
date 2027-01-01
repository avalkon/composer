package com.digero.maestro.noteedit;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Manage references to original recordings, not the audio files themselves. */
final class StudioAudioSources {
    record Source(String path,int rate,long frames,int clips,List<String> tracks,boolean consistent){
        Source{tracks=List.copyOf(tracks);}
        @Override public String toString(){
            return Path.of(path).getFileName()+" — "+clips+" clip(s) — "+String.join(", ",tracks);
        }
    }
    record Verified(String source,Path path,int rate,long frames,BasicFileAttributes stamp){}
    private StudioAudioSources(){}
    static List<Source> list(StudioProject p){
        var grouped=new LinkedHashMap<String,List<StudioAudioClip>>();
        var tracks=new LinkedHashMap<String,Set<String>>();
        for(var t:p.tracks)for(var c:t.audioClips){
            grouped.computeIfAbsent(c.source(),s->new ArrayList<>()).add(c);
            tracks.computeIfAbsent(c.source(),s->new LinkedHashSet<>()).add(t.name);
        }
        var sources=new ArrayList<Source>();
        for(var e:grouped.entrySet()){
            var first=e.getValue().getFirst();
            boolean consistent=e.getValue().stream().allMatch(c->c.rate()==first.rate()&&c.frames()==first.frames());
            sources.add(new Source(e.getKey(),first.rate(),first.frames(),e.getValue().size(),List.copyOf(tracks.get(e.getKey())),consistent));
        }
        return List.copyOf(sources);
    }
    static String status(Source s){
        if(!s.consistent())return "Conflicting source metadata";
        Path path=Path.of(s.path());
        if(!Files.isRegularFile(path))return "Missing / not a file";
        if(!Files.isReadable(path))return "Unreadable";
        return "Present (not verified)";
    }
    private static boolean sameStamp(BasicFileAttributes a,BasicFileAttributes b){
        return a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    /** Verify exact native length and rate and read the entire selected file
     * in bounded chunks. A matching format is NOT proof of identical content. */
    static Verified verify(Source expected,Path candidate)throws IOException,UnsupportedAudioFileException{
        if(!expected.consistent())throw new IOException("Conflicting source metadata; cannot safely relink");
        Path path=candidate.toRealPath();var before=Files.readAttributes(path,BasicFileAttributes.class);
        if(!before.isRegularFile())throw new IOException("Choose a regular audio file");
        try(var in=AudioSystem.getAudioInputStream(path.toFile())){
            var f=in.getFormat();int rate=Math.round(f.getSampleRate());
            if(f.getChannels()!=1||rate!=expected.rate()||in.getFrameLength()!=expected.frames())
                throw new IOException("Replacement must be mono, "+expected.rate()+" Hz and exactly "+expected.frames()+" source frames. Found "+f.getChannels()+" channel(s), "+rate+" Hz, "+in.getFrameLength()+" frames.");
            if(!AudioSystem.isConversionSupported(new AudioFormat(rate,16,1,true,false),f))
                throw new IOException("Unsupported audio encoding");
            int stride=f.getFrameSize();if(stride<=0||stride>8192)throw new IOException("Invalid PCM frame size");
            byte[] buffer=new byte[(65536/stride)*stride];long frames=0;
            while(true){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Verification cancelled");
                int n=in.read(buffer);if(n<0)break;if(n==0||n%stride!=0)throw new IOException("Invalid audio frame read");
                frames+=n/stride;if(frames>expected.frames())throw new IOException("Audio length changed");
            }
            if(frames!=expected.frames())throw new EOFException("Replacement audio is truncated");
        }
        var after=Files.readAttributes(path,BasicFileAttributes.class);
        if(!sameStamp(before,after))throw new IOException("Replacement changed during verification");
        return new Verified(expected.path(),path,expected.rate(),expected.frames(),after);
    }
    /** One atomic arrangement edit, preserving every trim, ID and position. */
    static int relink(StudioProject project,Verified verified)throws IOException{
        if(!sameStamp(verified.stamp(),Files.readAttributes(verified.path(),BasicFileAttributes.class)))
            throw new IOException("Replacement changed since verification");
        var source=list(project).stream().filter(s->s.path().equals(verified.source())).findFirst().orElseThrow(()->new IOException("Source no longer referenced"));
        if(!source.consistent()||source.rate()!=verified.rate()||source.frames()!=verified.frames())
            throw new IOException("Project source metadata changed");
        String next=verified.path().toString();
        // Reject conflicting metadata if the replacement is already referenced.
        for(var s:list(project))if(s.path().equals(next)&&(!s.consistent()||s.rate()!=verified.rate()||s.frames()!=verified.frames()))
            throw new IOException("Replacement conflicts with an existing source");
        var updates=new LinkedHashMap<StudioProject.Track,List<StudioAudioClip>>();
        int count=0;
        for(var t:project.tracks){
            var clips=new ArrayList<StudioAudioClip>(t.audioClips.size());boolean changed=false;
            for(var c:t.audioClips){
                if(c.source().equals(verified.source())){
                    clips.add(new StudioAudioClip(c.id(),c.name(),next,c.rate(),c.frames(),c.from(),c.to(),c.start(),c.muted()));count++;changed=true;
                }else clips.add(c);
            }
            if(changed)updates.put(t,clips);
        }
        for(var e:updates.entrySet()){e.getKey().audioClips.clear();e.getKey().audioClips.addAll(e.getValue());}
        // Preserve the old path as provenance/export protection; do not rewrite
        // catalog sidecars or any other project's references.
        if(!project.sourcePaths.contains(next))project.sourcePaths.add(next);
        return count;
    }
}
