package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.OfflineTranscriber;
import java.nio.file.Path;
import java.util.List;

/** Placement through a tempo boundary, independent of snap and live latency. */
public final class StudioOfflineClipRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var project=new StudioProject();project.tempo(1920,60);
        var track=project.addTrack("Offline melody",false);
        var source=Path.of("offline-test-source.wav");
        var result=new OfflineTranscriber.Result(24000,48000,List.of(
            new OfflineTranscriber.Note(48,80,6000,18000),
            new OfflineTranscriber.Note(55,90,12000,36000)));
        var take=new StudioOfflineTranslation.Take(source,result);
        var clip=StudioOfflineTranslation.insert(project,track,960,take);
        check(clip.start==960&&clip.end==2880,"Leading silence retained and end mapped through tempo change");
        var a=clip.notes.get(0);var b=clip.notes.get(1);
        check(a.start()==1440&&a.end()==2160&&a.pitch()==48&&a.velocity()==80,"First note crosses tempo change");
        check(b.start()==1920&&b.end()==2880&&b.pitch()==55&&b.channel()==project.channel(track),"Second note and destination channel");
        check(a.end()>b.start(),"Polyphony retained");
        check(project.sourcePaths.contains(source.toAbsolutePath().normalize().toString()),"Source provenance");
        int count=track.clips.size();
        try{StudioOfflineTranslation.insert(project,track,StudioProject.MAX_TICK-1,take);throw new AssertionError("Out-of-range insertion accepted");}
        catch(IllegalArgumentException expected){}
        check(track.clips.size()==count,"Failed insert makes no project changes");
        project.validate();
        var copy=StudioIO.decode(StudioIO.bytes(project));
        check(copy.tracks.getFirst().notes().size()==2&&copy.sourcePaths.equals(project.sourcePaths),"Generated MIDI clip round trip through existing project format");
        System.out.println("StudioOfflineClipRegression passed");
    }
}
