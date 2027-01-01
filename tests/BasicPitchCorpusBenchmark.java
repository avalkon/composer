package com.digero.maestro.guitar;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Unlabelled corpus comparison: agreement with NEURAL is not accuracy.
 * Run on a local WAV directory; never modifies or publishes source audio. */
public final class BasicPitchCorpusBenchmark {
    private BasicPitchCorpusBenchmark(){}
    private record Run(BasicPitchTranscriber.Mode mode,OfflineTranscriber.Result result,double seconds,boolean reused){}
    static String csv(String s){return "\""+s.replace("\"","\"\"")+"\"";}
    static OfflineTranscriber.Profile profile(String choice,String file){
        if(!choice.equalsIgnoreCase("auto"))return OfflineTranscriber.Profile.valueOf(choice.toUpperCase(Locale.ROOT));
        String lower=file.toLowerCase(Locale.ROOT);
        if(lower.contains("live bass midi"))return OfflineTranscriber.Profile.BASS;
        if(lower.contains("carvin"))return OfflineTranscriber.Profile.GUITAR;
        return OfflineTranscriber.Profile.GENERAL;
    }
    static List<BasicPitchTranscriber.Mode> order(){
        var modes=new ArrayList<>(List.of(BasicPitchTranscriber.Mode.values()));
        modes.remove(BasicPitchTranscriber.Mode.CONTOURS);
        modes.addFirst(BasicPitchTranscriber.Mode.CONTOURS);
        return List.copyOf(modes);
    }
    private static String hash(Path path)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(path)){byte[] buffer=new byte[65536];int count;while((count=in.read(buffer))!=-1)digest.update(buffer,0,count);}
        return HexFormat.of().formatHex(digest.digest());
    }
    private static List<OfflineTranscriptionBenchmark.Attack> attacks(OfflineTranscriber.Result result){
        return result.notes().stream().map(n->new OfflineTranscriptionBenchmark.Attack(n.pitch(),result.seconds(n.startSample()))).toList();
    }
    static double agreement(int matches,int detected,int baseline){
        return detected+baseline==0?1.0:2.0*matches/(detected+baseline);
    }
    private static void writeNotes(Path out,OfflineTranscriber.Result result)throws IOException{
        try(var w=Files.newBufferedWriter(out,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            w.write("pitch,start_seconds,end_seconds,velocity\n");
            for(var n:result.notes())w.write(String.format(Locale.ROOT,"%d,%.9f,%.9f,%d%n",n.pitch(),result.seconds(n.startSample()),result.seconds(n.endSample()),n.velocity()));
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2)throw new IllegalArgumentException("Usage: BasicPitchCorpusBenchmark <WAV directory> <new output directory> [auto|general|bass|guitar|voice] [--diagnostics] [--references manifest.tsv] [--amplitude value] [--minimum-ms value] [--onset-threshold value] [--frame-threshold value]");
        boolean diagnostic=false;Path manifest=null;double amplitude=.50,minimumMs=127.7;
        float onsetThreshold=BasicPitchDecoder.ONSET_THRESHOLD,frameThreshold=BasicPitchDecoder.FRAME_THRESHOLD;
        String choice="auto";int at=2;
        if(at<args.length&&!args[at].startsWith("--"))choice=args[at++];
        while(at<args.length){
            String flag=args[at++];
            if(!flag.equals("--diagnostics")&&at==args.length)throw new IllegalArgumentException("Missing value for "+flag);
            switch(flag){
                case "--diagnostics" -> diagnostic=true;
                case "--references" -> manifest=Path.of(args[at++]);
                case "--amplitude" -> amplitude=Double.parseDouble(args[at++]);
                case "--minimum-ms" -> minimumMs=Double.parseDouble(args[at++]);
                case "--onset-threshold" -> onsetThreshold=Float.parseFloat(args[at++]);
                case "--frame-threshold" -> frameThreshold=Float.parseFloat(args[at++]);
                default -> throw new IllegalArgumentException("Unknown option "+flag);
            }
        }
        if(!Double.isFinite(amplitude)||amplitude<0||amplitude>1||!Double.isFinite(minimumMs)||minimumMs<0||minimumMs>2000)
            throw new IllegalArgumentException("Invalid amplitude or minimum duration");
        if(!(onsetThreshold>0&&onsetThreshold<=1&&frameThreshold>0&&frameThreshold<=1))
            throw new IllegalArgumentException("Decoder thresholds must be above 0 and at most 1");
        Path input=Path.of(args[0]).toRealPath(),output=Path.of(args[1]).toAbsolutePath().normalize();
         profile(choice,""); // validate before creating output
        if(!Files.isDirectory(input))throw new IOException("Input must be a directory");
        List<Path> sources;
        try(var files=Files.list(input)){
            sources=files.filter(Files::isRegularFile).filter(p->p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav")).sorted().toList();
        }
        if(sources.isEmpty())throw new IOException("No WAV files found");
        var references=manifest==null?null:BasicPitchReferenceScorer.load(manifest,sources);
        if(references!=null)System.out.println("Reference pairs: "+references.size()+"/"+sources.size()+" (unmapped takes are unscored)");
        Files.createDirectory(output); // refuse existing output; no overwrite
        Files.writeString(output.resolve("settings.txt"),"profile="+choice+"\namplitude="+amplitude+"\nminimum_ms="+minimumMs+"\nonset_threshold="+onsetThreshold+"\nframe_threshold="+frameThreshold+"\nchannel=1\npolyphonic=true\ngate=0.008\nmodel_sha256="+BasicPitchTranscriber.MODEL_SHA256+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        int failures=0;
        try(var summary=Files.newBufferedWriter(output.resolve("summary.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            var errors=Files.newBufferedWriter(output.resolve("errors.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            var details=diagnostic?Files.newBufferedWriter(output.resolve("diagnostics.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW):null;
            var counts=diagnostic?Files.newBufferedWriter(output.resolve("diagnostic-counts.csv"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW):null;
            var scorer=references==null?null:BasicPitchReferenceScorer.open(references,output)){
            if(diagnostic){
                details.write("id,mode,stage,reason,pitch,start_sample,end_sample,activation,related_pitch,evidence\n");
                counts.write("id,mode,stage,reason,count\n");
            }
            summary.write("id,file,source_sha256,profile,mode,notes,audio_seconds,elapsed_seconds,inference_reused,baseline_notes,baseline_matches_25ms,baseline_matches_50ms,baseline_matches_125ms,baseline_agreement_50ms,notes_csv\n");
            errors.write("id,file,error\n");
            int index=0;
            for(Path path:sources){
                String id=String.format(Locale.ROOT,"%03d",++index),file=path.getFileName().toString();
                var profile=profile(choice,file);var settings=new OfflineTranscriber.Settings(profile,true,0,.008);
                System.out.printf(Locale.ROOT,"[%d/%d] %s (%s)%n",index,sources.size(),file,profile);
                try(var comparison=new BasicPitchTranscriber.Comparison()){
                    String digest=hash(path);var runs=new ArrayList<Run>();
                    for(var mode:order()){
                        var diag=diagnostic?new BasicPitchDiagnostics():null;
                        long start=System.nanoTime();
                        var result=comparison.translate(path,settings,0,Long.MAX_VALUE,null,amplitude,minimumMs,onsetThreshold,frameThreshold,mode,()->false,p->{},diag);
                        double elapsed=(System.nanoTime()-start)/1e9;
                        runs.add(new Run(mode,result,elapsed,comparison.reusedInference()));
                        if(diag!=null){
                            for(var row:diag.rows())details.write(id+","+mode.name()+","+row.stage()+","+row.reason()+","+
                                (row.pitch()<0?"":row.pitch())+","+row.start()+","+row.end()+","+
                                (Double.isNaN(row.activation())?"":row.activation())+","+(row.relatedPitch()<0?"":row.relatedPitch())+","+csv(row.evidence())+"\n");
                            for(var entry:diag.counts().entrySet())counts.write(id+","+mode.name()+","+entry.getKey().stage()+","+entry.getKey().reason()+","+entry.getValue()+"\n");
                            counts.write(id+","+mode.name()+",diagnostics,dropped_detail_rows,"+diag.dropped()+"\n");
                            details.flush();counts.flush();
                        }
                        System.out.printf(Locale.ROOT,"  %s: %d notes, %.2fs, reused=%s%n",mode.name(),result.notes().size(),elapsed,comparison.reusedInference());
                    }
                    if(!digest.equals(hash(path)))throw new IOException("Source bytes changed during comparison");
                    var baseline=attacks(runs.stream().filter(r->r.mode()==BasicPitchTranscriber.Mode.NEURAL).findFirst().orElseThrow().result());
                    for(var run:runs){
                        var result=run.result();var detected=attacks(result);
                        int m25=OfflineTranscriptionBenchmark.matches(detected,baseline,.025),m50=OfflineTranscriptionBenchmark.matches(detected,baseline,.050),m125=OfflineTranscriptionBenchmark.matches(detected,baseline,.125);
                        String noteFile=id+"-"+run.mode().name().toLowerCase(Locale.ROOT)+".csv";
                        writeNotes(output.resolve(noteFile),result);
                        summary.write(String.format(Locale.ROOT,"%s,%s,%s,%s,%s,%d,%.9f,%.6f,%s,%d,%d,%d,%d,%.6f,%s%n",
                            id,csv(file),digest,profile.name(),run.mode().name(),detected.size(),result.seconds(result.sampleCount()),run.seconds(),run.reused(),baseline.size(),m25,m50,m125,agreement(m50,detected.size(),baseline.size()),csv(noteFile)));
                    }
                    if(scorer!=null){
                        var acc6b=runs.stream().filter(r->r.mode()==BasicPitchTranscriber.Mode.SHORT_TRANSITIONS).findFirst().orElseThrow();
                        var alignment=scorer.alignment(file,acc6b.result());
                        for(var run:runs)scorer.record(id,file,run.mode().name(),profile.name(),run.result(),alignment);
                    }
                    summary.flush();
                }catch(Exception|LinkageError ex){
                    failures++;errors.write(id+","+csv(file)+","+csv(ex.toString())+"\n");errors.flush();
                    System.err.println("  FAILED: "+ex);
                }
            }
        }
        if(failures>0)throw new IOException(failures+" recording(s) failed; see errors.csv and completed results in "+output);
        System.out.println("Finished: "+output+(references==null?" (baseline agreement only; no ground-truth accuracy scores)":" (fixed-offset reference scores and separate alignment diagnostics)"));
    }
}
