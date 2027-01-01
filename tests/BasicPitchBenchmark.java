package com.digero.maestro.guitar;

import javax.sound.midi.MidiSystem;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Compare the Java ONNX adapter against the same fixed MIDI reference as
 * the Python benchmark. Use prepared mono PCM files; no offset fitting. */
public final class BasicPitchBenchmark {
    public static void main(String[] args)throws Exception{
        if(args.length<8||args.length>10){
            System.err.println("Usage: BasicPitchBenchmark <bundled|model.onnx> <mono.wav> <reference.mid> <zero-based track> <offset seconds> <minimum amplitude> <minimum ms> <new notes.csv> [neural|hybrid|adaptive|spectral|boundaries|calibrated|contours|harmonic_independence|local_contours|smooth_contours|merged_fragments|restored_sustain|neural_merges|neural_segmentation|continuity_merges|short_transitions|repeat_timing|rapid_repeats|context_transitions|pitch_trajectories|ringing_strings|bend_guard|local_steps] [general|bass|guitar|voice]");
            return;
        }
        Path model=args[0].equals("bundled")?null:Path.of(args[0]),audio=Path.of(args[1]),reference=Path.of(args[2]),output=Path.of(args[7]);
        if(Files.exists(output))throw new java.io.IOException("Output exists: "+output);
        var expected=OfflineTranscriptionBenchmark.reference(MidiSystem.getSequence(reference.toFile()),Integer.parseInt(args[3]),Double.parseDouble(args[4]));
        var profile=args.length==10?OfflineTranscriber.Profile.valueOf(args[9].toUpperCase(Locale.ROOT)):OfflineTranscriber.Profile.GENERAL;
        var settings=new OfflineTranscriber.Settings(profile,true,0,.008);
        double amplitude=Double.parseDouble(args[5]),minimumMs=Double.parseDouble(args[6]);
        var mode=args.length>=9?BasicPitchTranscriber.Mode.valueOf(args[8].toUpperCase(Locale.ROOT)):BasicPitchTranscriber.Mode.NEURAL;
        long start=System.nanoTime();
        var result=BasicPitchTranscriber.translate(audio,settings,0,Long.MAX_VALUE,model,amplitude,minimumMs,mode,()->false,p->{});
        double elapsed=(System.nanoTime()-start)/1e9;
        var attacks=result.notes().stream().map(n->new OfflineTranscriptionBenchmark.Attack(n.pitch(),result.seconds(n.startSample()))).toList();
        System.out.println(mode+" — "+profile);
        System.out.printf(Locale.ROOT,"Reference: %d, detected: %d, minimum amplitude %.3f, minimum duration %.2f ms, total seconds %.3f%n",expected.size(),attacks.size(),amplitude,minimumMs,elapsed);
        System.out.println("tolerance_ms,matches,precision,recall,f1");
        for(int ms:new int[]{25,50,75,100,125,250}){
            int matches=OfflineTranscriptionBenchmark.matches(attacks,expected,ms/1000.0);
            System.out.printf(Locale.ROOT,"%d,%d,%.6f,%.6f,%.6f%n",ms,matches,matches/(double)Math.max(1,attacks.size()),matches/(double)Math.max(1,expected.size()),2.0*matches/Math.max(1,attacks.size()+expected.size()));
        }
        try(var out=Files.newBufferedWriter(output,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            out.write("pitch,start_seconds,end_seconds,velocity\n");
            for(var n:result.notes())out.write(String.format(Locale.ROOT,"%d,%.9f,%.9f,%d%n",n.pitch(),result.seconds(n.startSample()),result.seconds(n.endSample()),n.velocity()));
        }
    }
}
