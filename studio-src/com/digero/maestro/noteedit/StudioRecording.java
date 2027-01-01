package com.digero.maestro.noteedit;

import java.util.*;
import javax.sound.midi.ShortMessage;

/** MIDI capture keeps the source note identity and channel-pitch pairs separate.
 * Pedal holds become longer written notes, so MIDI and ABC can reproduce them. */
final class StudioRecording {
    enum Mode { OVERDUB("Overdub"), REPLACE("Replace");final String label;Mode(String label){this.label=label;}public String toString(){return label;} }
    record Range(long start,long end){
        Range{if(start<0||end<=start||end>StudioProject.MAX_TICK)throw new IllegalArgumentException("Select a non-empty time range");}
    }
    record Edge(int channel,int pitch,int velocity,boolean on,int physicalPitch){
        Edge(int channel,int pitch,int velocity,boolean on){this(channel,pitch,velocity,on,pitch);}
        int key(){return channel*128+physicalPitch;}
        Edge withPitch(int destination){return new Edge(channel,destination,velocity,on,physicalPitch);}
    }
    /** Pedal state is tracked independently per physical MIDI channel. */
    static final class Sustain {
        final boolean[] pedal=new boolean[16];
        final Map<Integer,Deque<Edge>> deferred=new LinkedHashMap<>();
        final Map<Integer,Integer> physical=new HashMap<>();
        List<Edge> accept(ShortMessage m){
            int c=m.getChannel(),p=m.getData1(),v=m.getData2(),cmd=m.getCommand(),key=c*128+p;
            if(cmd==ShortMessage.CONTROL_CHANGE&&(p==64||p==121||p==123||p==120)){
                boolean down=p==64&&v>=64;pedal[c]=down;
                if(down)return List.of();
                List<Edge> releases=new ArrayList<>();var it=deferred.entrySet().iterator();
                while(it.hasNext()){var e=it.next();if(e.getKey()/128==c){releases.addAll(e.getValue());it.remove();}}
                if(p==120||p==123){var active=physical.entrySet().iterator();while(active.hasNext()){var e=active.next();if(e.getKey()/128==c){for(int i=0;i<e.getValue();i++)releases.add(new Edge(c,e.getKey()%128,0,false));active.remove();}}}
                return releases;
            }
            if(cmd!=ShortMessage.NOTE_ON&&cmd!=ShortMessage.NOTE_OFF)return List.of();
            boolean on=cmd==ShortMessage.NOTE_ON&&v>0;var edge=new Edge(c,p,on?v:0,on);
            if(on){physical.merge(key,1,Integer::sum);List<Edge> out=new ArrayList<>();var old=deferred.remove(key);if(old!=null)out.addAll(old);out.add(edge);return out;}
            physical.computeIfPresent(key,(k,n)->n<=1?null:n-1);
            if(pedal[c]){deferred.computeIfAbsent(key,k->new ArrayDeque<>()).add(edge);return List.of();}
            return List.of(edge);
        }
        void clear(){Arrays.fill(pedal,false);deferred.clear();physical.clear();}
    }
    private record Held(int pitch,int velocity,long start){}
    final StudioProject project;final StudioProject.Track track;final StudioProject.Clip take;
    final Range range;final Mode mode;final int latencyMillis;
    private final Map<String,Integer> inputLatencies;
    private record SourcePitch(StudioMusicalRouting.Source source,int channelPitch){}
    private final Map<SourcePitch,Deque<Held>> held=new HashMap<>();
    private final Map<Integer,Map<Long,Optional<Integer>>> originalControllers=new HashMap<>();
    StudioRecording(StudioProject p,StudioProject.Track t,StudioProject.Clip take,Range range,Mode mode,int latency){
        this(p,t,take,range,mode,latency,Map.of());
    }
    StudioRecording(StudioProject p,StudioProject.Track t,StudioProject.Clip take,Range range,Mode mode,int latency,Map<String,Integer> inputLatencies){
        this.project=p;this.track=t;this.take=take;this.range=range;this.mode=mode;this.latencyMillis=latency;
        this.inputLatencies=Map.copyOf(inputLatencies);
        if(this.inputLatencies.values().stream().anyMatch(ms->ms<StudioInputLatency.MIN||ms>StudioInputLatency.MAX))
            throw new IllegalArgumentException("Input latency out of range");
    }
    static Range captureRange(long start,Range punch){
        return punch!=null?punch:new Range(start,StudioProject.MAX_TICK);
    }
    static long initialTakeEnd(StudioProject p,Range range,boolean punch){
        return punch?range.end():Math.min(range.end(),Math.max(range.start()+1,p.meterMap().at(range.start()).end()));
    }
    /** Extend the visible take by musical bars, not to the transport's hard limit. */
    boolean growTake(long tick){
        if(tick<take.end||take.end>=range.end())return false;
        long end=Math.min(range.end(),project.meterMap().at(Math.min(tick,range.end()-1)).end());
        if(end<=take.end)return false;
        take.end=end;return true;
    }
    long compensated(long tick){return compensated(tick,0);}
    long compensated(long tick,long estimatedAgeNanos){return compensated(StudioMusicalRouting.Source.LEGACY,tick,estimatedAgeNanos);}
    long compensated(StudioMusicalRouting.Source source,long tick,long estimatedAgeNanos){
        int offset=inputLatencies.getOrDefault(source.routeId(),latencyMillis);
        double seconds=project.secondsAt(tick)-Math.clamp(estimatedAgeNanos,0,250_000_000L)/1e9-offset/1000.0;
        return Math.clamp(StudioStats.tickAtSeconds(project,Math.max(0,seconds)),0,StudioProject.MAX_TICK);
    }
    void accept(Edge e,long rawTick){accept(e,rawTick,0);}
    void accept(Edge e,long rawTick,long estimatedAgeNanos){accept(StudioMusicalRouting.Source.LEGACY,e,rawTick,estimatedAgeNanos);}
    void accept(StudioMusicalRouting.Source source,Edge e,long rawTick,long estimatedAgeNanos){
        var key=new SourcePitch(source,e.key());
        long tick=compensated(source,rawTick,estimatedAgeNanos);
        if(e.on()){
            if(rawTick>=range.end()||tick<range.start()||tick>=range.end())return;
            // Do not admit an estimated attack from before this take, even at
            // tick zero where the normal compensation clamp would hide it.
            if(estimatedAgeNanos>0&&project.secondsAt(rawTick)-Math.clamp(estimatedAgeNanos,0,250_000_000L)/1e9<project.secondsAt(range.start()))return;
            growTake(tick);
            held.computeIfAbsent(key,k->new ArrayDeque<>()).add(new Held(e.pitch(),e.velocity(),tick));
        }else{var q=held.get(key);if(q!=null&&!q.isEmpty()){write(q.removeFirst(),tick);if(q.isEmpty())held.remove(key);}}
    }
    boolean controller(int cc,long rawTick,int value){
        long tick=compensated(rawTick);
        if(!StudioAutomation.supported(cc)||rawTick>=range.end()||tick<range.start()||tick>=range.end())return false;
        originalControllers.computeIfAbsent(cc,k->new HashMap<>()).computeIfAbsent(tick,k->Optional.ofNullable(track.automation(cc).get(k)));
        track.automationPoint(cc,tick,value);return true;
    }
    private void write(Held n,long at){
        long end=Math.min(range.end(),Math.max(n.start()+1,at));
        if(end<=n.start())return;take.notes.add(EditableNote.create(n.pitch(),n.velocity(),project.channel(track),n.start(),end));
        take.end=Math.max(take.end,end);
    }
    /** A failed source cannot deliver more note-offs. Close just its held
     * notes at the observed transport boundary, like Stop, without subtracting
     * attack age or input latency from this synthetic release. */
    int releaseSource(StudioMusicalRouting.Source source,long rawTick){
        long stop=Math.clamp(rawTick,range.start(),range.end());
        int released=0;
        var it=held.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();
            if(!entry.getKey().source().equals(source))continue;
            for(var note:entry.getValue()){if(note.start()<stop)write(note,stop);released++;}
            it.remove();
        }
        return released;
    }
    void finish(long rawTick){
        long stop=Math.clamp(rawTick,range.start(),range.end());
        for(var q:held.values())for(var h:q)if(h.start()<stop)write(h,stop);held.clear();
        originalControllers.forEach((cc,points)->points.forEach((tick,old)->{if(tick>=stop){if(old.isPresent())track.automation(cc).put(tick,old.get());else track.automation(cc).remove(tick);}}));
        originalControllers.clear();
        // Notes already recorded near a stop are clipped to the actual take.
        take.notes.removeIf(n->n.start()>=stop);take.notes.replaceAll(n->n.end()>stop?n.resize(stop):n);
        if(mode==Mode.REPLACE&&stop>range.start())for(var c:track.clips)if(c!=take)erase(c,range.start(),stop);
        // Percussion gates are notation lengths, not physical pad hold times.
        // Allow an ordinary final hit's synthetic release to pass Stop, but
        // never beyond the capture/punch boundary. Rapid same-pitch attacks
        // and hard punch boundaries can still produce genuine short notes.
        if(StudioNoteTools.drumTrack(track))
            StudioNoteTools.extendShortDrumHits(track,take,Set.of(),new StudioTempoMap(project),range.end());
        if(take.notes.isEmpty())track.clips.remove(take);
        else{take.end=Math.min(range.end(),Math.max(take.start+1,new StudioSnapGrid(project,1).ceil(take.notes.stream().mapToLong(EditableNote::end).max().orElse(stop))));StudioProject.sort(track);}
    }
    /** Remove only the intersection, preserving tails with independent IDs. */
    static void erase(StudioProject.Clip c,long start,long end){
        if(end<=start)return;List<EditableNote> kept=new ArrayList<>();
        for(var n:c.notes){
            if(n.end()<=start||n.start()>=end){kept.add(n);continue;}
            if(n.start()<start)kept.add(n.resize(start));
            if(n.end()>end)kept.add(new EditableNote(n.start()<start?UUID.randomUUID():n.id(),n.pitch(),n.velocity(),n.channel(),end,n.end()));
        }
        c.notes.clear();c.notes.addAll(kept);
    }
}
