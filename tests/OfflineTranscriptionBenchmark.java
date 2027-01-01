package com.digero.maestro.guitar;

import javax.sound.midi.*;
import java.nio.file.Path;
import java.util.*;

/** Headless A/B benchmark, no device, UI or non-JDK dependency.
 * Supply a reference MIDI track and an independently established time offset. */
public final class OfflineTranscriptionBenchmark {
    record Attack(int pitch,double seconds){}
    private record Tempo(long tick,int mpq){}
    private record TempoPoint(long tick,int mpq,double seconds){}
    private OfflineTranscriptionBenchmark(){}
    static List<Attack> reference(Sequence sequence,int track,double offset){
        if(sequence.getDivisionType()!=Sequence.PPQ)throw new IllegalArgumentException("Reference must use PPQ timing");
        if(track<0||track>=sequence.getTracks().length||!Double.isFinite(offset))throw new IllegalArgumentException("Invalid reference track or offset");
        var tempos=new ArrayList<Tempo>();
        for(var t:sequence.getTracks())for(int i=0;i<t.size();i++){
            var e=t.get(i);
            if(e.getMessage() instanceof MetaMessage m&&m.getType()==0x51&&m.getData().length==3){
                byte[] b=m.getData();int mpq=(b[0]&255)<<16|(b[1]&255)<<8|(b[2]&255);
                if(mpq>0)tempos.add(new Tempo(e.getTick(),mpq));
            }
        }
        tempos.sort(Comparator.comparingLong(Tempo::tick));
        var map=new ArrayList<TempoPoint>();map.add(new TempoPoint(0,500000,0));
        double resolution=sequence.getResolution();
        for(var tempo:tempos){
            var previous=map.getLast();
            double seconds=previous.seconds()+(tempo.tick()-previous.tick())*previous.mpq()/resolution/1e6;
            map.add(new TempoPoint(tempo.tick(),tempo.mpq(),seconds));
        }
        var result=new ArrayList<Attack>();var selected=sequence.getTracks()[track];int cursor=0;
        for(int i=0;i<selected.size();i++){
            var e=selected.get(i);
            while(cursor+1<map.size()&&map.get(cursor+1).tick()<=e.getTick())cursor++;
            if(e.getMessage() instanceof ShortMessage m&&m.getCommand()==ShortMessage.NOTE_ON&&m.getData2()>0){
                var p=map.get(cursor);
                result.add(new Attack(m.getData1(),offset+p.seconds()+(e.getTick()-p.tick())*p.mpq()/resolution/1e6));
            }
        }
        return List.copyOf(result);
    }
    /** Chronological matching within each pitch maximizes cardinality for
     * a symmetric fixed onset tolerance. Never match an attack twice. */
    static int matches(List<Attack> detected,List<Attack> expected,double tolerance){
        if(!Double.isFinite(tolerance)||tolerance<0)throw new IllegalArgumentException("Invalid tolerance");
        int count=0;
        for(int pitch=0;pitch<128;pitch++){
            final int n=pitch;
            double[] a=detected.stream().filter(e->e.pitch()==n).mapToDouble(Attack::seconds).sorted().toArray();
            double[] b=expected.stream().filter(e->e.pitch()==n).mapToDouble(Attack::seconds).sorted().toArray();
            int i=0,j=0;
            while(i<a.length&&j<b.length){
                double d=a[i]-b[j];
                if(Math.abs(d)<=tolerance+1e-9){count++;i++;j++;}
                else if(d<0)i++;else j++;
            }
        }
        return count;
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=7){
            System.err.println("Usage: OfflineTranscriptionBenchmark <audio.wav> <profile> <1-based audio channel> <polyphonic true/false> <reference.mid> <0-based MIDI track> <offset seconds>");
            return;
        }
        var path=Path.of(args[0]);var profile=OfflineTranscriber.Profile.valueOf(args[1].toUpperCase(Locale.ROOT));
        if(!args[3].equalsIgnoreCase("true")&&!args[3].equalsIgnoreCase("false"))throw new IllegalArgumentException("Choose true or false for polyphonic");
        var settings=new OfflineTranscriber.Settings(profile,Boolean.parseBoolean(args[3]),Integer.parseInt(args[2])-1,.008);
        double offset=Double.parseDouble(args[6]);
        var expected=reference(MidiSystem.getSequence(Path.of(args[4]).toFile()),Integer.parseInt(args[5]),offset);
        System.out.printf(Locale.ROOT,"Reference attacks: %d; fixed offset: %.6f s; gate: %.3f%n",expected.size(),offset,settings.gate());
        System.out.println("method,detected,tolerance_ms,matches,precision,recall,f1");
        for(var quality:OfflineTranscriber.Quality.values()){
            var result=OfflineTranscriber.translate(path,settings,0,Long.MAX_VALUE,quality,()->false,p->{});
            var detected=result.notes().stream().map(n->new Attack(n.pitch(),result.seconds(n.startSample()))).toList();
            for(int ms:new int[]{25,50,75,100,125,250}){
                int m=matches(detected,expected,ms/1000.0);
                double precision=detected.isEmpty()?0:m/(double)detected.size(),recall=expected.isEmpty()?0:m/(double)expected.size();
                double f1=detected.size()+expected.size()==0?0:2.0*m/(detected.size()+expected.size());
                System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%.6f,%.6f,%.6f%n",quality.name(),detected.size(),ms,m,precision,recall,f1);
            }
        }
    }
}
