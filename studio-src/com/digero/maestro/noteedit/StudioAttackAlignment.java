package com.digero.maestro.noteedit;

import com.digero.maestro.abc.TimingLimitReport;
import java.util.*;

/** Align near-simultaneous attacks in elapsed time, independent of the snap grid. */
final class StudioAttackAlignment {
    static final int DEFAULT_MS=20, MAX_MS=60;

    record Plan(int groups,int blocked,Map<UUID,EditableNote> moves) {
        void apply(Collection<StudioProject.Clip> clips){
            for(var clip:clips)clip.notes.replaceAll(n->moves.getOrDefault(n.id(),n));
        }
    }

    private record Voice(StudioProject.Track track,int pitch){}
    private record Hit(Voice voice,EditableNote note){}
    /** An already simultaneous chord is indivisible. An unselected tone
     * anchors it to its original tick, as in the other timing transforms. */
    private static final class Attack {
        final long tick;
        final double micros;
        final List<Hit> hits=new ArrayList<>();
        long low=0,high=StudioProject.MAX_TICK;
        boolean selected;
        Attack(long tick,StudioTempoMap tempo){this.tick=tick;micros=tempo.microsAt(tick);}
        void add(StudioProject.Track track,StudioProject.Clip clip,EditableNote n,boolean included){
            hits.add(new Hit(new Voice(track,n.pitch()),n));
            selected|=included;
            if(!included)low=high=tick;
            low=Math.max(low,clip.start);
            high=Math.min(high,clip.end-(n.end()-tick));
        }
    }

    private final StudioTempoMap tempo;
    private final List<List<Attack>> parts=new ArrayList<>();
    private final Map<StudioProject.Track,NavigableSet<Long>> trackStarts=new LinkedHashMap<>();

    /** Index once for repeated window previews. Include the other notes on
     * each involved track so edits can't run through an unselected attack. */
    StudioAttackAlignment(StudioTempoMap tempo,Map<StudioProject.Clip,StudioProject.Track> clips,
                          Set<UUID> selection,boolean together){
        this.tempo=tempo;
        var tracks=new LinkedHashSet<>(clips.values());
        if(together&&tracks.size()>1){
            for(var t:tracks)trackStarts.put(t,new TreeSet<>());
            parts.add(index(tracks,clips.keySet(),selection));
        }
        else for(var track:tracks)parts.add(index(List.of(track),clips.keySet(),selection));
    }
    private List<Attack> index(Collection<StudioProject.Track> tracks,Set<StudioProject.Clip> clips,Set<UUID> selection){
        var ordered=new TreeMap<Long,Attack>();
        for(var track:tracks)for(var clip:track.clips){
            boolean included=clips.contains(clip);
            for(var n:clip.notes){
                if(!trackStarts.isEmpty())trackStarts.get(track).add(n.start());
                ordered.computeIfAbsent(n.start(),tick->new Attack(tick,tempo))
                    .add(track,clip,n,included&&(selection.isEmpty()||selection.contains(n.id())));
            }
        }
        // Leave room for the next same-pitch attack, even in another clip.
        var next=new HashMap<Voice,Long>();
        for(var a:ordered.descendingMap().values()){
            for(var hit:a.hits){
                Long start=next.get(hit.voice);
                if(start!=null)a.high=Math.min(a.high,Math.max(a.tick,start-(hit.note.end()-a.tick)));
            }
            for(var hit:a.hits)next.put(hit.voice,a.tick);
        }
        return new ArrayList<>(ordered.values());
    }

    Plan plan(int windowMs){
        if(windowMs<1||windowMs>MAX_MS)throw new IllegalArgumentException("Invalid attack window");
        var moves=new HashMap<UUID,EditableNote>();
        int groups=0,blocked=0;
        for(var attacks:parts){
            var heldUntil=new HashMap<Voice,Long>();
            var previous=new HashMap<StudioProject.Track,Long>();
            var voices=new HashSet<Voice>();
            for(int i=0;i<attacks.size();){
                var first=attacks.get(i);
                int j=i+1;
                if(first.selected){
                    voices.clear();
                    for(var h:first.hits)voices.add(h.voice);
                    // Bound the entire chord's spread, not each neighboring gap.
                    // A repeated pitch starts another group (flams and rolls).
                    while(j<attacks.size()){
                        var a=attacks.get(j);
                        if(!a.selected||a.micros-first.micros>windowMs*1000.0+0.001)break;
                        boolean repeat=false;
                        for(var h:a.hits)if(voices.contains(h.voice)){repeat=true;break;}
                        if(repeat)break;
                        for(var h:a.hits)voices.add(h.voice);
                        j++;
                    }
                }
                if(j>i+1){
                    if(align(attacks.subList(i,j),heldUntil,previous,moves))groups++;
                    else blocked++;
                }
                for(int k=i;k<j;k++)for(var h:attacks.get(k).hits){
                    var note=moves.getOrDefault(h.note.id(),h.note);
                    heldUntil.merge(h.voice,note.end(),Math::max);
                    if(!trackStarts.isEmpty())previous.put(h.voice.track,note.start());
                }
                i=j;
            }
        }
        return new Plan(groups,blocked,moves);
    }

    private long spacedTick(long tick,int direction){
        double target=tempo.microsAt(tick)+direction*TimingLimitReport.MIN_MICROS;
        long at=tempo.tickAtMicros(target);
        return direction*(tempo.microsAt(at)-target)<-0.001?at+direction:at;
    }
    private boolean align(List<Attack> group,Map<Voice,Long> heldUntil,
                          Map<StudioProject.Track,Long> previous,Map<UUID,EditableNote> moves){
        long start=group.getFirst().tick,endTick=group.getLast().tick;
        long low=start,high=endTick;
        // A single part's outer gaps only grow. In a combined selection,
        // another track can pull the chord toward a neighboring attack.
        // Keep 60 ms on each side, or preserve the original shorter gap.
        for(var entry:trackStarts.entrySet()){
            var times=entry.getValue();
            Long first=times.ceiling(start);
            if(first==null||first>endTick)continue;
            Long before=previous.get(entry.getKey()),after=times.higher(endTick);
            if(before!=null)low=Math.max(low,Math.min(first,spacedTick(before,1)));
            if(after!=null)high=Math.min(high,Math.max(times.floor(endTick),spacedTick(after,-1)));
        }
        double origin=group.getFirst().micros,sum=0;
        int count=0;
        for(var a:group){
            low=Math.max(low,a.low);
            high=Math.min(high,a.high);
            for(var h:a.hits){
                low=Math.max(low,Math.min(a.tick,heldUntil.getOrDefault(h.voice,0L)));
                sum+=a.micros-origin;
                count++;
            }
        }
        if(low>high)return false;
        long tick=Math.clamp(tempo.tickAtMicros(origin+sum/count),low,high);
        // Moving a fixed tick length across a tempo change can turn a legal
        // gate into a short note. Leave the entire group intact in that case.
        for(var a:group)if(a.tick!=tick)for(var h:a.hits){
            long end=h.note.end();
            if(StudioDiagnostics.trulyShort(tempo::microsAt,tick,end+tick-a.tick)
                &&!StudioDiagnostics.trulyShort(tempo::microsAt,a.tick,end))return false;
        }
        for(var a:group)if(a.tick!=tick)for(var h:a.hits)
            moves.put(h.note.id(),h.note.move(0,tick-a.tick));
        return true;
    }
}
