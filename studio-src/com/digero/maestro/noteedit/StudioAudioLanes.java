package com.digero.maestro.noteedit;

import java.util.*;

/** View-only grouping by original recording, with extra lanes for overlapping
 * references to the same source. Split fragments normally stay together.
 * No lane identities or layout metadata are needed in the project file. */
final class StudioAudioLanes {
    record Lane(String source,List<StudioAudioClip> clips){
        Lane{clips=List.copyOf(clips);}
        String name(){return clips.getFirst().name();}
    }
    private StudioAudioLanes(){}
    static List<Lane> layout(List<StudioAudioClip> clips,java.util.function.ToLongFunction<StudioAudioClip> end){
        var groups=new LinkedHashMap<String,List<StudioAudioClip>>();
        for(var c:clips)groups.computeIfAbsent(c.source(),s->new ArrayList<>()).add(c);
        var result=new ArrayList<Lane>();
        for(var group:groups.entrySet()){
            var sorted=new ArrayList<>(group.getValue());
            sorted.sort(Comparator.comparingLong(StudioAudioClip::start));
            var lanes=new ArrayList<List<StudioAudioClip>>();var ends=new ArrayList<Long>();
            for(var c:sorted){
                int lane=0;while(lane<ends.size()&&ends.get(lane)>c.start())lane++;
                if(lane==ends.size()){lanes.add(new ArrayList<>());ends.add(0L);}
                lanes.get(lane).add(c);ends.set(lane,end.applyAsLong(c));
            }
            for(var lane:lanes)result.add(new Lane(group.getKey(),lane));
        }
        return List.copyOf(result);
    }
}
