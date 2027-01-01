package com.digero.maestro.noteedit;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.*;
import javax.swing.*;
import static com.digero.maestro.noteedit.StudioNavigationRegression.*;

public final class StudioRollWorkflowRegression {
    static void ctrlClick(JComponent c,int x,int y){
        c.dispatchEvent(new MouseEvent(c,MouseEvent.MOUSE_PRESSED,System.currentTimeMillis(),InputEvent.CTRL_DOWN_MASK|InputEvent.BUTTON1_DOWN_MASK,x,y,1,false,MouseEvent.BUTTON1));
        c.dispatchEvent(new MouseEvent(c,MouseEvent.MOUSE_RELEASED,System.currentTimeMillis(),InputEvent.CTRL_DOWN_MASK,x,y,1,false,MouseEvent.BUTTON1));
    }
    static void viewport(StudioFrame s)throws Exception{
        s.project=new StudioProject();
        var a=s.project.addTrack("First",false);var ac=s.project.addClip(a,"Long",0,38400);
        var b=s.project.addTrack("Second",false);s.project.addClip(b,"Intro",0,1920);
        var bc=s.project.addClip(b,"Matching",1920,38400);
        var late=s.project.addClip(b,"Later",48000,57600);
        var empty=s.project.addTrack("Empty",false);
        s.rollBeatWidth=160;invoke(s,"selectFirst");invoke(s,"refreshAll");
        s.setSize(1480,1100);layout(s);layout(s);
        StudioFrame.anchorScroll(s.pianoScroll,s.piano,s.piano.x(11520),s.piano.KEY);
        long left=s.rollLeftTick();check(left==11520,"Fixture horizontally scrolled");
        s.playhead=14400;
        // A note grid can already be laid out at a height different from
        // its preferred height (notably during resize or offscreen testing).
        s.piano.setSize(s.piano.getWidth(),380);int height=s.piano.getHeight();
        s.selectTrack(b);
        check(s.piano.getHeight()==height,"Horizontal track anchoring never changes the note grid height");
        check(s.clip==bc&&s.rollLeftTick()==left&&s.playhead==14400,"Track selection chooses matching clip and preserves absolute time, not relative scroll");
        s.selectTrack(empty);s.selectTrack(a);
        check(s.clip==ac&&s.rollLeftTick()==left&&s.playhead==14400,"Track without clips does not lose editing location");
        s.select(b,late);
        check(s.rollLeftTick()==late.start&&s.playhead==14400,"Explicit distant clip starts a new viewport without seeking");
        s.timeline.setSize(s.timeline.getPreferredSize());
        int y=s.rowTop(1)+10;
        click(s.timeline,s.timeline.x(52800),y,MouseEvent.BUTTON1);
        check(s.playhead==52800&&s.clip==late,"Single click in a clip seeks to the snapped clicked time");
        long before=s.playhead;
        drag(s.timeline,s.timeline.x(52800),y,s.timeline.x(53760),y);
        check(s.playhead==before&&late.start==48960,"Dragging a clip does not seek");
    }
    static void adjacent(StudioFrame s)throws Exception{
        s.project=new StudioProject();
        var a=s.project.addTrack("Current",false);
        var first=s.project.addClip(a,"First",0,3840);
        var second=s.project.addClip(a,"Second",3840,7680);
        var third=s.project.addClip(a,"Third",7680,11520);
        var gap=s.project.addClip(a,"After gap",15360,19200);
        var other=s.project.addTrack("Other",false);var otherClip=s.project.addClip(other,"Other",0,11520);
        var n1=EditableNote.create(60,90,0,960,1440);first.notes.add(n1);
        var n2=EditableNote.create(62,80,0,4800,5280);second.notes.add(n2);
        var n3=EditableNote.create(64,75,0,8640,9120);third.notes.add(n3);
        gap.notes.add(EditableNote.create(65,70,0,16320,16800));
        otherClip.notes.add(EditableNote.create(66,85,1,960,1440));
        s.rollBeatWidth=160;invoke(s,"selectFirst");invoke(s,"refreshAll");
        s.setSize(1480,1100);layout(s);layout(s);s.timeline.setSize(s.timeline.getPreferredSize());
        int y=s.rowTop(0)+10;
        ctrlClick(s.timeline,s.timeline.x(4800),y);
        check(s.rollNotes().size()==1&&s.clip==second,"Option off retains single-clip view");
        s.options.adjacentSelectedClips=true;invoke(s,"refreshSelection");
        check(s.rollClips().size()==2&&s.rollStart()==0&&s.rollEnd()==7680,"Both adjacent selected clips span the roll");
        ctrlClick(s.timeline,s.timeline.x(8640),y);
        check(s.rollClips().size()==3&&s.rollEnd()==11520,"Three contiguous clips shown");
        s.chooseClips(List.of(first.id,second.id,third.id,gap.id,otherClip.id));
        check(s.rollNotes().size()==3&&s.rollStart()==0&&s.rollEnd()==11520,"Gap and other track excluded in Current Part");
        StudioFrame.anchorScroll(s.pianoScroll,s.piano,s.piano.KEY,s.piano.KEY);
        s.piano.setSize(s.piano.getPreferredSize().width,380);s.piano.topPitch=78;s.playhead=960;
        var image=paint(s.piano,0,s.piano.getWidth(),380);
        check(image.getRGB(s.piano.x(3840),4)==StudioFrame.GOLD.getRGB(),"Internal clip boundary shown on ruler");
        invoke(s,"selectAllNotes");check(s.selectedNotes.equals(Set.of(n1.id(),n2.id(),n3.id())),"Select all includes visible clips only");
        s.selectedNotes.clear();invoke(s,"refreshSelection");
        click(s.piano,s.piano.x(5000),s.piano.py(62)+4,MouseEvent.BUTTON1);
        check(s.selectedNotes.equals(Set.of(n2.id())),"Note in non-anchor clip can be selected");
        s.velocity.setValue(99);
        check(second.notes.getFirst().velocity()==99&&first.notes.getFirst().velocity()==90,"Edit affects original owning clip");
        click(s.piano,s.piano.x(1920),s.piano.py(67)+4,MouseEvent.BUTTON1);
        check(first.notes.stream().anyMatch(n->n.start()==1920&&n.pitch()==67)&&third.notes.size()==1,"Draw routes to the clip containing the clicked time");
        int height=s.piano.getHeight();s.allNotesToggle.doClick();
        check(s.piano.getHeight()==height,"Changing the roll span preserves canvas height");
        check(s.rollStart()==third.start&&s.rollEnd()==third.end,"All Parts retains original anchor clip scope");
        s.allNotesToggle.doClick();check(s.rollStart()==0&&s.rollEnd()==11520,"Returning to Current Part restores selected span");
        s.options.adjacentSelectedClips=false;invoke(s,"refreshSelection");
        check(s.rollClips().equals(List.of(third))&&s.rollStart()==third.start,"Disabling option restores single clip");
    }
    static JMenu findMenu(Container c,String text){
        for(Component k:c.getComponents()){
            if(k instanceof JMenuBar bar)for(int i=0;i<bar.getMenuCount();i++)if(bar.getMenu(i).getText().equals(text))return bar.getMenu(i);
            if(k instanceof Container child){var found=findMenu(child,text);if(found!=null)return found;}
        }return null;
    }
    static List<String> items(JMenu m){
        return Arrays.stream(m.getMenuComponents()).map(c->c instanceof JMenuItem i?i.getText():"_").toList();
    }
    static JMenu submenu(JMenu m,String text){
        return Arrays.stream(m.getMenuComponents()).filter(c->c instanceof JMenu j&&j.getText().equals(text)).map(c->(JMenu)c).findFirst().orElseThrow();
    }
    static void menu(StudioFrame s){
        var transport=findMenu(s,"Transport");check(transport!=null,"Transport menu present");
        check(items(transport).equals(List.of("Play/Pause","Stop","Go to Start","Navigation","Clear Time Range","_","Toggle Clip Loop","Metronome","Count In…","_","Tempo Map…","Meter Map…","_","Recording","Devices","Next Surface Bank","Prev Surface Bank","Automation Mode","_","SoundFonts","Audio Meters","Release Idle Resources")),"Transport order and separators");
        var nav=submenu(transport,"Navigation");
        check(items(nav).equals(List.of("Prev/Current Bar Start","Next Bar","Back 5 Bars","Forward 5 Bars","Back 10 Bars","Forward 10 Bars","Prev Marker","Next Marker")),"Navigation submenu");
        check(items(submenu(transport,"Recording")).equals(List.of("Recording Settings…","Input Latency…","Translate…","Manage Audio Sources…","Collect Project Audio…","Recording Library…","Set Time Range…","Toggle Punch Recording")),"Recording submenu");
        check(items(submenu(transport,"Devices")).equals(List.of("Manage Instruments…","MIDI Recording Routes…","MIDI Control Surfaces…","Manage Saved Surfaces…","Surface Profiles…","MIDI Learn…","Import Surface Configuration…","Export Surface Configuration…","Restore Saved Devices","Disconnect all Devices","Restore Saved Devices on Startup","Surface Display Labels…","MIDI Monitor…","MIDI Surface Layers…")),"Devices submenu");
        var auto=submenu(transport,"Automation Mode");
        check(items(auto).equals(List.of("Read","Write","Touch","Latch","Master","_","Automation followers…")),"Automation modes and follower command");
        check(s.automationMode.getItemCount()==5,"Mode selector includes all five automation modes");
        auto.getItem(4).doClick();
        check(s.automationWriteMode==StudioAutomationWrite.Mode.MASTER&&s.automationMode.getSelectedItem()==StudioAutomationWrite.Mode.MASTER&&s.masterArmButton.isVisible(),"Master menu selects mode and exposes master arm");
        auto.getItem(0).doClick();
        check(s.automationWriteMode==StudioAutomationWrite.Mode.READ&&!s.masterArmButton.isVisible(),"Read menu restores normal recording mode");
        check(items(submenu(transport,"SoundFonts")).equals(List.of("Set up LotRO SoundFont","Use Installed LotRO SoundFont","Use a Custom LotRO SoundFont","Use GM Synth")),"SoundFonts submenu");
        check(items(submenu(transport,"Audio Meters")).equals(List.of("Velocity","PCM Master Stereo Meter","PCM Per-Track+Master Meters")),"Audio Meters submenu");
        check(s.menuBindings.get(nav.getItem(6)).equals("menu.Transport.Previousmarker"),"Moved command retains legacy shortcut ID");
        check(s.chords.get("menu.Transport.Previousmarker").equals(StudioShortcut.parse("F8")),"Saved transport shortcut retained");
        var metro=(JCheckBoxMenuItem)transport.getItem(7);metro.doClick();check(metro.isSelected()&&s.metronome,"Metronome check reflects off/on state");
    }
    private static void audioField(StudioAudio audio,String name,Object value)throws Exception{
        var field=StudioAudio.class.getDeclaredField(name);field.setAccessible(true);field.set(audio,value);
    }
    private static boolean noteAt(javax.sound.midi.Sequence data,int track,long tick,int pitch,int velocity){
        var lane=data.getTracks()[track];for(int i=0;i<lane.size();i++){
            var e=lane.get(i);if(e.getTick()==tick&&e.getMessage() instanceof javax.sound.midi.ShortMessage m&&m.getCommand()==javax.sound.midi.ShortMessage.NOTE_ON&&m.getData1()==pitch&&m.getData2()==velocity)return true;
        }return false;
    }
    static void livePlayback(StudioFrame s)throws Exception{
        s.project=new StudioProject();s.project.tempo(0,60);
        var a=s.project.addTrack("Live",false);var c=s.project.addClip(a,"Long",0,38400);
        var b=s.project.addTrack("Other",false);var bc=s.project.addClip(b,"Long",0,38400);
        c.notes.add(EditableNote.create(60,90,0,9600,10560));bc.notes.add(EditableNote.create(64,70,1,9600,10560));
        invoke(s,"selectFirst");invoke(s,"refreshAll");s.rollBeatWidth=160;s.setSize(1480,1100);layout(s);layout(s);
        s.piano.setSize(s.piano.getPreferredSize().width,380);s.piano.topPitch=78;s.draw=true;
        StudioFrame.anchorScroll(s.pianoScroll,s.piano,s.piano.KEY,s.piano.KEY);
        // A real Java Sound clock and silent receiver exercise scheduling without requiring an audio device.
        var sequencer=javax.sound.midi.MidiSystem.getSequencer(false);sequencer.open();
        var silent=new javax.sound.midi.Receiver(){public void send(javax.sound.midi.MidiMessage m,long stamp){}public void close(){}};
        sequencer.getTransmitter().setReceiver(silent);
        audioField(s.audio,"sequence",sequencer);audioField(s.audio,"outputs",List.of(silent));audioField(s.audio,"lotro",false);audioField(s.audio,"playbackMetronome",true);
        try{
            sequencer.setSequence(StudioIO.playbackSequence(s.project,false,true,1920,38400));sequencer.setLoopStartPoint(1920);sequencer.setLoopEndPoint(38399);sequencer.setLoopCount(javax.sound.midi.Sequencer.LOOP_CONTINUOUSLY);
            sequencer.setTickPosition(4800);sequencer.start();s.playing=true;s.playhead=4800;s.options.liveNoteEdits=true;
            int undo=s.undo.size();long before=sequencer.getTickPosition();
            click(s.piano,s.piano.x(11520),s.piano.py(67)+4,MouseEvent.BUTTON1);
            check(s.playing&&sequencer.isRunning()&&sequencer.getTickPosition()>=before,"Draw keeps the real clock running");
            var added=c.notes.stream().filter(n->n.pitch()==67).findFirst().orElseThrow();check(noteAt(sequencer.getSequence(),1,added.start(),67,added.velocity())&&s.undo.size()==undo+1,"New note reaches active MIDI schedule and undo");
            check(sequencer.getLoopStartPoint()==1920&&sequencer.getLoopEndPoint()==38399&&sequencer.getLoopCount()==javax.sound.midi.Sequencer.LOOP_CONTINUOUSLY,"Live snapshot retains original loop bounds");
            var conductor=sequencer.getSequence().getTracks()[0];boolean click=false;for(int i=0;i<conductor.size();i++)if(conductor.get(i).getMessage() instanceof javax.sound.midi.MetaMessage m&&m.getType()==0x7f&&StudioMetronome.isEvent(m.getData()))click=true;
            check(click,"Live snapshot retains metronome events");
            drag(s.piano,s.piano.x(added.start())+2,s.piano.py(67)+4,s.piano.x(added.start()+960)+2,s.piano.py(69)+4);
            var moved=c.notes.stream().filter(n->n.id().equals(added.id())).findFirst().orElseThrow();
            check(s.playing&&sequencer.isRunning()&&moved.start()==added.start()+960&&moved.pitch()==69&&noteAt(sequencer.getSequence(),1,moved.start(),69,moved.velocity())&&!noteAt(sequencer.getSequence(),1,added.start(),67,added.velocity()),"Drag replaces the old scheduled note");
            click(s.piano,s.piano.x(moved.start())+2,s.piano.py(69)+4,MouseEvent.BUTTON3);
            check(s.playing&&sequencer.isRunning()&&!noteAt(sequencer.getSequence(),1,moved.start(),69,moved.velocity()),"Right-click removes the scheduled note without pausing");
            s.trackFaders.get(a.id).mode.doClick();check(!s.allTracksRelative(),"Mixed Level / REL state");
            s.allTracksModeButton.doClick();check(s.allTracksRelative()&&s.relativeTracks.containsAll(List.of(a.id,b.id))&&!s.relativeMaster,"Global mixer button changes all tracks, not master");
            s.trackFaders.get(a.id).slider.setValue(110);
            check(s.playing&&sequencer.isRunning()&&c.notes.getFirst().velocity()==110&&noteAt(sequencer.getSequence(),1,9600,60,110)&&bc.notes.getFirst().velocity()==70,"REL slider changes live velocities only on its track");
            var button=new StudioMidiLearn.Binding(new StudioMidiLearn.Source("live-test",StudioMidiLearn.Kind.NOTE,0,12),StudioMidiLearn.Target.ALL_TRACKS_REL,0,StudioMidiLearn.Mode.BUTTON,StudioMidiLearn.Feedback.BUTTON);
            s.midiLearn.bind(button);check(s.midiIndicatorValue(button,null)==127,"All REL button feedback on");
            var press=new javax.sound.midi.ShortMessage(javax.sound.midi.ShortMessage.NOTE_ON,0,12,127);var release=new javax.sound.midi.ShortMessage(javax.sound.midi.ShortMessage.NOTE_OFF,0,12,0);
            s.surfaceInput("live-test","Live",press,sequencer.getTickPosition(),null);s.surfaceInput("live-test","Live",release,sequencer.getTickPosition(),null);
            check(s.relativeTracks.isEmpty()&&s.midiIndicatorValue(button,null)==0&&s.playing,"Mapped global button switches to Level while playing");
            s.surfaceInput("live-test","Live",press,sequencer.getTickPosition(),null);s.surfaceInput("live-test","Live",release,sequencer.getTickPosition(),null);
            check(s.allTracksRelative()&&s.midiIndicatorValue(button,null)==127,"Mapped button switches every track back to REL");
            var fader=new StudioMidiLearn.Binding(new StudioMidiLearn.Source("live-test",StudioMidiLearn.Kind.CC,0,13),StudioMidiLearn.Target.LEVEL,2,StudioMidiLearn.Mode.SIGNED_BIT,false);
            s.midiLearn.bind(fader);
            s.surfaceInput("live-test","Live",new javax.sound.midi.ShortMessage(javax.sound.midi.ShortMessage.CONTROL_CHANGE,0,13,5),sequencer.getTickPosition(),null);
            check(s.playing&&s.livePlaybackPending&&bc.notes.getFirst().velocity()==75,"Hardware REL input queues a live refresh");
            s.lastLivePlaybackRefresh=0;invoke(s,"tick");
            check(s.playing&&sequencer.isRunning()&&noteAt(sequencer.getSequence(),2,9600,64,75),"Timer publishes hardware REL velocity");
            s.options.liveNoteEdits=false;s.trackFaders.get(a.id).slider.setValue(100);
            check(!s.playing&&!sequencer.isRunning()&&c.notes.getFirst().velocity()==100,"Opt-out retains pause-on-REL");
        }finally{invoke(s,"stopTransport");}
    }
    static void audioEditing(StudioFrame s)throws Exception{
        s.project=new StudioProject();
        var t=s.project.addTrack("Audio and MIDI",false);
        var midi=s.project.addClip(t,"MIDI",0,7680);
        var audio=new StudioAudioClip(UUID.randomUUID(),"Original take","audio-test.wav",48000,96000,0,96000,0,false);
        t.audioClips.add(audio);
        invoke(s,"selectFirst");invoke(s,"refreshAll");
        s.setSize(1480,1100);layout(s);layout(s);s.timeline.setSize(s.timeline.getPreferredSize());
        int y=s.timeline.audioTop(t,0)+8;
        click(s.timeline,s.timeline.x(1920),y,MouseEvent.BUTTON1);
        check(s.clip==null&&audio.id().equals(s.timeline.selectedAudio),"Audio lane selects audio rather than overlapping MIDI");
        s.playhead=1920;
        s.getActionMap().get("split").actionPerformed(new java.awt.event.ActionEvent(s,0,"split"));
        check(t.audioClips.size()==2&&t.clips.equals(List.of(midi)),"Existing split shortcut splits selected audio only");
        var right=t.audioClips.getLast();
        check(right.from()==48000&&right.start()==1920&&right.id().equals(s.timeline.selectedAudio),"Right audio half selected");
        s.getActionMap().get("delete").actionPerformed(new java.awt.event.ActionEvent(s,0,"delete"));
        check(t.audioClips.size()==1&&t.audioClips.getFirst().to()==48000&&t.clips.equals(List.of(midi)),"Existing Delete shortcut removes selected audio reference only");
        invoke(s,"undo");
        check(s.project.tracks.getFirst().audioClips.size()==2,"Audio deletion participates in ordinary undo");
        var restored=s.project.tracks.getFirst();
        var alternate=new StudioAudioClip(UUID.randomUUID(),"Alternate take","alternate.wav",48000,96000,0,96000,0,true);
        restored.audioClips.add(alternate);
        var following=s.project.addTrack("Following MIDI",false);invoke(s,"refreshAll");
        check(s.audioLanes(restored).size()==2&&s.audioLanes(restored).getFirst().clips().size()==2,"Split fragments stay in their source lane; alternate source gets its own");
        check(s.rowHeight(restored)==StudioFrame.ROW+StudioFrame.AUDIO_HEADER+2*StudioFrame.AUDIO_LANE,"Dedicated MIDI area and separate take lanes");
        int top=s.rowTop(0),main=s.midiHeight(restored),ay=s.timeline.audioTop(restored,0);
        check(s.rowAt(s.rowTop(1))==1&&s.rowHeight(following)==StudioFrame.ROW,"Following track layout accounts for take lanes");
        check(s.timeline.hitAudio(restored,s.timeline.x(960),top+8,0)==null,"MIDI area never hits audio");
        check(s.timeline.hitAudio(restored,s.timeline.x(960),ay+8,0).source().equals("audio-test.wav"),"First take independently selectable");
        check(s.timeline.hitAudio(restored,s.timeline.x(960),ay+StudioFrame.AUDIO_LANE+8,0).equals(alternate),"Overlapping muted alternate independently selectable");
        s.headers.setSize(s.headers.getPreferredSize());s.timeline.setSize(s.timeline.getPreferredSize());
        click(s.headers,10,top+s.audioFoldTop(restored)+8,MouseEvent.BUTTON1);
        check(s.visibleAudioLanes(restored).isEmpty()&&s.rowHeight(restored)==main,"Collapsed audio consumes no extra row space");
        check(s.timeline.hitAudio(restored,s.timeline.x(960),ay+8,0)==null&&restored.audioClips.size()==3,"Hidden takes are neither hit nor deleted");
        s.fold(restored);
        check(s.midiHeight(restored)==29&&s.visibleAudioLanes(restored).isEmpty(),"Normal MIDI fold leaves audio fold unchanged");
        var folded=StudioIO.decode(StudioIO.bytes(s.project));
        var saved=folded.tracks.getFirst();
        check(saved.midiCollapsed&&saved.audioCollapsed&&!folded.tracks.get(1).midiCollapsed&&!folded.tracks.get(1).audioCollapsed,"Both independent folds survive project serialization");
        check(s.rowHeight(saved)==29&&s.timeline.hitAudio(saved,s.timeline.x(960),ay+8,0)==null,"Restored compact folded audio uses ordinary MIDI height");
        s.headers.setSize(s.headers.getPreferredSize());
        click(s.headers,10,top+s.audioFoldTop(restored)+5,MouseEvent.BUTTON1);
        check(s.visibleAudioLanes(restored).size()==2&&s.midiHeight(restored)==29,"Compact take toggle expands independently of MIDI");
        var mixed=StudioIO.decode(StudioIO.bytes(s.project));
        check(mixed.tracks.getFirst().midiCollapsed&&!mixed.tracks.getFirst().audioCollapsed,"Mixed fold state survives save");
        s.fold(restored);s.timeline.setSize(s.timeline.getPreferredSize());
        click(s.timeline,s.timeline.x(960),s.timeline.audioTop(restored,0)+StudioFrame.AUDIO_LANE+8,MouseEvent.BUTTON1);
        check(alternate.id().equals(s.timeline.selectedAudio)&&s.clip==null,"Click selects overlapping alternate, not MIDI");
        invoke(s,"copyClip");s.playhead=1920;invoke(s,"pasteClip");
        check(restored.audioClips.size()==4&&restored.clips.size()==1,"Existing clip clipboard handles audio");
        var pasted=restored.audioClips.getLast();
        check(pasted.from()==alternate.from()&&pasted.to()==alternate.to()&&pasted.start()==1920&&pasted.muted()&&!pasted.id().equals(alternate.id()),"Pasted audio preserves trim and mute with new identity");
        check(s.audioLanes(restored).size()==3,"Overlapping references to the same source get separate lanes");
        invoke(s,"deleteNotesOrClip");
        check(restored.audioClips.size()==3&&restored.clips.size()==1,"Delete pasted reference only");
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{try{
            var prefs=StudioTestPreferences.fresh();var opts=new StudioOptions(prefs);
            check(!opts.adjacentSelectedClips&&!opts.liveNoteEdits,"Adjacent view and live edits are opt-in");
            opts.liveNoteEdits=true;opts.save();check(new StudioOptions(prefs).liveNoteEdits,"Live playback setting persists");opts.liveNoteEdits=false;
            opts.adjacentSelectedClips=true;opts.save();check(new StudioOptions(prefs).adjacentSelectedClips,"Adjacent setting persists");
            opts.adjacentSelectedClips=false;prefs.put("shortcut.menu.Transport.Previousmarker","F8");
            var s=new StudioFrame(new StudioOptions(prefs));s.options.adjacentSelectedClips=false;
            try{viewport(s);adjacent(s);menu(s);audioEditing(s);livePlayback(s);}finally{s.audio.close();}
        }catch(Exception ex){throw new RuntimeException(ex);}});
        System.out.println("PASS: absolute roll location, clip click seek, contiguous Current Part clips and ownership, Transport menu, shortcut compatibility, live MIDI scheduling and all-track REL.");
    }
}
