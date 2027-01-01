package com.digero.maestro.noteedit;

import com.digero.common.abc.LotroInstrument;
import com.digero.maestro.abc.TimingLimitReport;
import java.util.*;
import java.util.function.UnaryOperator;

/** Non-destructive-to-source composition operations, applied through Studio history. */
final class StudioNoteTools {
    private StudioNoteTools(){}
    static void transform(StudioProject.Clip clip,Set<UUID> selection,UnaryOperator<EditableNote> operation){
        clip.notes.replaceAll(n->selection.isEmpty()||selection.contains(n.id())?operation.apply(n):n);
    }
    static void transpose(StudioProject.Clip clip,Set<UUID> selection,int semitones){
        if(clip.notes.stream().anyMatch(n->(selection.isEmpty()||selection.contains(n.id()))&&(n.pitch()+semitones<0||n.pitch()+semitones>127)))
            throw new IllegalArgumentException("Transpose would exceed MIDI pitch range.");
        transform(clip,selection,n->n.move(semitones,0));
    }
    static void scaleVelocity(StudioProject.Clip clip,Set<UUID> selection,int percent){
        transform(clip,selection,n->new EditableNote(n.id(),n.pitch(),Math.clamp(Math.round(n.velocity()*percent/100f),1,127),n.channel(),n.start(),n.end()));
    }
    static void humanize(StudioProject.Clip clip,Set<UUID> selection,int ticks,int velocity,long seed){
        Random rng=new Random(seed);
        transform(clip,selection,n->{
            long shift=Math.clamp(rng.nextInt(-ticks,ticks+1),clip.start-n.start(),clip.end-n.end());
            var m=n.move(0,shift);
            return new EditableNote(m.id(),m.pitch(),Math.clamp(m.velocity()+rng.nextInt(-velocity,velocity+1),1,127),m.channel(),m.start(),m.end());
        });
    }
    static void fitRange(StudioProject.Track track,StudioProject.Clip clip,Set<UUID> selection){
        transform(clip,selection,n->{
            if(StudioIO.playable(track,n.pitch()))return n;
            for(int d=12;d<=120;d+=12){
                if(n.pitch()+d<=127&&StudioIO.playable(track,n.pitch()+d))return n.move(d,0);
                if(n.pitch()-d>=0&&StudioIO.playable(track,n.pitch()-d))return n.move(-d,0);
            }
            return n;
        });
    }
    static boolean drumTrack(StudioProject.Track track){
        return track.drums||track.instrument()==LotroInstrument.BASIC_DRUM;
    }
    /** Drum-pad note-offs may arrive at the same tick as the attack. Give
     * those hits a written gate long enough for ABC, without quantizing the
     * attack, altering dynamics, shortening existing gates, or extending
     * into the next distinct attack of the same pitch. */
    static int extendShortDrumHits(StudioProject.Track track,StudioProject.Clip clip,Set<UUID> selection,
                                   StudioTempoMap tempo,long limit){
        if(!drumTrack(track))return 0;
        Map<Integer,NavigableSet<Long>> attacks=new HashMap<>();
        for(var c:track.clips)for(var n:c.notes)
            attacks.computeIfAbsent(n.pitch(),k->new TreeSet<>()).add(n.start());
        int changed=0;long clipEnd=clip.end;
        var it=clip.notes.listIterator();
        while(it.hasNext()){
            var n=it.next();
            if(!selection.isEmpty()&&!selection.contains(n.id()))continue;
            double target=tempo.microsAt(n.start())+TimingLimitReport.MIN_MICROS;
            if(tempo.microsAt(n.end())>=target)continue;
            long end=tempo.tickAtMicros(target);
            // The inverse rounds to nearest; round up instead for a minimum.
            if(tempo.microsAt(end)<target)end++;
            Long next=attacks.get(n.pitch()).higher(n.start());
            end=Math.min(end,limit);
            if(next!=null)end=Math.min(end,next);
            if(end<=n.end())continue;
            it.set(n.resize(end));clipEnd=Math.max(clipEnd,end);changed++;
        }
        clip.end=clipEnd;return changed;
    }
    static List<EditableNote> chord(StudioProject.Clip clip,int channel,int root,int[] intervals,long start,long duration,int velocity){
        if(start<clip.start||start>=clip.end||duration<=0||start+duration>StudioProject.MAX_TICK)throw new IllegalArgumentException("Place cursor within the selected clip.");
        List<EditableNote> notes=new ArrayList<>();
        for(int interval:intervals){
            if(root+interval<0||root+interval>127)throw new IllegalArgumentException("Chord exceeds the MIDI pitch range.");
            notes.add(EditableNote.create(root+interval,velocity,channel,start,Math.min(clip.end,start+duration)));
        }
        clip.notes.addAll(notes);return notes;
    }
}
