package com.digero.maestro.noteedit;

import java.util.*;

/** View grouping is independent of the source files and project format. */
public final class StudioAudioLanesRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static StudioAudioClip clip(String source,long start,long from,long to,boolean muted){
        return new StudioAudioClip(UUID.randomUUID(),source,source,48000,192000,from,to,start,muted);
    }
    public static void main(String[] args){
        var first=clip("first.wav",0,0,48000,false);
        var tail=clip("first.wav",1920,48000,96000,false);
        var other=clip("other.wav",0,0,96000,true);
        var overlap=clip("first.wav",960,24000,72000,true);
        var clips=List.of(first,other,tail,overlap);
        var end=(java.util.function.ToLongFunction<StudioAudioClip>)(c->c.start()+Math.round(c.duration()*1920));
        var lanes=StudioAudioLanes.layout(clips,end);
        check(lanes.size()==3,"Distinct recordings separate; overlap within one source also separates");
        check(lanes.getFirst().clips().equals(List.of(first,tail)),"Touching split fragments share a lane");
        check(lanes.get(1).clips().equals(List.of(overlap))&&lanes.getLast().clips().equals(List.of(other)),"Muted alternatives remain visible");
        check(lanes.stream().flatMap(l->l.clips().stream()).collect(java.util.stream.Collectors.toSet()).equals(new HashSet<>(clips)),"No reference omitted");
        check(StudioAudioLanes.layout(clips,end).equals(lanes),"Stable deterministic layout");
        check(StudioAudioLanes.layout(List.of(),end).isEmpty(),"No empty lanes");
        var moved=overlap.move(3840);
        check(StudioAudioLanes.layout(List.of(first,other,tail,moved),end).getFirst().clips().equals(List.of(first,tail,moved)),"Non-overlapping moved clip rejoins source lane");
        check(StudioAudioLanes.layout(List.of(tail,first),end).getFirst().clips().equals(List.of(first,tail)),"Input order does not misorder fragments");
        System.out.println("StudioAudioLanesRegression passed");
    }
}
