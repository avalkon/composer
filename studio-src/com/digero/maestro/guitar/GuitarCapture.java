package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import javax.sound.sampled.*;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Owns the capture line and DSP worker, never runs DSP on Swing's EDT. */
final class GuitarCapture implements AutoCloseable {
    record Settings(Mixer.Info mixer, boolean pipeWire, int inputChannel, GuitarTranscriber.Mode mode, double gate, int midiChannel, StatefulGuitarTracker.Options tracking, String pipeWirePort) {
        Settings(Mixer.Info mixer, boolean pipeWire, int inputChannel, GuitarTranscriber.Mode mode, double gate, int midiChannel, StatefulGuitarTracker.Options tracking) {
            this(mixer, pipeWire, inputChannel, mode, gate, midiChannel, tracking, null);
        }
        boolean sameSource(Settings other) {
            return AudioInstrument.forMode(mode)==AudioInstrument.forMode(other.mode) && Objects.equals(mixer, other.mixer) && pipeWire == other.pipeWire && inputChannel == other.inputChannel && Objects.equals(pipeWirePort, other.pipeWirePort);
        }
        Settings(Mixer.Info mixer, boolean pipeWire, int inputChannel, GuitarTranscriber.Mode mode, double gate, int midiChannel) {
            this(mixer, pipeWire, inputChannel, mode, gate, midiChannel, StatefulGuitarTracker.Options.DEFAULT);
        }
        Settings {
            if (inputChannel < 0 || inputChannel >= GuitarPcm.MAX_CHANNELS || midiChannel < 0 || midiChannel > 15
                    || !Double.isFinite(gate) || gate <= 0 || gate >= 1)
                throw new IllegalArgumentException("Invalid guitar input settings");
            Objects.requireNonNull(mode);
            Objects.requireNonNull(tracking);
            if (!pipeWire && pipeWirePort != null) throw new IllegalArgumentException("PipeWire port requires PipeWire capture");
            if (pipeWire && (mixer != null || inputChannel != 0)) throw new IllegalArgumentException("PipeWire uses a manually routed mono input");
        }
    }
    /** A live PCM source. Only the capture worker reads samples; closing must
     * unblock a read, including when a manually routed graph has no links. */
    interface Source extends AutoCloseable {
        AudioFormat format();
        void start();
        boolean isOpen();
        int read(byte[] buffer) throws IOException;
        String description();
        @Override void close();
    }
    private record JavaSoundSource(TargetDataLine line) implements Source {
        @Override public AudioFormat format() { return line.getFormat(); }
        @Override public void start() { line.start(); }
        @Override public boolean isOpen() { return line.isOpen(); }
        @Override public int read(byte[] buffer) { return line.read(buffer, 0, buffer.length); }
        @Override public String description() { return ""; }
        @Override public void close() { line.close(); }
    }
    private final Source source;
    private GuitarTranscriber transcriber; // capture worker owns detector and MIDI state
    private final BiConsumer<ShortMessage,Long> output;
    private record TimingEdge(long nanos,int command,int pitch,int velocity,long age,String reason){}
    private final ArrayDeque<TimingEdge> timingHistory=new ArrayDeque<>();
    private final long timingStart=System.nanoTime();
    private void timedOutput(ShortMessage message,Long age){
        // Bounded in-memory trace: no disk I/O or formatting on the capture worker.
        synchronized(timingHistory){
            if(timingHistory.size()==256)timingHistory.removeFirst();
            timingHistory.addLast(new TimingEdge(System.nanoTime()-timingStart,message.getCommand(),message.getData1(),message.getData2(),age,transcriber.timingSource()));
        }
        output.accept(message,age);
    }
    String timingReport(){
        java.util.List<TimingEdge> copy;
        synchronized(timingHistory){copy=java.util.List.copyOf(timingHistory);}
        var s=new StringBuilder("host_elapsed_ms,command,note,velocity,estimated_age_ms,timing_source\n");
        for(var e:copy)s.append(String.format(java.util.Locale.ROOT,"%.3f,%s,%d,%d,%.3f,%s%n",e.nanos()/1e6,e.command()==ShortMessage.NOTE_ON?"on":"off",e.pitch(),e.velocity(),e.age()/1e6,e.reason()));
        return s.toString();
    }
    private volatile Settings requested;
    private volatile GuitarTuning tuningProbe;
    private Settings applied;
    private final GuitarPcm.Decoder decoder;
    private final int channel;
    private final Consumer<String> failed;
    private volatile boolean running;
    private volatile RawAudioTake rawTake;
    private volatile RawAudioTake.Level inputLevel;
    RawAudioTake.Level inputLevel(){return inputLevel;}
    private void meter(float[] samples,int count,RawAudioTake take,long now){
        var raw=take==null?null:take.level();double peak=0,rms=0;
        if(raw!=null){peak=raw.peak();rms=raw.rms();}
        else if(count>0){double sum=0;for(int i=0;i<count;i++){double v=samples[i];if(Double.isFinite(v)){peak=Math.max(peak,Math.abs(v));sum+=v*v;}}rms=Math.sqrt(sum/count);}
        var old=inputLevel;if(old!=null){double elapsed=Math.max(0,(now-old.nanos())/1e9);peak=Math.max(peak,old.peak()*Math.exp(-elapsed*6));rms=Math.max(rms,old.rms()*Math.exp(-elapsed*10));}
        inputLevel=new RawAudioTake.Level(peak,rms,now);
    }
    synchronized RawAudioTake beginRawTake(java.nio.file.Path path)throws IOException{
        if(!running||!source.isOpen()||rawTake!=null)throw new IllegalStateException("Audio input unavailable or already recording");
        rawTake=new RawAudioTake(path,source.format(),channel);return rawTake;
    }
    synchronized void endRawTake(RawAudioTake take,String reason){
        if(rawTake==take){rawTake=null;take.stop(reason);}
    }
    private synchronized void failRawTake(String reason){if(rawTake!=null)endRawTake(rawTake,reason);}
    private Thread worker;

