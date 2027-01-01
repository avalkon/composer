package com.digero.maestro.noteedit;

import java.util.*;

/** Non-destructive replacement of audible arrangement references only.
 * Never touches MIDI notes or source files. Muted alternate takes survive. */
final class StudioAudioReplacement {
    private StudioAudioReplacement(){}
    static boolean overlaps(StudioProject p,StudioAudioClip a,StudioAudioClip b){
        return a.start()<b.end(p)&&b.start()<a.end(p);
    }
    static boolean hasOverlap(StudioProject p,List<StudioAudioClip> clips,StudioAudioClip take){
        return clips.stream().anyMatch(c->!c.id().equals(take.id())&&!c.muted()&&overlaps(p,c,take));
    }
    /** Subtract a musical interval from a clip without deleting source samples.
     * Native sample rounding is consistent with the normal split operation. */
    static List<StudioAudioClip> outside(StudioProject p,StudioAudioClip c,long start,long stop){
        if(stop<=start||c.end(p)<=start||c.start()>=stop)return List.of(c);
        double origin=p.secondsAt(c.start());
        long a=Math.clamp(c.from()+Math.round((p.secondsAt(start)-origin)*c.rate()),c.from(),c.to());
        long b=Math.clamp(c.from()+Math.round((p.secondsAt(stop)-origin)*c.rate()),a,c.to());
        var kept=new ArrayList<StudioAudioClip>(2);
        if(c.start()<start&&a>c.from())kept.add(c.trim(c.from(),a,c.start()));
        if(c.end(p)>stop&&b<c.to()){
            var right=c.trim(b,c.to(),stop);
            if(!kept.isEmpty())right=new StudioAudioClip(UUID.randomUUID(),right.name(),right.source(),right.rate(),right.frames(),right.from(),right.to(),right.start(),right.muted());
            kept.add(right);
        }
        return List.copyOf(kept);
    }
    static List<StudioAudioClip> apply(StudioProject p,List<StudioAudioClip> clips,StudioAudioClip take){
        if(!clips.contains(take))throw new IllegalArgumentException("Replacement take no longer exists");
        var next=new ArrayList<StudioAudioClip>();
        for(var c:clips){
            if(c.id().equals(take.id()))next.add(take.mute(false));
            else if(c.muted())next.add(c);
            else if(!overlaps(p,c,take))next.add(c);
            else{
                var kept=outside(p,c,take.start(),take.end(p));
                next.addAll(kept);
                // The replaced portion remains available as a muted alternate.
                long start=Math.max(c.start(),take.start()),stop=Math.min(c.end(p),take.end(p));
                double origin=p.secondsAt(c.start());
                long from=start==c.start()?c.from():Math.clamp(c.from()+Math.round((p.secondsAt(start)-origin)*c.rate()),c.from(),c.to());
                long to=stop==c.end(p)?c.to():Math.clamp(c.from()+Math.round((p.secondsAt(stop)-origin)*c.rate()),from,c.to());
                if(to>from){
                    UUID id=kept.isEmpty()?c.id():UUID.randomUUID();
                    next.add(new StudioAudioClip(id,c.name(),c.source(),c.rate(),c.frames(),from,to,start,true));
                }
            }
        }
        for(var c:next)if(c.end(p)>StudioProject.MAX_TICK)throw new IllegalArgumentException("Replacement exceeds arrangement limit");
        return List.copyOf(next);
    }
}
