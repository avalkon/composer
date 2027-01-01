package com.digero.maestro.guitar;

import javax.sound.midi.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Reference-note scoring with a fixed externally supplied alignment.
 * MIDI note-off times, not an acoustic decay threshold, define releases. */
final class BasicPitchReferenceScorer implements AutoCloseable {
    static final int[] TOLERANCES={25,50,75,100,125,250};
    record Note(int pitch,double start,double end){}
    record Reference(Path midi,int track,double offset,List<Note> notes,int bends){}
    private record Tempo(long tick,int mpq,double seconds){}
    private record Pending(int pitch,double start){}
    record Score(long detected,long reference,long matched,long releaseMatched,double attackAbs,double releaseAbs,
                 double attackSigned,long early,long late){
        long exact(){return matched-early-late;}
        Score plus(Score b){return new Score(detected+b.detected,reference+b.reference,matched+b.matched,releaseMatched+b.releaseMatched,attackAbs+b.attackAbs,releaseAbs+b.releaseAbs,
                attackSigned+b.attackSigned,early+b.early,late+b.late);}
    }
    private record Key(String mode,int tolerance,String group){}
    private static final String TIMING_COLUMNS=",attack_mean_signed_ms,attack_early,attack_exact,attack_late";
    private final Map<String,Reference> references;
    private final BufferedWriter perTake,unmatched,pairs,alignmentReport,adjusted;
    private final Map<Key,Score> adjustedTotals=new LinkedHashMap<>();
    private final Path output;
    private final Map<Key,Score> totals=new LinkedHashMap<>();
    private final Map<Key,Integer> takes=new LinkedHashMap<>();
    private BasicPitchReferenceScorer(Map<String,Reference> references,Path output)throws IOException{
        this.references=references;this.output=output;
        perTake=Files.newBufferedWriter(output.resolve("reference-scores.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        unmatched=Files.newBufferedWriter(output.resolve("reference-unmatched-125ms.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        pairs=Files.newBufferedWriter(output.resolve("reference-matched-125ms.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        alignmentReport=Files.newBufferedWriter(output.resolve("reference-alignment.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        adjusted=Files.newBufferedWriter(output.resolve("reference-adjusted-scores.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        alignmentReport.write("id,file,mode,profile,offset_seconds,matched_125ms,median_signed_ms,mad_ms,stddev_ms,acc6b_matches,correction_ms,status\n");
        adjusted.write("id,file,mode,profile,offset_seconds,pitch_bend_events,correction_ms,tolerance_ms,detected,reference,matched,extra,missed,precision,recall,f1,attack_plus_release_matches,attack_plus_release_f1,attack_mae_ms,release_mae_ms"+TIMING_COLUMNS+"\n");
        pairs.write("id,mode,pitch,reference_start_seconds,detected_start_seconds,attack_signed_ms\n");
        perTake.write("id,file,mode,profile,offset_seconds,pitch_bend_events,tolerance_ms,detected,reference,matched,extra,missed,precision,recall,f1,attack_plus_release_matches,attack_plus_release_f1,attack_mae_ms,release_mae_ms"+TIMING_COLUMNS+"\n");
        try(var mapping=Files.newBufferedWriter(output.resolve("reference-mapping.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            mapping.write("file,midi_file,track,offset_seconds,reference_notes,pitch_bend_events\n");
            for(var entry:references.entrySet()){
                var ref=entry.getValue();
                mapping.write(BasicPitchCorpusBenchmark.csv(entry.getKey())+","+BasicPitchCorpusBenchmark.csv(ref.midi().getFileName().toString())+","+ref.track()+","+ref.offset()+","+ref.notes().size()+","+ref.bends()+"\n");
            }
        }
        unmatched.write("id,mode,kind,pitch,start_seconds,end_seconds\n");
    }
    static Map<String,Reference> load(Path manifest,List<Path> sources)throws Exception{
        var result=new LinkedHashMap<String,Reference>();
        var available=new HashSet<String>();for(Path p:sources)available.add(p.getFileName().toString());
        Path path=manifest.toAbsolutePath().normalize();int lineNo=0;
        for(String line:Files.readAllLines(path,StandardCharsets.UTF_8)){
            lineNo++;if(line.isBlank()||line.startsWith("#"))continue;
            String[] fields=line.split("\t",-1);
            if(result.isEmpty()&&line.equals("wav\tmidi\ttrack\toffset_seconds"))continue;
            if(fields.length!=4||!available.contains(fields[0])||fields[1].isBlank()||result.containsKey(fields[0]))
                throw new IOException("Invalid/duplicate/unknown reference manifest entry at line "+lineNo);
            Path midi=path.getParent().resolve(fields[1]).normalize();
            int track=Integer.parseInt(fields[2]);double offset=Double.parseDouble(fields[3]);
            if(!Double.isFinite(offset))throw new IOException("Non-finite reference offset");
            var ref=read(MidiSystem.getSequence(midi.toFile()),midi,track,offset);
            if(ref.notes().isEmpty())throw new IOException("No reference notes in "+midi+" track "+track);
            result.put(fields[0],ref);
        }
        if(result.isEmpty())throw new IOException("Reference manifest has no paired recordings");
        return result;
    }
    static BasicPitchReferenceScorer open(Map<String,Reference> references,Path output)throws IOException{
        return new BasicPitchReferenceScorer(references,output);
    }
    static Reference read(Sequence sequence,Path midi,int track,double offset)throws IOException{
        if(sequence.getDivisionType()!=Sequence.PPQ||track<0||track>=sequence.getTracks().length||!Double.isFinite(offset))
            throw new IOException("Reference requires PPQ MIDI, valid track and finite offset");
        var changes=new ArrayList<Tempo>();
        for(var t:sequence.getTracks())for(int i=0;i<t.size();i++){
            var e=t.get(i);
            if(e.getMessage() instanceof MetaMessage mm&&mm.getType()==0x51&&mm.getData().length==3){
                byte[] a=mm.getData();int mpq=(a[0]&255)<<16|(a[1]&255)<<8|(a[2]&255);
                if(mpq>0)changes.add(new Tempo(e.getTick(),mpq,0));
            }
        }
        changes.sort(Comparator.comparingLong(Tempo::tick));
        var tempos=new ArrayList<Tempo>();tempos.add(new Tempo(0,500000,0));
        for(var change:changes){
            var prev=tempos.getLast();
            tempos.add(new Tempo(change.tick(),change.mpq(),prev.seconds()+(change.tick()-prev.tick())*(double)prev.mpq()/sequence.getResolution()/1e6));
        }
        var active=new HashMap<Integer,ArrayDeque<Pending>>();var notes=new ArrayList<Note>();int bends=0,cursor=0;
        var selected=sequence.getTracks()[track];
        for(int i=0;i<selected.size();i++){
            var e=selected.get(i);
            while(cursor+1<tempos.size()&&tempos.get(cursor+1).tick()<=e.getTick())cursor++;
            var tempo=tempos.get(cursor);
            double seconds=offset+tempo.seconds()+(e.getTick()-tempo.tick())*(double)tempo.mpq()/sequence.getResolution()/1e6;
            if(e.getMessage() instanceof ShortMessage mm){
                int command=mm.getCommand(),pitch=mm.getData1(),key=mm.getChannel()*128+pitch;
                if(command==ShortMessage.PITCH_BEND)bends++;
                if(command==ShortMessage.NOTE_ON&&mm.getData2()>0){
                    active.computeIfAbsent(key,k->new ArrayDeque<>()).addLast(new Pending(pitch,seconds));
                }else if(command==ShortMessage.NOTE_OFF||command==ShortMessage.NOTE_ON&&mm.getData2()==0){
                    var queue=active.get(key);
                    if(queue==null||queue.isEmpty())throw new IOException("Unpaired MIDI note-off in "+midi+" track "+track);
                    var start=queue.removeFirst();
                    if(seconds<=start.start())throw new IOException("Nonpositive reference duration in "+midi);
                    notes.add(new Note(start.pitch(),start.start(),seconds));
                }
            }
        }
        if(active.values().stream().anyMatch(q->!q.isEmpty()))throw new IOException("Unclosed MIDI note in "+midi);
        notes.sort(Comparator.comparingDouble(Note::start).thenComparingInt(Note::pitch));
        return new Reference(midi,track,offset,List.copyOf(notes),bends);
    }
    @FunctionalInterface interface Unmatched{void accept(String kind,Note note)throws IOException;}
    @FunctionalInterface interface Matched{void accept(Note detected,Note reference,double signed)throws IOException;}
    static Score score(List<Note> detected,List<Note> reference,double tolerance,Unmatched report)throws IOException{
        return score(detected,reference,tolerance,report,null);
    }
    private static Score score(List<Note> detected,List<Note> reference,double tolerance,Unmatched report,Matched pair)throws IOException{
        long matched=0,releases=0,early=0,late=0;double attackError=0,releaseError=0,signed=0;
        for(int pitch=0;pitch<128;pitch++){
            final int p=pitch;
            var a=detected.stream().filter(n->n.pitch()==p).sorted(Comparator.comparingDouble(Note::start)).toList();
            var b=reference.stream().filter(n->n.pitch()==p).sorted(Comparator.comparingDouble(Note::start)).toList();
            int i=0,j=0;
            while(i<a.size()&&j<b.size()){
                var x=a.get(i);var y=b.get(j);double diff=x.start()-y.start();
                if(Math.abs(diff)<=tolerance+1e-9){
                    matched++;attackError+=Math.abs(diff);double error=Math.abs(x.end()-y.end());releaseError+=error;
                    double delta=Math.abs(diff)<=1e-9?0:diff;
                    signed+=delta;
                    if(delta<0)early++;else if(delta>0)late++;
                    if(pair!=null)pair.accept(x,y,delta);
                    if(error<=Math.max(.05,.2*(y.end()-y.start()))+1e-9)releases++;
                    i++;j++;
                }else if(diff<0){if(report!=null)report.accept("extra",x);i++;}
                else{if(report!=null)report.accept("missed",y);j++;}
            }
            if(report!=null){while(i<a.size())report.accept("extra",a.get(i++));while(j<b.size())report.accept("missed",b.get(j++));}
        }
        return new Score(detected.size(),reference.size(),matched,releases,attackError,releaseError,signed,early,late);
    }
    private static double ratio(long a,long b){return b==0?0:(double)a/b;}
    private static String metrics(Score s){
        return String.format(Locale.ROOT,"%d,%d,%d,%d,%d,%.9f,%.9f,%.9f,%d,%.9f,%s,%s,%s,%d,%d,%d",
            s.detected(),s.reference(),s.matched(),s.detected()-s.matched(),s.reference()-s.matched(),
            ratio(s.matched(),s.detected()),ratio(s.matched(),s.reference()),ratio(2*s.matched(),s.detected()+s.reference()),
            s.releaseMatched(),ratio(2*s.releaseMatched(),s.detected()+s.reference()),
            s.matched()==0?"":String.format(Locale.ROOT,"%.6f",1000*s.attackAbs()/s.matched()),
            s.matched()==0?"":String.format(Locale.ROOT,"%.6f",1000*s.releaseAbs()/s.matched()),
            s.matched()==0?"":String.format(Locale.ROOT,"%.6f",1000*s.attackSigned()/s.matched()),
            s.early(),s.exact(),s.late());
    }
    // ACC7d. One diagnostic correction per recording, shared by every mode.
    // Estimate it from the fixed ACC6b matches only. Never change a reference,
    // the translation, or the existing fixed-alignment reports.
    record Alignment(int count,double seconds){
        String status(){return count<5?"insufficient_matches":"estimated";}
    }
    private static double median(double[] values){
        if(values.length==0)return Double.NaN;
        Arrays.sort(values);
        return (values[(values.length-1)/2]+values[values.length/2])/2;
    }
    private static String ms(double seconds){
        return Double.isFinite(seconds)?String.format(Locale.ROOT,"%.6f",1000*seconds):"";
    }
    private static List<Note> notes(OfflineTranscriber.Result result){
        return result.notes().stream().map(n->new Note(n.pitch(),result.seconds(n.startSample()),result.seconds(n.endSample()))).toList();
    }
    Alignment alignment(String file,OfflineTranscriber.Result baseline)throws IOException{
        var ref=references.get(file);
        if(ref==null)return new Alignment(0,0);
        var errors=new ArrayList<Double>();
        score(notes(baseline),ref.notes(),.125,null,(x,y,delta)->errors.add(delta));
        return new Alignment(errors.size(),errors.size()<5?0:median(errors.stream().mapToDouble(Double::doubleValue).toArray()));
    }
    void record(String id,String file,String mode,String profile,OfflineTranscriber.Result result)throws IOException{
        record(id,file,mode,profile,result,new Alignment(0,0));
    }
    void record(String id,String file,String mode,String profile,OfflineTranscriber.Result result,Alignment alignment)throws IOException{
        var ref=references.get(file);if(ref==null)return;
        var detected=notes(result);
        var shifted=detected.stream().map(n->new Note(n.pitch(),n.start()-alignment.seconds(),n.end()-alignment.seconds())).toList();
        var errors=new ArrayList<Double>();
        String prefix=id+","+BasicPitchCorpusBenchmark.csv(file)+","+mode+","+profile+","+ref.offset()+",";
        for(int ms:TOLERANCES){
            var fixed=score(detected,ref.notes(),ms/1000.0,ms==125?(kind,n)->unmatched.write(String.format(Locale.ROOT,"%s,%s,%s,%d,%.9f,%.9f%n",id,mode,kind,n.pitch(),n.start(),n.end())):null,
                    ms==125?(x,y,delta)->{
                        errors.add(delta);
                        pairs.write(String.format(Locale.ROOT,"%s,%s,%d,%.9f,%.9f,%.6f%n",id,mode,x.pitch(),y.start(),x.start(),1000*delta));
                    }:null);
            var diagnostic=alignment.seconds()==0?fixed:score(shifted,ref.notes(),ms/1000.0,null);
            perTake.write(prefix+ref.bends()+","+ms+","+metrics(fixed)+"\n");
            adjusted.write(prefix+ref.bends()+","+ms(alignment.seconds())+","+ms+","+metrics(diagnostic)+"\n");
            for(String group:List.of("all",ref.bends()>0?"with_pitch_bend":"without_pitch_bend")){
                var key=new Key(mode,ms,group);
                totals.merge(key,fixed,Score::plus);adjustedTotals.merge(key,diagnostic,Score::plus);takes.merge(key,1,Integer::sum);
            }
        }
        double middle=median(errors.stream().mapToDouble(Double::doubleValue).toArray());
        double mad=median(errors.stream().mapToDouble(x->Math.abs(x-middle)).toArray());
        double mean=errors.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
        double sd=Math.sqrt(errors.stream().mapToDouble(x->(x-mean)*(x-mean)).average().orElse(Double.NaN));
        alignmentReport.write(prefix+errors.size()+","+ms(middle)+","+ms(mad)+","+ms(sd)+","+alignment.count()+","+ms(alignment.seconds())+","+alignment.status()+"\n");
    }
    @Override public void close()throws IOException{
        try(perTake;unmatched;pairs;alignmentReport;adjusted){ /* flush the per-take reports */ }
        aggregate("reference-aggregate.csv",totals);
        aggregate("reference-adjusted-aggregate.csv",adjustedTotals);
    }
    private void aggregate(String filename,Map<Key,Score> scores)throws IOException{
        try(var out=Files.newBufferedWriter(output.resolve(filename),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            out.write("mode,tolerance_ms,group,recordings,detected,reference,matched,extra,missed,precision,recall,f1,attack_plus_release_matches,attack_plus_release_f1,attack_mae_ms,release_mae_ms"+TIMING_COLUMNS+"\n");
            for(var entry:scores.entrySet()){
                var k=entry.getKey();out.write(k.mode()+","+k.tolerance()+","+k.group()+","+takes.get(k)+","+metrics(entry.getValue())+"\n");
            }
        }
    }
}
