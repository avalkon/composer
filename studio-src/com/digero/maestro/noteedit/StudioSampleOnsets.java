package com.digero.maestro.noteedit;

import com.digero.common.abc.LotroInstrument;
import com.digero.maestro.abc.ChordLimitReport;
import com.digero.maestro.abc.TimingLimitReport;
import java.util.*;
import static java.util.Map.entry;

/** Optional compensation for the measured leading silence of LOTRO samples.
 * Keys are the actual LOTRO sample/ABC MIDI keys, not Studio's octave-shifted
 * sounding pitches. Values are milliseconds from the supplied upstream table.
 * Never edit the project or the SoundFont; only schedule performance note-ons. */
final class StudioSampleOnsets {
    private StudioSampleOnsets(){}
    private static final Map<LotroInstrument,Map<Integer,Integer>> DELAYS=Map.ofEntries(
        entry(LotroInstrument.BARDIC_FIDDLE,Map.ofEntries(entry(58,68),entry(59,10),entry(61,10),entry(64,18),entry(66,40),entry(67,16),entry(68,26),entry(69,30),entry(72,12))),
        entry(LotroInstrument.BASIC_BAGPIPE,Map.ofEntries(entry(48,34),entry(49,30),entry(50,78),entry(51,22),entry(52,20),entry(60,14),entry(61,12),entry(62,36))),
        entry(LotroInstrument.BASIC_BASSOON,Map.ofEntries(entry(36,40),entry(38,14),entry(39,20),entry(40,26),entry(42,16),entry(43,12),entry(44,20),entry(47,22),entry(48,10),entry(53,16),entry(55,20),entry(57,16))),
        entry(LotroInstrument.BASIC_CLARINET,Map.ofEntries(entry(57,10),entry(58,12),entry(60,12),entry(62,26),entry(64,14),entry(67,10),entry(68,18),entry(71,18),entry(72,12))),
        entry(LotroInstrument.BASIC_FIDDLE,Map.ofEntries(entry(36,30),entry(37,18),entry(38,20),entry(39,34),entry(40,22),entry(41,10),entry(42,22),entry(43,28),entry(45,18),entry(46,44),entry(47,42),entry(48,44),entry(54,18),entry(55,20),entry(60,20))),
        entry(LotroInstrument.BASIC_FLUTE,Map.ofEntries(entry(36,42),entry(38,24),entry(45,24),entry(56,20),entry(69,24),entry(70,48))),
        entry(LotroInstrument.BASIC_HORN,Map.of(63,18)),
        entry(LotroInstrument.BASIC_LUTE,Map.of(45,14)),
        entry(LotroInstrument.BASIC_PIBGORN,Map.ofEntries(entry(36,24),entry(37,24),entry(46,24),entry(48,12),entry(58,10),entry(67,14))),
        entry(LotroInstrument.BRUSQUE_BASSOON,Map.ofEntries(entry(36,14),entry(37,16),entry(40,12),entry(41,12),entry(42,12),entry(44,10),entry(47,12),entry(56,16))),
        entry(LotroInstrument.LONELY_MOUNTAIN_BASSOON,Map.of(36,10,45,10,46,12)),
        entry(LotroInstrument.LONELY_MOUNTAIN_FIDDLE,Map.ofEntries(entry(36,22),entry(37,36),entry(38,12),entry(50,12),entry(51,18),entry(52,26),entry(54,12),entry(64,54),entry(65,16),entry(69,84),entry(72,106))),
        entry(LotroInstrument.LUTE_OF_AGES,Map.of(61,10,62,10,63,14,64,12)),
        entry(LotroInstrument.MISTY_MOUNTAIN_HARP,Map.of(45,12)),
        entry(LotroInstrument.SPRIGHTLY_FIDDLE,Map.of(65,16,66,12))
    );
    static int delayMillis(LotroInstrument instrument,int samplePitch){
        return DELAYS.getOrDefault(instrument,Map.of()).getOrDefault(samplePitch,0);
    }
    static int entryCount(){return DELAYS.values().stream().mapToInt(Map::size).sum();}
    record Plan(Map<UUID,Long> starts,int requested){
        Plan { starts=Map.copyOf(starts); }
        long start(EditableNote note){return starts.getOrDefault(note.id(),note.start());}
        int applied(){return starts.size();}
    }
    static final Plan NONE=new Plan(Map.of(),0);
    /** Clock in actual elapsed microseconds (including tempo changes). */
    private static boolean spaced(StudioTempoMap tempo,long before,long after){
        return after>before&&tempo.microsAt(after)-tempo.microsAt(before)>=TimingLimitReport.MIN_MICROS-1e-6;
    }
    private static boolean abcBoundary(StudioTempoMap tempo,long at,long bar){
        if(bar<=0)return true;
        long left=at/bar*bar,right=left+bar;
        return at==left||(spaced(tempo,left,at)&&spaced(tempo,at,right));
    }
    private static boolean crosses(long from,long to,long boundary){return from<boundary&&boundary<=to;}
    /** Chronological, deterministic groups. Try all eligible shifts at a
     * shared authored onset first (equal-delay chords stay together). If
     * unsafe, try whole equal-delay subgroups against the remaining chord.
     * Never merge two independently authored attacks or invent a partial
     * delay. A pre-existing rapid attack may remain but cannot be worsened. */
    static Plan plan(StudioProject.Track track,List<EditableNote> ordered,StudioTempoMap tempo,long abcBar,long... boundaries){
        var instrument=track.instrument();
        if(!DELAYS.containsKey(instrument)||ordered.isEmpty())return NONE;
        Map<UUID,Long> shifted=new HashMap<>();
        long[] priorEnds=new long[128];long previousLast=-1;int requested=0;
        var lanes=track.automationLanes();
        for(int i=0;i<ordered.size();){
            long authored=ordered.get(i).start();int j=i+1;
            while(j<ordered.size()&&ordered.get(j).start()==authored)j++;
            var notes=ordered.subList(i,j);
            var candidates=new TreeMap<Long,List<EditableNote>>();
            for(var n:notes){
                int delay=delayMillis(instrument,StudioIO.lotroPitch(track,n.pitch()));
                if(delay==0||!StudioIO.playable(track,n.pitch()))continue;
                requested++;
                double desired=tempo.microsAt(authored)-delay*1000.0;
                if(desired<0)continue; // no negative tick / artificial count-in
                long target=tempo.tickAtMicros(desired);
                if(target>=authored||target<priorEnds[n.pitch()]||(previousLast>=0&&!spaced(tempo,previousLast,target)))continue;
                boolean blocked=false;
                for(long boundary:boundaries)if(crosses(target,authored,boundary)){blocked=true;break;}
                if(blocked||!abcBoundary(tempo,target,abcBar))continue;
                // Don't anticipate a controller change that sets the authored
                // attack's level, pan, bend, etc.; live and WAV share this rule.
                for(int cc:lanes)if(track.controlAt(cc,target)!=track.controlAt(cc,authored)){blocked=true;break;}
                if(!blocked)candidates.computeIfAbsent(target,k->new ArrayList<>()).add(n);
            }
            var accepted=new TreeMap<Long,List<EditableNote>>();
            if(!candidates.isEmpty()){
                if(safe(tempo,candidates,notes.size(),authored,priorEnds))accepted.putAll(candidates);
                else for(var e:candidates.entrySet()){
                    accepted.put(e.getKey(),e.getValue());
                    if(!safe(tempo,accepted,notes.size(),authored,priorEnds))accepted.remove(e.getKey());
                }
            }
            int moved=0;
            for(var e:accepted.entrySet())for(var n:e.getValue()){shifted.put(n.id(),e.getKey());moved++;}
            previousLast=moved==notes.size()?accepted.lastKey():authored;
            for(var n:notes)priorEnds[n.pitch()]=Math.max(priorEnds[n.pitch()],n.end());
            i=j;
        }
        return new Plan(shifted,requested);
    }
    private static boolean safe(StudioTempoMap tempo,NavigableMap<Long,List<EditableNote>> groups,int total,long authored,long[] priorEnds){
        long previous=-1;int count=0;var earlyPitches=new BitSet(128);
        for(var e:groups.entrySet()){
            long at=e.getKey();
            if(previous>=0&&!spaced(tempo,previous,at))return false;
            count+=e.getValue().size();
            // Advancing a note must not create an over-limit chord while
            // previous pitches are held. Note ends themselves stay authored.
            for(var n:e.getValue())earlyPitches.set(n.pitch());
            int active=earlyPitches.cardinality();
            for(int pitch=0;pitch<128;pitch++)if(priorEnds[pitch]>at&&!earlyPitches.get(pitch))active++;
            if(active>ChordLimitReport.LIMIT)return false;
            previous=at;
        }
        return count==total||spaced(tempo,previous,authored);
    }
}