    GuitarCapture(Settings settings, Consumer<ShortMessage> output, Consumer<String> failed) throws LineUnavailableException {
        this(settings, (m,age)->output.accept(m), failed);
    }
    GuitarCapture(Settings settings, BiConsumer<ShortMessage,Long> output, Consumer<String> failed) throws LineUnavailableException {
        this(settings,output,failed,null,null);
    }
    GuitarCapture(Settings settings,BiConsumer<ShortMessage,Long> output,Consumer<String> failed,String nodeName,String nodeDescription)throws LineUnavailableException{
        this(settings,output,failed,settings.pipeWire()?(nodeName==null?GuitarPipeWire.open(settings.pipeWirePort(),AudioInstrument.forMode(settings.mode())):
            GuitarPipeWire.open(settings.pipeWirePort(),nodeName,nodeDescription)):new JavaSoundSource(openLine(settings)));
    }

    // Injectable source for hardware-free lifecycle regression.
    GuitarCapture(Settings settings, Consumer<ShortMessage> output, Consumer<String> failed, Source source) {
        this(settings,(m,age)->output.accept(m),failed,source);
    }
    private GuitarCapture(Settings settings, BiConsumer<ShortMessage,Long> output, Consumer<String> failed, Source source) {
        channel = settings.inputChannel();
        this.failed = failed;
        this.output = output;
        this.source = source;
        requested = applied = settings;
        decoder = new GuitarPcm.Decoder(source.format(), channel);
        transcriber = detector(settings);
    }
    private GuitarTranscriber detector(Settings settings) {
        return new GuitarTranscriber(settings.mode(), (int)source.format().getSampleRate() / decoder.factor(),
                settings.midiChannel(), settings.gate(), settings.tracking(), this::timedOutput);
    }
    GuitarTuning beginTuning() {
        var probe=new GuitarTuning((int)source.format().getSampleRate()/decoder.factor());
        tuningProbe=probe;return probe;
    }
    void endTuning(GuitarTuning probe) {if(tuningProbe==probe)tuningProbe=null;}
    void reconfigure(Settings settings) {
        if (!requested.sameSource(settings)) throw new IllegalArgumentException("Changing capture source requires reconnecting");
        requested = settings;
    }
    private void applyRequested() {
        var next = requested;
        if (next.equals(applied)) return;
        var replacement = detector(next);
        transcriber.reset(); // note-offs on old channel before switching
        transcriber = replacement;
        applied = next;
    }

    static boolean captureLine(Line.Info info) {
        return TargetDataLine.class.isAssignableFrom(info.getLineClass());
    }

    static boolean hasCaptureLines(Mixer mixer) {
        return Arrays.stream(mixer.getTargetLineInfo()).anyMatch(GuitarCapture::captureLine);
    }

    static List<AudioFormat> advertisedFormats(Mixer.Info mixer) {
        Line.Info[] lines = mixer == null ? AudioSystem.getTargetLineInfo(new Line.Info(TargetDataLine.class))
                : AudioSystem.getMixer(mixer).getTargetLineInfo();
        List<AudioFormat> formats = new ArrayList<>();
        for (var info : lines)
            if (info instanceof DataLine.Info data && captureLine(info))
                formats.addAll(Arrays.asList(data.getFormats()));
        return formats;
    }

