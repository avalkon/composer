package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.Port;
import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.*;

/** Device-free regression of capture format discovery and interleaved PCM extraction. */
public final class StudioGuitarCaptureRegression {
    private static final AudioFormat.Encoding SIGNED = AudioFormat.Encoding.PCM_SIGNED;
    private static final AudioFormat.Encoding UNSIGNED = AudioFormat.Encoding.PCM_UNSIGNED;
    private static final AudioFormat.Encoding FLOAT = AudioFormat.Encoding.PCM_FLOAT;
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static AudioFormat format(AudioFormat.Encoding encoding, int rate, int bits, int channels, int bytes, boolean bigEndian) {
        return new AudioFormat(encoding, rate, bits, channels, channels * bytes, rate, bigEndian);
    }
    private static void candidates() {
        var native18 = format(SIGNED, 48000, 32, 18, 4, false);
        var stereo = format(SIGNED, 48000, 16, 2, 2, false);
        var native24 = format(SIGNED, 44100, 24, 18, 4, false);
        var highRate = format(SIGNED, 96000, 32, 14, 4, false);
        var all = List.of(stereo, native18, native24, highRate);
        check(GuitarPcm.candidates(all, 0, true).getFirst().matches(native18), "Prefer full native capture, even for channel 1");
        var ch18 = GuitarPcm.candidates(all, 17, true);
        check(ch18.getFirst().matches(native18) && ch18.stream().allMatch(f -> f.getChannels() >= 18), "No stereo fallback for channel 18");
        check(ch18.stream().anyMatch(f -> f.matches(native24)), "Preserve padded 24-bit format");
        check(GuitarPcm.candidates(List.of(highRate), 13, true).getFirst().matches(highRate), "96k capture");
        var wildcard = new AudioFormat(SIGNED, AudioSystem.NOT_SPECIFIED, 32, 18, 72, AudioSystem.NOT_SPECIFIED, false);
        var expanded = GuitarPcm.candidates(List.of(wildcard), 10, true);
        for (int r : new int[]{44100,48000,88200,96000})
            check(expanded.stream().anyMatch(f -> f.getSampleRate() == r && f.getChannels() == 18 && f.getSampleSizeInBits() == 32 && f.getFrameSize() == 72), "Wildcard rate " + r);
    }

