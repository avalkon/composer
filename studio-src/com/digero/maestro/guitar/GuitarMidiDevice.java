package com.digero.maestro.guitar;

import javax.sound.midi.*;
import javax.sound.sampled.LineUnavailableException;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * In-process input-only MIDI device. Composer can connect it through its
 * existing keyboard path without a virtual OS port or a second recording path.
 */
public final class GuitarMidiDevice implements MidiDevice {
    /** In-process opt-in metadata; never overload Java Sound's timestamp. */
    public interface TimedReceiver extends Receiver {
        void sendTimed(ShortMessage message,long estimatedAgeNanos);
    }
    public static final class Info extends MidiDevice.Info {
        private volatile GuitarCapture.Settings settings;
        private final Consumer<String> failure;
        private final String nodeName,nodeDescription;
        Info(GuitarCapture.Settings settings, Consumer<String> failure) {
            this(settings,failure,null,null);
        }
        private Info(GuitarCapture.Settings settings,Consumer<String> failure,String nodeName,String nodeDescription) {
            super(AudioInstrument.forMode(settings.mode()).label()+" MIDI", "Composer", "Live "+AudioInstrument.forMode(settings.mode()).key()+" audio to MIDI", "1");
            this.settings = settings;
            this.failure = Objects.requireNonNull(failure);
            this.nodeName=nodeName;this.nodeDescription=nodeDescription;
        }
        public String encodedSettings(){return AudioInputSettings.encode(settings);}
        public static Info fromSettings(String encoded,Consumer<String> failure){return new Info(AudioInputSettings.decode(encoded),failure);}
        public Info forInstance(String label){
            if(label.isBlank()||label.length()>80||label.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid instrument name");
            return new Info(settings,failure,instrument().nodeName()+"-"+java.util.UUID.randomUUID(),"Composer "+label);
        }
        public AudioInstrument instrument(){return AudioInstrument.forMode(settings.mode());}
        public boolean vocal(){return instrument()==AudioInstrument.VOCAL;}
        public GuitarMidiDevice device() { return new GuitarMidiDevice(this); }
    }
    private final Info info;
    private volatile GuitarCapture capture;
    private volatile Receiver receiver;
    private final Transmitter transmitter = new Transmitter() {
        @Override public void setReceiver(Receiver destination) {
            var current = capture;
            if (current == null || !current.isOpen()) throw new IllegalStateException("Guitar input closed");
            if (receiver != null) throw new IllegalStateException("Guitar input already routed");
            receiver = Objects.requireNonNull(destination);
            current.start();
        }
        @Override public Receiver getReceiver() { return receiver; }
        @Override public void close() { GuitarMidiDevice.this.close(); }
    };
    private boolean transmitterTaken;

    private GuitarMidiDevice(Info info) { this.info = info; }
    @Override public Info getDeviceInfo() { return info; }
    @Override public void open() throws MidiUnavailableException {
        if (isOpen()) return;
        close();
        try {
            capture = new GuitarCapture(info.settings, (message,age) -> {
                Receiver target = receiver;
                if (target instanceof TimedReceiver timed) timed.sendTimed(message,age);
                else if (target != null) target.send(message, -1);
            }, info.failure,info.nodeName,info.nodeDescription);
        } catch (LineUnavailableException | IllegalArgumentException ex) {
            var midi = new MidiUnavailableException(ex.getMessage());
            midi.initCause(ex); throw midi;
        }
    }
    @Override public void close() {
        var current = capture;
        capture = null;
        if (current != null) current.close();
        receiver = null;
        transmitterTaken = false;
    }
    GuitarCapture.Settings settings() { return info.settings; }
    GuitarTuning beginTuning() {
        var current=capture;
        if(current==null||!current.isOpen())throw new IllegalStateException("Connect the audio input first");
        return current.beginTuning();
    }
    void endTuning(GuitarTuning probe){var current=capture;if(current!=null)current.endTuning(probe);}
    boolean sameSource(Info next) { return info.settings.sameSource(next.settings); }
    void reconfigure(Info next) {
        var current = capture;
        if (current == null || !current.isOpen()) throw new IllegalStateException("Guitar input closed");
        current.reconfigure(next.settings);
        info.settings = next.settings;
    }
    String timingReport(){var current=capture;return current==null?"Not connected":current.timingReport();}
    public String settingsDescription(){var s=info.settings;return s.mode().toString()+" · MIDI ch "+(s.midiChannel()+1);}
    public RawAudioTake.Level inputLevel(){var current=capture;return current==null?null:current.inputLevel();}
    public int midiChannel(){return info.settings.midiChannel();}
    public RawAudioTake beginRawTake(java.nio.file.Path path)throws java.io.IOException{
        var current=capture;if(current==null)throw new IllegalStateException("Connect the audio source first");
        return current.beginRawTake(path);
    }
    public void endRawTake(RawAudioTake take,String reason){
        var current=capture;if(current!=null)current.endRawTake(take,reason);else take.stop(reason);
    }
    public String captureDescription() { var current = capture; return current == null ? "Not connected" : current.description(); }
    @Override public boolean isOpen() { var current = capture; return current != null && current.isOpen(); }
    @Override public long getMicrosecondPosition() { return -1; }
    @Override public int getMaxReceivers() { return 0; }
    @Override public int getMaxTransmitters() { return 1; }
    @Override public Receiver getReceiver() throws MidiUnavailableException { throw new MidiUnavailableException("Input-only guitar device"); }
    @Override public List<Receiver> getReceivers() { return List.of(); }
    @Override public Transmitter getTransmitter() throws MidiUnavailableException {
        if (!isOpen() || transmitterTaken) throw new MidiUnavailableException("Guitar input unavailable");
        transmitterTaken = true; return transmitter;
    }
    @Override public List<Transmitter> getTransmitters() { return transmitterTaken ? List.of(transmitter) : List.of(); }
}