    private static TargetDataLine openLine(Settings settings) throws LineUnavailableException {
        if(settings.mixer() instanceof AudioInputSettings.MissingMixer)throw new LineUnavailableException("Saved audio input unavailable; select a replacement.");
        Mixer mixer = settings.mixer() == null ? null : AudioSystem.getMixer(settings.mixer());
        String name = mixer == null ? "System default input" : mixer.getMixerInfo().getName();
        if (mixer != null && !hasCaptureLines(mixer))
            throw new LineUnavailableException(name + " is a mixer-control endpoint, not a PCM capture device. "
                    + (GuitarPipeWire.isLinux() ? "Choose PipeWire (manual graph routing), or a Java Sound capture mixer instead." : "Choose a Java Sound capture mixer instead."));
        var advertised = advertisedFormats(settings.mixer());
        var formats = GuitarPcm.candidates(advertised, settings.inputChannel(), mixer != null);
        Exception last = null;
        List<String> failures = new ArrayList<>();
        int tried = 0;
        for (AudioFormat format : formats) {
            var info = new DataLine.Info(TargetDataLine.class, format);
            // Do not repeatedly open formats the provider already rejects.
            if (!(mixer == null ? AudioSystem.isLineSupported(info) : mixer.isLineSupported(info))) continue;
            TargetDataLine candidate = null;
            try {
                tried++;
                candidate = (TargetDataLine)(mixer == null ? AudioSystem.getLine(info) : mixer.getLine(info));
                int bufferFrames = GuitarTranscriber.HOP * GuitarPcm.factor(format.getSampleRate()) * 4;
                try {
                    candidate.open(format, bufferFrames * format.getFrameSize());
                } catch (IllegalArgumentException | LineUnavailableException first) {
                    // Some professional interfaces require a driver-chosen buffer.
                    candidate.close();
                    candidate = (TargetDataLine)(mixer == null ? AudioSystem.getLine(info) : mixer.getLine(info));
                    try { candidate.open(format); }
                    catch (IllegalArgumentException | LineUnavailableException second) {
                        second.addSuppressed(first);
                        throw second;
                    }
                }
                if (!GuitarPcm.supported(candidate.getFormat(), settings.inputChannel()))
                    throw new IllegalArgumentException("Driver opened an incompatible format: " + candidate.getFormat());
                return candidate;
            } catch (IllegalArgumentException | LineUnavailableException ex) {
                if (candidate != null) candidate.close();
                last = ex;
                if (failures.size() < 3) failures.add(format + ": " + ex.getMessage());
            }
        }
        String available = String.join("\n", advertised.stream()
                .sorted(Comparator.comparingInt(AudioFormat::getChannels).reversed())
                .map(AudioFormat::toString).distinct().limit(12).toList());
        var ex = new LineUnavailableException("Cannot open input channel " + (settings.inputChannel() + 1)
                + " on " + name + " at 44.1/48/88.2/96 kHz.\n"
                + (tried == 0 ? "No matching capture format was reported.\n" : "Tried " + tried + " supported format(s).\n")
                + (failures.isEmpty() ? "" : String.join("\n", failures) + "\n")
                + "Advertised formats:\n" + (available.isEmpty() ? "(none)" : available)
                + (GuitarPipeWire.isLinux() ? "\nIf the interface is managed by PipeWire, try PipeWire (manual graph routing)." : ""));
        if (last != null) ex.initCause(last);
        throw ex;
    }

    String description() {
        var format = source.format();
        return (int)format.getSampleRate() + " Hz / " + format.getSampleSizeInBits() + " bit / "
                + format.getChannels() + " ch · input " + (channel + 1) + source.description();
    }

    synchronized void start() {
        if (worker != null || !source.isOpen()) throw new IllegalStateException("Guitar capture is not available");
        source.start();
        running = true;
        worker = new Thread(this::read, "Guitar MIDI capture");
        worker.setDaemon(true);
        worker.start();
    }
    boolean isOpen() { return source.isOpen(); }

    private void read() {
        byte[] bytes = new byte[GuitarTranscriber.HOP * decoder.factor() * decoder.stride()];
        float[] samples = new float[GuitarTranscriber.HOP];
        String failure = null;
        boolean rawWasActive=false;
        try {
            while (running) {
                int n = source.read(bytes);
                if (!running) break;
                if (n <= 0) throw new IllegalStateException("Audio capture stopped");
                long readNanos=System.nanoTime();
                var take=rawTake;if(take!=null)take.offer(bytes,n,readNanos);
                applyRequested();
                int out = decoder.decode(bytes, n, samples);
                meter(samples,out,take,readNanos);
                var probe=tuningProbe;
                if(probe!=null)probe.accept(samples,out);
                // Raw recording bypasses the live detector, but the decoder
                // and tuning probe keep their stream state. Clear any prior
                // held MIDI state at the transition.
                if(take!=null){if(!rawWasActive)transcriber.reset();rawWasActive=true;}
                else{rawWasActive=false;transcriber.accept(samples, out);}
            }
        } catch (IOException | RuntimeException ex) {
            if (running) failure = ex.toString();
        } finally {
            try { transcriber.reset(); }
            catch (RuntimeException ex) { if (running && failure == null) failure = ex.toString(); }
            running = false;
            inputLevel=null;
            failRawTake(failure==null?"Capture ended before take was stopped":failure);
            source.close();
            if (failure != null) failed.accept(failure);
        }
    }
    @Override public void close() {
        running = false;
        failRawTake("Audio source disconnected before take was stopped");
        source.close(); // Unblocks a pending read.
        Thread t;
        synchronized (this) { t = worker; }
        if (t != null && t != Thread.currentThread()) {
            try { t.join(1000); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        }
    }
}
