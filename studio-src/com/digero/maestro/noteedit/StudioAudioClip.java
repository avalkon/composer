package com.digero.maestro.noteedit;

import java.nio.file.Path;
import java.util.UUID;

/** Non-destructive reference to a mono audio take. Length is fixed in seconds,
 * not beats: tempo edits never stretch or resample the source. */
record StudioAudioClip(UUID id,String name,String source,int rate,long frames,long from,long to,long start,boolean muted){
    StudioAudioClip{
        if(id==null||name==null||name.isBlank()||name.length()>256||source==null||source.isBlank()||source.length()>8192
            ||rate<8000||rate>192000||frames<=0||from<0||to<=from||to>frames||start<0||start>=StudioProject.MAX_TICK)
            throw new IllegalArgumentException("Invalid audio clip");
        Path.of(source);
    }
    @Override public String toString(){return name+" — tick "+start+" — "+String.format(java.util.Locale.ROOT,"%.2f s",duration())+(muted?" (muted)":"");}
    Path path(){return Path.of(source);}
    double duration(){return (to-from)/(double)rate;}
    long end(StudioProject p){return Math.max(start+1,StudioStats.tickAtSeconds(p,p.secondsAt(start)+duration()));}
    /** Align the retained samples to a signed arrangement time. Audio
     * preceding zero is hidden non-destructively, never placed at negative ticks. */
    StudioAudioClip align(StudioProject p,double seconds){
        if(!Double.isFinite(seconds))throw new IllegalArgumentException("Invalid arrangement time");
        long a=from;
        if(seconds<0){
            double skip=-seconds*rate;
            if(skip>=to-from)throw new IllegalArgumentException("Alignment would remove the entire audio clip");
            a=from+Math.min(to-from-1,Math.round(skip));seconds=0;
        }
        if(seconds>=p.secondsAt(StudioProject.MAX_TICK))throw new IllegalArgumentException("Alignment exceeds timeline limit");
        var next=trim(a,to,StudioStats.tickAtSeconds(p,seconds));
        if(next.end(p)>StudioProject.MAX_TICK)throw new IllegalArgumentException("Audio exceeds timeline limit");
        return next;
    }
    /** Preserve all source frames across a split; use a fresh identity for the right half. */
    java.util.List<StudioAudioClip> split(StudioProject p,long at){
        if(at<=start||at>=end(p))throw new IllegalArgumentException("Place the cursor inside the selected audio clip");
        long boundary=from+Math.round((p.secondsAt(at)-p.secondsAt(start))*rate);
        if(boundary<=from||boundary>=to)throw new IllegalArgumentException("Split would create an empty audio clip");
        return java.util.List.of(trim(from,boundary,start),
            new StudioAudioClip(UUID.randomUUID(),name,source,rate,frames,boundary,to,at,muted));
    }
    StudioAudioClip move(long at){return new StudioAudioClip(id,name,source,rate,frames,from,to,at,muted);}
    StudioAudioClip trim(long a,long b,long at){return new StudioAudioClip(id,name,source,rate,frames,a,b,at,muted);}
    StudioAudioClip mute(boolean value){return new StudioAudioClip(id,name,source,rate,frames,from,to,start,value);}
}
