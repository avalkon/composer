package com.digero.maestro.guitar;

import javax.sound.midi.*;
import javax.sound.sampled.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.Consumer;

/** Shared input settings and an independent desktop MIDI-output bridge. */
public final class GuitarToMidi {
    private GuitarToMidi() {}
    private record Input(Mixer.Info info, boolean pipeWire, String port) {
        @Override public String toString() {
            return pipeWire ? (port == null ? "PipeWire (manual graph routing)" : "PipeWire — " + port) : info == null ? "System default input" : (info instanceof AudioInputSettings.MissingMixer?"Unavailable: ":"")+info.getName() + " — " + info.getDescription();
        }
    }
    private record Output(MidiDevice.Info info) {
        @Override public String toString() { return info.getName() + " — " + info.getDescription(); }
    }
    private static final class SettingsPanel extends JPanel {
        final JComboBox<Input> input = new JComboBox<>();
        final JSpinner channel = new JSpinner(new SpinnerNumberModel(1, 1, GuitarPcm.MAX_CHANNELS, 1));
        final JLabel channelHint = new JLabel();
        final JComboBox<GuitarTranscriber.Mode> mode;
        private final AudioInstrument instrument;
        private final boolean nonGuitar;
        final JSpinner gate = new JSpinner(new SpinnerNumberModel(.012, .001, .2, .001));
        final JSpinner midi = new JSpinner(new SpinnerNumberModel(1, 1, 16, 1));
        final JSpinner tuning = new JSpinner(new SpinnerNumberModel(0, -100, 100, 1));
        final JSpinner velocityRef = new JSpinner(new SpinnerNumberModel(.12, .01, 1., .01));
        final JSpinner curve = new JSpinner(new SpinnerNumberModel(.5, .25, 4., .05));
        final JSpinner singleAttack = new JSpinner(new SpinnerNumberModel(3, 1, 12, 1));
        final JSpinner chordAttack = new JSpinner(new SpinnerNumberModel(6, 1, 12, 1));
        final JSpinner release = new JSpinner(new SpinnerNumberModel(3, 1, 20, 1));
        final JSpinner retrigger = new JSpinner(new SpinnerNumberModel(2., 1.2, 10., .1));
        private final GuitarProfiles profiles;
        private final JComboBox<String> profile=new JComboBox<>();
        private final JButton measureTuning=new JButton("Measure tuning…");
        private final JButton timingReport=new JButton("Recent timing CSV…");
        private GuitarMidiDevice activeDevice;
        void activeDevice(GuitarMidiDevice device){
            activeDevice=device;measureTuning.setEnabled(!nonGuitar&&device!=null&&device.isOpen());timingReport.setEnabled(device!=null&&device.isOpen());
        }
        private void profileError(Exception ex){
            JOptionPane.showMessageDialog(this,ex.getMessage(),instrument.label()+" profile",JOptionPane.ERROR_MESSAGE);
        }
        private void refreshProfiles(String selected){
            profile.removeAllItems();
            try{for(String name:profiles.names())profile.addItem(name);if(selected!=null)profile.setSelectedItem(selected);}
            catch(Exception ex){profileError(ex);}
        }
        private void loadProfile(){
            String name=(String)profile.getSelectedItem();if(name==null)return;
            try{
                var p=profiles.load(name);var o=p.tracking();
                if(AudioInstrument.forMode(p.mode())!=instrument)throw new IllegalArgumentException("Profile belongs to a different instrument type");
                mode.setSelectedItem(p.mode().selectableReplacement());gate.setValue(p.gate());
                if(p.mode()!=p.mode().selectableReplacement()) JOptionPane.showMessageDialog(this,
                    "This profile uses a retired chord detector. Stateful has been selected instead. Your saved profile is unchanged until you save it again.",
                    "Retired guitar mode",JOptionPane.INFORMATION_MESSAGE);
                tuning.setValue((int)Math.round(o.tuningCents()));velocityRef.setValue(o.fullVelocityRms());
                curve.setValue(o.velocityCurve());singleAttack.setValue(o.singleAttack());chordAttack.setValue(o.chordAttack());
                release.setValue(o.release());retrigger.setValue(o.retriggerRatio());
            }catch(Exception ex){profileError(ex);}
        }
        private void saveProfile(){
            String name=JOptionPane.showInputDialog(this,"Profile name (detector settings only; no device or channel):",profile.getSelectedItem());
            if(name==null)return;
            try{
                name=GuitarProfiles.name(name);
                if(profiles.names().contains(name)&&JOptionPane.showConfirmDialog(this,"Overwrite "+name+"?","Save profile",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
                var s=settings();profiles.save(name,new GuitarProfiles.Profile(s.mode(),s.gate(),s.tracking()));refreshProfiles(name);
            }catch(Exception ex){profileError(ex);}
        }
        private void deleteProfile(){
            String name=(String)profile.getSelectedItem();if(name==null)return;
            if(JOptionPane.showConfirmDialog(this,"Delete "+name+"?","Delete profile",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
            try{profiles.delete(name);refreshProfiles(null);}catch(Exception ex){profileError(ex);}
        }
        private void tune(){
            var device=activeDevice;
            if(device==null||!device.isOpen())return;
            GuitarTuning probe;
            try{probe=device.beginTuning();}catch(Exception ex){profileError(ex);return;}
            var note=new JLabel("Play isolated notes, one string at a time.");
            var offset=new JLabel("Measuring stable pitch…");
            var p=new JPanel(new GridLayout(0,1,5,5));
            p.add(new JLabel("Reference A440; offsets are relative to the nearest semitone."));
            p.add(note);p.add(offset);
            p.add(new JLabel("Let each note settle. Apply only if the strings are consistently offset."));
            String[] names={"C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"};
            var timer=new javax.swing.Timer(100,e->{
                var q=probe.reading();
                note.setText(q.note()<0?"Play isolated notes, one string at a time.":String.format(java.util.Locale.ROOT,"%s%d   %+.1f cents",names[q.note()%12],q.note()/12-1,q.cents()));
                offset.setText(q.observations()<4?"Measuring stable pitch…":String.format(java.util.Locale.ROOT,"Measured offset: %+.1f cents (%d stable windows)",q.offset(),q.observations()));
            });
            try{
                timer.start();
                int result=JOptionPane.showOptionDialog(this,p,"Live input tuning",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,null,new String[]{"Use measured offset","Cancel"},"Cancel");
                var q=probe.reading();
                if(result==0){
                    if(!device.isOpen()||q.observations()<4||!Double.isFinite(q.offset()))throw new IllegalStateException("Not enough stable tuning observations");
                    tuning.setValue((int)Math.round(q.offset()));
                }
            }catch(Exception ex){profileError(ex);}
            finally{timer.stop();device.endTuning(probe);}
        }
        private void updateTracking() {
            boolean active = mode.isEnabled() && (mode.getSelectedItem() == GuitarTranscriber.Mode.STATEFUL || mode.getSelectedItem() == GuitarTranscriber.Mode.TIMED || mode.getSelectedItem() == GuitarTranscriber.Mode.ADAPTIVE || mode.getSelectedItem() == GuitarTranscriber.Mode.BASS_STATEFUL);
            for (JSpinner s : new JSpinner[]{tuning,velocityRef,curve,singleAttack,release}) s.setEnabled(active||nonGuitar);
            chordAttack.setEnabled(active);
            retrigger.setEnabled(active||mode.getSelectedItem()==GuitarTranscriber.Mode.VOCAL_TIMED||mode.getSelectedItem()==GuitarTranscriber.Mode.BASS_TIMED);
        }
        SettingsPanel() { this(null,AudioInstrument.GUITAR); }
        SettingsPanel(GuitarCapture.Settings previous,AudioInstrument instrument) {
            super(new GridLayout(0, 2, 6, 6));
            this.instrument=instrument;nonGuitar=instrument!=AudioInstrument.GUITAR;profiles=GuitarProfiles.user(instrument);
            mode=new JComboBox<>(instrument.modes());
            midi.setValue(instrument.defaultChannel);gate.setValue(instrument.defaultGate);release.setValue(instrument.defaultRelease);

            input.addItem(new Input(null, false, null));
            if (GuitarPipeWire.isLinux()) {
                input.addItem(new Input(null, true, null));
                try { for (String port : GuitarPipeWirePorts.discover()) input.addItem(new Input(null, true, port)); }
                catch (LineUnavailableException ex) { input.setToolTipText(ex.getMessage() + " — manual routing remains available"); }
            }
            for (var info : AudioSystem.getMixerInfo()) {
                try {
                    var mixer = AudioSystem.getMixer(info);
                    // ALSA Port mixers expose controls, not PCM samples.
                    if (GuitarCapture.hasCaptureLines(mixer)) input.addItem(new Input(info, false, null));
                } catch (IllegalArgumentException ignored) { /* Device disappeared. */ }
            }
            var profileButtons=new JPanel(new FlowLayout(FlowLayout.LEFT,2,0));
            for(String label:new String[]{"Load","Save…","Delete"}){
                var button=new JButton(label);
                button.addActionListener(e->{switch(label){case "Load"->loadProfile();case "Save…"->saveProfile();default->deleteProfile();}});
                profileButtons.add(button);
            }
            add(new JLabel("Instrument profile"));add(profile);
            add(new JLabel("Manage profiles"));add(profileButtons);
            refreshProfiles(null);
            add(new JLabel("Audio input")); add(input);
            add(new JLabel("Interface channel (1-based)")); add(channel);
            add(new JLabel("Capture channels")); add(channelHint);
            channel.setToolTipText("Select the channel carrying the instrument or microphone, not the MIDI channel. For ADAT select its position in the USB capture stream.");
            input.addActionListener(e -> updateChannelHint());
            updateChannelHint();
            add(new JLabel("Tracking mode")); add(mode);
            mode.setToolTipText(nonGuitar?instrument.label()+": legacy uses receipt time; attack-timed estimates earlier recorded positions. Bass chords supports overlapping pitches. Calibrate residual recording delay only for attack-timed.":"Attack-timed estimates earlier recorded note positions in Composer. Set recording compensation to residual capture delay only; live monitoring is unchanged.");
            add(new JLabel("Noise gate (RMS)")); add(gate);
            add(new JLabel("MIDI channel")); add(midi);
            gate.setToolTipText("Increase to ignore noise; decrease for quieter input.");
            add(new JLabel(nonGuitar?"Reference tuning offset (cents)":"Stateful: tuning offset (cents)")); add(tuning);
            if(!nonGuitar){add(new JLabel("Live tuning (connected input)"));add(measureTuning);}
            measureTuning.addActionListener(e->tune());
            add(new JLabel("Recent MIDI timing (last 256 edges)"));add(timingReport);
            timingReport.addActionListener(e->{
                if(activeDevice==null)return;
                var area=new JTextArea(activeDevice.timingReport(),18,70);area.setEditable(false);area.setCaretPosition(0);
                var copy=new JButton("Copy CSV");copy.addActionListener(ev->{area.selectAll();area.copy();});
                var report=new JPanel(new BorderLayout());report.add(new JScrollPane(area),BorderLayout.CENTER);report.add(copy,BorderLayout.SOUTH);
                JOptionPane.showMessageDialog(this,report,"MIDI timing snapshot (host-relative; not audio timestamps)",JOptionPane.PLAIN_MESSAGE);
            });activeDevice(null);
            tuning.setToolTipText("0 = A440; -34 = approximately A431.4. Use a measured tuning offset, not a pitch transpose.");
            add(new JLabel(nonGuitar?"Full velocity RMS":"Stateful: full velocity RMS")); add(velocityRef);
            velocityRef.setToolTipText("Lower to make MIDI louder without changing the noise gate.");
            add(new JLabel(nonGuitar?"Velocity curve":"Stateful: velocity curve")); add(curve);
            add(new JLabel(nonGuitar?"Pitch confirmation (hops)":"Stateful: single attack (hops)")); add(singleAttack);
            if(instrument!=AudioInstrument.VOCAL){add(new JLabel("Stateful: chord attack (hops)")); add(chordAttack);}
            add(new JLabel(nonGuitar?"Release (hops)":"Stateful: release (hops)")); add(release);
            add(new JLabel(nonGuitar?"Attack timing / retrigger rise ratio":"Stateful: retrigger rise ratio")); add(retrigger);
            retrigger.setToolTipText(nonGuitar?"Attack-timed modes: lower detects smaller energy rises. In bass chords mode it also controls same-pitch retriggers; lower can create false attacks.":"Lower = more sensitive to new plucks, but more false retriggers. One hop is about 11 ms.");
            mode.addActionListener(e -> updateTracking());
            if (previous != null) {
                var old = new Input(previous.mixer(), previous.pipeWire(), previous.pipeWirePort());
                boolean found = false;
                for (int i=0;i<input.getItemCount();i++) if (old.equals(input.getItemAt(i))) { found=true; break; }
                if (!found) input.addItem(old);
                input.setSelectedItem(old);
                channel.setValue(previous.inputChannel()+1);
                mode.setSelectedItem(previous.mode().selectableReplacement());
                gate.setValue(previous.gate()); midi.setValue(previous.midiChannel()+1);
                var o=previous.tracking();
                tuning.setValue((int)Math.round(o.tuningCents())); velocityRef.setValue(o.fullVelocityRms());
                curve.setValue(o.velocityCurve()); singleAttack.setValue(o.singleAttack());
                chordAttack.setValue(o.chordAttack()); release.setValue(o.release()); retrigger.setValue(o.retriggerRatio());
            }
            updateChannelHint();
            updateTracking();
        }
        private void updateChannelHint() {
            try {
                var selected = (Input)input.getSelectedItem();
                boolean graph = selected != null && selected.pipeWire();
                channel.setEnabled(input.isEnabled() && !graph);
                if (graph) {
                    channelHint.setText(selected.port() == null ? ("Mono: patch to "+instrument.nodeDescription()) : "Mono: linked automatically");
                    return;
                }
                if (selected == null || selected.info() == null) {
                    channelHint.setText("Depends on the default device");
                    return;
                }
                var formats = GuitarCapture.advertisedFormats(selected.info());
                int max = formats.stream().mapToInt(AudioFormat::getChannels).max().orElse(-1);
                channelHint.setText(max > 0 ? "Reported up to " + max + " (rate-dependent)" : "Checked on connection");
            } catch (IllegalArgumentException ex) {
                channelHint.setText("Checked on connection");
            }
        }
        GuitarCapture.Settings settings() throws java.text.ParseException {
            gate.commitEdit(); midi.commitEdit();
            for (JSpinner s : new JSpinner[]{tuning,velocityRef,curve,singleAttack,chordAttack,release,retrigger}) s.commitEdit();
            var options = new StatefulGuitarTracker.Options(((Number)tuning.getValue()).doubleValue(),
                    ((Number)velocityRef.getValue()).doubleValue(), ((Number)curve.getValue()).doubleValue(),
                    (Integer)singleAttack.getValue(), (Integer)chordAttack.getValue(), (Integer)release.getValue(),
                    ((Number)retrigger.getValue()).doubleValue());
            Input selected = (Input)input.getSelectedItem();
            if(selected.info() instanceof AudioInputSettings.MissingMixer)throw new IllegalArgumentException("Saved audio input is unavailable; choose a replacement.");
            if (!selected.pipeWire()) channel.commitEdit();
            return new GuitarCapture.Settings(selected.info(), selected.pipeWire(),
                    selected.pipeWire() ? 0 : (Integer)channel.getValue() - 1,
                    (GuitarTranscriber.Mode)mode.getSelectedItem(), ((Number)gate.getValue()).doubleValue(), (Integer)midi.getValue() - 1, options, selected.port());
        }
        void editing(boolean enabled) {
            for (var child : getComponents()) child.setEnabled(enabled);
            if (enabled) updateChannelHint();
            updateTracking();
            activeDevice(activeDevice);
        }
    }
    public static GuitarMidiDevice.Info chooseInput(Component owner, Consumer<String> failed) {
        return chooseInput(owner, failed, null);
    }
    public static GuitarMidiDevice.Info chooseInput(Component owner, Consumer<String> failed, GuitarMidiDevice current) {
        return chooseAudioInput(owner,failed,current,AudioInstrument.GUITAR);
    }
    public static GuitarMidiDevice.Info chooseVocalInput(Component owner,Consumer<String> failed,GuitarMidiDevice current){
        return chooseAudioInput(owner,failed,current,AudioInstrument.VOCAL);
    }
    public static GuitarMidiDevice.Info chooseAudioInput(Component owner,Consumer<String> failed,GuitarMidiDevice current,AudioInstrument instrument){
        return chooseAudioSettings(owner,failed,current,current==null?null:current.settings(),instrument);
    }
    public static GuitarMidiDevice.Info editSavedAudioInput(Component owner,Consumer<String> failed,GuitarMidiDevice current,GuitarMidiDevice.Info saved){
        return chooseAudioSettings(owner,failed,current,current==null?AudioInputSettings.decode(saved.encodedSettings()):current.settings(),saved.instrument());
    }
    private static GuitarMidiDevice.Info chooseAudioSettings(Component owner,Consumer<String> failed,GuitarMidiDevice current,GuitarCapture.Settings previous,AudioInstrument instrument){
        var panel = new SettingsPanel(previous,instrument);
        panel.activeDevice(current);
        var type=new JComboBox<>(new String[]{instrument.label()});type.setEnabled(false);
        var header=new JPanel(new BorderLayout(8,4));header.add(new JLabel("Translator"),BorderLayout.WEST);header.add(type);
        var editor=new JPanel(new BorderLayout(8,8));editor.add(header,BorderLayout.NORTH);editor.add(panel,BorderLayout.CENTER);
        while (JOptionPane.showConfirmDialog(owner, editor, instrument.liveLabel()+(current==null?"":" — settings"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            try { return new GuitarMidiDevice.Info(panel.settings(), failed); }
            catch (Exception ex) { JOptionPane.showMessageDialog(owner, ex.getMessage(), "Guitar MIDI", JOptionPane.ERROR_MESSAGE); }
        }
        return null;
    }
    /** One add editor for all available translator types. Draft settings stay
     * in memory when switching the dropdown; Cancel never starts capture. */
    public static GuitarMidiDevice.Info chooseNewAudioInput(Component owner,Consumer<String> failed,AudioInstrument[] available){
        if(available.length==0)return null;
        var type=new JComboBox<>(available);
        type.setRenderer((list,value,index,selected,focus)->new DefaultListCellRenderer().getListCellRendererComponent(list,value==null?"":value.label(),index,selected,focus));
        var drafts=new java.util.EnumMap<AudioInstrument,SettingsPanel>(AudioInstrument.class);
        var body=new JPanel(new BorderLayout());
        Runnable refresh=()->{
            body.removeAll();
            var instrument=(AudioInstrument)type.getSelectedItem();
            body.add(drafts.computeIfAbsent(instrument,k->new SettingsPanel(null,k)),BorderLayout.CENTER);
            body.revalidate();body.repaint();
            var window=SwingUtilities.getWindowAncestor(body);if(window!=null)window.pack();
        };
        var header=new JPanel(new BorderLayout(8,4));header.add(new JLabel("Translator"),BorderLayout.WEST);header.add(type,BorderLayout.CENTER);
        var panel=new JPanel(new BorderLayout(8,8));panel.add(header,BorderLayout.NORTH);panel.add(body,BorderLayout.CENTER);
        refresh.run();type.addActionListener(e->refresh.run());
        while(JOptionPane.showConfirmDialog(owner,panel,"Add audio instrument",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            try{return new GuitarMidiDevice.Info(drafts.get((AudioInstrument)type.getSelectedItem()).settings(),failed);}
            catch(Exception ex){JOptionPane.showMessageDialog(owner,ex.getMessage(),"Audio instrument",JOptionPane.ERROR_MESSAGE);}
        }
        return null;
    }
    public static boolean applyIfSameSource(GuitarMidiDevice current, GuitarMidiDevice.Info next) {
        if (current == null || !current.isOpen() || !current.sameSource(next)) return false;
        current.reconfigure(next);
        return true;
    }
    public static void main(String[] args) {
        var flags=java.util.Arrays.asList(args);
        var instrument=flags.contains("--bass")?AudioInstrument.BASS:flags.contains("--vocals")?AudioInstrument.VOCAL:AudioInstrument.GUITAR;
        SwingUtilities.invokeLater(()->show(instrument));
    }
    private static void show(AudioInstrument instrument) {
        JFrame frame = new JFrame(instrument.bridgeTitle());
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var settings = new SettingsPanel(null,instrument);
        var outputs = new JComboBox<Output>();
        for (var info : MidiSystem.getMidiDeviceInfo()) {
            try {
                var device = MidiSystem.getMidiDevice(info);
                if (!(device instanceof Sequencer) && device.getMaxReceivers() != 0) outputs.addItem(new Output(info));
            } catch (MidiUnavailableException ignored) {}
        }
        var route = new JPanel(new BorderLayout(8, 8));
        route.add(new JLabel("MIDI destination"), BorderLayout.WEST);
        route.add(outputs, BorderLayout.CENTER);
        var status = new JLabel("Select an audio input and MIDI destination.");
        var start = new JButton("Start");
        var stop = new JButton("Stop"); stop.setEnabled(false);
        var apply = new JButton("Apply settings"); apply.setEnabled(false);
        var buttons = new JPanel(); buttons.add(start); buttons.add(stop); buttons.add(apply);
        var panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        panel.add(settings, BorderLayout.NORTH); panel.add(route, BorderLayout.CENTER);
        var bottom = new JPanel(new BorderLayout()); bottom.add(status, BorderLayout.NORTH); bottom.add(buttons, BorderLayout.SOUTH);
        panel.add(bottom, BorderLayout.SOUTH);
        class Session {
            GuitarMidiDevice guitar;
            MidiDevice destination;
            Receiver receiver;
            int generation;
            void stop() {
                generation++;
                if (guitar != null) guitar.close();
                if (receiver != null) receiver.close();
                if (destination != null) destination.close();
                guitar = null; receiver = null; destination = null;
                settings.activeDevice(null);
                settings.editing(true); apply.setEnabled(false); outputs.setEnabled(true); start.setEnabled(outputs.getItemCount() > 0); stop.setEnabled(false);
                status.setText("Stopped.");
            }
            void start() throws Exception {
                int token = ++generation;
                var info = new GuitarMidiDevice.Info(settings.settings(), failure -> SwingUtilities.invokeLater(() -> {
                    if (generation == token) { stop(); status.setText("Capture failed: " + failure); }
                }));
                destination = MidiSystem.getMidiDevice(((Output)outputs.getSelectedItem()).info());
                destination.open(); receiver = destination.getReceiver();
                guitar = info.device(); guitar.open(); guitar.getTransmitter().setReceiver(receiver);
                settings.activeDevice(guitar);
                settings.input.setEnabled(false); settings.channel.setEnabled(false); apply.setEnabled(true); outputs.setEnabled(false); start.setEnabled(false); stop.setEnabled(true);
                status.setText("Listening — " + guitar.captureDescription());
            }
        }
        var session = new Session();
        start.setEnabled(outputs.getItemCount() > 0);
        if (outputs.getItemCount() == 0) status.setText("No MIDI outputs detected. Connect a MIDI device or loopback, then relaunch.");
        start.addActionListener(e -> {
            try { session.start(); }
            catch (Exception ex) { session.stop(); JOptionPane.showMessageDialog(frame, ex.toString(), "Guitar MIDI", JOptionPane.ERROR_MESSAGE); }
        });
        stop.addActionListener(e -> session.stop());
        apply.addActionListener(e -> {
            try {
                if (session.guitar == null || !applyIfSameSource(session.guitar, new GuitarMidiDevice.Info(settings.settings(), ignored -> {})))
                    throw new IllegalStateException("Stop and restart to change capture source");
                status.setText("Settings applied — " + session.guitar.captureDescription());
            } catch (Exception ex) { JOptionPane.showMessageDialog(frame, ex.toString(), "Guitar MIDI", JOptionPane.ERROR_MESSAGE); }
        });
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { session.stop(); }
        });
        frame.setContentPane(panel); frame.pack(); frame.setLocationByPlatform(true); frame.setVisible(true);
    }
}
