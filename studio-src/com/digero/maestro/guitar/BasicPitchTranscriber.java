package com.digero.maestro.guitar;

import ai.onnxruntime.*;
import javax.sound.sampled.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.*;

/** Local CPU inference for the verified Spotify Basic Pitch v0.4.0 ONNX model.
 * Window contract from Spotify inference.py (Apache-2.0); see docs/Basic-Pitch.md.
 * No Python, network access, automatic downloads, or source file writes. */
public final class BasicPitchTranscriber {
    public static final String MODEL_SHA256="2c3c1d144bfa61ad236e92e169c13535c880469a12a047d4e73451f2c059a0ec";
    private static final String INPUT="serving_default_input_2:0",NOTE="StatefulPartitionedCall:1",ONSET="StatefulPartitionedCall:2",CONTOUR="StatefulPartitionedCall:0";
    static final int RATE=22050,WINDOW=43844,OVERLAP=7680,STEP=WINDOW-OVERLAP,HALF=OVERLAP/2,KEEP=142;
    // Bound Java PCM/posterior memory and allow longer songs to be translated
    // as separate arrangement clips. Model tensors are released per window.
    static final int MAX_SAMPLES=RATE*60*15;
    /** Per-translation mode; never read a JVM-wide feature flag. */
    public enum Mode {
        NEURAL("Basic Pitch (ONNX, experimental)"),
        HYBRID("Basic Pitch + Composer attack refinement (experimental)"),
        ADAPTIVE("Basic Pitch + adaptive admission (experimental)"),
        SPECTRAL("Basic Pitch + profile spectral verification (experimental)"),
        BOUNDARIES("Basic Pitch + repeated notes / releases (experimental)"),
        CALIBRATED("Basic Pitch + recording-adaptive profile (experimental)"),
        CONTOURS("Basic Pitch + pitch contours / slides (experimental)"),
        HARMONIC_INDEPENDENCE("Basic Pitch + independent harmonic notes (ACC2)"),
        LOCAL_CONTOURS("Basic Pitch + polyphonic pitch contours (ACC3)"),
        SMOOTH_CONTOURS("Basic Pitch + smoothed pitch contours (ACC4)"),
        MERGED_FRAGMENTS("Basic Pitch + false re-articulation correction (ACC5a)"),
        RESTORED_SUSTAIN("Basic Pitch + sustained note restoration (ACC5b)"),
        NEURAL_MERGES("Basic Pitch + neural-assisted fragment correction (ACC5c.2)"),
        NEURAL_SEGMENTATION("Basic Pitch + neural-assisted bidirectional segmentation (ACC5c.3)"),
        CONTINUITY_MERGES("Basic Pitch + waveform continuity merges (ACC6a)"),
        SHORT_TRANSITIONS("Basic Pitch + short pitch transitions (ACC6b)"),
        REPEAT_TIMING("Basic Pitch + repeated attack timing and recovery (ACC6c)"),
        RAPID_REPEATS("Basic Pitch + rapid repeats (ACC7a)"),
        CONTEXT_TRANSITIONS("Basic Pitch + contextual pitch transitions (ACC7b)"),
        PITCH_TRAJECTORIES("Basic Pitch + pitch trajectories (ACC7c)"),
        RINGING_STRINGS("Basic Pitch + ringing string isolation (ACC8a)"),
        BEND_GUARD("Basic Pitch + semitone return checks (ACC8b)"),
        LOCAL_STEPS("Basic Pitch + local slide steps (ACC8c)");
        private final String label;
        Mode(String label){this.label=label;}
        @Override public String toString(){return label;}
        public boolean refinesAttacks(){return this!=NEURAL;}
        boolean adaptive(){return this==ADAPTIVE||spectral();}
        boolean spectral(){return this==SPECTRAL||boundaries();}
        boolean boundaries(){return this==BOUNDARIES||this==CALIBRATED||contours();}
        boolean contours(){return this==CONTOURS||independentHarmonics();}
        boolean independentHarmonics(){return this==HARMONIC_INDEPENDENCE||localContours();}
        boolean localContours(){return this==LOCAL_CONTOURS||smoothedContours();}
        boolean smoothedContours(){return this==SMOOTH_CONTOURS||mergedFragments();}
        boolean mergedFragments(){return this==MERGED_FRAGMENTS||this==RESTORED_SUSTAIN||neuralSegmentation();}
        boolean neuralSegmentation(){return this==NEURAL_MERGES||this==NEURAL_SEGMENTATION||continuityMerges();}
        boolean continuityMerges(){return this==CONTINUITY_MERGES||shortTransitions();}
        boolean shortTransitions(){return this==SHORT_TRANSITIONS||repeats();}
        boolean repeats(){return this==REPEAT_TIMING||rapidRepeats();}
        boolean rapidRepeats(){return this==RAPID_REPEATS||contextTransitions();}
        boolean contextTransitions(){return this==CONTEXT_TRANSITIONS||trajectories();}
        boolean trajectories(){return this==PITCH_TRAJECTORIES||isolateStrings();}
        boolean isolateStrings(){return this==RINGING_STRINGS||guardBends();}
        boolean guardBends(){return this==BEND_GUARD||this==LOCAL_STEPS;}
    }
    private BasicPitchTranscriber(){}
    public static Path defaultModel(){return Path.of(System.getProperty("user.home"),".maestro-studio","basic-pitch","nmp.onnx");}
    public static final String BUNDLED_MODEL="/basic-pitch/nmp.onnx";
    static byte[] modelBytes(Path model)throws Exception{
        byte[] bytes;
        if(model==null){
            try(var in=BasicPitchTranscriber.class.getResourceAsStream(BUNDLED_MODEL)){
                if(in==null)throw new IOException("Bundled Basic Pitch model missing; reinstall Composer.");
                bytes=in.readNBytes(1024*1024+1);
            }
        }else{
            if(!Files.isRegularFile(model))throw new IOException("Select the official Basic Pitch v0.4.0 nmp.onnx file.");
            try(var in=Files.newInputStream(model)){bytes=in.readNBytes(1024*1024+1);}
        }
        if(bytes.length!=230444)throw new IOException("Unexpected Basic Pitch model size.");
        if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(MODEL_SHA256))
            throw new IOException("Model checksum differs from the benchmarked Basic Pitch v0.4.0 ONNX model.");
        return bytes;
    }
    public static OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        return translate(path,settings,from,to,model,amplitude,minimumMs,false,cancelled,progress);
    }
    /** Optional onset-only waveform refinement on the exact PCM used for inference. */
    public static OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,boolean refineAttacks,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        return translate(path,settings,from,to,model,amplitude,minimumMs,refineAttacks?Mode.HYBRID:Mode.NEURAL,cancelled,progress);
    }
    public static OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,Mode mode,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        try(var comparison=new Comparison()){
            return comparison.translate(path,settings,from,to,model,amplitude,minimumMs,mode,cancelled,progress);
        }
    }
    private record Source(Path path,long size,java.nio.file.attribute.FileTime modified,Object key,int channel,long from,long to){
        static Source read(Path path,int channel,long from,long to)throws IOException{
            Path real=path.toRealPath();var a=Files.readAttributes(real,BasicFileAttributes.class);
            return new Source(real,a.size(),a.lastModifiedTime(),a.fileKey(),channel,from,to);
        }
    }
    private record Prepared(float[] audio,float[][] frames,float[][] onsets,byte[][] contours){
        long bytes(){return 4L*audio.length+(long)frames.length*(2*(88*4+32)+(contours==null?0:264+32));}
    }
    /** One comparison dialog owns one bounded, read-only inference cache.
     * No native tensors/sessions are retained. close() may be called by the EDT
     * while a cancelled worker finishes; it prevents later cache publication. */
    public static final class Comparison implements AutoCloseable {
        private static final long LIMIT=64L*1024*1024;
        private Source source;
        private Prepared cached;
        private boolean closed;
        private volatile boolean reused;
        public boolean reusedInference(){return reused;}
        public synchronized void clear(){source=null;cached=null;}
        @Override public synchronized void close(){closed=true;clear();}
        private synchronized Prepared lookup(Source key,boolean contours){
            if(closed)throw new java.util.concurrent.CancellationException();
            if(!key.equals(source)||cached==null||contours&&cached.contours()==null){clear();return null;}
            return cached;
        }
        private synchronized void remember(Source key,Prepared value){
            if(!closed&&value.bytes()<=LIMIT){source=key;cached=value;}
        }
        // One worker at a time; the dialog disables translation while running.
        public OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,Mode mode,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
            return translate(path,settings,from,to,model,amplitude,minimumMs,mode,cancelled,progress,null);
        }
        OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,Mode mode,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws Exception{
            return translate(path,settings,from,to,model,amplitude,minimumMs,BasicPitchDecoder.ONSET_THRESHOLD,BasicPitchDecoder.FRAME_THRESHOLD,mode,cancelled,progress,diag);
        }
        OfflineTranscriber.Result translate(Path path,OfflineTranscriber.Settings settings,long from,long to,Path model,double amplitude,double minimumMs,float onsetThreshold,float frameThreshold,Mode mode,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws Exception{
            Objects.requireNonNull(mode);BasicPitchDecoder.check(cancelled);reused=false;
            var stamp=Source.read(path,settings.channel(),from,to);
            // Every model choice is reverified, even on a cache hit. All valid
            // choices are byte-identical, so the model hash is implicit.
            byte[] weights=modelBytes(model);
            boolean needContours=mode.contours();
            Prepared data=lookup(stamp,needContours);
            try{
                if(data==null){
                    float[] audio=readAudio(stamp.path(),settings.channel(),from,to,cancelled,p->progress.accept(p*17/100));
                    data=infer(audio,weights,needContours,cancelled,progress);
                }else reused=true;
                BasicPitchDecoder.check(cancelled);
                progress.accept(85);
                var decoded=BasicPitchDecoder.decode(data.frames(),data.onsets(),minimumMs,onsetThreshold,frameThreshold,cancelled);
                var output=postprocess(decoded,data.audio(),settings,amplitude,mode,data.contours(),data.frames(),data.onsets(),minimumMs,cancelled,progress,diag);
                if(!stamp.equals(Source.read(path,settings.channel(),from,to)))throw new IOException("Source changed during translation");
                BasicPitchDecoder.check(cancelled);
                remember(stamp,data);
                progress.accept(100);return output;
            }catch(Exception|LinkageError ex){clear();throw ex;}
        }
    }
    private static Prepared infer(float[] audio,byte[] weights,boolean needContours,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        int count=(int)(audio.length*86L/RATE);
        float[][] frames=new float[count][],onsets=new float[count][];
        // Only BP9 retains contours; one byte per bin bounds extra memory
        // to about 20 MiB plus row overhead for the 15-minute clip limit.
        byte[][] contours=needContours?new byte[count][]:null;
        if(count==0)return new Prepared(audio,frames,onsets,contours);
        Set<String> outputs=contours==null?Set.of(NOTE,ONSET):Set.of(NOTE,ONSET,CONTOUR);
        try{
            var env=OrtEnvironment.getEnvironment();
            try(var options=new OrtSession.SessionOptions()){
                options.setIntraOpNumThreads(Math.clamp(Runtime.getRuntime().availableProcessors(),1,4));
                try(var session=env.createSession(weights,options)){
                    if(!session.getInputNames().equals(Set.of(INPUT))||!session.getOutputNames().containsAll(outputs))
                        throw new IOException("Unexpected Basic Pitch tensor names.");
                    int cursor=0;
                    for(long start=-HALF;start<audio.length&&cursor<count;start+=STEP){
                        BasicPitchDecoder.check(cancelled);
                        float[] window=window(audio,start);
                        try(var tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(window),new long[]{1,WINDOW,1});
                            var result=session.run(Map.of(INPUT,tensor),outputs)){
                            float[][] notes=posterior(result,NOTE,88),attacks=posterior(result,ONSET,88);
                            float[][] pitch=contours==null?null:posterior(result,CONTOUR,BasicPitchContourRefiner.BINS);
                            for(int t=15;t<157&&cursor<count;t++,cursor++){
                                frames[cursor]=notes[t].clone();onsets[cursor]=attacks[t].clone();
                                if(contours!=null)contours[cursor]=BasicPitchContourRefiner.pack(pitch[t]);
                            }
                        }
                        progress.accept(17+(int)(68L*cursor/Math.max(1,count)));
                    }
                    if(cursor!=count)throw new IOException("Basic Pitch posterior length mismatch");
                }
            }
        }catch(LinkageError ex){throw new IOException("ONNX Runtime native library unavailable on this platform; use a native transcription method.",ex);}
        BasicPitchDecoder.check(cancelled);
        return new Prepared(audio,frames,onsets,contours);
    }
    /** Native package qualification: no device, file, preferences or network. */
    public static void verifyBundledInference()throws Exception{
        float[] audio=new float[RATE];
        for(int i=0;i<audio.length;i++)audio[i]=(float)(.5*Math.sin(2*Math.PI*220*i/RATE));
        var data=infer(audio,modelBytes(null),true,()->false,p->{});
        var events=BasicPitchDecoder.decode(data.frames(),data.onsets(),127.7,()->false);
        if(data.contours()==null||data.contours().length!=data.frames().length||events.stream().noneMatch(e->e.pitch()==57))
            throw new IOException("Bundled Basic Pitch inference probe failed to detect A3");
    }
    /** Shared post-inference path, also callable by model-free regressions. */
    static OfflineTranscriber.Result postprocess(List<BasicPitchDecoder.Event> decoded,float[] audio,OfflineTranscriber.Settings settings,double amplitude,Mode mode,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return postprocess(decoded,audio,settings,amplitude,mode,null,cancelled,progress);
    }
    static OfflineTranscriber.Result postprocess(List<BasicPitchDecoder.Event> decoded,float[] audio,OfflineTranscriber.Settings settings,double amplitude,Mode mode,byte[][] contours,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return postprocess(decoded,audio,settings,amplitude,mode,contours,cancelled,progress,null);
    }
    static OfflineTranscriber.Result postprocess(List<BasicPitchDecoder.Event> decoded,float[] audio,OfflineTranscriber.Settings settings,double amplitude,Mode mode,byte[][] contours,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws IOException{
        return postprocess(decoded,audio,settings,amplitude,mode,contours,null,null,127.7,cancelled,progress,diag);
    }
    static OfflineTranscriber.Result postprocess(List<BasicPitchDecoder.Event> decoded,float[] audio,OfflineTranscriber.Settings settings,double amplitude,Mode mode,byte[][] contours,float[][] frames,float[][] onsets,double minimumMs,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws IOException{
        BasicPitchDecoder.check(cancelled);
        if(mode.neuralSegmentation()){
            var evidence=frames==null||onsets==null?null:new BasicPitchOnsetRefiner.Evidence(frames,onsets,cancelled);
            if(evidence!=null&&diag!=null)for(var e:decoded){
                BasicPitchDecoder.check(cancelled);
                long at=BasicPitchDecoder.sample(e.start());
                var s=evidence.signal(e.pitch(),at-1654,at+1654);
                diag.event("onset_evidence","decoded_candidate",e,-1,"raw_onset="+s.raw()+";inferred_onset="+s.inferred()+";min_activation="+s.minActivation());
            }
            IntConsumer baseProgress=mode.continuityMerges()?p->progress.accept(85+Math.max(0,p-85)*10/15):progress;
            var baseline=postprocess(decoded,audio,settings,amplitude,Mode.RESTORED_SUSTAIN,contours,null,null,minimumMs,cancelled,p->baseProgress.accept(85+Math.max(0,p-85)*13/15),diag);
            int mergeEnd=mode==Mode.NEURAL_MERGES?100:99;
            var merged=BasicPitchOnsetRefiner.refine(baseline,audio,settings,evidence,minimumMs,false,cancelled,p->baseProgress.accept(98+p*(mergeEnd-98)/100),diag);
            if(mode==Mode.NEURAL_MERGES)return merged;
            var segmented=BasicPitchOnsetRefiner.refine(merged,audio,settings,evidence,minimumMs,true,cancelled,p->baseProgress.accept(99+p/100),diag);
            if(!mode.continuityMerges())return segmented;
            if(evidence==null||!BasicPitchOnsetRefiner.eligible(settings)){progress.accept(100);return segmented;}
            int continuityEnd=mode.shortTransitions()?96:100;
            var joined=BasicPitchOnsetRefiner.continuity(segmented,audio,settings,evidence,cancelled,p->progress.accept(95+p*(continuityEnd-95)/100),diag);
            if(!mode.shortTransitions())return joined;
            // Share one secondary decode across all short-note tests in this run.
            var proposals=BasicPitchTransitionRefiner.proposals(joined,settings,evidence,minimumMs,cancelled);
            int transitionEnd=mode.rapidRepeats()?97:mode.repeats()?98:100;
            var transitions=BasicPitchTransitionRefiner.refine(joined,audio,settings,evidence,amplitude,minimumMs,cancelled,
                    p->progress.accept(96+p*(transitionEnd-96)/100),diag,proposals);
            if(!mode.repeats())return transitions;
            int repeatEnd=mode.contextTransitions()?98:100;
            var repeats=BasicPitchRepeatRefiner.refine(transitions,audio,settings,evidence,minimumMs,cancelled,
                    p->progress.accept(transitionEnd+p*(repeatEnd-transitionEnd)/100),diag,mode.rapidRepeats());
            if(!mode.contextTransitions())return repeats;
            int contextEnd=mode.trajectories()?99:100;
            var context=BasicPitchSlideRefiner.context(repeats,audio,settings,evidence,proposals,amplitude,minimumMs,cancelled,
                    p->progress.accept(98+p*(contextEnd-98)/100),diag,mode);
            if(!mode.trajectories())return context;
            return BasicPitchSlideRefiner.trajectories(context,audio,settings,evidence,contours,cancelled,p->progress.accept(99+p/100),diag,mode);
        }
        if(mode.contours()){
            var baseline=postprocessCore(decoded,audio,settings,amplitude,Mode.CALIBRATED,mode.independentHarmonics(),cancelled,p->progress.accept(85+Math.max(0,p-85)*12/15),diag);
            int contourEnd=mode==Mode.RESTORED_SUSTAIN?98:mode.mergedFragments()?99:100;
            var refined=BasicPitchContourRefiner.refine(baseline,contours,settings,cancelled,p->progress.accept(97+p*(contourEnd-97)/100),diag,mode.localContours(),mode.smoothedContours());
            if(!mode.mergedFragments())return refined;
            int fragmentEnd=mode==Mode.RESTORED_SUSTAIN?99:100;
            var merged=BasicPitchFragmentRefiner.refine(refined,audio,settings,cancelled,p->progress.accept(contourEnd+p*(fragmentEnd-contourEnd)/100),diag);
            return mode==Mode.RESTORED_SUSTAIN?BasicPitchSustainRefiner.refine(merged,audio,settings,cancelled,p->progress.accept(99+p/100),diag):merged;
        }
        return postprocessCore(decoded,audio,settings,amplitude,mode,false,cancelled,progress,diag);
    }
    private static OfflineTranscriber.Result postprocessCore(List<BasicPitchDecoder.Event> decoded,float[] audio,OfflineTranscriber.Settings settings,double amplitude,Mode mode,boolean independence,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws IOException{
        var effective=settings;
        double rescueFloor=.001;
        int admissionStart=85;
        if(mode==Mode.CALIBRATED){
            var calibration=BasicPitchCalibration.estimate(audio,decoded,settings,cancelled);
            if(diag!=null)diag.clip("calibration",calibration.reliable()?"calibrated":"fallback",audio.length,
                    "noise_rms="+calibration.noiseRms()+";active_rms="+calibration.activeRms()+";dynamic_ratio="+calibration.dynamicRatio()
                    +";manual_gate="+settings.gate()+";effective_gate="+calibration.settings().gate()+";rescue_floor="+calibration.rescueFloor());
            effective=calibration.settings();
            rescueFloor=calibration.rescueFloor();
            admissionStart=87;
            progress.accept(admissionStart);
        }
        final int admissionBegin=admissionStart;
        if(mode.adaptive()){
            decoded=BasicPitchAdmission.select(decoded,audio,effective,amplitude,mode.spectral(),rescueFloor,cancelled,p->progress.accept(admissionBegin+p*(90-admissionBegin)/100),diag,independence);
        }
        if(diag!=null&&!mode.adaptive())for(var e:decoded){
            boolean in=effective.profile()==OfflineTranscriber.Profile.GENERAL||e.pitch()>=effective.profile().low&&e.pitch()<=effective.profile().high;
            diag.event("neural_filter",!in?"outside_profile":e.amplitude()<amplitude?"below_threshold":"eligible",e,-1,"threshold="+amplitude);
        }
        var output=BasicPitchDecoder.result(decoded,audio.length,effective,mode.adaptive()?0:amplitude);
        if(diag!=null)diag.clip("decoder_result","summary",audio.length,"input_candidates="+decoded.size()+";output_notes="+output.notes().size()+";polyphonic="+effective.polyphonic());
        if(mode.refinesAttacks()){
            int begin=mode.adaptive()?90:85;
            int end=mode.boundaries()?95:100;
            output=refine(output,audio,effective,cancelled,p->progress.accept(begin+p*(end-begin)/100),diag);
        }
        if(mode.boundaries()){
            output=BasicPitchBoundaryRefiner.refine(output,audio,effective,cancelled,p->progress.accept(95+p*5/100),diag);
        }
        BasicPitchDecoder.check(cancelled);progress.accept(100);
        return output;
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return refine(input,audio,settings,cancelled,progress,null);
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws IOException{
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IOException("Neural candidate/source coordinate mismatch");
        int[] at={0};
        return OfflineAttackRefiner.refineOnsets(input,()->at[0]<audio.length?audio[at[0]++]:Double.NaN,settings.gate(),settings.polyphonic(),cancelled,progress,diag);
    }
    static float[] window(float[] audio,long start){
        float[] out=new float[WINDOW];
        long a=Math.max(0,start),b=Math.min(audio.length,start+WINDOW);
        if(b>a)System.arraycopy(audio,(int)a,out,(int)(a-start),(int)(b-a));
        return out;
    }
    private static float[][] posterior(OrtSession.Result result,String name,int width)throws OrtException,IOException{
        var value=result.get(name).orElseThrow(()->new IOException("Missing model output "+name)).getValue();
        if(!(value instanceof float[][][] a)||a.length!=1||a[0].length!=172)throw new IOException("Unexpected model output shape: "+name);
        for(var row:a[0])if(row.length!=width)throw new IOException("Unexpected model output pitch width: "+name);
        return a[0];
    }
    /** Decode just the selected native channel/range. A small polyphase
     * windowed-sinc filter resamples directly to 22.05 kHz without keeping
     * the full native-rate or multichannel source in memory. This resampler
     * is not the Python librosa/soxr implementation, so parity is measured. */
    static float[] readAudio(Path path,int channel,long from,long to,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        if(from<0||to<=from)throw new IllegalArgumentException("Invalid source sample range");
        try(var original=AudioSystem.getAudioInputStream(path.toFile())){
            var format=original.getFormat();int rate=Math.round(format.getSampleRate()),channels=format.getChannels();
            if(rate<8000||rate>192000||channel<0||channel>=channels||channels>64)throw new IOException("Unsupported source rate or channel");
            long length=original.getFrameLength();
            if(length<0)throw new IOException("Basic Pitch requires known-length PCM WAV or AIFF audio.");
            to=Math.min(to,length);
            if(from>=to){if(from==0&&length==0)return new float[0];throw new EOFException("Source range outside audio");}
            long count=to-from;
            if(count>rate*900L)throw new IOException("Basic Pitch currently supports up to 15 minutes per translation. Split the audio clip first.");
            int samples=(int)Math.ceilDiv(count*RATE,rate);
            var pcm=new AudioFormat(rate,16,channels,true,false);
            try(var decoded=AudioSystem.getAudioInputStream(pcm,original)){
                long skip=Math.multiplyExact(from,(long)pcm.getFrameSize());
                while(skip>0){BasicPitchDecoder.check(cancelled);long n=decoded.skip(skip);if(n<=0)throw new EOFException("Cannot seek audio range");skip-=n;}
                try(var selected=new AudioInputStream(decoded,pcm,count)){
                    var reader=new Reader(selected,channels,channel);float[] out=new float[samples];
                    double[][] coefficients=rate==RATE?null:filter(rate);
                    float[] ring=new float[64];long read=0;int percent=-1;
                    for(int i=0;i<samples;i++){
                        if((i&2047)==0){BasicPitchDecoder.check(cancelled);int p=(int)(i*100L/samples);if(p!=percent){percent=p;progress.accept(p);}}
                        if(rate==RATE){out[i]=reader.next();read++;continue;}
                        long position=(long)i*rate,centre=position/RATE;
                        int phase=(int)((position%RATE)*1024/RATE);
                        while(read<count&&read<=centre+32){ring[(int)(read%64)]=reader.next();read++;}
                        double value=0;for(int j=0;j<64;j++){
                            long at=centre-31+j;if(at>=0&&at<count)value+=ring[(int)(at%64)]*coefficients[phase][j];
                        }
                        out[i]=(float)Math.clamp(value,-1,1);
                    }
                    while(read<count){BasicPitchDecoder.check(cancelled);reader.next();read++;}
                    progress.accept(100);return out;
                }
            }
        }
    }
    private static double[][] filter(int rate){
        double[][] result=new double[1024][64];double cutoff=Math.min(1,RATE/(double)rate)*.94;
        for(int phase=0;phase<1024;phase++){
            double sum=0;for(int j=0;j<64;j++){
                double x=j-31-phase/1024.0;
                double a=Math.abs(x)<1e-12?cutoff:Math.sin(Math.PI*cutoff*x)/(Math.PI*x);
                double weight=Math.abs(x)>=32?0:.5+.5*Math.cos(Math.PI*x/32);
                result[phase][j]=a*weight;sum+=result[phase][j];
            }
            for(int j=0;j<64;j++)result[phase][j]/=sum;
        }
        return result;
    }
    private static final class Reader {
        final AudioInputStream input;final int stride,offset;final byte[] buffer;int at,limit;
        Reader(AudioInputStream input,int channels,int channel){this.input=input;stride=channels*2;offset=channel*2;buffer=new byte[stride*2048];}
        float next()throws IOException{
            if(at==limit){limit=input.read(buffer);at=0;if(limit<=0||limit%stride!=0)throw new EOFException("Truncated PCM source");}
            int i=at+offset;at+=stride;return (short)((buffer[i]&255)|(buffer[i+1]<<8))/32768f;
        }
    }
}
