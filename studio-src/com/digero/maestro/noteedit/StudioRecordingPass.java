package com.digero.maestro.noteedit;

import java.util.*;

/** A single transport/undo pass with an immutable route snapshot and one
 * independent take per armed destination. Owned by the UI thread. */
final class StudioRecordingPass {
    final List<StudioRecording> takes;
    private final Map<UUID,StudioMusicalRouting.Rule> filters;
    private final Set<String> drumRoutes;
    StudioRecordingPass(StudioProject project,List<StudioProject.Track> tracks,
                        StudioRecording.Range range,boolean punch,StudioRecording.Mode mode,int latency,
                        Map<UUID,? extends StudioMusicalRouting.Rule> routes){
        this(project,tracks,range,punch,mode,latency,routes,Map.of());
    }
    StudioRecordingPass(StudioProject project,List<StudioProject.Track> tracks,
                        StudioRecording.Range range,boolean punch,StudioRecording.Mode mode,int latency,
                        Map<UUID,? extends StudioMusicalRouting.Rule> routes,Map<String,Integer> inputLatencies){
        this(project,tracks,range,punch,mode,latency,routes,inputLatencies,Set.of());
    }
    StudioRecordingPass(StudioProject project,List<StudioProject.Track> tracks,
                        StudioRecording.Range range,boolean punch,StudioRecording.Mode mode,int latency,
                        Map<UUID,? extends StudioMusicalRouting.Rule> routes,Map<String,Integer> inputLatencies,Set<String> drumRoutes){
        this(project,tracks,range,punch,mode,latency,routes,inputLatencies,drumRoutes,Set.of());
    }
    /** Raw destinations retain existing MIDI until a separate explicit translation/edit. */
    StudioRecordingPass(StudioProject project,List<StudioProject.Track> tracks,
                        StudioRecording.Range range,boolean punch,StudioRecording.Mode mode,int latency,
                        Map<UUID,? extends StudioMusicalRouting.Rule> routes,Map<String,Integer> inputLatencies,Set<String> drumRoutes,Set<UUID> preserveMidi){
        this.drumRoutes=Set.copyOf(drumRoutes);
        var offsets=Map.copyOf(inputLatencies);
        if(offsets.values().stream().anyMatch(ms->ms<StudioInputLatency.MIN||ms>StudioInputLatency.MAX))
            throw new IllegalArgumentException("Input latency out of range");
        if(tracks.isEmpty()||new HashSet<>(tracks).size()!=tracks.size()||!project.tracks.containsAll(tracks))
            throw new IllegalArgumentException("Select distinct recording tracks in this project");
        filters=Map.copyOf(routes);
        var made=new ArrayList<StudioRecording>();
        try{
            for(var track:tracks){
                var take=project.addClip(track,"MIDI take",range.start(),StudioRecording.initialTakeEnd(project,range,punch));
                made.add(new StudioRecording(project,track,take,range,preserveMidi.contains(track.id)?StudioRecording.Mode.OVERDUB:mode,latency,offsets));
            }
        }catch(RuntimeException ex){for(var s:made)s.track.clips.remove(s.take);throw ex;}
        takes=List.copyOf(made);
    }
    List<StudioRecording> destinations(StudioMusicalRouting.Source source,int channel){
        return takes.stream().filter(s->eligible(s.track,source,drumRoutes)&&filters.getOrDefault(s.track.id,StudioMusicalRouting.Filter.ANY).matches(source,channel)).toList();
    }
    int releaseSource(StudioMusicalRouting.Source source,long tick){
        int released=0;for(var take:takes)released+=take.releaseSource(source,tick);return released;
    }
    static boolean eligible(StudioProject.Track track,StudioMusicalRouting.Source source,Set<String> drumRoutes){
        return !drumRoutes.contains(source.routeId())||track.instrument()==com.digero.common.abc.LotroInstrument.BASIC_DRUM;
    }
    private boolean accepts(StudioRecording take,StudioMusicalRouting.Source source){
        return eligible(take.track,source,drumRoutes)&&filters.getOrDefault(take.track.id,StudioMusicalRouting.Filter.ANY).filters().stream()
            .anyMatch(f->f.source().isEmpty()||f.source().equals(source.routeId()));
    }
    /** Overdub can keep other destinations recording. Replace must stop if
     * a destination loses its only possible source, to avoid erasing its
     * original music for the remainder of an unintended silent take. */
    boolean canContinueAfterFailure(StudioMusicalRouting.Source failed,Collection<StudioMusicalRouting.Source> survivors){
        if(takes.stream().noneMatch(t->survivors.stream().anyMatch(s->accepts(t,s))))return false;
        return takes.stream().noneMatch(t->t.mode==StudioRecording.Mode.REPLACE&&accepts(t,failed)
            &&survivors.stream().noneMatch(s->accepts(t,s)));
    }
    boolean grow(long tick){boolean changed=false;for(var s:takes)changed|=s.growTake(tick);return changed;}
    void finish(long tick){for(var s:takes)s.finish(tick);}
    void abort(){for(var s:takes)s.track.clips.remove(s.take);}
}
