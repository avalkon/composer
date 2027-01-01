package com.digero.maestro.noteedit;

import javax.sound.midi.ShortMessage;
import java.util.*;

/** Project-persistent musical-input filters and independent pedal/monitor state.
 * Device connection generation is part of physical note identity. */
final class StudioMusicalRouting {
    static final String GUITAR="@live-guitar", VOCAL="@live-vocal", BASS="@live-bass";
    record Source(String id,long generation,String routeId) {
        static final Source LEGACY=new Source("@legacy",0,"@legacy");
    }
    static final int MAX_FILTERS=64;
    /** A destination receives an event once if any of its filters match. */
    sealed interface Rule permits Filter,Selection {
        boolean matches(Source source,int channel);
        List<Filter> filters();
    }
    record Filter(String source,int channel) implements Rule {
        static final Filter ANY=new Filter("",-1);
        Filter {
            Objects.requireNonNull(source);
            if(source.length()>256||source.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid MIDI input identity");
            if(channel< -1||channel>15)throw new IllegalArgumentException("MIDI input channel");
        }
        public boolean matches(Source s,int ch){return (source.isEmpty()||source.equals(s.routeId()))&&(channel<0||channel==ch);}
        public List<Filter> filters(){return List.of(this);}
    }
    record Selection(List<Filter> filters) implements Rule {
        Selection {
            filters=List.copyOf(filters);
            if(filters.size()<2||filters.size()>MAX_FILTERS||new HashSet<>(filters).size()!=filters.size())
                throw new IllegalArgumentException("Select 2–"+MAX_FILTERS+" distinct input filters");
        }
        public boolean matches(Source source,int channel){return filters.stream().anyMatch(f->f.matches(source,channel));}
    }
    static Rule combine(Collection<Filter> filters){
        var unique=List.copyOf(new LinkedHashSet<>(filters));
        if(unique.isEmpty()||unique.size()>MAX_FILTERS)throw new IllegalArgumentException("Select 1–"+MAX_FILTERS+" input filters");
        return unique.size()==1?unique.getFirst():new Selection(unique);
    }
    static Map<UUID,Rule> snapshot(StudioProject project){
        var routes=new LinkedHashMap<UUID,Rule>();
        for(var track:project.tracks)if(!Filter.ANY.equals(track.musicalInput))routes.put(track.id,track.musicalInput);
        return Map.copyOf(routes);
    }
    static String routeId(StudioMidiPorts.Port port){
        if(port.routeId()!=null)return port.routeId();
        return port.info() instanceof com.digero.maestro.guitar.GuitarMidiDevice.Info audio?audio.instrument().routeId():port.id();
    }
    static Source source(StudioMidiPorts.Event event){
        return new Source(event.port().id(),event.generation(),routeId(event.port()));
    }
    static Source source(StudioMidiPorts.Connection connection){
        return new Source(connection.input().id(),connection.generation(),routeId(connection.input()));
    }
    record MonitorRelease(UUID track,int pitch){}
    private record Voice(Source source,UUID track,int channel,int pitch,int physicalPitch){}
    private record Destination(UUID track,int pitch){}
    static final class InputState {
        private final Map<Source,StudioRecording.Sustain> sustain=new HashMap<>();
        private final Map<Voice,Integer> voices=new HashMap<>();
        private final Map<Destination,Integer> totals=new HashMap<>();
        List<StudioRecording.Edge> accept(Source source,ShortMessage message){
            return sustain.computeIfAbsent(source,k->new StudioRecording.Sustain()).accept(message);
        }
        /** Shared destination notes are reference-counted. One physical source's
         * release never stops a different source still holding the same pitch.
         * Duplicate overlapping attacks are recorded separately, but monitor
         * uses first-on / last-off to avoid premature note-off on MIDI synths. */
        boolean monitor(Source source,UUID track,StudioRecording.Edge edge){
            var voice=new Voice(source,track,edge.channel(),edge.pitch(),edge.physicalPitch());
            var destination=new Destination(track,edge.pitch());
            if(edge.on()){
                voices.merge(voice,1,Integer::sum);
                return totals.merge(destination,1,Integer::sum)==1;
            }
            Integer held=voices.get(voice);if(held==null)return false;
            if(held==1)voices.remove(voice);else voices.put(voice,held-1);
            int remaining=totals.getOrDefault(destination,1)-1;
            if(remaining<=0){totals.remove(destination);return true;}
            totals.put(destination,remaining);return false;
        }
        /** Remove only the dead generation's voices and pedal state. Release a
         * synth pitch only when no other physical source still holds it. */
        List<MonitorRelease> releaseSource(Source source){
            sustain.remove(source);
            var releases=new ArrayList<MonitorRelease>();
            var it=voices.entrySet().iterator();
            while(it.hasNext()){
                var entry=it.next();var voice=entry.getKey();
                if(!voice.source().equals(source))continue;
                var dest=new Destination(voice.track(),voice.pitch());
                int remaining=totals.getOrDefault(dest,0)-entry.getValue();
                if(remaining<=0){totals.remove(dest);releases.add(new MonitorRelease(dest.track(),dest.pitch()));}
                else totals.put(dest,remaining);
                it.remove();
            }
            return List.copyOf(releases);
        }
        void clear(){sustain.clear();voices.clear();totals.clear();}
    }
    private StudioMusicalRouting(){}
}
