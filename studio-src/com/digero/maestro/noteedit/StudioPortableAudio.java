package com.digero.maestro.noteedit;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Portable copies store only collected audio relative to the project folder.
 * All in-memory paths, undo and recovery snapshots remain absolute. */
final class StudioPortableAudio {
    static final String FOLDER="ComposerAudio";
    private StudioPortableAudio(){}
    private static Path base(Path project){
        Path dir=project.toAbsolutePath().normalize().getParent();
        // Normal project backups live in a sibling <project>.backups directory.
        if(dir.getFileName()!=null&&dir.getFileName().toString().endsWith(".cmpsr.backups"))dir=dir.getParent();
        return dir;
    }
    static boolean relative(String path){return path.startsWith(FOLDER+"/");}
    private static String expand(String path,Path project)throws IOException{
        if(!relative(path))return path;
        String name=path.substring(FOLDER.length()+1);
        if(name.isBlank()||name.equals(".")||name.equals("..")||name.contains("/")||name.contains("\\")||name.contains(":"))
            throw new IOException("Invalid portable audio reference: "+path);
        return base(project).toRealPath().resolve(FOLDER).resolve(name).toString();
    }
    private static String contract(String path,Path target){
        Path p=Path.of(path);if(!p.isAbsolute())return path;
        Path dir=base(target).resolve(FOLDER);
        String name=p.getFileName()==null?"":p.getFileName().toString();
        if(dir.equals(p.normalize().getParent())&&!name.isBlank()&&!name.contains("\\")&&!name.contains(":"))return FOLDER+"/"+name;
        return path;
    }
    private interface Mapper{String map(String path)throws IOException;}
    private static void map(StudioProject p,Mapper mapper)throws IOException{
        for(var t:p.tracks)for(int i=0;i<t.audioClips.size();i++){
            var c=t.audioClips.get(i);String next=mapper.map(c.source());
            if(!next.equals(c.source()))t.audioClips.set(i,new StudioAudioClip(c.id(),c.name(),next,c.rate(),c.frames(),c.from(),c.to(),c.start(),c.muted()));
        }
        for(int i=0;i<p.sourcePaths.size();i++)p.sourcePaths.set(i,mapper.map(p.sourcePaths.get(i)));
    }
    static StudioProject resolve(StudioProject p,Path project)throws IOException{map(p,s->expand(s,project));return p;}
    static byte[] forSave(byte[] snapshot,Path target)throws IOException{
        var p=StudioIO.decode(snapshot);
        boolean collected=p.sourcePaths.stream().anyMatch(s->!contract(s,target).equals(s))||
            p.tracks.stream().flatMap(t->t.audioClips.stream()).anyMatch(c->!contract(c.source(),target).equals(c.source()));
        if(!collected)return snapshot;
        map(p,s->contract(s,target));return StudioIO.bytes(p);
    }
    /** Create a new independent folder; never overwrite a project or source.
     * The caller supplies an immutable snapshot, not the active Swing model. */
    static Path collect(byte[] snapshot,Path parent,String name)throws Exception{
        var p=StudioIO.decode(snapshot);
        var sources=StudioAudioSources.list(p);
        if(sources.isEmpty())throw new IOException("No referenced audio to collect");
        String stem=name.replaceAll("[^a-zA-Z0-9 _-]","_").strip();
        if(stem.isBlank())stem="Composer project";
        if(stem.length()>64)stem=stem.substring(0,64).strip();
        if(stem.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"))stem="Project - "+stem;
        Path folder=Files.createDirectory(parent.toRealPath().resolve(stem+" - portable - "+UUID.randomUUID().toString().substring(0,8)));
        Path audio=Files.createDirectory(folder.resolve(FOLDER));
        var copied=new LinkedHashMap<String,String>();
        for(var source:sources){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Collection cancelled");
            var verified=StudioAudioSources.verify(source,Path.of(source.path()));
            String filename=verified.path().getFileName().toString().replaceAll("[^a-zA-Z0-9._ -]","_");
            if(filename.length()>100)filename=filename.substring(0,100);
            Path dest=audio.resolve(UUID.randomUUID()+"-"+filename);
            Files.copy(verified.path(),dest);
            StudioAudioSources.verify(source,dest);
            if(Files.mismatch(verified.path(),dest)!=-1)throw new IOException("Audio copy verification failed: "+dest);
            var stamp=Files.readAttributes(verified.path(),java.nio.file.attribute.BasicFileAttributes.class);
            if(stamp.size()!=verified.stamp().size()||!stamp.lastModifiedTime().equals(verified.stamp().lastModifiedTime())||!Objects.equals(stamp.fileKey(),verified.stamp().fileKey()))throw new IOException("Original changed while collecting: "+verified.path());
            copied.put(source.path(),dest.toString());
        }
        map(p,s->copied.getOrDefault(s,s));
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Collection interrupted");
        Path target=folder.resolve(stem+".cmpsr");
        StudioIO.save(p,target);
        return target;
    }
}