    private static void store(byte[] data, int offset, int width, boolean big, long value) {
        for (int i = 0; i < width; i++)
            data[offset + (big ? width - 1 - i : i)] = (byte)(value >>> (i * 8));
    }
    private static long encoded(AudioFormat f, double sample) {
        int bits = f.getSampleSizeInBits();
        if (f.getEncoding().equals(FLOAT))
            return bits == 32 ? Float.floatToRawIntBits((float)sample) : Double.doubleToRawLongBits(sample);
        long midpoint = 1L << (bits - 1);
        return Math.round(sample * midpoint) + (f.getEncoding().equals(UNSIGNED) ? midpoint : 0);
    }
    private static byte[] samples(AudioFormat f, int channel, int count, double sample) {
        int size = f.getFrameSize(), width = size / f.getChannels();
        byte[] data = new byte[size * count];
        // Other channels deliberately contain different audio.
        for (int frame = 0; frame < count; frame++)
            for (int ch = 0; ch < f.getChannels(); ch++)
                store(data, frame * size + ch * width, width, f.isBigEndian(), encoded(f, ch == channel ? sample : .75));
        return data;
    }
    private static void decode(AudioFormat f) {
        int channel = f.getChannels() - 1;
        var decoder = new GuitarPcm.Decoder(f, channel);
        int factor = decoder.factor();
        float[] output = new float[8];
        byte[] first = samples(f, channel, 1, -.5);
        byte[] rest = samples(f, channel, factor - 1, .25);
        check(decoder.decode(first, first.length, output) == 0, "Short read carries averaging phase");
        check(decoder.decode(rest, rest.length, output) == 1, "Averaged frame");
        check(Math.abs(output[0] - (-.5 + .25 * (factor - 1)) / factor) < 1e-6, "Wrong selected channel or signed normalization: " + f);
        for (double value : new double[]{-.75, .5, 0}) {
            var data = samples(f, channel, factor * 2, value);
            check(decoder.decode(data, data.length, output) == 2 && Math.abs(output[0] - value) < 1e-6 && Math.abs(output[1] - value) < 1e-6,
                    "PCM normalization: " + f + ", " + output[0]);
        }
    }
    private static void midi(AudioFormat f, int channel) {
        var decoder = new GuitarPcm.Decoder(f, channel);
        var messages = new ArrayList<ShortMessage>();
        int rate = (int)f.getSampleRate();
        var t = new GuitarTranscriber(GuitarTranscriber.Mode.MONO, rate / decoder.factor(), 3, .01, messages::add);
        int frames = rate / 3, stride = f.getFrameSize(), width = stride / f.getChannels();
        float[] output = new float[128];
        for (int start = 0; start < frames;) {
            int count = Math.min(127, frames - start);
            byte[] input = new byte[count * stride];
            for (int i = 0; i < count; i++) {
                double time = (start + i) / (double)rate;
                // A3 on target input; louder E2 on channel 1 must be ignored.
                store(input, i * stride + channel * width, width, f.isBigEndian(), encoded(f, .2 * Math.sin(2 * Math.PI * 220 * time)));
                store(input, i * stride, width, f.isBigEndian(), encoded(f, .6 * Math.sin(2 * Math.PI * 82.407 * time)));
            }
            t.accept(output, decoder.decode(input, input.length, output));
            start += count;
        }
        check(messages.size() == 1 && messages.getFirst().getCommand() == ShortMessage.NOTE_ON
                && messages.getFirst().getData1() == 57 && messages.getFirst().getChannel() == 3, "ADAT PCM-to-MIDI on selected channel: " + messages);
        t.reset();
        check(messages.size() == 2 && messages.getLast().getCommand() == ShortMessage.NOTE_OFF && messages.getLast().getData1() == 57, "Release selected pitch");
    }
    private static List<String> child(String arg) {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return List.of(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-cp", System.getProperty("java.class.path"), StudioGuitarCaptureRegression.class.getName(), arg);
    }

    private static void pipeChild(String arg) throws Exception {
        if (arg.equals("--pipe-fail")) {
            System.err.println("simulated PipeWire server failure");
            Thread.sleep(300);
            System.exit(7);
        }
        // More than a pipe buffer of stderr must not stall or contaminate PCM.
        System.err.print("diagnostic ".repeat(3000));
        byte[] data = new byte[24 * 1024];
        boolean big = ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN;
        for (int i = 0; i < data.length / 2; i++)
            store(data, i * 2, 2, big, Math.round(.3 * 32768 * Math.sin(2 * Math.PI * 220 * i / 48000)));
        for (int i = 0; i < data.length; i += 701) {
            System.out.write(data, i, Math.min(701, data.length - i));
            System.out.flush();
        }
        // Simulate an idle unlinked graph after producing the test signal.
        Thread.sleep(30000);
    }

    private static void pipeWire() throws Exception {
        check(GuitarPipeWirePorts.capturePorts("alsa: capture_AUX0\nalsa:capture_AUX10\nalsa:capture_AUX2\nalsa:monitor_FL\nMidi:out\n").equals(List.of("alsa:capture_AUX2","alsa:capture_AUX10")), "Capture port selection and natural channel order");
        check("composer-unique:input_MONO".equals(GuitarPipeWirePorts.inputPort("composer-other:input_MONO\ncomposer-unique:input_MONO\n","composer-unique")), "Exact node port selection");
        var a = new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.MONO,.01,0,StatefulGuitarTracker.Options.DEFAULT,"alsa:capture_AUX0");
        var b = new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.STATEFUL,.02,1,StatefulGuitarTracker.Options.DEFAULT,"alsa:capture_AUX0");
        var c = new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.STATEFUL,.02,1,StatefulGuitarTracker.Options.DEFAULT,"alsa:capture_AUX10");
        check(a.sameSource(b) && !a.sameSource(c), "DSP-only changes retain capture; port changes reconnect");
        check(!GuitarCapture.captureLine(Port.Info.MICROPHONE), "ALSA Port control is not capture");
        check(!GuitarCapture.captureLine(new DataLine.Info(SourceDataLine.class, null)), "Playback isn't capture");
        check(GuitarCapture.captureLine(new DataLine.Info(TargetDataLine.class, null)), "PCM capture");
        check(GuitarPipeWire.helpHasRawFlag("  -a, --raw  Raw samples"), "New pw-record supports --raw");
        check(!GuitarPipeWire.helpHasRawFlag("  --format=VALUE    Raw sample format"), "Older pw-record");
        for (boolean raw : new boolean[]{false, true}) {
            var command = GuitarPipeWire.command(raw);
            check(command.contains("--target=0") && command.contains("--channels=1")
                    && command.contains("--rate=48000") && command.contains("--format=s16")
                    && command.getLast().equals("-") && command.contains("--raw") == raw,
                    "Manual routing command is explicit and version-aware");
        }

        // Exercise real process pipes with a child JVM instead of needing a
        // PipeWire daemon, physical interface or platform-specific shell.
        try (var source = GuitarPipeWire.open(child("--pipe-pcm"))) {
            var decoder = new GuitarPcm.Decoder(source.format(), 0);
            List<ShortMessage> messages = new ArrayList<>();
            var t = new GuitarTranscriber(GuitarTranscriber.Mode.MONO, 24000, 0, .01, messages::add);
            byte[] bytes = new byte[1024];
            float[] samples = new float[256];
            for (int i = 0; i < 24; i++) {
                int n = source.read(bytes);
                check(n == bytes.length, "Pipe short reads must be collected");
                t.accept(samples, decoder.decode(bytes, n, samples));
            }
            check(messages.size() == 1 && messages.getFirst().getData1() == 57, "Pipe signal to A3 MIDI");
            var reading = new CountDownLatch(1);
            Thread blocked = Thread.ofPlatform().daemon().start(() -> {
                reading.countDown();
                try { source.read(bytes); } catch (IOException expected) {}
            });
            check(reading.await(2, TimeUnit.SECONDS), "Reader starts");
            source.close();
            blocked.join(2000);
            check(!blocked.isAlive() && !source.isOpen(), "Stopping unlinked capture must unblock the reader and stop the child");
            t.reset();
            check(messages.size() == 2 && messages.getLast().getCommand() == ShortMessage.NOTE_OFF, "MIDI note off");
        }
        try (var source = GuitarPipeWire.open(child("--pipe-fail"))) {
            source.read(new byte[1024]);
            throw new AssertionError("Expected process failure");
        } catch (IOException | javax.sound.sampled.LineUnavailableException ex) {
            check(ex.getMessage().contains("simulated PipeWire server failure") && ex.getMessage().contains("exit 7"), "Child diagnostic: " + ex);
        }
    }


    private static void reconfigureCapture() throws Exception {
        var reads = new java.util.concurrent.Semaphore(0);
        var input = new java.util.concurrent.LinkedBlockingQueue<byte[]>();
        var events = new java.util.concurrent.LinkedBlockingQueue<ShortMessage>();
        var failures = new java.util.concurrent.LinkedBlockingQueue<String>();
        var source = new GuitarCapture.Source() {
            private volatile boolean open = true;
            int starts;
            public AudioFormat format() { return new AudioFormat(48000,16,1,true,false); }
            public void start() { starts++; }
            public boolean isOpen() { return open; }
            public String description() { return "test source"; }
            public int read(byte[] buffer) throws IOException {
                reads.release();
                try {
                    byte[] next = input.take();
                    System.arraycopy(next,0,buffer,0,next.length);
                    return next.length;
                } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IOException(ex); }
            }
            public void close() { open=false; input.offer(new byte[0]); }
        };
        var original = new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.MONO,.01,0);
        var changed = new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.MONO,.01,2);
        try(var capture = new GuitarCapture(original,events::offer,failures::offer,source)) {
            capture.start();
            check(reads.tryAcquire(3,TimeUnit.SECONDS),"Capture worker started");
            // 512 hardware frames become 256 analysis samples. Keep the sine phase continuous.
            int pos=0;
            for(int stage=0;stage<3;stage++) {
                if(stage==1)capture.reconfigure(original); // unchanged settings
                if(stage==2)capture.reconfigure(changed); // same source, new MIDI channel
                for(int block=0;block<16;block++) {
                    byte[] pcm=new byte[1024];
                    for(int i=0;i<512;i++,pos++)
                        store(pcm,i*2,2,false,Math.round(.2*32768*Math.sin(2*Math.PI*220*pos/48000)));
                    input.offer(pcm);
                    check(reads.tryAcquire(3,TimeUnit.SECONDS),"Capture continues after settings edit");
                }
                if(stage==0) {
                    var on=events.poll();
                    check(on!=null&&on.getCommand()==ShortMessage.NOTE_ON&&on.getData1()==57&&on.getChannel()==0,"Initial A3");
                } else if(stage==1) {
                    check(events.isEmpty(),"Unchanged settings must not release or retrigger");
                } else {
                    var off=events.poll(); var on=events.poll();
                    check(off!=null&&off.getCommand()==ShortMessage.NOTE_OFF&&off.getChannel()==0,"Old MIDI channel released");
                    check(on!=null&&on.getCommand()==ShortMessage.NOTE_ON&&on.getChannel()==2&&on.getData1()==57,"New MIDI channel");
                }
                check(source.starts==1&&source.isOpen()&&events.isEmpty()&&failures.isEmpty(),"Original source remains open");
            }
        }
        var off=events.poll(3,TimeUnit.SECONDS);
        check(off!=null&&off.getCommand()==ShortMessage.NOTE_OFF&&off.getChannel()==2,"Closing releases current channel");
    }

    private static void rawCapture() throws Exception {
        var reads=new java.util.concurrent.Semaphore(0);
        var input=new java.util.concurrent.LinkedBlockingQueue<byte[]>();
        var events=new java.util.concurrent.LinkedBlockingQueue<ShortMessage>();
        var source=new GuitarCapture.Source(){
            private volatile boolean open=true;
            public AudioFormat format(){return new AudioFormat(48000,16,1,true,false);}
            public void start(){}
            public boolean isOpen(){return open;}
            public String description(){return "raw test";}
            public int read(byte[] buffer)throws IOException{
                reads.release();
                try{byte[] next=input.take();System.arraycopy(next,0,buffer,0,next.length);return next.length;}
                catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IOException(ex);}
            }
            public void close(){open=false;input.offer(new byte[0]);}
        };
        var directory=java.nio.file.Files.createTempDirectory("composer-raw-capture-");
        var settings=new GuitarCapture.Settings(null,true,0,GuitarTranscriber.Mode.MONO,.01,2);
        try(var capture=new GuitarCapture(settings,events::offer,why->{},source)){
            capture.start();check(reads.tryAcquire(3,TimeUnit.SECONDS),"Raw test worker started");
            var raw=capture.beginRawTake(directory.resolve("normal.wav"));
            int pos=0;
            for(int stage=0;stage<2;stage++){
                for(int block=0;block<16;block++){
                    byte[] pcm=new byte[1024];
                    for(int i=0;i<512;i++,pos++)store(pcm,i*2,2,false,Math.round(.2*32768*Math.sin(2*Math.PI*220*pos/48000)));
                    input.offer(pcm);check(reads.tryAcquire(3,TimeUnit.SECONDS),"Capture reads next block");
                }
                var level=capture.inputLevel();
                check(level!=null&&level.peak()>.18&&level.rms()>.10,"Continuous dry input meter in both raw and live modes");
                if(stage==0){
                    check(events.isEmpty(),"Raw recording bypasses live MIDI");
                    capture.endRawTake(raw,null);
                    var result=raw.completion().get(5,TimeUnit.SECONDS);
                    check(result.complete()&&result.frames()==8192&&result.rate()==48000,"Complete native-rate capture");
                    check(source.isOpen(),"Raw stop keeps source connected");
                }else{
                    var on=events.poll();check(on!=null&&on.getCommand()==ShortMessage.NOTE_ON&&on.getData1()==57&&on.getChannel()==2,"Live tracking resumes after raw take");
                }
            }
            var partial=capture.beginRawTake(directory.resolve("partial.wav"));
            input.offer(new byte[1024]);check(reads.tryAcquire(3,TimeUnit.SECONDS),"Partial take receives data");
            capture.close();check(capture.inputLevel()==null,"Disconnected input meter clears");
            var result=partial.completion().get(5,TimeUnit.SECONDS);
            check(!result.complete()&&result.frames()==512,"Disconnect retains incomplete audio");
        }finally{
            try(var files=java.nio.file.Files.list(directory)){for(var file:files.toList())java.nio.file.Files.deleteIfExists(file);}
            java.nio.file.Files.deleteIfExists(directory);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].startsWith("--pipe-")) { pipeChild(args[0]); return; }
        candidates();
        for (boolean big : new boolean[]{false, true}) {
            decode(format(SIGNED, 48000, 16, 2, 2, big));
            decode(format(SIGNED, 44100, 24, 18, 3, big));
            decode(format(SIGNED, 48000, 24, 18, 4, big));
            decode(format(SIGNED, 96000, 32, 14, 4, big));
            decode(format(UNSIGNED, 48000, 16, 2, 2, big));
            decode(format(FLOAT, 48000, 32, 18, 4, big));
            decode(format(FLOAT, 88200, 64, 14, 8, big));
        }
        midi(format(SIGNED, 48000, 32, 18, 4, false), 10);
        midi(format(SIGNED, 44100, 24, 18, 3, false), 17);
        midi(format(SIGNED, 96000, 32, 14, 4, false), 13);
        pipeWire();
        reconfigureCapture();
        rawCapture();
        System.out.println("StudioGuitarCaptureRegression passed");
    }
}
