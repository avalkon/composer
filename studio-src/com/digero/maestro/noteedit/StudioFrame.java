package com.digero.maestro.noteedit;

import com.digero.common.abc.LotroInstrument;
import com.digero.common.midi.MidiInstrument;
import com.formdev.flatlaf.FlatDarkLaf;
import javax.sound.midi.ShortMessage;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeListener;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;

/** Independent, composition-first studio entry point; legacy Maestro is unchanged. */
public final class StudioFrame extends JPanel {
    JFrame window;
    final StudioOptions options;
    final StudioWorkspaceLayout layoutState;
    final Map<JMenuItem,String> menuBindings=new LinkedHashMap<>();
    JCheckBoxMenuItem sideMenu;
    boolean restoringLayout;
    final Map<String,String> shortcutDefaults=new LinkedHashMap<>(),shortcutLabels=new LinkedHashMap<>();
    boolean placementHeld; // compatibility for the old F-key action
    final Set<Integer> heldKeys=new HashSet<>();
    final Map<String,StudioShortcut> chords=new LinkedHashMap<>();
    final Map<String,String> gestureKinds=new LinkedHashMap<>(),gestureScopes=new HashMap<>();
    final KeyEventDispatcher placementDispatcher=e->{
        if(e.getID()==KeyEvent.KEY_RELEASED){heldKeys.remove(e.getKeyCode());return false;}
        if(e.getID()!=KeyEvent.KEY_PRESSED||!(e.getSource() instanceof Component c)||!SwingUtilities.isDescendingFrom(c,this)||c instanceof javax.swing.text.JTextComponent)return false;
        boolean first=heldKeys.add(e.getKeyCode());var keys=StudioShortcut.withModifiers(heldKeys,e.getModifiersEx());
        // Mouse chords take precedence over bare command shortcuts while held.
        boolean reserved=chords.entrySet().stream().anyMatch(x->!x.getValue().trigger().equals(StudioShortcut.KEY)&&x.getValue().keys().contains(e.getKeyCode())&&x.getValue().keys().containsAll(keys));
        if(first)for(var entry:chords.entrySet()){
            if(gestureKinds.containsKey(entry.getKey()))continue;
            var chord=entry.getValue();
            if(chord.stroke()==null&&chord.matches(heldKeys,e.getModifiersEx(),StudioShortcut.KEY)){
                var action=getActionMap().get(entry.getKey());if(action!=null)action.actionPerformed(new ActionEvent(this,0,entry.getKey()));return true;
            }
        }
        return reserved&&StudioShortcut.modifier(e.getKeyCode())==0;
    };
    @Override public void addNotify(){super.addNotify();KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(placementDispatcher);}
    @Override public void removeNotify(){KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(placementDispatcher);placementHeld=false;heldKeys.clear();super.removeNotify();}
    boolean runMouseCommand(MouseEvent e){
        if(!SwingUtilities.isLeftMouseButton(e))return false;
        for(var entry:chords.entrySet())if(!gestureKinds.containsKey(entry.getKey())&&entry.getValue().matches(heldKeys,e.getModifiersEx(),StudioShortcut.CLICK)){
            var action=getActionMap().get(entry.getKey());if(action==null)return false;action.actionPerformed(new ActionEvent(this,0,entry.getKey()));e.consume();return true;
        }return false;
    }
    private boolean gesture(String id,MouseEvent e){var g=chords.get(id);return g!=null&&g.matches(heldKeys,e.getModifiersEx(),gestureKinds.get(id));}
    private void gestureBind(String id,String label,String def,String kind,String scope){
        gestureKinds.put(id,kind);gestureScopes.put(id,scope);shortcutDefaults.put(id,def);shortcutLabels.put(id,label);
        options.shortcut(id,def);
    }
    private String conflict(String a,StudioShortcut ca,String b,StudioShortcut cb){
        if(ca==null||cb==null)return null;
        if(ca.trigger().equals(StudioShortcut.KEY)&&cb.trigger().equals(StudioShortcut.KEY)&&!ca.equals(cb)&&ca.modifiers().equals(cb.modifiers())&&(ca.keys().containsAll(cb.keys())||cb.keys().containsAll(ca.keys())))return "one key chord is contained in another";
        if(Objects.equals(gestureScopes.get(a),gestureScopes.get(b))&&ca.keys().equals(cb.keys())&&Set.of(StudioShortcut.CLICK,StudioShortcut.DRAG).contains(ca.trigger())&&Set.of(StudioShortcut.CLICK,StudioShortcut.DRAG).contains(cb.trigger()))return "click/drag starts with the same held keys";
        if((!gestureKinds.containsKey(a)||!gestureKinds.containsKey(b))&&ca.keys().equals(cb.keys())&&Set.of(StudioShortcut.CLICK,StudioShortcut.DRAG).contains(ca.trigger())&&Set.of(StudioShortcut.CLICK,StudioShortcut.DRAG).contains(cb.trigger()))return "the click shortcut would intercept the drag";
        if(ca.equals(cb)&&(!gestureKinds.containsKey(a)||!gestureKinds.containsKey(b)||Objects.equals(gestureScopes.get(a),gestureScopes.get(b))))return "identical combination";
        // A standalone key command must not also be used as a held mouse modifier.
        if(ca.trigger().equals(StudioShortcut.KEY)&&!cb.trigger().equals(StudioShortcut.KEY)&&cb.keys().containsAll(ca.keys())||cb.trigger().equals(StudioShortcut.KEY)&&!ca.trigger().equals(StudioShortcut.KEY)&&ca.keys().containsAll(cb.keys()))return "keyboard command overlaps a held mouse combination";
        return null;
    }
    private Map<String,StudioShortcut> parsedShortcuts(Map<String,String> keys){
        Map<String,StudioShortcut> parsed=new LinkedHashMap<>();
        for(var e:keys.entrySet()){
            var chord=StudioShortcut.parse(e.getValue());if(chord==null)continue;
            String kind=gestureKinds.get(e.getKey());
            if(kind!=null&&!chord.trigger().equals(kind))throw new IllegalArgumentException(shortcutLabels.get(e.getKey())+" requires "+kind);
            if(kind==null&&chord.trigger().equals(StudioShortcut.KEY)&&chord.keys().equals(chord.modifiers()))throw new IllegalArgumentException("A keyboard command needs at least one non-modifier key.");
            if(kind==null&&!chord.trigger().equals(StudioShortcut.KEY)&&(!chord.trigger().equals(StudioShortcut.CLICK)||chord.keys().isEmpty()))throw new IllegalArgumentException("Commands require a keyboard chord or held keys + Click.");
            parsed.put(e.getKey(),chord);
        }return parsed;
    }
    final Map<String,JCheckBoxMenuItem> workspaceChecks=new HashMap<>();
    final Map<StudioOrganic.Mode,JRadioButtonMenuItem> timingMenus=new EnumMap<>(StudioOrganic.Mode.class);
    final Set<UUID> relativeTracks=new HashSet<>();
    boolean relativeMaster;
    final Map<UUID,MixFader> trackFaders=new HashMap<>();
    MixFader masterFader;
    final TotalPolyphonyGraph totalGraph=new TotalPolyphonyGraph();
    StudioStats.Polyphony totalPolyphony=new StudioStats.Polyphony(new TreeMap<>(),0);
    static final Color BG=new Color(0x141b25), PANEL=new Color(0x202b38), LINE=new Color(0x334456), TEXT=new Color(0xe5edf5),
        DIM=new Color(0x9bacc0), ACCENT=new Color(0x68d9c1), GOLD=new Color(0xffcc76);
    static final Color[] COLORS={new Color(0x61c6bf),new Color(0x8ba9ec),new Color(0xe1a0b7),new Color(0xf0bd6a),
        new Color(0xb3a3e9),new Color(0x85c48b),new Color(0xe18c73),new Color(0x88c8df)};
    static final Color ACTIVE_RED=new Color(0xbf354c),ACTIVE_BLUE=new Color(0x276ab9);
    static Color trackColor(StudioProject.Track t){return t.customColor<0?COLORS[t.color]:new Color(t.customColor);}
    static Color contrast(Color c){return c.getRed()*.299+c.getGreen()*.587+c.getBlue()*.114>145?BG:Color.WHITE;}
    static Color activeMixColor(int index){return index==1?ACTIVE_BLUE:ACTIVE_RED;}
    StudioProject project=StudioProject.blank();
    final StudioAudio audio;
    java.util.function.Consumer<StudioAudition.Request> auditionSink=this::playAudition;
    javax.swing.Timer auditionTimer;
    private void cancelAuditionTimer(){if(auditionTimer!=null){auditionTimer.stop();auditionTimer=null;}}
    private void audition(StudioProject.Track t,int pitch,int vel,long tick){
        if(t!=null&&options.audition&&!playing&&!recording&&!recordArming)auditionSink.accept(new StudioAudition.Request(t,pitch,vel,tick,StudioAudition.duration(project,tick)));
    }
    private void playAudition(StudioAudition.Request request){
        if(GraphicsEnvironment.isHeadless())return;
        cancelAuditionTimer();
        try{var release=audio.preview(project,request);auditionTimer=new javax.swing.Timer(request.milliseconds(),e->{if(auditionTimer==e.getSource()){auditionTimer=null;release.run();}});auditionTimer.setRepeats(false);auditionTimer.start();}
        catch(Exception ex){message("Note preview unavailable: "+ex.getMessage());}
    }

    final javax.swing.Timer uiTimer=new javax.swing.Timer(40,e->tick());
    private long lastMemoryActivity=System.nanoTime(),lastMemoryTrim=lastMemoryActivity-StudioMemory.TRIM_INTERVAL,nextMemoryCheck=lastMemoryActivity+StudioMemory.CHECK_INTERVAL;
    private boolean memoryCollecting;
    private String lastMemoryRelease="No collection requested this session.";
    private void memoryActivity(){lastMemoryActivity=System.nanoTime();}
    private boolean memoryIdle(){return !playing&&!recording&&!recordArming&&countInTimer==null&&!exporting&&!autosaving&&projectSave==null&&!soundfontSetupActive&&audio.audioIdle()&&!midiFeedback.anyTouched()&&midiInbox.size()==0;}
    /** Never schedule application-requested collection during transport or
     * while the editor is active. A foreground release is explicitly requested. */
    private void checkIdleMemory(long now){
        if(now<nextMemoryCheck)return;nextMemoryCheck=now+StudioMemory.CHECK_INTERVAL;
        if(window==null||window.isActive()||memoryCollecting||!memoryIdle()||!StudioMemory.shouldTrim(StudioMemory.committed(),now-lastMemoryActivity,now-lastMemoryTrim))return;
        var before=StudioMemory.snapshot();cancelAuditionTimer();audio.releasePlayback();resetMidiGesture();collectMemory(false,before);
    }
    private void releaseIdleResources(){
        if(playing||recording||recordArming||countInTimer!=null||exporting||projectSave!=null||autosaving||soundfontSetupActive){message("Stop playback, recording and background file work before releasing resources.");return;}
        if(memoryCollecting){message("Memory collection is already in progress.");return;}
        var before=StudioMemory.snapshot();cancelAuditionTimer();audio.releasePlayback();resetMidiGesture();collectMemory(true,before);
    }
    private void collectMemory(boolean manual,StudioMemory.Snapshot before){
        if(memoryCollecting)return;memoryCollecting=true;lastMemoryTrim=System.nanoTime();
        if(manual)message("Audio released; collecting unused Java memory…");
        new SwingWorker<StudioMemory.Snapshot,Void>(){
            @Override protected StudioMemory.Snapshot doInBackground(){System.gc();return StudioMemory.snapshot();}
            @Override protected void done(){
                memoryCollecting=false;try{var after=get();lastMemoryRelease=(manual?"Manual resource release":"Automatic idle resource release")+"\nBefore: "+before.summary()+"\nAfter: "+after.summary();if(manual)message("Resources released · "+after.summary());}
                catch(Exception ex){lastMemoryRelease="Collection measurement unavailable: "+cause(ex).getMessage();if(manual)message("Audio released; memory measurement unavailable.");}
            }
        }.execute();
    }
    String memoryReport(){
        long notes=0;for(var t:project.tracks)for(var c:t.clips)notes+=c.notes.size();
        return "Composer memory diagnostics\nJava "+System.getProperty("java.version")+" · PID "+ProcessHandle.current().pid()+"\n"+StudioMemory.snapshot().report()+
            "\n\n"+audio.memoryStatus()+"\nTracks: "+project.tracks.size()+"; notes: "+notes+
            "\nUndo: "+undo.size()+" ("+StudioMemory.mib(StudioHistory.bytes(undo))+"); redo: "+redo.size()+" ("+StudioMemory.mib(StudioHistory.bytes(redo))+")"+
            "\nMIDI backlog: "+midiInbox.size()+"/"+StudioMidiInbox.LIMIT+"; overruns: "+midiInbox.overruns()+"; log: "+midiMonitor.packetCount()+" packets / "+midiMonitor.faderCount()+" fader events"+
            "\n\n"+lastMemoryRelease+"\n\nUsed heap includes objects awaiting collection. Committed heap and process RSS can remain higher than live heap. RSS also includes native memory.";
    }
    private void memoryDialog(){var report=new JTextArea(memoryReport(),16,66);report.setEditable(false);report.setCaretPosition(0);JOptionPane.showMessageDialog(this,new JScrollPane(report),"Memory diagnostics — select / copy",JOptionPane.INFORMATION_MESSAGE);}
    final StudioRecovery recovery;
    final StudioRecentProjects recentProjects;
    final ExecutorService fileJobs=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"Composer file writer");t.setDaemon(true);return t;});
    SwingWorker<StudioProjectStore.Result,Void> projectSave;
    JDialog savingDialog;
    boolean lastSaveSucceeded,autosaving;
    long documentGeneration;
    StudioProjectStore.Stamp projectStamp;
    final javax.swing.Timer autosaveTimer=new javax.swing.Timer(60_000,e->autosave());
    javax.swing.Timer countInTimer;
    boolean metronome,showDiagnostics=true,showTrackVelocities=false,showTrackPolyphony=false;
    final Map<UUID,StudioStats.Polyphony> polyphony=new HashMap<>();
    int countInBars,laneMode;
    List<StudioDiagnostics.Issue> issues=List.of();
    final JComboBox<String> lane=new JComboBox<>(StudioAutomation.laneNames());
    final JToggleButton automationToggle=new JToggleButton("Automation");
    final JPanel automationTools=new JPanel(new FlowLayout(FlowLayout.LEFT,7,0));
    StudioPhraseLibrary personalPhrases=StudioPhraseLibrary.userLibrary();
    final Deque<byte[]> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    final LinkedHashSet<UUID> selectedNotes=new LinkedHashSet<>(),selectedClips=new LinkedHashSet<>();
    record ClipRef(StudioProject.Track track,StudioProject.Clip clip){}
    List<ClipRef> selectedClipRefs(){return project.tracks.stream().flatMap(t->t.clips.stream().filter(c->selectedClips.contains(c.id)).map(c->new ClipRef(t,c))).toList();}
    private void setClipSelection(Collection<UUID> ids){var expanded=project.expandGroups(ids);selectedClips.clear();selectedClips.addAll(expanded);}
    void chooseClips(Collection<UUID> ids){
        long left=rollLeftTick();setClipSelection(ids);refreshSelection();restoreRollLocation(left);
    }
    StudioProject.Track track;
    StudioProject.Clip clip;
    boolean dirty,updating,recording,loop,draw=true,exporting,recordArming,punchEnabled;
    volatile boolean playing;
    volatile long playhead;
    volatile StudioRecording recordingSession; // first take also identifies the queued recording pass
    private StudioRecordingPass recordingPass;
    private final StudioRawAudioTakes rawAudioTakes=StudioRawAudioTakes.local();
    private final StudioAudioClipPlayback audioClipsPlayback=new StudioAudioClipPlayback();
    private Set<UUID> rawMeterTracks=Set.of();
    private Set<UUID> rawReplaceTracks=Set.of();
    private Set<UUID> audioMeterTracks=Set.of();
    private final StudioInputLatency inputLatency;
    final StudioMidiLearn midiLearn;final StudioMidiDisplay midiDisplay;final StudioMidiProfiles midiProfiles;final StudioMidiConnections midiConnections;final StudioAudioInstruments audioInstruments;final StudioDrumKits drumKits;
    private record DrumLearn(String route,java.util.function.Consumer<ShortMessage> capture){}
    private DrumLearn drumLearn;final StudioMidiFeedback midiFeedback=new StudioMidiFeedback();
    final StudioMidiMonitor midiMonitor=new StudioMidiMonitor();StudioMidiCapture midiCapture;long lastLearnEdit;
    StudioMidiLearn.Source lastLearnSource;
    StudioVelocity midiVelocityGesture;StudioProject.Track midiVelocityTrack;
    final Set<StudioMidiLearn.Source> midiPickup=new HashSet<>();
    final Map<StudioMidiLearn.Source,Integer> midiAbsolutePositions=new HashMap<>();
    record FaderAddress(UUID track,boolean relative,int automationLane){}
    final Map<StudioMidiLearn.Source,FaderAddress> midiFaderAddresses=new HashMap<>();
    final Set<String> automationLayers=new HashSet<>();
    JToggleButton loopButton;
    StudioAutomationWrite.Mode automationWriteMode=StudioAutomationWrite.Mode.READ;
    final StudioAutomationRouting automationRouting=new StudioAutomationRouting();
    final Set<StudioMidiLearn.Source> uiAutomationTouches=new HashSet<>();
    JToggleButton masterArmButton;
    JButton allTracksModeButton;
    boolean livePlaybackPending;
    long lastLivePlaybackRefresh;
    final JComboBox<StudioAutomationWrite.Mode> automationMode=new JComboBox<>(StudioAutomationWrite.Mode.values());
    final JButton surfaceLayersButton=new JButton("Layers: 0");
    record ActiveAutomation(StudioAutomationWrite.Stroke stroke,StudioMidiLearn.Source source,long lastInput){}
    final Map<StudioAutomationWrite.Key,ActiveAutomation> automationWrites=new LinkedHashMap<>();
    record TouchRelease(long tick,long at){}
    static final long TOUCH_RELEASE_GRACE=80_000_000L;
    final Map<StudioMidiLearn.Source,TouchRelease> pendingTouchReleases=new HashMap<>();
    boolean automationPassCheckpoint;
    boolean midiDiagnosticsPending,midiStatsPending;
    StudioRecording.Range timeRange;
    final StudioMusicalRouting.InputState inputSustain=new StudioMusicalRouting.InputState();
    final StudioRollScope rollScope=new StudioRollScope();
    record RollPart(UUID id,String label){public String toString(){return label;}}
    final JComboBox<RollPart> controllerTrack=new JComboBox<>();
    final JButton rollPartsButton=new JButton("Parts…");
    final JComboBox<StudioAutomation.Curve> automationCurve=new JComboBox<>(StudioAutomation.Curve.values());
    int snapDiv=16,defaultVelocity=90;
    double timelineBarWidth=110,rollBeatWidth=84;
    Path projectFile;
    final JLabel projectName=new JLabel("Untitled composition");
    boolean soundfontSetupActive;
    final JLabel status=new JLabel("Ready"), soundInfo=new JLabel(),position=new JLabel("001 : 01 : 000"),time=new JLabel("00:00.000"),
        noteInfo=new JLabel("No note selected"),clipInfo=new JLabel("Select a clip"),inputInfo=new JLabel("MIDI input: disconnected");
    final JLabel pcmInfo=new JLabel();
    final StereoMeter stereoMeter=new StereoMeter();
    final JButton play=new JButton("Play"),record=new JButton("● Record"),stop=new JButton("Stop");
    final JSpinner velocity=new JSpinner(new SpinnerNumberModel(90,1,127,1)),bpm=new JSpinner(new SpinnerNumberModel(120,10,600,1));
    final JComboBox<Integer> snap=new JComboBox<>(new Integer[]{1,2,3,4,6,8,12,16,24,32,48,64});
    final JComboBox<MidiInstrument> gm=new JComboBox<>(MidiInstrument.values());
    final JComboBox<LotroInstrument> lotro=new JComboBox<>(LotroInstrument.values());
    final JLabel meterLabel=new JLabel("4/4");
    final Timeline timeline=new Timeline();
    final TrackHeaders headers=new TrackHeaders();
    final PianoCanvas piano=new PianoCanvas();
    final JPanel mixer=new MixerPanel();
    final JScrollPane timelineScroll=new JScrollPane(timeline),pianoScroll=new JScrollPane(piano),mixerScroll=new JScrollPane(mixer);
    final JPanel editorBody=new JPanel(new BorderLayout()),arrBody=new JPanel(new BorderLayout()),mixBody=new JPanel(new BorderLayout());
    final Section arrangement, editor, console;
    final StudioPaneStack workspace;
    final JSplitPane inspectorSplit;
    final JTabbedPane inspector=new JTabbedPane();
    final JTextArea statsText=new JTextArea();
    final DefaultListModel<StudioDiagnostics.Issue> diagnosticModel=new DefaultListModel<>();
    final JList<StudioDiagnostics.Issue> diagnosticList=new JList<>(diagnosticModel);
    final JComboBox<String> diagnosticFilter=new JComboBox<>(new String[]{"All warnings","Range","Chord limit","Total voices","Short notes","Rapid attacks"});
    final JTextField songTitle=new JTextField(),songComposer=new JTextField(),songTranscriber=new JTextField();
    final JToggleButton allNotesToggle=new JToggleButton("Current part"),followToggle=new JToggleButton("Follow");
    final JCheckBoxMenuItem multiRollMenu=new StudioMenuItems.Check("Edit overlapping tracks in piano roll",false);
    StudioProject.Track statsTrack;
    StudioProject infoProject;
    String infoTitle,infoComposer,infoTranscriber;
    long totalBars;
    String totalTime="00:00.000";
    boolean rulerDragging,rulerResume;
    final Map<UUID,VelocityMeter> meters=new HashMap<>();
    final Map<UUID,StereoMeter> trackPcmMeters=new HashMap<>();
    final Map<UUID,JToggleButton[]> mixButtons=new HashMap<>();
    List<EditableNote> noteClipboard=List.of();
    record CopiedRollNote(UUID track,EditableNote note){}
    List<CopiedRollNote> multiNoteClipboard=List.of();
    record CopiedClip(String name,long start,long end,List<EditableNote> notes){}
    CopiedClip clipClipboard;
    StudioAudioClip audioClipboard;
    record CopiedLane(UUID source,int row,CopiedClip clip){}
    List<CopiedLane> clipGroupClipboard=List.of();
    boolean showRange=true,showGhosts=false,multiTrackRoll=false,ghostMutedTracks=true;
    int scaleRoot=0,scaleType=0;
    static final String[] PITCH_CLASSES={"C","C♯","D","E♭","E","F","F♯","G","A♭","A","B♭","B"};
    static final int[][] SCALES={{},{0,2,4,5,7,9,11},{0,2,3,5,7,8,10},{0,2,4,7,9},{0,3,5,7,10}};
    static final String[] SCALE_NAMES={"Off","Major","Natural minor","Major pentatonic","Minor pentatonic"};

    public StudioFrame(){this(new StudioOptions());}
    /** Explicit preferences allow the same UI to be tested without reading or changing a desktop profile. */
    StudioFrame(StudioOptions options){this(options,new StudioAudio());}
    StudioFrame(StudioOptions options,StudioAudio audio){this(options,audio,StudioRecovery.userRecovery());}
    StudioFrame(StudioOptions options,StudioAudio audio,StudioRecovery recovery){
        super(new BorderLayout(0,0));
        this.audio=Objects.requireNonNull(audio);
        this.recovery=Objects.requireNonNull(recovery);this.recentProjects=new StudioRecentProjects(options.prefs);
        this.options=Objects.requireNonNull(options);midiLearn=new StudioMidiLearn(options.prefs);midiDisplay=new StudioMidiDisplay(options.prefs,midiMonitor);midiProfiles=new StudioMidiProfiles(options.prefs);midiConnections=new StudioMidiConnections(options.prefs);audioInstruments=new StudioAudioInstruments(options.prefs);drumKits=new StudioDrumKits(options.prefs);inputLatency=new StudioInputLatency(options.prefs);audio.usePcm(options.pcmMonitor,options.perTrackPcm);
        this.layoutState=new StudioWorkspaceLayout(options.prefs.node("layout"));
        installFileDrop();
        showRange=options.range;showGhosts=options.ghosts;ghostMutedTracks=options.mutedGhosts;multiTrackRoll=options.multi;
        showTrackVelocities=options.trackVel;showTrackPolyphony=options.trackPoly;showDiagnostics=options.diagnostics;
        followToggle.setSelected(options.follow);
        setMinimumSize(new Dimension(940,640));setPreferredSize(new Dimension(1480,950));
        JPanel north=new JPanel(new BorderLayout());north.add(makeMenu(),BorderLayout.NORTH);north.add(makeTop());add(north,BorderLayout.NORTH);
        timelineScroll.setRowHeaderView(headers);
        timelineScroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        timelineScroll.getRowHeader().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        timelineScroll.getViewport().addChangeListener(e->{timeline.repaint();headers.repaint();});
        pianoScroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);pianoScroll.getViewport().addChangeListener(e->piano.repaint());timelineScroll.getVerticalScrollBar().setUnitIncrement(30);
        timelineScroll.getHorizontalScrollBar().setUnitIncrement(48);
        timelineScroll.setWheelScrollingEnabled(false);
        MouseWheelListener timelineWheel=e->{
            if(gesture("zoom",e)){
                Point pt=SwingUtilities.convertPoint(e.getComponent(),e.getPoint(),timeline);
                zoomTimeline(wheelFactor(e),pt.x);
            }else if(gesture("horizontalScroll",e))scrollHorizontal(timelineScroll,e);
            else scrollWheel(timelineScroll.getVerticalScrollBar(),e,30);
            e.consume();
        };
        timeline.addMouseWheelListener(timelineWheel);headers.addMouseWheelListener(timelineWheel);
        timelineScroll.addMouseWheelListener(timelineWheel);
        timelineScroll.getViewport().setBackground(BG);timelineScroll.getRowHeader().setBackground(PANEL);
        JPanel arrangementTop=new JPanel(new BorderLayout());arrangementTop.add(scrollTools(makeArrangeTools()),BorderLayout.NORTH);
        arrangementTop.add(totalGraph,BorderLayout.CENTER);totalGraph.setVisible(options.totalPolyphony);
        arrBody.add(arrangementTop,BorderLayout.NORTH);arrBody.add(timelineScroll);
        pianoScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS);
        pianoScroll.setWheelScrollingEnabled(false);
        pianoScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        editorBody.add(scrollTools(makeEditTools()),BorderLayout.NORTH);editorBody.add(pianoScroll);
        mixer.setLayout(new BoxLayout(mixer,BoxLayout.X_AXIS));mixer.setBackground(BG);
        mixerScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        mixerScroll.getHorizontalScrollBar().setUnitIncrement(60);
        mixBody.add(mixerScroll);
        arrangement=new Section("tracks","Tracks",arrBody);
        editor=new Section("roll","Piano Roll",editorBody);
        console=new Section("mixer","Mixer Console",mixBody);
        workspace=new StudioPaneStack(layoutState,this::saveLayout);
        applyWorkspaceOrder();
        inspectorSplit=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,makeInspector(),workspace);
        inspectorSplit.setContinuousLayout(true);inspectorSplit.setDividerSize(6);inspectorSplit.setResizeWeight(0);
        inspectorSplit.setDividerLocation(215);add(inspectorSplit,BorderLayout.CENTER);
        JPanel footer=new JPanel(new BorderLayout());footer.setBorder(new EmptyBorder(5,12,5,12));footer.setBackground(PANEL);
        status.setForeground(DIM);inputInfo.setForeground(DIM);footer.add(status);JPanel indicators=new JPanel(new FlowLayout(FlowLayout.RIGHT,14,0));indicators.setOpaque(false);soundInfo.setForeground(ACCENT);
        pcmInfo.setForeground(ACCENT);indicators.add(pcmInfo);indicators.add(soundInfo);indicators.add(inputInfo);footer.add(indicators,BorderLayout.EAST);add(footer,BorderLayout.SOUTH);
        snap.setSelectedItem(Arrays.asList(1,2,3,4,6,8,12,16,24,32,48,64).contains(layoutState.snap)?layoutState.snap:16);snapDiv=(Integer)snap.getSelectedItem();timelineBarWidth=layoutState.trackZoom;rollBeatWidth=layoutState.rollZoom;piano.NOTE_H=layoutState.noteHeight;snap.setRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> list,Object v,int i,boolean s,boolean f){
            return super.getListCellRendererComponent(list,"1/"+v,i,s,f);}});
        snap.setToolTipText("Snap divides the current measure: 1/12 = 12 equal sections per bar in any meter.");
        snap.addActionListener(e->{snapDiv=(Integer)snap.getSelectedItem();piano.repaint();timeline.repaint();});
        velocity.addChangeListener(e->changeVelocity((Integer)velocity.getValue()));
        gm.addActionListener(e->{if(!updating&&track!=null)edit(()->track.program=((MidiInstrument)gm.getSelectedItem()).id(),"MIDI instrument changed");});
        lotro.addActionListener(e->{if(!updating&&track!=null)edit(()->track.lotro=((LotroInstrument)lotro.getSelectedItem()).name(),"LOTRO assignment changed");});
        bpm.addChangeListener(e->{if(!updating)edit(()->project.tempo(0,(Integer)bpm.getValue()),"Initial tempo changed");});
        bind("SPACE","transport",this::togglePlayback);
        bind("control Z","undo",this::undo);bind("control Y","redo",this::redo);bind("control S","save",()->save(false));
        bind("DELETE","delete",this::deleteNotesOrClip);bind("control C","copy",this::copyNotes);bind("control V","paste",this::pasteNotes);
        bind("control A","allNotes",this::selectAllNotes);bind("control shift C","copyClip",this::copyClip);bind("control shift V","pasteClip",this::pasteClip);bind("S","split",this::splitClip);bind("M","marker",this::addMarker);
        bind("","jumpPeak",this::jumpToPeak);bind("","addClip",this::addClip);bind("","addDrums",()->addTrack(true));bind("","markerList",this::markerDialog);bind("","tempoAtCursor",this::addTempo);bind("","projectMeter",this::changeMeter);bind("","stop",this::stopTransport);bind("","home",()->seek(0));bind("","quantize",this::quantize);
        bind("","chord",this::insertChord);bind("","transpose",this::transposeNotes);bind("","addTrack",()->addTrack(false));
        bind("","duplicateTrack",this::duplicateTrack);bind("","merge",this::mergeClip);bind("","duplicateClip",this::duplicateClip);
        bind("","exportMidi",()->export(false));bind("","exportAbc",()->export(true));bind("","open",this::openProject);
        bind("","saveAs",()->save(true));bind("","options",this::optionsDialog);
        gestureBind("placeNote","Roll — place note (Draw off)",StudioShortcut.name(options.placementKey)+"+Click",StudioShortcut.CLICK,"emptyRoll");
        gestureBind("marquee","Roll — drag-select (Draw on)","Shift+Drag",StudioShortcut.DRAG,"emptyRoll");
        gestureBind("marqueeAdd","Roll — add drag-selection","Ctrl+Shift+Drag",StudioShortcut.DRAG,"emptyRoll");
        gestureBind("selectNote","Roll — toggle note selection","Ctrl+Click",StudioShortcut.CLICK,"hitNote");
        boolean existingCycle=options.shortcuts.containsKey("cycleNote")||options.prefs.get("shortcut.cycleNote",null)!=null;
        gestureBind("cycleNote","Roll — cycle overlapping notes","Shift+Click",StudioShortcut.CLICK,"hitNote");
        gestureBind("selectClip","Arrangement — toggle clip selection","Ctrl+Click",StudioShortcut.CLICK,"clipSelect");
        gestureBind("rangeClip","Arrangement — select clip range","Shift+Click",StudioShortcut.CLICK,"clipSelect");
        gestureBind("copyDrag","Arrangement — copy clip while dragging","Ctrl+Drag",StudioShortcut.DRAG,"clip");
        gestureBind("timeRange","Arrangement ruler — select time range","Shift+Drag",StudioShortcut.DRAG,"ruler");
        gestureBind("slipDrag","Arrangement — slip notes within clip","Alt+Drag",StudioShortcut.DRAG,"clip");
        gestureBind("resizeDrag","Arrangement — resize nearer clip edge","Shift+Drag",StudioShortcut.DRAG,"clip");
        gestureBind("zoom","Timeline / roll — zoom","Ctrl+Wheel",StudioShortcut.WHEEL,"wheel");
        gestureBind("horizontalScroll","Timeline / roll — horizontal scroll","Shift+Wheel",StudioShortcut.WHEEL,"wheel");
        bindNavigation("Ctrl+Home","barStart","Previous / current bar start",0);
        bindNavigation("Ctrl+End","nextBar","Next bar start",1);
        bindNavigation("Ctrl+Left","back5Bars","Back 5 bars",-5);
        bindNavigation("Ctrl+Right","forward5Bars","Forward 5 bars",5);
        bindNavigation("Ctrl+Shift+Left","back10Bars","Back 10 bars",-10);
        bindNavigation("Ctrl+Shift+Right","forward10Bars","Forward 10 bars",10);
        // New default must never take precedence over a saved custom chord.
        if(!existingCycle){
            var proposed=StudioShortcut.parse(options.shortcuts.get("cycleNote"));
            for(var e:options.shortcuts.entrySet())if(!e.getKey().equals("cycleNote"))try{
                if(conflict("cycleNote",proposed,e.getKey(),StudioShortcut.parse(e.getValue()))!=null){options.shortcuts.put("cycleNote","");break;}
            }catch(IllegalArgumentException ignored){}
        }
        try{installShortcuts();}catch(IllegalArgumentException e){options.shortcuts.clear();options.shortcuts.putAll(shortcutDefaults);installShortcuts();}selectFirst();refreshAll();
        if(!GraphicsEnvironment.isHeadless()){uiTimer.start();configureAutosave();if(midiConnections.auto()&&!midiConnections.empty())SwingUtilities.invokeLater(this::restoreMidiConnections);}
        SwingUtilities.invokeLater(()->{applySidebar();layoutPanes();piano.fitPitch();piano.repaint();});
    }
    static void mainOnEdt(){mainOnEdt(new String[0]);}
    static void mainOnEdt(String[] args){
        com.digero.common.i18n.LocaleManager.init(true); com.digero.common.i18n.UIText.init();
        FlatDarkLaf.setup();
        UIManager.put("Panel.background",BG);UIManager.put("Component.arc",8);UIManager.put("Button.arc",8);
        UIManager.put("Component.focusColor",ACCENT);UIManager.put("ScrollBar.thumb",LINE);
        UIManager.put("SplitPane.background",LINE);
        StudioFrame studio=new StudioFrame();studio.initializeSoundfontPreview();JFrame frame=new JFrame("Composer");studio.window=frame;
        try{frame.setIconImages(StudioDesktop.icons());}catch(IOException ex){System.err.println("Composer icons: "+ex.getMessage());}
        frame.addWindowFocusListener(new WindowAdapter(){public void windowLostFocus(WindowEvent e){studio.placementHeld=false;studio.heldKeys.clear();}});
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);frame.setContentPane(studio);frame.setMinimumSize(new Dimension(940,640));
        frame.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){studio.closeStudio();}});
        frame.pack();Rectangle usable=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();frame.setSize(Math.min(frame.getWidth(),usable.width),Math.min(frame.getHeight(),usable.height));frame.setLocationRelativeTo(null);
        var saved=studio.layoutState.bounds;if(saved!=null){boolean fits=false;for(var device:GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()){Rectangle screen=device.getDefaultConfiguration().getBounds();Rectangle common=screen.intersection(saved);if(common.width>=160&&common.height>=100){fits=true;break;}}if(fits)frame.setBounds(saved);}
        if(studio.layoutState.maximized)frame.setExtendedState(Frame.MAXIMIZED_BOTH);
        frame.addComponentListener(new ComponentAdapter(){void remember(){if((frame.getExtendedState()&(Frame.MAXIMIZED_BOTH|Frame.ICONIFIED))==0)studio.layoutState.bounds=frame.getBounds();}
            public void componentMoved(ComponentEvent e){remember();}public void componentResized(ComponentEvent e){remember();}});
        studio.title();frame.setVisible(true);
        var pendingDesktopFiles=new ArrayDeque<Path>();boolean[] starting={true};
        // On macOS Finder and Dock may deliver documents through Desktop rather
        // than argv, including after the application has already started.
        try{
            if(Desktop.isDesktopSupported()&&Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_FILE))
                Desktop.getDesktop().setOpenFileHandler(event->SwingUtilities.invokeLater(()->{
                    if(!frame.isDisplayable())return;
                    if(event.getFiles().size()!=1){studio.message("Open one project or music file at a time.");return;}
                    Path path=event.getFiles().getFirst().toPath().toAbsolutePath().normalize();
                    if(starting[0])pendingDesktopFiles.add(path);else studio.openExternalPath(path);
                }));
        }catch(UnsupportedOperationException|SecurityException ex){System.err.println("Desktop open handler unavailable: "+ex.getMessage());}
        SwingUtilities.invokeLater(()->{
            if(studio.options.recoveryOnStartup)studio.offerRecovery();
            try{
                Path path=StudioDesktop.launchPath(args);
                // Finder may also deliver the same initial path as an open event.
                // Keep initial launch one-document-at-a-time, after recovery.
                if(path==null)path=pendingDesktopFiles.pollFirst();
                if(path!=null){
                    Path initial=path;pendingDesktopFiles.removeIf(initial::equals);
                    studio.openExternalPath(path);
                }
                if(!pendingDesktopFiles.isEmpty())studio.message("Open one project or music file at a time.");
            }catch(Exception ex){studio.error(ex);}
            finally{pendingDesktopFiles.clear();starting[0]=false;}
            if(frame.isDisplayable())studio.offerSoundfontSetup();
        });
    }
    public static void main(String[] args){
        if(args.length==3&&args[0].equals("--package-check")){
            System.setProperty("java.awt.headless","true");
            try{StudioPackageProbe.run(Path.of(args[1]),Path.of(args[2]));}
            catch(Exception ex){ex.printStackTrace();System.exit(1);}
            return;
        }
        SwingUtilities.invokeLater(()->mainOnEdt(args));
    }
    private JButton btn(String label,Runnable action){
        JButton b=new JButton(label);b.setFocusable(false);b.addActionListener(e->action.run());return b;
    }
    private JToggleButton toggle(String label,boolean selected,java.util.function.Consumer<Boolean> action){
        JToggleButton b=new JToggleButton(label,selected);b.setFocusable(false);b.addActionListener(e->action.accept(b.isSelected()));return b;
    }
    private JScrollPane scrollTools(JPanel panel){
        JScrollPane pane=new JScrollPane(panel,JScrollPane.VERTICAL_SCROLLBAR_NEVER,JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        pane.setBorder(null);pane.getHorizontalScrollBar().setUnitIncrement(36);
        // Always reserve room for a horizontal scrollbar on narrower windows.
        pane.setPreferredSize(new Dimension(200,panel.getPreferredSize().height+pane.getHorizontalScrollBar().getPreferredSize().height));
        return pane;
    }
    private JComponent makeInspector(){
        inspector.setMinimumSize(new Dimension(150,50));inspector.setPreferredSize(new Dimension(215,400));
        statsText.setEditable(false);statsText.setFocusable(false);statsText.setBackground(PANEL);statsText.setForeground(TEXT);
        statsText.setFont(statsText.getFont().deriveFont(12f));statsText.setBorder(new EmptyBorder(10,10,10,8));statsText.setLineWrap(true);statsText.setWrapStyleWord(true);
        inspector.addTab("Stats",new JScrollPane(statsText));
        JPanel fields=new JPanel();fields.setLayout(new BoxLayout(fields,BoxLayout.Y_AXIS));fields.setBorder(new EmptyBorder(12,10,12,10));
        for(var label:List.of("Title (T:)","Composer (C:)","Transcriber (Z:)")){
            JLabel l=new JLabel(label);l.setAlignmentX(Component.LEFT_ALIGNMENT);fields.add(l);
            JTextField f=label.startsWith("Title")?songTitle:label.startsWith("Composer")?songComposer:songTranscriber;
            f.setAlignmentX(Component.LEFT_ALIGNMENT);f.setMaximumSize(new Dimension(Integer.MAX_VALUE,30));fields.add(f);fields.add(Box.createVerticalStrut(10));
            f.addActionListener(e->applySongInfo());
        }
        JButton apply=btn("Apply song info",this::applySongInfo);apply.setAlignmentX(Component.LEFT_ALIGNMENT);fields.add(apply);
        fields.add(Box.createVerticalStrut(10));JLabel hint=new JLabel("<html>Saved in Composer projects and written into exported ABC headers.</html>");hint.setForeground(DIM);hint.setAlignmentX(Component.LEFT_ALIGNMENT);fields.add(hint);fields.add(Box.createVerticalGlue());
        inspector.addTab("Song Info",fields);
        JPanel diag=new JPanel(new BorderLayout(3,3));diag.add(diagnosticFilter,BorderLayout.NORTH);diagnosticFilter.addActionListener(e->refreshDiagnosticList());
        diagnosticList.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){var issue=(StudioDiagnostics.Issue)v;var cell=(JLabel)super.getListCellRendererComponent(l,barBeat(issue.tick())+" — "+issue.description(),i,selected,focus);cell.setToolTipText(issue.description());return cell;}});
        diagnosticList.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)jumpIssue(diagnosticList.getSelectedValue());}});
        diag.add(new JScrollPane(diagnosticList));diag.add(btn("Go to warning",()->jumpIssue(diagnosticList.getSelectedValue())),BorderLayout.SOUTH);inspector.addTab("LOTRO",diag);
        MouseAdapter move=new MouseAdapter(){Point start;public void mousePressed(MouseEvent e){if(inspector.indexAtLocation(e.getX(),e.getY())>=0)start=e.getLocationOnScreen();}
            public void mouseReleased(MouseEvent e){if(start!=null&&start.distance(e.getLocationOnScreen())>20){Point p=SwingUtilities.convertPoint(inspector,e.getPoint(),StudioFrame.this);moveSidebar(p.x>getWidth()/2);}start=null;}};
        inspector.addMouseListener(move);return inspector;
    }
    private void applySongInfo(){
        String title=songTitle.getText().strip(),composer=songComposer.getText().strip(),transcriber=songTranscriber.getText().strip();
        if(title.isBlank()){message("Enter a song title.");return;}
        if(!title.equals(project.title)||!composer.equals(project.composer)||!transcriber.equals(project.transcriber))
            edit(()->{project.title=title;project.composer=composer;project.transcriber=transcriber;},"Song info updated.");
    }
    private void refreshPolyphony(){
        polyphony.clear();for(var t:project.tracks)polyphony.put(t.id,StudioStats.polyphony(t));
        refreshTotalPolyphony();
    }
    private void refreshTotalPolyphony(){
        totalPolyphony=StudioStats.audible(project);
        totalGraph.repaint();
    }
    private void refreshStats(){
        statsTrack=track;
        long notes=0,clips=0;int audible=0;
        for(var t:project.tracks){clips+=t.clips.size();if(project.audible(t))audible++;for(var c:t.clips)notes+=c.notes.size();}
        StringBuilder b=new StringBuilder("SONG\n\n").append(project.tracks.size()).append(" tracks (").append(audible).append(" audible)\n")
            .append(clips).append(" clips\n").append(notes).append(" notes\n").append(StudioStats.bars(project)).append(" bars\n")
            .append(StudioStats.time(project.secondsAt(project.songEnd()))).append(" duration\n").append(project.numerator).append('/').append(project.denominator).append(project.meterChanges.isEmpty()?" meter\n":" initial meter (+"+project.meterChanges.size()+" changes)\n");
        if(track!=null){var data=polyphony.get(track.id);var st=data==null?StudioStats.part(track):StudioStats.part(track,data.peak());b.append("\nSELECTED TRACK\n\n").append(project.trackNumber(track)).append(". ").append(track.name)
            .append("\n").append(track.instrument().friendlyName).append("\nMIDI port ").append(project.port(track)+1).append(", ch ").append(project.channel(track)+1)
            .append("\n").append(st.notes()).append(" notes • ").append(track.clips.size()).append(" clips\n");
            if(st.notes()>0)b.append("Range: ").append(pitchName(st.low())).append(" — ").append(pitchName(st.high()))
                .append("\nVelocity: ").append(st.minVelocity()).append("–").append(st.maxVelocity()).append(" (avg ").append(st.meanVelocity()).append(")")
                .append("\nPeak polyphony: ").append(st.polyphony()).append(" / 6\n");
            if(showDiagnostics)b.append("LOTRO flags: ").append(issues.stream().filter(i->track.id.equals(i.trackId())).count()).append("\n");
        }
        b.append("\nTOTAL POLYPHONY\n").append(totalPolyphony.peak()).append(" peak audible voices / 64").append("\n");
        statsText.setText(b.toString());statsText.setCaretPosition(0);
    }
    private JPanel tools(){JPanel p=new JPanel(new FlowLayout(FlowLayout.LEFT,7,5));p.setBackground(PANEL);return p;}
    private void menu(JMenu m,String text,Runnable action){
        menu(m,text,action,m.getText(),text);
    }
    // Keep shortcut preference IDs stable when moving or renaming menu items.
    private void transportMenu(JMenu m,String text,String legacyText,Runnable action){
        menu(m,text,action,"Transport",legacyText);
    }
    private void menu(JMenu m,String text,Runnable action,String legacyMenu,String legacyText){
        JMenuItem i=new StudioMenuItems.Item(text);i.addActionListener(e->action.run());m.add(i);
        String id=switch(legacyText){
            case "Open Composer project…"->"open";case "Save"->"save";case "Save as…"->"saveAs";case "Export MIDI…"->"exportMidi";case "Export LOTRO ABC…"->"exportAbc";
            case "Undo"->"undo";case "Redo"->"redo";case "Copy selected notes"->"copy";case "Paste notes at playhead"->"paste";case "Select all notes in clip"->"allNotes";case "Quantize selection / clip"->"quantize";
            case "Insert chord at cursor…"->"chord";case "Transpose notes…"->"transpose";case "Copy clip"->"copyClip";case "Paste clip at cursor"->"pasteClip";case "Merge with next clip"->"merge";case "Duplicate clip"->"duplicateClip";
            case "Split at cursor"->"split";case "Add LOTRO instrument…"->"addTrack";case "Duplicate selected track"->"duplicateTrack";case "Delete selected notes / clip"->"delete";case "Play / pause"->"transport";case "Stop"->"stop";case "Options…","Keyboard shortcuts"->"options";
            case "Previous / current bar start"->"barStart";case "Next bar start"->"nextBar";case "Back 5 bars"->"back5Bars";case "Forward 5 bars"->"forward5Bars";case "Back 10 bars"->"back10Bars";case "Forward 10 bars"->"forward10Bars";
            default->null;
        };
        if(id==null){id="menu."+legacyMenu+"."+legacyText.replaceAll("[^a-zA-Z0-9]","");bind("",id,action);shortcutLabels.put(id,legacyMenu+" — "+text);}
        menuBindings.put(i,id);
        if(text.equals("Humanize notes…"))i.setToolTipText("Keep simultaneous attacks together by default. Independent timing can break chords; any timing changes can still create LOTRO timing warnings.");
    }
    private JMenuBar makeMenu(){
        JMenuBar bar=new JMenuBar();JMenu file=new JMenu("Project"),edit=new JMenu("Edit"),view=new JMenu("Workspace"),transport=new JMenu("Transport"),help=new JMenu("Help");
        menu(file,"New composition",()->newProject(false));menu(file,"Open Composer project…",this::openProject);file.add(recentProjectsMenu());menu(file,"Open example composition",()->newProject(true));
        file.addSeparator();menu(file,"Import MIDI / ABC…",this::importFile);menu(file,"Migrate Maestro MSX…",this::importMsx);menu(file,"Rename composition…",this::renameProject);
        file.addSeparator();menu(file,"Save",()->save(false));menu(file,"Save as…",()->save(true));menu(file,"Recover autosave…",this::recoverProject);menu(file,"Restore project backup…",this::restoreBackup);
        file.addSeparator();menu(file,"Export MIDI…",()->export(false));menu(file,"Export LOTRO ABC…",()->export(true));menu(file,"Render WAV…",this::renderWav);menu(file,"Preview in ABC Player",()->export(true,true));menu(file,"Configure ABC Player…",this::configureAbcPlayer);
        JMenu timing=new JMenu("ABC timing mode");ButtonGroup modes=new ButtonGroup();
        for(var mode:StudioOrganic.Mode.values()){JRadioButtonMenuItem item=new StudioMenuItems.Radio(mode.label,options.timing==mode);modes.add(item);timing.add(item);timingMenus.put(mode,item);menuBindings.put(item,"timing."+mode.name());bind("","timing."+mode.name(),item::doClick);shortcutLabels.put("timing."+mode.name(),"ABC timing — "+mode.label);item.addActionListener(e->{options.timing=mode;options.save();message("ABC timing: "+mode.label);});}
        file.add(timing);var flatten=new StudioMenuItems.Check("Convert tempo map for ABC export",options.flattenTempo);flatten.setToolTipText("Convert elapsed times to constant initial BPM in export snapshot; original tempo map stays unchanged");flatten.addActionListener(e->{options.flattenTempo=flatten.isSelected();options.save();});file.add(flatten);bind("","flattenTempo",flatten::doClick);menuBindings.put(flatten,"flattenTempo");shortcutLabels.put("flattenTempo","Project — Convert tempo map for ABC export");
        var flattenMeter=new StudioMenuItems.Check("Convert meter map for ABC export",options.flattenMeter);
        flattenMeter.setToolTipText("Rebar the export snapshot using initial /4 meter or 4/4; note timing and original meter map remain unchanged");
        flattenMeter.addActionListener(e->{options.flattenMeter=flattenMeter.isSelected();options.save();});file.add(flattenMeter);bind("","flattenMeter",flattenMeter::doClick);menuBindings.put(flattenMeter,"flattenMeter");shortcutLabels.put("flattenMeter","Project — Convert meter map for ABC export");menu(file,"Exit",this::closeStudio);
        menu(edit,"Undo",this::undo);menu(edit,"Redo",this::redo);edit.addSeparator();menu(edit,"Copy selected notes",this::copyNotes);menu(edit,"Paste notes at playhead",this::pasteNotes);
        menu(edit,"Paste notes across original tracks",this::pasteNotesAcrossTracks);
        menu(edit,"Select all notes in clip",this::selectAllNotes);menu(edit,"Select current part notes",this::selectCurrentPartNotes);menu(edit,"Fit visible note pitches",()->{piano.fitVisiblePitches();piano.repaint();});menu(edit,"Select notes in time range",this::selectRangeNotes);
        menu(edit,"Quantize selection / clip",this::quantize);
        menu(edit,"Align nearby attacks…",this::alignNearbyAttacks);
        JMenu compose=new JMenu("Compose");
        menu(compose,"Insert chord at cursor…",this::insertChord);menu(compose,"Insert chord progression…",this::chordProgression);
        menu(compose,"Transpose notes…",this::transposeNotes);
        menu(compose,"Scale velocities…",this::scaleVelocities);menu(compose,"Velocity ramp…",this::velocityRamp);
        menu(compose,"Gate note lengths…",this::gateNotes);menu(compose,"Extend short drum hits to 60 ms",this::extendShortDrumHits);menu(compose,"Swing grid attacks…",this::swingNotes);
        menu(compose,"Humanize notes…",this::humanizeNotes);
        menu(compose,"Fit notes to LOTRO range",this::fitNotes);
        compose.addSeparator();menu(compose,"Scale guide…",this::scaleGuide);menu(compose,"Fit pitches to scale…",this::fitScale);
        menu(compose,"Save clip as phrase…",this::capturePhrase);menu(compose,"Save selected notes as phrase…",this::captureSelectedPhrase);menu(compose,"Phrase library…",this::phraseLibrary);
        menu(compose,"Import phrase…",this::importPhrase);menu(compose,"Repeat phrase at cursor…",this::repeatPhrase);menu(compose,"LOTRO diagnostics…",this::diagnosticDialog);
        JMenu clips=new JMenu("Clips");menu(clips,"Copy clip",this::copyClip);menu(clips,"Paste clip at cursor",this::pasteClip);
        menu(clips,"Merge with next clip",this::mergeClip);menu(clips,"Stretch clip…",this::stretchClip);menu(clips,"Duplicate clip",this::duplicateClip);menu(clips,"Split at cursor",this::splitClip);
        menu(clips,"Transpose clip…",()->{if(clip!=null)transposeDialog(List.of(clip),"clip");});menu(clips,"Slip clip…",this::slipClip);menu(clips,"Erase selected track time range…",this::eraseRange);
        clips.addSeparator();menu(clips,"Group selected clips…",this::groupClips);menu(clips,"Ungroup selected clips",this::ungroupClips);menu(clips,"Select clip group…",this::selectGroup);
        JMenu tracks=new JMenu("Tracks");menu(tracks,"Add LOTRO instrument…",()->addTrack(false));menu(tracks,"Duplicate selected track",this::duplicateTrack);menu(tracks,"Move track up",()->reorderTrack(-1));menu(tracks,"Move track down",()->reorderTrack(1));tracks.addSeparator();
        menu(tracks,"Transpose track…",()->{if(track!=null)transposeDialog(track.clips,"track");});menu(tracks,"Percussion mapping…",this::percussionMapping);tracks.addSeparator();menu(tracks,"Create mixer bus…",this::createBus);menu(tracks,"Assign track to bus…",()->{if(track!=null)assignBus(track);});menu(tracks,"Manage mixer buses…",this::manageBuses);tracks.addSeparator();menu(tracks,"Toggle selected track Level / REL",()->{if(track!=null)setRelativeMode(track,!relativeMode(track));});menu(tracks,"Toggle all tracks Level / REL",this::toggleAllRelativeMode);menu(tracks,"Toggle master Level / REL",()->setRelativeMode(null,!relativeMaster));menu(edit,"Delete selected notes / clip",this::deleteNotesOrClip);edit.addSeparator();menu(edit,"Options…",this::optionsDialog);
        menu(view,"Toggle arrangement",()->toggleSection(arrangement));menu(view,"Toggle piano roll",()->toggleSection(editor));menu(view,"Toggle mixer",()->toggleSection(console));
        menu(view,"Restore all panes",this::restorePanes);menu(view,"Move sidebar to other side",()->moveSidebar(!layoutState.right));
        JCheckBoxMenuItem side=new StudioMenuItems.Check("Show Stats / Song Info sidebar",layoutState.visible);sideMenu=side;
        side.addActionListener(e->{rememberLayout();layoutState.visible=side.isSelected();applySidebar();saveLayout();});view.add(side);
        menu(view,"Reset workspace layout",this::resetWorkspace);view.addSeparator();
        multiRollMenu.addActionListener(e->{setMultiTrackRoll(multiRollMenu.isSelected());saveViewOptions();});view.add(multiRollMenu);
        JCheckBoxMenuItem mutedGhosts=new StudioMenuItems.Check("Ghost muted / solo-excluded tracks in multi-view",ghostMutedTracks);
        mutedGhosts.addActionListener(e->{ghostMutedTracks=mutedGhosts.isSelected();refreshSelection();saveViewOptions();});view.add(mutedGhosts);
        JCheckBoxMenuItem range=new StudioMenuItems.Check("Show LOTRO playable range",showRange);range.addActionListener(e->{showRange=range.isSelected();piano.repaint();saveViewOptions();});view.add(range);
        JCheckBoxMenuItem ghosts=new StudioMenuItems.Check("Show other tracks as ghost notes",showGhosts);ghosts.addActionListener(e->{showGhosts=ghosts.isSelected();piano.repaint();saveViewOptions();});view.add(ghosts);
        var auditionToggle=new StudioMenuItems.Check("Audition individual notes while editing",options.audition);auditionToggle.addActionListener(e->{options.audition=auditionToggle.isSelected();if(!options.audition)audio.endPreview();options.save();});view.add(auditionToggle);
        bind("","auditionNotes",auditionToggle::doClick);menuBindings.put(auditionToggle,"auditionNotes");shortcutLabels.put("auditionNotes","Workspace — Audition individual notes");
        view.addSeparator();JCheckBoxMenuItem trackVel=new StudioMenuItems.Check("Show velocities in arrangement clips",showTrackVelocities);
        trackVel.setToolTipText("Switch all clip previews from mini-notes to note-on velocity bars");
        trackVel.addActionListener(e->{showTrackVelocities=trackVel.isSelected();timeline.repaint();saveViewOptions();});view.add(trackVel);
        JCheckBoxMenuItem trackPoly=new StudioMenuItems.Check("Show polyphony meters in track list",showTrackPolyphony);
        trackPoly.setToolTipText("Distinct written pitches sounding at the playhead; excludes sample ring-out");
        trackPoly.addActionListener(e->{showTrackPolyphony=trackPoly.isSelected();if(showTrackPolyphony)refreshPolyphony();headers.repaint();saveViewOptions();});view.add(trackPoly);
        JCheckBoxMenuItem warnings=new StudioMenuItems.Check("Show LOTRO timing / range diagnostics",showDiagnostics);
        warnings.addActionListener(e->{showDiagnostics=warnings.isSelected();refreshDiagnostics();refreshStats();timeline.repaint();saveViewOptions();});view.add(warnings);
        JCheckBoxMenuItem graph=new StudioMenuItems.Check("Show total polyphony graph",options.totalPolyphony);
        graph.addActionListener(e->{options.totalPolyphony=graph.isSelected();totalGraph.setVisible(options.totalPolyphony);arrBody.revalidate();options.save();});view.add(graph);workspaceChecks.put("graph",graph);
        for(var item:List.of(multiRollMenu,mutedGhosts,side,range,ghosts,trackVel,trackPoly,warnings,graph)){
            String id="view."+item.getText().replaceAll("[^a-zA-Z0-9]","");bind("",id,item::doClick);menuBindings.put(item,id);shortcutLabels.put(id,"Workspace — "+item.getText());
        }
        transportMenu(transport,"Play/Pause","Play / pause",this::togglePlayback);
        menu(transport,"Stop",this::stopTransport);
        transportMenu(transport,"Go to Start","Go to start",()->seek(0));
        JMenu navigation=new JMenu("Navigation");
        transportMenu(navigation,"Prev/Current Bar Start","Previous / current bar start",()->navigateBars(0));
        transportMenu(navigation,"Next Bar","Next bar start",()->navigateBars(1));
        transportMenu(navigation,"Back 5 Bars","Back 5 bars",()->navigateBars(-5));
        transportMenu(navigation,"Forward 5 Bars","Forward 5 bars",()->navigateBars(5));
        transportMenu(navigation,"Back 10 Bars","Back 10 bars",()->navigateBars(-10));
        transportMenu(navigation,"Forward 10 Bars","Forward 10 bars",()->navigateBars(10));
        transportMenu(navigation,"Prev Marker","Previous marker",()->navigateMarker(-1));
        transportMenu(navigation,"Next Marker","Next marker",()->navigateMarker(1));
        transport.add(navigation);
        transportMenu(transport,"Clear Time Range","Clear time range",()->{timeRange=null;punchEnabled=false;timeline.repaint();piano.repaint();syncMidiFeedback();message("Time range cleared.");});
        transport.addSeparator();
        transportMenu(transport,"Toggle Clip Loop","Toggle clip loop",()->setLoop(!loop));
        JCheckBoxMenuItem click=new StudioMenuItems.Check("Metronome",metronome);
        click.addActionListener(e->{metronome=click.isSelected();if(playing&&!recording){pauseTransport();playTransport();}});transport.add(click);bind("","metronome",click::doClick);menuBindings.put(click,"metronome");
        transportMenu(transport,"Count In…","Count-in (0–2 bars)…",()->{Integer n=integerPrompt("Count-in","Bars before playback (0 = off).",countInBars,0,2);if(n!=null){cancelCountIn();countInBars=n;}});
        transport.addSeparator();
        transportMenu(transport,"Tempo Map…","Tempo map…",this::tempoMapDialog);
        transportMenu(transport,"Meter Map…","Meter map…",this::meterMapDialog);
        transport.addSeparator();
        JMenu recordingMenu=new JMenu("Recording");
        transportMenu(recordingMenu,"Recording Settings…","Recording settings…",this::recordingSettings);
        transportMenu(recordingMenu,"Input Latency…","Calibrate individual musical inputs…",this::inputLatencyDialog);
        transportMenu(recordingMenu,"Translate…","Translate audio to MIDI…",this::translateAudio);
        transportMenu(recordingMenu,"Manage Audio Sources…","Inspect and relink project audio recordings…",()->manageAudioSources(null));
        transportMenu(recordingMenu,"Collect Project Audio…","Save an independent portable copy of this project…",this::collectProjectAudio);
        transportMenu(recordingMenu,"Recording Library…","Inspect, recover and archive retained recordings…",this::recordingLibrary);
        transportMenu(recordingMenu,"Set Time Range…","Set time range…",this::rangeDialog);
        transportMenu(recordingMenu,"Toggle Punch Recording","Toggle punch recording",()->setPunch(!punchEnabled));
        transport.add(recordingMenu);
        JMenu devices=new JMenu("Devices");
        transportMenu(devices,"Manage Instruments…","Manage musical MIDI inputs…",this::musicalInputsDialog);
        transportMenu(devices,"MIDI Recording Routes…","Assign MIDI inputs to recording tracks…",this::musicalRoutesDialog);
        transportMenu(devices,"MIDI Control Surfaces…","MIDI control surfaces…",this::surfaceDialog);
        transportMenu(devices,"Manage Saved Surfaces…","Manage saved surfaces…",this::savedSurfacesDialog);
        transportMenu(devices,"Surface Profiles…","MIDI surface profiles…",this::midiProfilesDialog);
        transportMenu(devices,"MIDI Learn…","MIDI learn…",this::midiLearnDialog);
        transportMenu(devices,"Import Surface Configuration…","Import surface configuration…",()->surfaceConfig(true));
        transportMenu(devices,"Export Surface Configuration…","Export surface configuration…",()->surfaceConfig(false));
        transportMenu(devices,"Restore Saved Devices","Restore saved MIDI connections",this::restoreMidiConnections);
        transportMenu(devices,"Disconnect all Devices","Disconnect all MIDI inputs",this::disconnectMidi);
        var autoMidi=new StudioMenuItems.Check("Restore Saved Devices on Startup",midiConnections.auto());autoMidi.addActionListener(e->midiConnections.auto(autoMidi.isSelected()));devices.add(autoMidi);
        transportMenu(devices,"Surface Display Labels…","MIDI display labels…",this::midiDisplayDialog);
        transportMenu(devices,"MIDI Monitor…","MIDI monitor…",this::midiMonitorDialog);
        transportMenu(devices,"MIDI Surface Layers…","MIDI surface layers…",this::surfaceLayersDialog);
        transport.add(devices);
        transportMenu(transport,"Next Surface Bank","Next surface bank",()->stepSurfaceBank(1,true));
        transportMenu(transport,"Prev Surface Bank","Previous surface bank",()->stepSurfaceBank(-1,true));
        JMenu writeModes=new JMenu("Automation Mode");for(var mode:StudioAutomationWrite.Mode.values())menu(writeModes,mode.label,()->setAutomationMode(mode),"Automation mode",mode.label);writeModes.addSeparator();var followers=new JMenuItem("Automation followers…");followers.addActionListener(e->automationFollowersDialog(track));writeModes.add(followers);transport.add(writeModes);
        transport.addSeparator();
        JMenu soundfonts=new JMenu("SoundFonts");
        transportMenu(soundfonts,"Set up LotRO SoundFont","Set up LOTRO SoundFont…",()->setupSoundfont(false));
        transportMenu(soundfonts,"Use Installed LotRO SoundFont","Use installed LOTRO SoundFont",this::selectInstalledSoundfont);
        transportMenu(soundfonts,"Use a Custom LotRO SoundFont","Use custom LOTRO SoundFont…",this::chooseSoundfont);
        transportMenu(soundfonts,"Use GM Synth","Use default GM synth",()->selectGeneralMidi(true));
        transport.add(soundfonts);
        var pcmModes=new JMenu("Audio Meters");var pcmGroup=new ButtonGroup();
        String[] audioModes={"Velocity","PCM Master Stereo Meter","PCM Per-Track+Master Meters"};
        for(int i=0;i<audioModes.length;i++){final int mode=i;var item=new StudioMenuItems.Radio(audioModes[i],i==(!options.pcmMonitor?0:options.perTrackPcm?2:1));pcmGroup.add(item);pcmModes.add(item);
            item.addActionListener(e->{stopTransport();options.pcmMonitor=mode>0;options.perTrackPcm=mode==2;audio.usePcm(options.pcmMonitor,options.perTrackPcm);options.save();rebuildMixer();});
            String id="pcmMode"+i;bind("",id,item::doClick);menuBindings.put(item,id);shortcutLabels.put(id,"Transport — "+audioModes[i]);}
        transport.add(pcmModes);
        transportMenu(transport,"Release Idle Resources","Release idle audio resources",this::releaseIdleResources);
        menu(help,"User manual (PDF)",this::openManual);help.addSeparator();menu(help,"Memory diagnostics…",this::memoryDialog);menu(help,"About Composer",this::aboutComposer);
        for(JMenu m:List.of(file,edit,compose,clips,tracks,view,transport,help))bar.add(m);return bar;
    }
    void openManual(){
        try(var in=StudioFrame.class.getResourceAsStream("/docs/Composer-User-Manual.pdf")){
            if(in==null)throw new java.io.IOException("User manual missing from this build.");
            Path temp=Files.createTempFile("Composer-User-Manual-",".pdf");temp.toFile().deleteOnExit();Files.copy(in,temp,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if(!Desktop.isDesktopSupported()||!Desktop.getDesktop().isSupported(Desktop.Action.OPEN)){message("User manual: "+temp);JOptionPane.showMessageDialog(this,"Open this PDF in your viewer:\n"+temp);return;}
            Desktop.getDesktop().open(temp.toFile());
        }catch(Exception ex){error(ex);}
    }
    void aboutComposer(){
        String version=StudioFrame.class.getPackage().getImplementationVersion();if(version==null)version="0.16.0 (development)";
        JPanel panel=new JPanel(new BorderLayout(12,10));JLabel heading=new JLabel("COMPOSER  •  "+version);heading.setForeground(ACCENT);heading.setFont(heading.getFont().deriveFont(Font.BOLD,20f));panel.add(heading,BorderLayout.NORTH);
        var info=new JTextArea("Composition-first MIDI / LOTRO ABC workstation\n\nProject author: Sinduriel of Sting\n\nMaestro and ABC Player: Digero of Landroval\nMaintained and developed by Aifel of Meriadoc and Elamond of Peregrin\nAdditional contributors: Asgloin of Meriadoc and Karloman\n\nMaestro engine: MIT License (Ben Howell, 2013)\nLOTRO instrument names and samples: Standing Stone Games\nJava "+System.getProperty("java.version"));info.setEditable(false);info.setOpaque(false);info.setFont(heading.getFont().deriveFont(Font.PLAIN,12f));panel.add(info);
        String url="https://github.com/avalkon/composer";var link=new JButton(url);link.setToolTipText("Open public production repository");link.addActionListener(e->{try{if(!Desktop.isDesktopSupported()||!Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))throw new java.io.IOException("Browser unavailable");Desktop.getDesktop().browse(java.net.URI.create(url));}catch(Exception ex){JOptionPane.showMessageDialog(panel,url);}});panel.add(link,BorderLayout.SOUTH);JOptionPane.showMessageDialog(this,panel,"About Composer",JOptionPane.PLAIN_MESSAGE);
    }
    private JComponent makeTop(){
        JPanel root=new JPanel(new BorderLayout());root.setBackground(BG);
        JPanel brand=new JPanel(new BorderLayout());brand.setBackground(BG);brand.setBorder(new EmptyBorder(9,14,9,12));
        JLabel name=new JLabel("COMPOSER");name.setFont(name.getFont().deriveFont(Font.BOLD,20));name.setForeground(ACCENT);brand.add(name,BorderLayout.NORTH);
        projectName.setForeground(DIM);projectName.setFont(projectName.getFont().deriveFont(11f));brand.add(projectName,BorderLayout.SOUTH);root.add(brand,BorderLayout.WEST);
        JPanel actions=tools();actions.setBackground(BG);
        actions.add(btn("Home",()->seek(0)));play.setPreferredSize(new Dimension(82,28));play.setFocusable(false);play.addActionListener(e->togglePlayback());actions.add(play);
        stop.setFocusable(false);stop.addActionListener(e->stopTransport());actions.add(stop);
        record.setPreferredSize(new Dimension(105,28));record.setForeground(new Color(0xf08494));record.setFocusable(false);record.addActionListener(e->{if(recording||recordArming)stopTransport();else startRecording();});actions.add(record);
        followToggle.setFocusable(false);followToggle.setToolTipText("Follow playhead during playback");followToggle.addActionListener(e->saveViewOptions());actions.add(followToggle);bind("","follow",followToggle::doClick);
        loopButton=toggle("Loop clip",false,this::setLoop);actions.add(loopButton);
        position.setFont(new Font(Font.MONOSPACED,Font.BOLD,19));position.setForeground(ACCENT);time.setForeground(DIM);
        JPanel pos=new JPanel(new GridLayout(2,1));pos.setBackground(BG);pos.add(position);pos.add(time);pos.setBorder(new EmptyBorder(0,12,0,12));actions.add(pos);
        actions.add(new JLabel("BPM"));bpm.setPreferredSize(new Dimension(68,29));actions.add(bpm);
        actions.add(btn("Tempo @ cursor",this::addTempo));actions.add(btn("Meter",this::changeMeter));actions.add(meterLabel);
        actions.add(btn("MIDI in",this::musicalInputsDialog));root.add(scrollTools(actions),BorderLayout.CENTER);
        return root;
    }
    private JPanel makeArrangeTools(){
        JPanel p=tools();p.add(btn("+ Track",()->addTrack(false)));p.add(btn("+ Drums",()->addTrack(true)));p.add(btn("+ Clip",this::addClip));
        p.add(btn("Split",this::splitClip));p.add(btn("Duplicate",this::duplicateClip));p.add(btn("Merge",this::mergeClip));p.add(btn("+ Marker",this::addMarker));p.add(btn("Markers…",this::markerDialog));
        p.add(new JLabel("Snap"));p.add(snap);p.add(btn("−",()->zoomTimeline(.8)));p.add(btn("+",()->zoomTimeline(1.25)));return p;
    }
    private JPanel makeEditTools(){
        JPanel p=tools();((FlowLayout)p.getLayout()).setHgap(5);allNotesToggle.setPreferredSize(new Dimension(108,28));allNotesToggle.setFocusable(false);allNotesToggle.setToolTipText("Switch between current clip/part and overlapping tracks");
        allNotesToggle.addActionListener(e->{setMultiTrackRoll(allNotesToggle.isSelected());saveViewOptions();});p.add(allNotesToggle);rollPartsButton.setToolTipText("Choose editable, ghost or hidden overlapping tracks");rollPartsButton.setFocusable(false);rollPartsButton.addActionListener(e->rollPartsDialog());p.add(rollPartsButton);JToggleButton drawButton=toggle("Draw",true,v->draw=v);p.add(drawButton);bind("","draw",drawButton::doClick);p.add(btn("Quantize",this::quantize));p.add(btn("Chord…",this::insertChord));
        velocity.setToolTipText("Selected note velocity (1–127)");velocity.setPreferredSize(new Dimension(69,28));p.add(velocity);noteInfo.setPreferredSize(new Dimension(112,28));p.add(noteInfo);
        p.add(btn("Zoom −",()->zoomPiano(.8)));p.add(btn("Zoom +",()->zoomPiano(1.25)));
        p.add(new JLabel("GM"));gm.setPreferredSize(new Dimension(132,27));p.add(gm);
        p.add(new JLabel("LOTRO"));lotro.setPreferredSize(new Dimension(142,27));p.add(lotro);
        automationToggle.setFocusable(false);automationToggle.setPreferredSize(new Dimension(108,28));automationToggle.setSelected(options.automationControls);
        automationToggle.addActionListener(e->setAutomationControls(automationToggle.isSelected()));
        p.add(automationToggle);bind("","automationControls",automationToggle::doClick);
        automationTools.setOpaque(false);p.add(automationTools);
        automationTools.add(lane);lane.setToolTipText("Velocity or controller lane: click to add a point, drag to change time/value, right-click to remove");lane.addActionListener(e->{if((playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ||midiFeedback.anyTouched()&&!automationLayers.isEmpty())&&lane.getSelectedIndex()!=laneMode){lane.setSelectedIndex(laneMode);return;}piano.cancelAutomationDrag();laneMode=lane.getSelectedIndex();if(laneMode>0&&!automationToggle.isSelected())setAutomationControls(true);refreshSelection();if(masterFader!=null)masterFader.sync();syncMidiFeedback();updateMidiStatus();});
        controllerTrack.setPreferredSize(new Dimension(145,28));
        controllerTrack.setRenderer(new DefaultListCellRenderer(){@Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus){
            var label=(JLabel)super.getListCellRendererComponent(list,value,index,selected,focus);
            if(value instanceof RollPart part)project.tracks.stream().filter(t->t.id.equals(part.id())).findFirst().ifPresent(t->label.setForeground(trackColor(t)));
            return label;
        }});
        controllerTrack.setToolTipText("Automation edit target (other curves are references). Does not change arrangement selection or MIDI surface banks.");
        controllerTrack.addActionListener(e->{if(!updating&&controllerTrack.getSelectedItem() instanceof RollPart part){piano.cancelAutomationDrag();rollScope.controllerTarget=part.id();refreshSelection();}});
        automationTools.add(controllerTrack);automationCurve.setPreferredSize(new Dimension(105,28));automationCurve.setToolTipText("Interpolation of the selected automation target");automationCurve.addActionListener(e->{var t=controllerTarget();if(!updating&&t!=null&&laneMode>0){int cc=piano.automationCC();var mode=(StudioAutomation.Curve)automationCurve.getSelectedItem();if(t.curve(cc)!=mode)edit(()->t.curve(cc,mode),"Automation interpolation changed.");}});automationTools.add(automationCurve);
        automationMode.setToolTipText("Read: R arms keyboard notes only. Other modes: A arms automation per track. Write overwrites mapped lanes; Touch until release; Latch until stop. Master: arm MASTER A to broadcast its selected lane. Stop playback to change mode or arms.");
        automationMode.addActionListener(e->setAutomationMode((StudioAutomationWrite.Mode)automationMode.getSelectedItem()));
        automationTools.add(new JLabel("Auto"));automationTools.add(automationMode);surfaceLayersButton.setPreferredSize(new Dimension(105,28));surfaceLayersButton.setFocusable(false);surfaceLayersButton.addActionListener(e->surfaceLayersDialog());automationTools.add(surfaceLayersButton);
        automationTools.setVisible(automationToggle.isSelected());refreshSurfaceLayerIndicator();return p;
    }
    void setAutomationControls(boolean show){
        automationToggle.setSelected(show);automationTools.setVisible(show);options.automationControls=show;
        piano.cancelAutomationDrag();automationTools.getParent().revalidate();automationTools.getParent().repaint();piano.repaint();refreshSurfaceLayerIndicator();
        if(!GraphicsEnvironment.isHeadless()){
            options.save();
            // A narrower workspace may scroll horizontally. Reveal the newly
            // expanded group together with its toggle, rather than hiding the
            // controls beyond the right edge after the user clicks.
            if(show)SwingUtilities.invokeLater(()->{
                if(!automationToggle.isSelected())return;
                var toolbar=(JComponent)automationTools.getParent();
                toolbar.scrollRectToVisible(automationToggle.getBounds().union(automationTools.getBounds()));
            });
        }
    }
    int displayLaneMode(){return automationToggle.isSelected()?laneMode:0;}
    final class Section extends JPanel{
        final String id;final JPanel body,head;final JButton collapse;boolean minimized;
        Section(String id,String title,JPanel body){
            super(new BorderLayout());this.id=id;this.body=body;setBackground(BG);setMinimumSize(new Dimension(60,34));
            head=new JPanel(new BorderLayout(12,0));head.setBackground(new Color(0x263746));head.setBorder(new EmptyBorder(3,11,3,5));
            JLabel name=new JLabel(title);name.setForeground(TEXT);name.setFont(name.getFont().deriveFont(Font.BOLD,12));head.add(name,BorderLayout.WEST);
            if(id.equals("roll")){clipInfo.setForeground(DIM);head.add(clipInfo,BorderLayout.CENTER);}
            collapse=btn("−",()->toggleSection(this));collapse.setPreferredSize(new Dimension(35,25));head.add(collapse,BorderLayout.EAST);add(head,BorderLayout.NORTH);add(body);
            MouseAdapter handle=new MouseAdapter(){
                Point start;
                public void mousePressed(MouseEvent e){if(SwingUtilities.isLeftMouseButton(e))start=e.getLocationOnScreen();}
                public void mouseDragged(MouseEvent e){if(start!=null&&start.distance(e.getLocationOnScreen())>8)head.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));}
                public void mouseReleased(MouseEvent e){
                    if(start!=null&&start.distance(e.getLocationOnScreen())>8){Point p=SwingUtilities.convertPoint(e.getComponent(),e.getPoint(),workspace);for(var section:orderedSections()){if(section==Section.this)continue;Rectangle r=SwingUtilities.convertRectangle(section.getParent(),section.getBounds(),workspace);if(r.contains(p)){reorderPane(id,section.id);break;}}}
                    start=null;head.setCursor(Cursor.getDefaultCursor());
                }
            };for(var c:id.equals("roll")?List.of(head,name,clipInfo):List.of(head,name)){c.addMouseListener(handle);c.addMouseMotionListener(handle);c.setToolTipText("Drag pane header to reorder");}
        }
        void collapse(boolean value){minimized=value;body.setVisible(!value);collapse.setText(value?"+":"−");revalidate();}
    }
    Section section(String id){return switch(id){case "tracks"->arrangement;case "roll"->editor;default->console;};}
    List<Section> orderedSections(){return layoutState.order.stream().map(this::section).toList();}
    void rememberLayout(){
        if(restoringLayout)return;
        if(inspector.isVisible()&&inspector.getWidth()>=150)layoutState.sidebarWidth=inspector.getWidth();
        layoutState.tab=inspector.getSelectedIndex();layoutState.snap=snapDiv;layoutState.trackZoom=timelineBarWidth;layoutState.rollZoom=rollBeatWidth;layoutState.noteHeight=piano.NOTE_H;
    }
    void saveLayout(){
        if(GraphicsEnvironment.isHeadless()||restoringLayout)return;
        layoutState.folded.clear();for(var s:orderedSections())if(s.minimized)layoutState.folded.add(s.id);
        if(window!=null){layoutState.maximized=(window.getExtendedState()&Frame.MAXIMIZED_BOTH)==Frame.MAXIMIZED_BOTH;if(!layoutState.maximized&&(window.getExtendedState()&Frame.ICONIFIED)==0)layoutState.bounds=window.getBounds();}
        layoutState.save();
    }
    void applyWorkspaceOrder(){
        restoringLayout=true;try{
            var sections=orderedSections();
            for(var section:sections)section.collapse(layoutState.folded.contains(section.id));
            workspace.arrange(sections);
        }finally{restoringLayout=false;}
    }
    void reorderPane(String from,String to){rememberLayout();layoutState.folded.clear();for(var s:orderedSections())if(s.minimized)layoutState.folded.add(s.id);layoutState.move(from,to);applyWorkspaceOrder();layoutPanes();saveLayout();}
    void applySidebar(){
        restoringLayout=true;try{
            inspectorSplit.setLeftComponent(null);inspectorSplit.setRightComponent(null);
            if(layoutState.right){inspectorSplit.setLeftComponent(workspace);inspectorSplit.setRightComponent(inspector);inspectorSplit.setResizeWeight(1);}
            else{inspectorSplit.setLeftComponent(inspector);inspectorSplit.setRightComponent(workspace);inspectorSplit.setResizeWeight(0);}
            inspector.setVisible(layoutState.visible);inspectorSplit.setDividerSize(layoutState.visible?6:0);
            if(sideMenu!=null)sideMenu.setSelected(layoutState.visible);
            if(inspector.getTabCount()>layoutState.tab)inspector.setSelectedIndex(layoutState.tab);
            int total=inspectorSplit.getWidth();inspectorSplit.setDividerLocation(layoutState.right?Math.max(0,total-(layoutState.visible?layoutState.sidebarWidth+6:0)):(layoutState.visible?layoutState.sidebarWidth:0));
        }finally{restoringLayout=false;}
    }
    void moveSidebar(boolean right){rememberLayout();layoutState.right=right;applySidebar();saveLayout();}
    private void toggleSection(Section s){rememberLayout();s.collapse(!s.minimized);layoutPanes();saveLayout();}
    private void restorePanes(){rememberLayout();for(Section s:orderedSections())s.collapse(false);layoutPanes();saveLayout();}
    private void resetWorkspace(){
        layoutState.order.clear();layoutState.order.addAll(List.of("tracks","roll","mixer"));layoutState.folded.clear();layoutState.weights.putAll(Map.of("tracks",.36,"roll",.3264,"mixer",.3136));layoutState.right=false;layoutState.visible=true;layoutState.sidebarWidth=215;applyWorkspaceOrder();applySidebar();layoutPanes();saveLayout();
    }
    void layoutPanes(){
        workspace.revalidate();workspace.doLayout();workspace.repaint();revalidate();
    }
    private void bindNavigation(String key,String id,String label,int bars){
        // Do not steal an existing customized combination on upgrade.
        if(options.prefs.get("shortcut."+id,null)==null){
            var chord=StudioShortcut.parse(key);boolean occupied=false;
            for(var e:options.shortcuts.entrySet())try{
                if(conflict(id,chord,e.getKey(),StudioShortcut.parse(e.getValue()))!=null){occupied=true;break;}
            }catch(IllegalArgumentException ignored){}
            if(occupied)options.shortcuts.put(id,"");
        }
        bind(key,id,()->navigateBars(bars));shortcutLabels.put(id,"Transport — "+label);
    }
    private void bind(String key,String name,Runnable fn){
        shortcutDefaults.put(name,key);shortcutLabels.put(name,switch(name){
            case "transport"->"Play / pause";case "allNotes"->"Select all notes";case "copyClip"->"Copy clip";case "pasteClip"->"Paste clip";
            case "split"->"Split clip";case "marker"->"Add marker";default->Character.toUpperCase(name.charAt(0))+name.substring(1);});
        String configured=options.shortcut(name,key);KeyStroke stroke=StudioOptions.stroke(configured);
        if(stroke!=null)getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(stroke,name);
        getActionMap().put(name,new AbstractAction(){public void actionPerformed(ActionEvent e){if(!(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() instanceof javax.swing.text.JTextComponent))fn.run();}});
    }
    private void bindPlacement(){
        var map=getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        getActionMap().put("placePressed",new AbstractAction(){public void actionPerformed(ActionEvent e){placementHeld=true;}});
        getActionMap().put("placeReleased",new AbstractAction(){public void actionPerformed(ActionEvent e){placementHeld=false;}});
    }
    private void installShortcuts(){
        var parsed=parsedShortcuts(options.shortcuts);
        var map=getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);map.clear();chords.clear();chords.putAll(parsed);
        for(var e:chords.entrySet()){KeyStroke k=e.getValue().stroke();if(k!=null)map.put(k,e.getKey());}
        placementHeld=false;heldKeys.clear();bindPlacement();
        for(var entry:menuBindings.entrySet()){var chord=chords.get(entry.getValue());String full=chord==null?"":chord.text();entry.getKey().putClientProperty(StudioMenuItems.SHORTCUT,abbreviateShortcut(full));entry.getKey().revalidate();entry.getKey().repaint();}
    }
    static String abbreviateShortcut(String text){return text.length()>24?text.substring(0,21)+"…":text;}
    private void saveViewOptions(){
        options.range=showRange;options.ghosts=showGhosts;options.mutedGhosts=ghostMutedTracks;options.multi=multiTrackRoll;
        options.follow=followToggle.isSelected();options.trackVel=showTrackVelocities;options.trackPoly=showTrackPolyphony;options.diagnostics=showDiagnostics;if(!GraphicsEnvironment.isHeadless())options.save();
    }
    static void setShortcutButton(JButton button,String value){String text=value==null?"":value.strip();try{var chord=StudioShortcut.parse(text);if(chord!=null)text=chord.text();}catch(IllegalArgumentException ignored){}button.setText(text.isBlank()?"Unassigned":abbreviateShortcut(text));button.setToolTipText(text.isBlank()?"Click to assign":text+" — click to edit");}
    static final class ShortcutRows extends JPanel implements Scrollable{
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(690,420);}
        public int getScrollableUnitIncrement(Rectangle r,int o,int d){return 32;}
        public int getScrollableBlockIncrement(Rectangle r,int o,int d){return Math.max(32,r.height-32);}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
    }
    private void optionsDialog(){
        JTabbedPane tabs=new JTabbedPane();JPanel general=new JPanel(new GridLayout(0,1,5,6));general.setBorder(new EmptyBorder(10,10,10,10));
        JSpinner peak=new JSpinner(new SpinnerNumberModel(options.peakMillis,0,10000,100));
        JPanel peakRow=new JPanel(new FlowLayout(FlowLayout.LEFT));peakRow.add(new JLabel("Velocity peak hold (ms, 0 = off)"));peakRow.add(peak);general.add(peakRow);
        JCheckBox held=new JCheckBox("Hold last attack velocity while at least one note is sustained",options.holdSustain);general.add(held);
        JCheckBox edges=new JCheckBox("Auto-scroll during note, selection and clip drags",options.edgeScroll);general.add(edges);
        JCheckBox adjacent=new JCheckBox("Show notes from adjacent selected clips in Current Part view",options.adjacentSelectedClips);general.add(adjacent);
        JCheckBox liveNotes=new JCheckBox("Keep playback running during note edits and REL fader changes",options.liveNoteEdits);liveNotes.setToolTipText("Updates the playing notes and velocities without resetting the playhead; recording and active automation passes are protected.");general.add(liveNotes);
        JCheckBox showGraph=new JCheckBox("Show total polyphony graph",options.totalPolyphony);general.add(showGraph);
        JComboBox<StudioOrganic.Mode> timing=new JComboBox<>(StudioOrganic.Mode.values());timing.setSelectedItem(options.timing);
        JPanel timingRow=new JPanel(new FlowLayout(FlowLayout.LEFT));timingRow.add(new JLabel("Default ABC timing"));timingRow.add(timing);general.add(timingRow);
        tabs.addTab("Editing & meters",general);
        JPanel sampleTiming=new JPanel();sampleTiming.setLayout(new BoxLayout(sampleTiming,BoxLayout.Y_AXIS));sampleTiming.setBorder(new EmptyBorder(12,12,12,12));
        JCheckBox onset=new JCheckBox("Correct LOTRO sample onsets (playback, WAV and ABC)",options.sampleOnsetCorrection);
        JCheckBox onsetMidi=new JCheckBox("Also apply to MIDI export (LOTRO-targeted MIDI)",options.sampleOnsetMidi);
        onsetMidi.setEnabled(onset.isSelected());onset.addActionListener(e->onsetMidi.setEnabled(onset.isSelected()));
        onset.setAlignmentX(Component.LEFT_ALIGNMENT);onsetMidi.setAlignmentX(Component.LEFT_ALIGNMENT);sampleTiming.add(onset);sampleTiming.add(onsetMidi);sampleTiming.add(Box.createVerticalStrut(12));
        JLabel onsetHelp=new JLabel("<html>Advance mapped instrument attacks by the measured delay, only when safe.<br>Written notes and note ends are unchanged. Corrections that introduce rapid attacks<br>or cross a transport boundary are skipped. ABC has additional barline restrictions;<br>Maestro organic export may adapt the corrected timing. GM playback, live input<br>and note audition are unaffected. Custom SoundFonts may have different delays.<br>Changes take effect on the next transport start or export.</html>");
        onsetHelp.setAlignmentX(Component.LEFT_ALIGNMENT);sampleTiming.add(onsetHelp);sampleTiming.add(Box.createVerticalGlue());tabs.addTab("Sample timing",sampleTiming);
        var autosaveInterval=new JSpinner(new SpinnerNumberModel(options.autosaveSeconds,0,3600,15));var backups=new JSpinner(new SpinnerNumberModel(options.backupCount,0,20,1));var startupRecovery=new JCheckBox("Offer unsaved recovery snapshots at startup",options.recoveryOnStartup);
        JPanel saving=new JPanel();saving.setLayout(new BoxLayout(saving,BoxLayout.Y_AXIS));saving.setBorder(new EmptyBorder(12,12,12,12));
        JPanel intervalRow=new JPanel(new FlowLayout(FlowLayout.LEFT));intervalRow.add(new JLabel("Autosave interval (seconds; 0 = off)"));intervalRow.add(autosaveInterval);intervalRow.setAlignmentX(Component.LEFT_ALIGNMENT);saving.add(intervalRow);
        JPanel backupsRow=new JPanel(new FlowLayout(FlowLayout.LEFT));backupsRow.add(new JLabel("Previous project versions to keep (0 = off)"));backupsRow.add(backups);backupsRow.setAlignmentX(Component.LEFT_ALIGNMENT);saving.add(backupsRow);
        startupRecovery.setAlignmentX(Component.LEFT_ALIGNMENT);saving.add(startupRecovery);saving.add(Box.createVerticalStrut(12));
        JLabel instructions=new JLabel("<html>Autosaves are separate recovery snapshots, not overwrites of your project.<br>Backups are stored next to the project in a .cmpsr.backups folder.<br>Recover autosave and Restore project backup both open an unsaved copy.</html>");instructions.setAlignmentX(Component.LEFT_ALIGNMENT);saving.add(instructions);saving.add(Box.createVerticalGlue());tabs.addTab("Saving & recovery",saving);
        JPanel shortcutPanel=new JPanel(new BorderLayout());ShortcutRows rows=new ShortcutRows();rows.setLayout(new GridBagLayout());rows.setBorder(new EmptyBorder(8,8,8,8));
        Map<String,String> values=new LinkedHashMap<>();Map<String,JButton> buttons=new LinkedHashMap<>();int row=0;
        for(var e:shortcutDefaults.entrySet()){
            String id=e.getKey();String value=options.shortcuts.getOrDefault(id,e.getValue());values.put(id,value);
            JLabel label=new JLabel(shortcutLabels.get(id));label.setToolTipText(shortcutLabels.get(id));GridBagConstraints lc=new GridBagConstraints();lc.gridx=0;lc.gridy=row;lc.weightx=1;lc.fill=GridBagConstraints.HORIZONTAL;lc.anchor=GridBagConstraints.WEST;lc.insets=new Insets(2,4,2,8);rows.add(label,lc);
            JButton capture=btn("",()->{});for(var l:capture.getActionListeners())capture.removeActionListener(l);
            capture.setPreferredSize(new Dimension(175,28));capture.setMaximumSize(new Dimension(175,28));buttons.put(id,capture);setShortcutButton(capture,value);
            capture.addActionListener(a->{String updated=StudioShortcutCapture.capture(capture,values.get(id),gestureKinds.get(id));values.put(id,updated);setShortcutButton(capture,updated);});
            GridBagConstraints bc=new GridBagConstraints();bc.gridx=1;bc.gridy=row++;bc.insets=new Insets(2,0,2,4);bc.anchor=GridBagConstraints.EAST;rows.add(capture,bc);
        }
        GridBagConstraints spacer=new GridBagConstraints();spacer.gridy=row;spacer.weighty=1;rows.add(Box.createVerticalGlue(),spacer);
        shortcutPanel.add(new JLabel("Click a shortcut to capture or type a new combination."),BorderLayout.NORTH);
        JScrollPane scroll=new JScrollPane(rows,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);scroll.getVerticalScrollBar().setUnitIncrement(32);scroll.getVerticalScrollBar().setBlockIncrement(224);shortcutPanel.add(scroll);
        shortcutPanel.add(btn("Restore default shortcuts",()->{values.clear();values.putAll(shortcutDefaults);buttons.forEach((k,b)->setShortcutButton(b,values.get(k)));}),BorderLayout.SOUTH);tabs.addTab("Shortcuts",shortcutPanel);
        tabs.setPreferredSize(new Dimension(740,510));
        while(JOptionPane.showConfirmDialog(this,tabs,"Composer options",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION){
            LinkedHashMap<String,String> keys=new LinkedHashMap<>(values);
            try{
                var parsed=parsedShortcuts(keys);var ids=new ArrayList<>(parsed.keySet());boolean canceled=false;
                outer:for(int i=0;i<ids.size();i++)for(int j=i+1;j<ids.size();j++){
                    String a=ids.get(i),b=ids.get(j);if(keys.get(a).isBlank()||keys.get(b).isBlank())continue;
                    String why=conflict(a,parsed.get(a),b,parsed.get(b));if(why==null)continue;
                    Object[] choices={"Keep "+shortcutLabels.get(a),"Keep "+shortcutLabels.get(b),"Cancel / edit"};
                    int keep=JOptionPane.showOptionDialog(this,why+": "+parsed.get(a).text()+" / "+parsed.get(b).text(),"Shortcut conflict",JOptionPane.DEFAULT_OPTION,JOptionPane.WARNING_MESSAGE,null,choices,choices[2]);
                    if(keep<0||keep==2){canceled=true;break outer;}String remove=keep==0?b:a;keys.put(remove,"");values.put(remove,"");setShortcutButton(buttons.get(remove),"");
                }
                if(canceled)continue;
            }catch(IllegalArgumentException ex){JOptionPane.showMessageDialog(this,ex.getMessage(),"Invalid shortcut",JOptionPane.WARNING_MESSAGE);continue;}
            try{autosaveInterval.commitEdit();backups.commitEdit();}catch(java.text.ParseException ex){JOptionPane.showMessageDialog(this,"Invalid save or backup setting.");continue;}
            options.autosaveSeconds=(Integer)autosaveInterval.getValue();options.backupCount=(Integer)backups.getValue();options.recoveryOnStartup=startupRecovery.isSelected();configureAutosave();
            options.shortcuts.clear();options.shortcuts.putAll(keys);options.peakMillis=(Integer)peak.getValue();
            options.sampleOnsetCorrection=onset.isSelected();options.sampleOnsetMidi=onsetMidi.isSelected();
            long rollPosition=rollLeftTick();options.adjacentSelectedClips=adjacent.isSelected();options.liveNoteEdits=liveNotes.isSelected();refreshSelection();restoreRollLocation(rollPosition);
            options.holdSustain=held.isSelected();options.edgeScroll=edges.isSelected();options.totalPolyphony=showGraph.isSelected();options.timing=(StudioOrganic.Mode)timing.getSelectedItem();timingMenus.get(options.timing).setSelected(true);
            installShortcuts();options.save();totalGraph.setVisible(options.totalPolyphony);workspaceChecks.get("graph").setSelected(options.totalPolyphony);refreshPolyphony();refreshStats();arrBody.revalidate();message("Options saved.");return;
        }
    }
    private void message(String s){status.setText(s);}
    private void error(Throwable e){error(this,e);}
    private void error(Component owner,Throwable e){JOptionPane.showMessageDialog(owner,e.getMessage()==null?e.toString():e.getMessage(),"Composer",JOptionPane.ERROR_MESSAGE);message("Operation failed.");}
    private void resetMidiGesture(){lastLearnEdit=0;lastLearnSource=null;midiVelocityGesture=null;midiVelocityTrack=null;}
    private void clearMidiInputState(String port){
        midiFaderAddresses.keySet().removeIf(s->s.port().equals(port));pendingTouchReleases.keySet().removeIf(s->s.port().equals(port));automationLayers.remove(port);midiLearn.clearState(port);midiPickup.removeIf(s->s.port().equals(port));midiAbsolutePositions.keySet().removeIf(s->s.port().equals(port));resetMidiGesture();
    }
    private void resetMidiMapping(StudioMidiLearn.Source source){
        midiFaderAddresses.remove(source);pendingTouchReleases.remove(source);midiFeedback.reset(source);midiPickup.remove(source);midiAbsolutePositions.remove(source);resetMidiGesture();
    }
    private void checkpoint(){
        memoryActivity();resetMidiGesture();
        try{undo.push(StudioIO.bytes(project));redo.clear();StudioHistory.trim(undo,redo);dirty=true;title();}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    private boolean canLiveEdit(){return options.liveNoteEdits&&playing&&!recording&&!recordArming&&!automationRouting.any(project,automationWriteMode)&&!automationPassCheckpoint&&automationWrites.isEmpty();}
    /** For REL gestures, coalesce input at transport timer cadence rather than
     * replacing the MIDI sequence for every incoming fader message. */
    private void queueLivePlayback(){if(canLiveEdit())livePlaybackPending=true;}
    private void refreshLivePlayback(){
        livePlaybackPending=false;lastLivePlaybackRefresh=System.nanoTime();
        if(!playing)return;
        try{audio.refreshPlayback(project);audioClipsPlayback.start(project,audio::tick,audio::running,detail->SwingUtilities.invokeLater(()->message(detail)));}
        catch(Exception e){pauseTransport();message("Playback refresh failed: "+e.getMessage());}
    }
    private void edit(Runnable r,String msg){edit(r,msg,false);}
    private void noteEdit(Runnable r,String msg){edit(r,msg,true);}
    private void edit(Runnable r,String msg,boolean notesOnly){
        resetMidiGesture();
        if(recording){message("Stop recording before editing.");return;}
        boolean live=notesOnly&&canLiveEdit();
        cancelCountIn();if(playing){if(!live)pauseTransport();}else{audio.stop();inputSustain.clear();}
        try{checkpoint();r.run();project.pruneGroups();project.validate();message(msg);refreshAll();}
        catch(Exception e){if(live)pauseTransport();try{if(!undo.isEmpty())project=StudioIO.decode(undo.pop());}catch(Exception ignored){}selectFirst();refreshAll();error(e);return;}
        if(live)refreshLivePlayback();
    }
    private void undo(){restoreHistory(undo,redo);}
    private void redo(){restoreHistory(redo,undo);}
    private void restoreHistory(Deque<byte[]> from,Deque<byte[]> to){
        if(from.isEmpty()||recording)return;pauseTransport();
        try{long left=rollLeftTick();var previousSelection=Set.copyOf(selectedClips);UUID tid=track==null?null:track.id,cid=clip==null?null:clip.id;to.push(StudioIO.bytes(project));var before=project;project=StudioIO.decode(from.pop());
            // View changes are saved but do not consume edit history or undo unrelated folds.
            var views=new HashMap<UUID,StudioProject.Track>();for(var t:before.tracks)views.put(t.id,t);
            for(var t:project.tracks){var prior=views.get(t.id);if(prior!=null){t.midiCollapsed=prior.midiCollapsed;t.audioCollapsed=prior.audioCollapsed;}}
            StudioHistory.trim(to,from);
            track=project.tracks.stream().filter(t->t.id.equals(tid)).findFirst().orElse(project.tracks.isEmpty()?null:project.tracks.getFirst());
            clip=track==null?null:track.clips.stream().filter(c->c.id.equals(cid)).findFirst().orElse(track.clips.isEmpty()?null:track.clips.getFirst());
            timeline.selectedAudio=null;
            selectedNotes.clear();var ids=new LinkedHashSet<UUID>();
            if(options.adjacentSelectedClips)for(var t:project.tracks)for(var c:t.clips)if(previousSelection.contains(c.id))ids.add(c.id);
            if(clip!=null)ids.add(clip.id);setClipSelection(ids);dirty=true;refreshAll();restoreRollLocation(left);message("History restored.");
        }catch(Exception e){error(e);}
    }
    private void title(){String name=(dirty?"* ":"")+project.title;projectName.setText(name.length()>32?name.substring(0,29)+"…":name);projectName.setToolTipText(name);if(window!=null)window.setTitle(name+" — Composer");}
    private void closeStudio(){if(confirmDiscard()){
        rememberLayout();saveLayout();stopTransport();cancelAuditionTimer();uiTimer.stop();autosaveTimer.stop();if(piano.edge!=null)piano.edge.stop();if(timeline.edge!=null)timeline.edge.stop();
        // Wait for the serialized recovery cleanup on intentional exit; a
        // pending save is never abandoned or allowed to resurrect a snapshot.
        try{fileJobs.submit(()->{recovery.clear();return null;}).get();}catch(Exception ex){message("Could not clear recovery snapshot: "+ex.getMessage());}
        fileJobs.shutdown();audio.close();if(window!=null)window.dispose();
    }}
    // The roll's coordinate origin is the first visible clip, but scrolling is
    // restored in absolute song ticks, not in clip-relative pixels.
    private long lastRollLocation;
    private record RollSpan(StudioProject.Clip anchor,List<StudioProject.Clip> clips,long start,long end){}
    private RollSpan adjacentSpan;
    private void refreshRollSpan(){
        adjacentSpan=null;
        if(clip==null||track==null||multiTrackRoll||!options.adjacentSelectedClips||selectedClips.size()<2)return;
        var candidates=track.clips.stream().filter(c->c==clip||selectedClips.contains(c.id))
            .sorted(Comparator.comparingLong(c->c.start)).toList();
        // Find the connected component containing the active clip. Touching
        // and overlapping clips join it; a gap terminates the component.
        var component=new ArrayList<StudioProject.Clip>();long end=-1;
        for(var c:candidates){
            if(c.start>end){
                if(component.contains(clip))break;
                component.clear();end=-1;
            }
            component.add(c);end=Math.max(end,c.end);
        }
        if(component.size()>1&&component.contains(clip)){
            long start=component.getFirst().start;
            component.remove(clip);component.add(clip); // active clip wins overlapping-note hits
            adjacentSpan=new RollSpan(clip,List.copyOf(component),start,end);
        }
    }
    private boolean hasAdjacentSpan(){return adjacentSpan!=null&&adjacentSpan.anchor()==clip&&!multiTrackRoll&&options.adjacentSelectedClips;}
    List<StudioProject.Clip> rollClips(){return clip==null?List.of():hasAdjacentSpan()?adjacentSpan.clips():List.of(clip);}
    long rollStart(){return clip==null?0:hasAdjacentSpan()?adjacentSpan.start():clip.start;}
    long rollEnd(){return clip==null?0:hasAdjacentSpan()?adjacentSpan.end():clip.end;}
    private boolean inRoll(long tick){return clip!=null&&tick>=rollStart()&&tick<=rollEnd();}
    private StudioProject.Clip rollClipAt(long tick){
        if(clip!=null&&tick>=clip.start&&tick<clip.end)return clip;
        return rollClips().stream().filter(c->tick>=c.start&&tick<c.end).findFirst().orElse(null);
    }
    long rollLeftTick(){return clip==null?lastRollLocation:piano.tick(pianoScroll.getViewport().getViewPosition().x+piano.KEY);}
    private void restoreRollLocation(long left){
        lastRollLocation=left;
        long target=clip==null?0:left>=rollStart()&&left<rollEnd()?left:rollStart();
        anchorRollTime(pianoScroll,piano,piano.x(target),piano.KEY);
    }
    // Unlike zoom anchoring, a selection change must not size the canvas
    // vertically. Its existing height determines note/velocity hit testing;
    // the JScrollPane layout owns the vertical dimension.
    static void anchorRollTime(JScrollPane pane,JComponent canvas,int x,int pinned){
        var vp=pane.getViewport();var extent=vp.getExtentSize();var pos=vp.getViewPosition();
        int width=Math.max(extent.width,canvas.getPreferredSize().width);
        // During initial construction there is no usable viewport to size.
        if(extent.width>0&&canvas.getWidth()!=width)
            vp.setViewSize(new Dimension(width,canvas.getHeight()));
        int target=Math.clamp(x-pinned,0,Math.max(0,width-extent.width));
        var next=new Point(target,pos.y);
        if(!next.equals(vp.getViewPosition()))vp.setViewPosition(next);
        canvas.repaint();
    }
    private void selectFirst(){
        timeline.selectedAudio=null;piano.cancelAutomationDrag();rollScope.controllerTarget=null;track=project.tracks.isEmpty()?null:project.tracks.getFirst();clip=track==null||track.clips.isEmpty()?null:track.clips.getFirst();
        selectedNotes.clear();setClipSelection(clip==null?List.of():List.of(clip.id));refreshRollSpan();piano.fitPitch();restoreRollLocation(rollStart());
    }
    void selectTrack(StudioProject.Track t){
        if(t==track)return;
        long at=rollLeftTick();
        var c=t.clips.stream().filter(k->k.start<=at&&at<k.end).findFirst().orElseGet(()->
            t.clips.stream().min(Comparator.comparingLong(k->at<k.start?k.start-at:at-k.end)).orElse(null));
        select(t,c);
    }
    void select(StudioProject.Track t,StudioProject.Clip c){select(t,c,c==null?List.of():List.of(c.id));}
    private void select(StudioProject.Track t,StudioProject.Clip c,Collection<UUID> ids){
        if(recording)return;
        if(t!=track&&midiFeedback.anyTouched()&&midiBindings().values().stream().anyMatch(b->b.target().track()&&b.slot()==0&&midiFeedback.touched(b.source()))){
            message("Release the selected-track fader before changing selection.");return;
        }
        timeline.selectedAudio=null;
        long left=rollLeftTick();boolean changed=track!=t||clip!=c;
        if(changed){resetMidiGesture();piano.cancelAutomationDrag();rollScope.controllerTarget=null;track=t;clip=c;selectedNotes.clear();}
        setClipSelection(ids);refreshRollSpan();
        if(changed)piano.fitPitch();
        refreshSelection();restoreRollLocation(left);
        if(!midiFeedback.anyTouched()&&automationWrites.isEmpty()&&(!midiProfiles.configuredPorts().isEmpty()||midiLearn.bindings.values().stream().anyMatch(StudioMidiLearn.Binding::banked))&&midiProfiles.follow(project.tracks.indexOf(t),project.tracks.size()))surfaceBankChanged();else syncMidiFeedback();
    }
    private void setMultiTrackRoll(boolean all){
        long left=rollLeftTick(),start=rollStart(),end=rollEnd();
        piano.cancelAutomationDrag();multiTrackRoll=all;if(!all)rollScope.controllerTarget=null;refreshSelection();
        if(start!=rollStart()||end!=rollEnd())restoreRollLocation(left);
    }
    StudioRollScope.Visibility rollVisibility(StudioProject.Track t){return rollScope.effective(project,track,t,multiTrackRoll,showGhosts,ghostMutedTracks);}
    private boolean ghostTrack(StudioProject.Track t){return rollVisibility(t)==StudioRollScope.Visibility.GHOST;}
    List<StudioProject.Track> controllerTracks(){
        if(clip==null||track==null)return List.of();
        if(!multiTrackRoll)return List.of(track);
        return project.tracks.stream().filter(t->rollVisibility(t)==StudioRollScope.Visibility.EDITABLE&&(t==track||StudioRollScope.overlaps(t,clip))).toList();
    }
    StudioProject.Track controllerTarget(){
        var id=rollScope.controllerTarget;
        return controllerTracks().stream().filter(t->t.id.equals(id)).findFirst().orElse(clip==null?null:track);
    }
    List<StudioProject.Track> controllerOverlays(){
        if(!multiTrackRoll||clip==null)return List.of();
        var target=controllerTarget();
        return project.tracks.stream().filter(t->t!=target&&rollVisibility(t)!=StudioRollScope.Visibility.HIDDEN&&StudioRollScope.overlaps(t,clip)).toList();
    }
    private void refreshControllerTargets(){
        rollScope.prune(project);
        var targets=controllerTracks();var target=controllerTarget();
        if(piano.automationOwner!=null&&piano.automationOwner!=target)piano.cancelAutomationDrag();
        if(target==null||!Objects.equals(rollScope.controllerTarget,target.id))rollScope.controllerTarget=target==null?null:target.id;
        var items=targets.stream().map(t->new RollPart(t.id,project.trackNumber(t)+". "+t.name)).toList();
        boolean same=items.size()==controllerTrack.getItemCount();for(int i=0;same&&i<items.size();i++)same=items.get(i).equals(controllerTrack.getItemAt(i));
        if(!same)controllerTrack.setModel(new DefaultComboBoxModel<>(items.toArray(RollPart[]::new)));
        if(target!=null)for(var item:items)if(item.id().equals(target.id)){controllerTrack.setSelectedItem(item);break;}
        controllerTrack.setEnabled(laneMode>0&&multiTrackRoll&&items.size()>1);
        // Keep a fixed-width selector in the toolbar so adjacent controls never jump.
        automationCurve.setEnabled(target!=null&&laneMode>0);if(target!=null&&laneMode>0)automationCurve.setSelectedItem(target.curve(piano.automationCC()));
        rollPartsButton.setEnabled(multiTrackRoll&&clip!=null);
    }
    void setRollVisibility(StudioProject.Track t,StudioRollScope.Visibility state){
        if(t==track)return;rollScope.set(t,state);piano.cancelAutomationDrag();refreshSelection();
    }
    private void rollPartsDialog(){
        if(!multiTrackRoll||clip==null)return;
        var rows=new JPanel(new GridLayout(0,2,8,4));var choices=new LinkedHashMap<StudioProject.Track,JComboBox<StudioRollScope.Visibility>>();
        for(var t:project.tracks)if(t==track||StudioRollScope.overlaps(t,clip)){
            var label=new JLabel(project.trackNumber(t)+". "+t.name+(t==track?" (current part)":""));label.setForeground(trackColor(t));rows.add(label);
            var choice=new JComboBox<>(StudioRollScope.Visibility.values());choice.setSelectedItem(t==track?StudioRollScope.Visibility.EDITABLE:rollScope.requested(t));choice.setEnabled(t!=track);rows.add(choice);choices.put(t,choice);
        }
        var reset=new JButton("Show all as editable");reset.addActionListener(e->choices.values().forEach(c->c.setSelectedItem(StudioRollScope.Visibility.EDITABLE)));
        var scroll=new JScrollPane(rows);scroll.getVerticalScrollBar().setUnitIncrement(28);scroll.setPreferredSize(new Dimension(480,Math.min(350,Math.max(55,rows.getPreferredSize().height+8))));
        var body=new JPanel(new BorderLayout(5,5));body.add(new JLabel("<html>Only overlapping parts are listed. Current part stays editable.<br>Muted / solo-excluded ghosting still applies. Changes are view-only.</html>"),BorderLayout.NORTH);body.add(scroll);body.add(reset,BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(this,body,"Piano roll parts",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            choices.forEach((t,c)->{if(t!=track)rollScope.set(t,(StudioRollScope.Visibility)c.getSelectedItem());});piano.cancelAutomationDrag();refreshSelection();
        }
    }
    private void refreshSelection(){
        refreshRollSpan();updating=true;
        try{
            refreshControllerTargets();
            allNotesToggle.setSelected(multiTrackRoll);allNotesToggle.setText(multiTrackRoll?"All parts":"Current part");multiRollMenu.setSelected(multiTrackRoll);
            clipInfo.setText(clip==null?"Select a clip":(hasAdjacentSpan()?rollClips().size()+" selected clips":clip.name)+" · "+(track==null?"":track.name)+(multiTrackRoll?" · MULTI":""));
            gm.setEnabled(track!=null&&!track.drums);lotro.setEnabled(track!=null&&!track.drums);
            if(track!=null){gm.setSelectedItem(MidiInstrument.fromId(track.program));lotro.setSelectedItem(track.instrument());}
            var refs=selectedRefs();
            if(refs.size()!=selectedNotes.size())selectedNotes.retainAll(refs.stream().map(r->r.note().id()).collect(java.util.stream.Collectors.toSet()));
            boolean outside=refs.stream().anyMatch(r->!StudioIO.playable(r.track(),r.note().pitch()));
            var infoTrack=refs.size()==1?refs.getFirst().track():track;
            if(refs.isEmpty()){noteInfo.setText("New note velocity");velocity.setValue(defaultVelocity);}
            else {var n=refs.getFirst().note();velocity.setValue(n.velocity());noteInfo.setText(refs.size()==1?piano.keyLabel(infoTrack,n.pitch())+" · "+(n.end()-n.start())+"t":refs.size()+" notes");
                if(outside)noteInfo.setText(noteInfo.getText()+" · out of range");
            }
            noteInfo.setForeground(outside?GOLD:DIM);
            noteInfo.setToolTipText(infoTrack==null?null:refs.size()>1?refs.size()+" selected notes across "+refs.stream().map(r->r.track().id).distinct().count()+" track(s). Orange notes are outside LOTRO range."
                :infoTrack.name+" · LOTRO sounds "+pitchName(36+infoTrack.instrument().octaveDelta*12)+" to "+pitchName(72+infoTrack.instrument().octaveDelta*12)+". Orange notes are not playable.");
        }finally{updating=false;}
        piano.revalidate();piano.repaint();timeline.repaint();headers.repaint();updateMixButtons();if(statsTrack!=track)refreshStats();
    }
    private void refreshAll(){
        resetMidiGesture();automationRouting.prune(project);
        selectedClips.retainAll(project.tracks.stream().flatMap(t->t.clips.stream()).map(c->c.id).collect(java.util.stream.Collectors.toSet()));
        if(selectedClips.isEmpty()&&clip!=null)selectedClips.add(clip.id);
        title();soundInfo.setText(audio.mode());updating=true;try{bpm.setValue(Math.clamp(project.bpm(0),10,600));meterLabel.setText(project.numerator+"/"+project.denominator);}finally{updating=false;}
        refreshMixer();refreshPolyphony();refreshSelection();refreshDiagnosticsFromTotal();refreshStats();
        if(infoProject!=project||!project.title.equals(infoTitle)||!project.composer.equals(infoComposer)||!project.transcriber.equals(infoTranscriber)){
            infoProject=project;infoTitle=project.title;infoComposer=project.composer;infoTranscriber=project.transcriber;
            songTitle.setText(infoTitle);songComposer.setText(infoComposer);songTranscriber.setText(infoTranscriber);
        }
        totalBars=StudioStats.bars(project);totalTime=StudioStats.time(project.secondsAt(project.songEnd()));
        timeline.revalidate();headers.revalidate();timeline.repaint();headers.repaint();
        audio.syncMix(project);updatePosition();
    }
    private boolean confirmDiscard(){
        if(projectSave!=null){message("A project save is in progress. Wait for it to finish before switching projects or exiting.");return false;}
        if(recording||recordArming)stopTransport();if(playing&&automationPassCheckpoint)pauseTransport();if(!dirty)return true;
        int answer=JOptionPane.showConfirmDialog(this,"Save changes to "+project.title+"?","Unsaved project",JOptionPane.YES_NO_CANCEL_OPTION);
        if(answer==JOptionPane.CANCEL_OPTION||answer==JOptionPane.CLOSED_OPTION)return false;
        return answer==JOptionPane.NO_OPTION||saveBeforeDiscard();
    }
    private void load(StudioProject p,Path file){load(p,file,null);}
    private void load(StudioProject p,Path file,StudioProjectStore.Stamp stamp){
        stopTransport();cancelAuditionTimer();audio.releasePlayback();documentGeneration++;clearRecovery();project=p;rollScope.reset();timeRange=null;punchEnabled=false;relativeMaster=false;relativeTracks.clear();automationRouting.reset();automationWriteMode=StudioAutomationWrite.Mode.READ;automationMode.setSelectedItem(automationWriteMode);record.setToolTipText("Record musical MIDI notes on R-armed tracks");audioLaneCache.clear();timeline.invalidateWaves();projectFile=file;projectStamp=stamp;undo.clear();redo.clear();dirty=false;playhead=0;selectFirst();refreshAll();message("Project loaded.");
    }
    void configureAutosave(){
        autosaveTimer.stop();if(options.autosaveSeconds>0){int delay=options.autosaveSeconds*1000;autosaveTimer.setDelay(delay);autosaveTimer.setInitialDelay(delay);if(!GraphicsEnvironment.isHeadless())autosaveTimer.start();}
    }
    private void autosave(){
        if(options.autosaveSeconds==0||!dirty||recording||autosaving||projectSave!=null)return;
        try{
            var snapshot=StudioProjectStore.Snapshot.capture(project);Path source=projectFile;long generation=documentGeneration;autosaving=true;
            var worker=new SwingWorker<Void,Void>(){
                protected Void doInBackground()throws Exception{recovery.save(snapshot,source);return null;}
                protected void done(){autosaving=false;try{get();}catch(Exception e){if(generation==documentGeneration)message("Autosave failed: "+cause(e).getMessage());}}
            };fileJobs.execute(worker);
        }catch(Exception e){autosaving=false;message("Autosave failed: "+e.getMessage());}
    }
    private static Throwable cause(Throwable e){return e.getCause()==null?e:e.getCause();}
    private void clearRecovery(){
        long generation=documentGeneration;
        fileJobs.execute(()->{try{recovery.clear();}catch(IOException e){SwingUtilities.invokeLater(()->{if(generation==documentGeneration)message("Could not clear recovery snapshot: "+e.getMessage());});}});
    }
    private void offerRecovery(){
        if(window==null||!window.isDisplayable())return;
        try{var paths=recovery.recoverable();if(!paths.isEmpty()&&JOptionPane.showConfirmDialog(this,"Found "+paths.size()+" unsaved recovery snapshot(s). View them now?","Composer recovery",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)browseRecovery(paths);}
        catch(Exception e){message("Could not inspect recovery folder: "+e.getMessage());}
    }
    private void recoverProject(){
        if(recording||projectSave!=null)return;
        try{var files=recovery.recoverable();if(files.isEmpty()){message("No inactive recovery snapshots found.");return;}browseRecovery(files);}catch(Exception e){error(e);}
    }
    private void browseRecovery(List<Path> paths){
        var chosen=StudioProjectBrowser.showDialog(this,paths,recovery);
        if(chosen!=null&&confirmDiscard()){load(chosen.project(),null);markDirty();message("Recovered copy — use Save As. The recovery snapshot remains available until discarded.");}
    }
    private void restoreBackup(){
        if(recording||projectSave!=null)return;
        Path target=projectFile;
        if(target==null){var f=chooser("Composer project","cmpsr","mstudio");if(f.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;target=f.getSelectedFile().toPath();}
        try{
            var paths=StudioProjectStore.backups(target);if(paths.isEmpty()){message("No backups found for "+target.getFileName());return;}
            var selected=StudioProjectBrowser.showDialog(this,paths,null);
            if(selected!=null&&confirmDiscard()){load(selected.project(),null);markDirty();message("Opened backup as an unsaved copy. Save As to keep it.");}
        }catch(Exception ex){error(ex);}
    }
    private void markDirty(){memoryActivity();if(!dirty){dirty=true;title();}}
    private void capturePhrase(){
        if(clip==null||recording)return;
        var source=clip;capturePhraseDialog(source.name,name->StudioPhrase.capture(name,source));
    }
    private void captureSelectedPhrase(){
        if(recording)return;
        var refs=selectedRefs();
        if(refs.isEmpty()){message("Select notes in the piano roll first.");return;}
        if(refs.stream().map(r->r.track().id).distinct().count()>1){message("A phrase uses one instrument. Select notes on one track, or save clips separately.");return;}
        var notes=refs.stream().map(RollNote::note).toList();
        capturePhraseDialog(refs.getFirst().owner().name+" selection",name->StudioPhrase.captureSelection(name,notes));
    }
    private void capturePhraseDialog(String suggested,java.util.function.Function<String,StudioPhrase> capture){
        var name=new JTextField(suggested,28);
        var destination=new JComboBox<>(new String[]{"Current project","Personal library (all projects)","Both libraries"});
        var panel=new JPanel(new GridLayout(0,2,5,5));panel.add(new JLabel("Phrase name"));panel.add(name);panel.add(new JLabel("Save to"));panel.add(destination);
        if(JOptionPane.showConfirmDialog(this,panel,"Save reusable phrase",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        try{
            var phrase=capture.apply(name.getText());int where=destination.getSelectedIndex();
            if(where!=0)personalPhrases.add(project,phrase);
            if(where!=1)edit(()->project.phrases.add(phrase),"Phrase saved to project library.");
            if(where!=0)message("Phrase saved to "+(where==2?"both libraries.":"personal library."));
        }catch(Exception ex){error(ex);}
    }
    private void importPhrase(){
        if(recording)return;var f=chooser("Composer phrase","mphrase");
        if(f.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)try{
            var phrase=StudioIO.openPhrase(f.getSelectedFile().toPath());
            Object[] choices={"Current project","Personal library","Both","Cancel"};
            int target=JOptionPane.showOptionDialog(this,"Import "+phrase.name()+" into:","Import phrase",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
            if(target<0||target==3)return;
            if(target!=0)personalPhrases.add(project,phrase);
            if(target!=1)edit(()->project.phrases.add(phrase),"Phrase imported into project.");
            if(target!=0)message("Phrase imported into "+(target==2?"both libraries.":"personal library."));
        }catch(Exception e){error(e);}
    }
    private void phraseLibrary(){
        if(recording)return;
        String query="";int scope=0;
        while(true){
            StudioPhraseLibrary.Scan scan;String warning="";
            try{scan=personalPhrases.scan();if(!scan.warnings().isEmpty())warning=scan.warnings().size()+" unreadable personal phrase file(s) skipped.";}
            catch(Exception e){scan=new StudioPhraseLibrary.Scan(List.of(),List.of());warning="Personal library unavailable: "+e.getMessage();}
            var browser=new StudioPhraseBrowser(project.phrases,scan.entries(),warning);
            browser.search.setText(query);browser.scope.setSelectedIndex(scope);
            Object[] actions={"Insert at cursor…","Manage…","Import…","Close"};
            int action=JOptionPane.showOptionDialog(this,browser,"Phrase library",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,actions,actions[0]);
            if(action<0||action==3)return;
            query=browser.search.getText();scope=browser.scope.getSelectedIndex();
            if(action==2){importPhrase();continue;}
            var row=browser.selected();if(row==null){message("Select a phrase first.");continue;}
            if(action==0){if(insertLibraryPhrase(row.phrase()))return;}
            else if(action==1)managePhrase(row);
        }
    }
    private boolean insertLibraryPhrase(StudioPhrase phrase){
        if(track==null){message("Select a destination track first.");return false;}
        var target=track;
        var copies=new JSpinner(new SpinnerNumberModel(1,1,128,1));var trans=new JSpinner(new SpinnerNumberModel(0,-24,24,1));
        var panel=new JPanel(new GridLayout(0,2,5,5));panel.add(new JLabel("Destination track"));panel.add(new JLabel(target.name));panel.add(new JLabel("Repeats"));panel.add(copies);panel.add(new JLabel("Semitones per repeat"));panel.add(trans);
        if(JOptionPane.showConfirmDialog(this,panel,"Insert "+phrase.name(),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return false;
        try{
            copies.commitEdit();trans.commitEdit();int n=(Integer)copies.getValue();var pattern=n==1?phrase:StudioPatterns.repeat(phrase,n,(Integer)trans.getValue());
            long start=snapped(playhead);
            if(start>StudioProject.MAX_TICK-pattern.length())throw new IllegalArgumentException("Phrase does not fit after the playhead.");
            edit(()->select(target,pattern.insert(project,target,start)),"Phrase inserted.");return true;
        }catch(Exception ex){error(ex);return false;}
    }
    private void managePhrase(StudioPhraseBrowser.Row row){
        var phrase=row.phrase();String copy=row.isPersonal()?"Copy to project":"Copy to personal";
        Object[] actions={copy,"Rename…","Duplicate","Export…","Remove","Cancel"};
        int action=JOptionPane.showOptionDialog(this,phrase.toString()+" ("+(row.isPersonal()?"personal":"project")+")","Manage phrase",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,actions,actions[0]);
        try{
            switch(action){
                case 0->{if(row.isPersonal())edit(()->project.phrases.add(phrase),"Phrase copied to project.");else{personalPhrases.add(project,phrase);message("Phrase copied to personal library.");}}
                case 1->{String name=JOptionPane.showInputDialog(this,"Phrase name:",phrase.name());if(name!=null&&!name.isBlank()){
                    var renamed=new StudioPhrase(name,phrase.length(),phrase.notes());
                    if(row.isPersonal()){personalPhrases.rename(project,row.personal(),name);message("Personal phrase renamed.");}
                    else edit(()->project.phrases.set(row.projectIndex(),renamed),"Phrase renamed.");
                }}
                case 2->{String name=phrase.name().substring(0,Math.min(193,phrase.name().length()))+" (copy)";var duplicate=new StudioPhrase(name,phrase.length(),phrase.notes());
                    if(row.isPersonal()){personalPhrases.add(project,duplicate);message("Personal phrase duplicated.");}
                    else edit(()->project.phrases.add(duplicate),"Phrase duplicated.");
                }
                case 3->{Path path=saveTarget("mphrase",phrase.name().replaceAll("[^a-zA-Z0-9 _-]","_")+".mphrase");if(path!=null){StudioIO.savePhrase(project,phrase,path);message("Phrase exported.");}}
                case 4->{if(JOptionPane.showConfirmDialog(this,"Remove "+phrase.name()+" from the "+(row.isPersonal()?"personal library? This is not part of project undo.":"project library?"),"Remove phrase",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
                    if(row.isPersonal()){personalPhrases.remove(row.personal());message("Personal phrase removed.");}else edit(()->project.phrases.remove(row.projectIndex()),"Phrase removed.");
                }
                default->{}
            }
        }catch(Exception e){error(e);}
    }
    List<StudioDiagnostics.Issue> allIssues=List.of();
    private void refreshDiagnosticList(){
        diagnosticModel.clear();int filter=diagnosticFilter.getSelectedIndex();
        diagnosticModel.addAll(filter==0?allIssues:allIssues.stream().filter(i->i.kind().ordinal()==filter-1).toList());
    }
    private void refreshDiagnostics(){refreshTotalPolyphony();refreshDiagnosticsFromTotal();}
    private void refreshDiagnosticsFromTotal(){allIssues=StudioDiagnostics.scan(project,totalPolyphony);issues=showDiagnostics?allIssues:List.of();refreshDiagnosticList();}
    private void jumpIssue(StudioDiagnostics.Issue issue){
        if(issue==null)return;if(issue.trackId()==null){seek(issue.tick());followViewport(timelineScroll,timeline.x(playhead),0);return;}
        for(var t:project.tracks)if(t.id.equals(issue.trackId())){
            var c=t.clips.stream().filter(k->k.start<=issue.tick()&&k.end>issue.tick()).findFirst().orElse(t.clips.isEmpty()?null:t.clips.getFirst());
            select(t,c);seek(issue.tick());timeline.scrollRectToVisible(new Rectangle(timeline.x(issue.tick()),rowTop(project.tracks.indexOf(t)),80,rowHeight(t)));
            if(c!=null){selectedNotes.clear();c.notes.stream().filter(n->n.start()<issue.end()&&n.end()>issue.tick()).forEach(n->selectedNotes.add(n.id()));piano.fitPitch();refreshSelection();followViewport(pianoScroll,piano.x(playhead),piano.KEY);}
            break;
        }
    }
    private void diagnosticDialog(){
        var found=StudioDiagnostics.scan(project);
        if(found.isEmpty()){JOptionPane.showMessageDialog(this,"No LOTRO range, chord, total voice or 60 ms timing warnings found.");return;}
        JList<StudioDiagnostics.Issue> list=new JList<>(found.toArray(StudioDiagnostics.Issue[]::new));
        list.setVisibleRowCount(12);list.setSelectedIndex(0);
        list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){
            var issue=(StudioDiagnostics.Issue)v;return super.getListCellRendererComponent(l,barBeat(issue.tick())+" — "+issue.description(),i,selected,focus);
        }});
        if(JOptionPane.showConfirmDialog(this,new JScrollPane(list),"LOTRO diagnostics — "+found.size()+" warnings (OK to jump)",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.OK_OPTION){
            jumpIssue(list.getSelectedValue());
        }
    }
    private void newProject(boolean example){if(confirmDiscard())load(example?StudioProject.demo():StudioProject.blank(),null);}
    private JFileChooser chooser(String description,String... extensions){
        JFileChooser f=new JFileChooser(projectFile==null?null:projectFile.toFile().getParentFile());
        f.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(description,extensions));return f;
    }
    private JMenu recentProjectsMenu(){
        JMenu menu=new JMenu("Recent projects");
        menu.addMenuListener(new javax.swing.event.MenuListener(){
            public void menuSelected(javax.swing.event.MenuEvent e){
                menu.removeAll();var files=recentProjects.paths();
                if(files.isEmpty()){var none=new JMenuItem("No recent projects");none.setEnabled(false);menu.add(none);}
                for(Path path:files){
                    boolean exists=Files.isRegularFile(path);var item=new JMenuItem(path.getFileName()+(exists?"":" (missing)"));item.setToolTipText(path.toString());
                    item.addActionListener(a->{if(exists)openPath(path);else if(JOptionPane.showConfirmDialog(StudioFrame.this,"Remove missing project from recent projects?","Recent projects",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)recentProjects.remove(path);});menu.add(item);
                }
                if(!files.isEmpty()){menu.addSeparator();var clear=new JMenuItem("Clear recent projects");clear.addActionListener(a->recentProjects.clear());menu.add(clear);}
            }
            public void menuDeselected(javax.swing.event.MenuEvent e){}
            public void menuCanceled(javax.swing.event.MenuEvent e){}
        });return menu;
    }
    private void openProject(){
        if(projectSave!=null){message("Wait for the project save to finish.");return;}
        var f=chooser("Composer project","cmpsr","mstudio");if(f.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)openPath(f.getSelectedFile().toPath());
    }
    private void openPath(Path file){
        if(!confirmDiscard())return;
        try{var loaded=StudioProjectStore.open(file);load(loaded.project(),loaded.path(),loaded.stamp());rememberRecent(loaded.path());}catch(Exception e){error(e);}
    }
    private void rememberRecent(Path path){try{recentProjects.remember(path);}catch(RuntimeException ex){message("Could not remember recent project: "+ex.getMessage());}}
    private Path saveTarget(String extension,String defaultName){
        var f=chooser(extension.toUpperCase(Locale.ROOT)+" file",extension);f.setSelectedFile(new File(defaultName));
        if(f.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION)return null;
        Path p=f.getSelectedFile().toPath();if(!p.toString().toLowerCase(Locale.ROOT).endsWith("."+extension))p=Path.of(p+"."+extension);
        if(Files.exists(p)&&JOptionPane.showConfirmDialog(this,"Replace "+p.getFileName()+"?","Confirm replacement",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return null;
        return p;
    }
    private boolean save(boolean as){return requestSave(as,false);}
    private boolean saveBeforeDiscard(){return requestSave(false,true);}
    private boolean requestSave(boolean as,boolean wait){
        if(projectSave!=null){message("A project save is already in progress.");return false;}
        if(recording||recordArming)stopTransport();
        try{
            Path target=projectFile;boolean choose=as||target==null||!target.toString().toLowerCase(Locale.ROOT).endsWith(".cmpsr");
            if(choose)target=saveTarget("cmpsr",fileStem()+".cmpsr");if(target==null)return false;
            target=StudioProjectStore.canonical(target);
            boolean same=target.equals(projectFile);
            var expected=same&&projectStamp!=null?projectStamp:StudioProjectStore.Stamp.read(target);
            if(wait){
                savingDialog=new JDialog(SwingUtilities.getWindowAncestor(this),"Saving project",Dialog.ModalityType.APPLICATION_MODAL);
                var progress=new JProgressBar();progress.setIndeterminate(true);var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(new EmptyBorder(15,18,15,18));panel.add(new JLabel("Saving "+target.getFileName()+" safely…"),BorderLayout.NORTH);panel.add(progress);savingDialog.add(panel);savingDialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);savingDialog.pack();savingDialog.setLocationRelativeTo(this);
            }
            startProjectSave(target,expected);
            if(wait){var dialog=savingDialog;if(dialog!=null)dialog.setVisible(true);return lastSaveSucceeded&&!dirty;}
            return true;
        }catch(Exception e){if(savingDialog!=null){savingDialog.dispose();savingDialog=null;}error(e);return false;}
    }
    /** Called on the EDT. Capturing and comparing exact bytes keeps dirty
     * state correct even during continuous surface gestures and undo/redo. */
    SwingWorker<StudioProjectStore.Result,Void> startProjectSave(Path target,StudioProjectStore.Stamp expected)throws IOException{
        if(projectSave!=null)throw new IOException("A project save is already in progress");
        var snapshot=StudioProjectStore.Snapshot.capture(project);StudioIO.protect(snapshot.sources,target);
        long generation=documentGeneration;int retention=options.backupCount;lastSaveSucceeded=false;message("Saving "+target.getFileName()+" in background…");
        var worker=new SwingWorker<StudioProjectStore.Result,Void>(){
            protected StudioProjectStore.Result doInBackground()throws Exception{return StudioProjectStore.save(snapshot,target,expected,retention);}
            protected void done(){
                try{
                    var result=get();lastSaveSucceeded=true;
                    if(generation==documentGeneration){
                        projectFile=result.path();projectStamp=result.stamp();rememberRecent(result.path());
                        try{dirty=!snapshot.matches(project);}catch(Exception ex){dirty=true;}
                        title();
                        if(!dirty)clearRecovery();
                        String status=dirty?"Saved snapshot of "+result.path().getFileName()+"; newer edits remain unsaved.":"Saved "+result.path().getFileName();
                        message(result.warning().isBlank()?status:status+" — "+result.warning());
                    }
                }catch(Exception ex){lastSaveSucceeded=false;String info=cause(ex).getMessage();message("Save failed: "+info);if(!GraphicsEnvironment.isHeadless())JOptionPane.showMessageDialog(StudioFrame.this,info,"Save failed",JOptionPane.ERROR_MESSAGE);}
                finally{
                    projectSave=null;
                    if(savingDialog!=null){savingDialog.dispose();savingDialog=null;}
                    if(lastSaveSucceeded&&dirty&&generation==documentGeneration)autosave();
                }
            }
        };
        projectSave=worker;fileJobs.execute(worker);return worker;
    }
    private String fileStem(){return project.title.replaceAll("[^a-zA-Z0-9 _-]","_");}
    private boolean warnings(String title,List<String> warnings,String ending){
        if(warnings.isEmpty())return true;
        JTextArea area=new JTextArea(String.join("\n\n",warnings)+"\n\n"+ending,14,72);area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setCaretPosition(0);
        return JOptionPane.showConfirmDialog(this,new JScrollPane(area),title,JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.OK_OPTION;
    }
    static boolean projectPath(Path path){return StudioDesktop.projectPath(path);}
    static boolean musicPath(Path path){return StudioDesktop.musicPath(path);}
    void openExternalPath(Path path){
        if(recording||recordArming||projectSave!=null){message("Finish recording or saving before opening another file.");return;}
        if(projectPath(path))openPath(path);
        else if(musicPath(path))importPath(path);
        else message("Unsupported file type: "+path);
    }
    private void installFileDrop(){
        TransferHandler handler=new TransferHandler(){
            public boolean canImport(TransferSupport e){return !recording&&e.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor);}
            public boolean importData(TransferSupport e){
                if(!canImport(e))return false;
                try{
                    var files=(List<?>)e.getTransferable().getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
                    if(files.size()!=1){message("Drop one project or music file at a time.");return false;}
                    if(!(files.getFirst() instanceof File f)||!f.isFile())return false;
                    var path=f.toPath();if(!projectPath(path)&&!musicPath(path)){message("Unsupported file type.");return false;}
                    SwingUtilities.invokeLater(()->openExternalPath(path));
                    return true;
                }catch(Exception ex){error(ex);return false;}
            }
        };
        // Canvases handle drops without altering ordinary Swing text-field drag/drop.
        setTransferHandler(handler);timeline.setTransferHandler(handler);headers.setTransferHandler(handler);piano.setTransferHandler(handler);mixer.setTransferHandler(handler);totalGraph.setTransferHandler(handler);
    }
    private void importMsx(){if(recording)return;var f=chooser("Maestro song project (.msx)","msx");if(f.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)importPath(f.getSelectedFile().toPath());}
    private void importFile(){
        if(recording)return;
        var f=chooser("Music files (MIDI / ABC)","mid","midi","kar","abc");if(f.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        Path path=f.getSelectedFile().toPath();importPath(path);
    }
    private void importPath(Path path){
        if(recording)return;
        pauseTransport();message("Importing "+path.getFileName()+"…");
        new SwingWorker<StudioIO.Imported,Void>(){
            protected StudioIO.Imported doInBackground()throws Exception{return StudioIO.importFile(path);}
            protected void done(){try{
                var result=get();
                if(StudioDesktop.showImportDetails(path)&&!warnings("Import details",result.warnings(),"Continue importing? Original file stays unchanged."))return;
                Object[] choices={"New project","Append tracks","Cancel"};
                int mode=JOptionPane.showOptionDialog(StudioFrame.this,"Import "+result.project().tracks.size()+" track(s) as a new project or append to this project?\nAppending uses the current tempo map and meter.","Import",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,choices,choices[0]);
                if(mode==0){if(confirmDiscard()){load(result.project(),null);dirty=true;title();}}
                else if(mode==1){edit(()->append(result.project()),"Imported tracks appended.");}
            }catch(Exception e){error(e.getCause()==null?e:e.getCause());}}
        }.execute();
    }
    private void append(StudioProject imported){
        Map<UUID,UUID> busMap=new HashMap<>();for(var b:imported.buses){String name=b.name;int n=2;var used=project.buses.stream().map(x->x.name.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());while(used.contains(name.toLowerCase(Locale.ROOT)))name=b.name+" "+n++;var added=project.addBus(name);added.level=b.level;added.mute=b.mute;added.solo=b.solo;busMap.put(b.id,added.id);}
        Map<UUID,StudioProject.Track> appendedTracks=new HashMap<>();
        for(var t:imported.tracks){
            var next=project.addTrack(t.name,t.drums);next.busId=busMap.get(t.busId);next.program=t.program;next.pan=t.pan;next.level=t.level;next.lotro=t.lotro;next.customColor=t.customColor;next.copyAutomation(t);next.midiCollapsed=t.midiCollapsed;next.audioCollapsed=t.audioCollapsed;appendedTracks.put(t.id,next);
            for(var c:t.clips){var n=project.addClip(next,c.name,c.start,c.end);for(var note:c.notes)n.notes.add(EditableNote.create(note.pitch(),note.velocity(),note.channel(),note.start(),note.end()));}
            for(var c:t.audioClips)next.audioClips.add(new StudioAudioClip(UUID.randomUUID(),c.name(),c.source(),c.rate(),c.frames(),c.from(),c.to(),c.start(),c.muted()));
        }
        for(var t:imported.tracks)if(t.automationLeader!=null&&appendedTracks.containsKey(t.automationLeader))appendedTracks.get(t.id).automationLeader=appendedTracks.get(t.automationLeader).id;
        project.sourcePaths.addAll(imported.sourcePaths);project.phrases.addAll(imported.phrases);if(!project.tracks.isEmpty())select(project.tracks.getLast(),project.tracks.getLast().clips.stream().findFirst().orElse(null));
    }
    private void configureAbcPlayer(){
        String value=JOptionPane.showInputDialog(this,"Optional executable or JAR path. Blank uses the bundled ABC Player.",options.abcPlayer);
        if(value!=null){options.abcPlayer=value.strip();options.save();}
    }
    private void renderWav(){
        if(exporting){message("An export is already being prepared.");return;}if(recording)stopTransport();
        try{
            var target=saveTarget("wav",fileStem()+".wav");if(target==null)return;
            StudioIO.protect(project,target);var tail=integerPrompt("WAV render","Seconds of extra ring-out after the composition (0–60).",3,0,60);if(tail==null)return;
            var snapshot=StudioIO.decode(StudioIO.bytes(project));var bank=audio.soundbankFile();boolean lotro=audio.isLotro(),correctOnsets=options.sampleOnsetCorrection;exporting=true;message("Rendering stereo WAV…");
            new SwingWorker<Void,Integer>(){
                protected Void doInBackground()throws Exception{StudioPcm.render(snapshot,target,bank,lotro,tail,this::publish,correctOnsets);return null;}
                protected void process(List<Integer> progress){message("Rendering WAV… "+progress.getLast()+"%");}
                protected void done(){try{get();message("Rendered "+target.getFileName());}catch(Exception e){error(e.getCause()==null?e:e.getCause());}finally{exporting=false;}}
            }.execute();
        }catch(Exception e){exporting=false;error(e);}
    }
    private void export(boolean abc){export(abc,false);}
    private void export(boolean abc,boolean preview){
        if(exporting){message("An ABC export is already being prepared.");return;}
        if(recording)stopTransport();
        try{
            if(abc){
                StudioProject snapshot=StudioIO.decode(StudioIO.bytes(project));
                StudioOrganic.Mode timing=options.timing;boolean flatten=options.flattenTempo,flattenMeter=options.flattenMeter,correctOnsets=options.sampleOnsetCorrection;String name=fileStem()+".abc";exporting=true;
                message("Preparing ABC — "+timing.label+"…");
                new SwingWorker<StudioIO.AbcExport,Void>(){
                    protected StudioIO.AbcExport doInBackground()throws Exception{return StudioIO.prepareAbc(snapshot,timing,flatten,flattenMeter,correctOnsets);}
                    protected void done(){
                        try{
                            if(window!=null&&!window.isDisplayable())return;
                            var a=get();
                            if(!warnings("LOTRO ABC — "+timing.label,a.warnings(),"Export this adapted snapshot? Project notes remain unchanged.")){message("Export cancelled.");return;}
                            if(preview){pauseTransport();StudioPlayerPreview.launch(options.abcPlayer,a.text());message("ABC Player preview launched.");return;}
                            Path path=saveTarget("abc",name);if(path==null){message("Export cancelled.");return;}
                            StudioIO.protect(snapshot,path);StudioIO.protect(project,path);StudioIO.atomic(path,a.text().getBytes(java.nio.charset.StandardCharsets.UTF_8));message("Exported "+path.getFileName());
                        }catch(Exception e){error(e.getCause()==null?e:e.getCause());}finally{exporting=false;}
                    }
                }.execute();
            }else{
                Path path=saveTarget("mid",fileStem()+".mid");if(path==null)return;
                StudioIO.exportMidi(project,path,options.sampleOnsetCorrection&&options.sampleOnsetMidi);message("Exported audible tracks to "+path.getFileName());
            }
        }catch(Exception e){exporting=false;error(e);}
    }
    private void percussionMapping(){
        if(track==null||track.instrument()!=LotroInstrument.BASIC_DRUM){message("Select a Basic Drum track first.");return;}
        var target=track;Integer[] used=target.notes().stream().map(EditableNote::pitch).distinct().sorted().toArray(Integer[]::new);
        if(used.length==0){message("The drum track has no notes.");return;}
        Integer[] allowed=java.util.stream.IntStream.rangeClosed(0,127).filter(p->StudioIO.playable(target,p)).boxed().toArray(Integer[]::new);
        if(allowed.length==0){message("No playable drum pitches available.");return;}
        JPanel rows=new JPanel(new GridLayout(0,2,8,4));Map<Integer,JComboBox<Integer>> mappings=new LinkedHashMap<>();
        for(int source:used){
            String midi=DrumLabels.name(DrumLabels.Kit.MIDI,source,0),lotroName=DrumLabels.name(DrumLabels.Kit.LOTRO,source,target.instrument().octaveDelta*12);
            rows.add(new JLabel(source+" — "+(target.drums?midi:lotroName)));
            JComboBox<Integer> dest=new JComboBox<>(allowed);dest.setRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){return super.getListCellRendererComponent(l,v==null?"Choose a drum…":v+" — "+DrumLabels.name(DrumLabels.Kit.LOTRO,(Integer)v,target.instrument().octaveDelta*12),i,selected,focus);}});
            dest.setSelectedItem(Arrays.asList(allowed).contains(source)?source:null);mappings.put(source,dest);rows.add(dest);
        }
        JPanel panel=new JPanel(new BorderLayout(6,6));panel.add(new JLabel("Remap written drum pitches for LOTRO. All clips on this track are updated."),BorderLayout.NORTH);JScrollPane scroll=new JScrollPane(rows);scroll.setPreferredSize(new Dimension(530,Math.min(420,used.length*33+8)));panel.add(scroll);scroll.getVerticalScrollBar().setUnitIncrement(26);
        var presets=new StudioPercussionPresets(options.prefs);var actions=tools();
        actions.add(btn("Load preset…",()->{var names=presets.names();if(names.isEmpty()){message("No saved percussion presets.");return;}String name=(String)JOptionPane.showInputDialog(panel,"Choose mapping","Load preset",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.getFirst());if(name!=null){var saved=presets.load(name);mappings.forEach((src,box)->{Integer dest=saved.get(src);if(dest!=null&&Arrays.asList(allowed).contains(dest))box.setSelectedItem(dest);});}}));
        actions.add(btn("Save preset…",()->{if(mappings.values().stream().anyMatch(box->box.getSelectedItem()==null)){JOptionPane.showMessageDialog(panel,"Assign every pitch first.");return;}String name=JOptionPane.showInputDialog(panel,"Preset name");if(name!=null)try{if(presets.names().contains(name.strip())&&JOptionPane.showConfirmDialog(panel,"Replace existing preset?","Save preset",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;Map<Integer,Integer> map=new TreeMap<>();mappings.forEach((src,box)->map.put(src,(Integer)box.getSelectedItem()));presets.save(name,map);}catch(Exception ex){error(ex);}}));
        actions.add(btn("Delete preset…",()->{var names=presets.names();if(names.isEmpty())return;String name=(String)JOptionPane.showInputDialog(panel,"Choose mapping to delete","Delete preset",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.getFirst());if(name!=null&&JOptionPane.showConfirmDialog(panel,"Delete "+name+"?","Delete preset",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)presets.delete(name);}));
        panel.add(actions,BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(this,panel,"Percussion mapping",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            if(mappings.values().stream().anyMatch(box->box.getSelectedItem()==null)){message("Assign each unmapped pitch before applying the percussion map.");return;}
            Map<Integer,Integer> mapping=new HashMap<>();mappings.forEach((source,dest)->mapping.put(source,(Integer)dest.getSelectedItem()));
            edit(()->remapPercussion(target,mapping),"Percussion pitches remapped.");
        }
    }
    static void remapPercussion(StudioProject.Track track,Map<Integer,Integer> map){
        if(track.instrument()!=LotroInstrument.BASIC_DRUM)throw new IllegalArgumentException("Choose a drum track");
        for(int pitch:map.values())if(!StudioIO.playable(track,pitch))throw new IllegalArgumentException("Unplayable drum pitch: "+pitch);
        for(var c:track.clips)c.notes.replaceAll(n->new EditableNote(n.id(),map.getOrDefault(n.pitch(),n.pitch()),n.velocity(),n.channel(),n.start(),n.end()));
    }
    private void addTrack(boolean drums){
        LotroInstrument instrument=drums?LotroInstrument.BASIC_DRUM:(LotroInstrument)JOptionPane.showInputDialog(this,"Choose a LOTRO instrument","New instrument track",JOptionPane.PLAIN_MESSAGE,null,LotroInstrument.values(),LotroInstrument.DEFAULT_INSTRUMENT);
        if(instrument==null)return;
        edit(()->{var t=project.addTrack(instrument.friendlyName,drums);t.lotro=instrument.name();t.program=instrument.midi.id();
            select(t,project.addClip(t,"New phrase",0,project.bar()*4));},"Track created.");
    }
    private void copyClip(){
        var selected=selectedAudioClip();if(selected!=null){copyAudioClip(selected);return;}
        if(clip==null)return;audioClipboard=null;var group=selectedClipRefs();
        if(group.isEmpty())group=List.of(new ClipRef(track,clip));
        int first=group.stream().mapToInt(r->project.tracks.indexOf(r.track)).min().orElse(0);
        clipGroupClipboard=group.stream().map(r->new CopiedLane(r.track.id,project.tracks.indexOf(r.track)-first,new CopiedClip(r.clip.name,r.clip.start,r.clip.end,List.copyOf(r.clip.notes)))).toList();
        clipClipboard=new CopiedClip(clip.name,clip.start,clip.end,List.copyOf(clip.notes));message("Copied "+group.size()+" clip(s).");
    }
    private void pasteClip(){
        if(audioClipboard!=null){pasteAudioClip(track,playhead);return;}
        if(track==null||clipClipboard==null)return;
        var group=clipGroupClipboard.isEmpty()?List.of(new CopiedLane(track.id,0,clipClipboard)):clipGroupClipboard;
        long begin=group.stream().mapToLong(r->r.clip.start).min().orElse(0),end=group.stream().mapToLong(r->r.clip.end).max().orElse(begin);
        // Any member of the original selection may be the active track, not just its topmost lane.
        // Resolve original lanes by stable ID (also after track reordering or undo), and only
        // use relative row offsets when pasting to a different destination track.
        List<StudioProject.Track> destinations=new ArrayList<>();
        boolean originalLanes=group.stream().anyMatch(r->r.source.equals(track.id));
        if(originalLanes){
            Map<UUID,StudioProject.Track> tracksById=new HashMap<>();
            for(var t:project.tracks)tracksById.put(t.id,t);
            for(var r:group){
                var dest=tracksById.get(r.source);
                if(dest==null){message("One or more original tracks no longer exist. Select another destination track to paste.");return;}
                destinations.add(dest);
            }
        }else{
            int row=project.tracks.indexOf(track),span=group.stream().mapToInt(CopiedLane::row).max().orElse(0);
            if(row<0||row+span>=project.tracks.size()){message("Not enough destination tracks for the copied clips.");return;}
            for(var r:group)destinations.add(project.tracks.get(row+r.row));
        }
        long at=snapGrid().nearestInRange(playhead,0,StudioProject.MAX_TICK-(end-begin));
        edit(()->{List<UUID> ids=new ArrayList<>();StudioProject.Clip first=null;
            for(int i=0;i<group.size();i++){var c=group.get(i).clip;var pasted=project.pasteClip(destinations.get(i),c.name+" copy",c.start,c.end,c.notes,at+c.start-begin);if(first==null)first=pasted;ids.add(pasted.id);}
            select(destinations.getFirst(),first);chooseClips(ids);
        },"Pasted clip selection at cursor.");
    }
    private void mergeClip(){
        if(clip!=null)edit(()->{project.mergeNext(track,clip);piano.fitPitch();},"Merged with next clip, preserving note positions.");
    }
    private void stretchClip(){
        if(clip==null)return;
        String value=JOptionPane.showInputDialog(this,"New length as percentage (e.g. 50, 200)","200");
        if(value==null)return;try{double factor=Double.parseDouble(value)/100;if(!Double.isFinite(factor)||factor<=0)throw new IllegalArgumentException("Enter a positive percentage.");
            long length=Math.round((clip.end-clip.start)*factor);edit(()->project.stretch(clip,length),"Clip timing stretched.");
        }catch(Exception e){error(e);}
    }
    private void duplicateTrack(){
        if(track!=null)edit(()->{var t=project.duplicateTrack(track);selectTrack(t);},"Track duplicated.");
    }
    private void reorderTrack(int direction){if(track!=null)edit(()->project.reorder(track,direction),"Track reordered.");}
    private void addClip(){if(track!=null)createClip(track,playhead);}
    private void createClip(StudioProject.Track t,long start){
        var meter=project.meterAt(start);long length=StudioProject.PPQ*4L*meter.numerator()/meter.denominator()*2,at=snapGrid().nearestInRange(start,0,StudioProject.MAX_TICK-length);
        edit(()->select(t,project.addClip(t,"Phrase "+(t.clips.size()+1),at,at+length)),"Clip created.");
    }
    private void splitClip(){
        var selected=selectedAudioClip();if(selected!=null){splitAudioClip(track,selected);return;}
        if(clip==null)return;long at=playhead;
        if(at<=clip.start||at>=clip.end){message("Place the cursor inside the selected clip.");return;}
        if(clip.notes.stream().anyMatch(n->n.start()<at&&n.end()>at)&&JOptionPane.showConfirmDialog(this,
            "Notes crossing the split will be divided into two attacks. Continue?","Split clip",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
        edit(()->select(track,project.split(track,clip,at)),"Clip split.");
    }
    private void duplicateClip(){
        if(clip==null)return;var group=selectedClipRefs();if(group.size()<=1){edit(()->select(track,project.duplicate(track,clip)),"Duplicated clip after original.");return;}
        long begin=group.stream().mapToLong(r->r.clip.start).min().orElse(0),end=group.stream().mapToLong(r->r.clip.end).max().orElse(begin),offset=end-begin;
        if(end+offset>StudioProject.MAX_TICK){message("Duplicate exceeds timeline limit.");return;}
        edit(()->{List<UUID> ids=new ArrayList<>();StudioProject.Clip anchor=null;for(var r:group){var copy=project.copyTo(r.track,r.clip,r.clip.start+offset);if(r.clip==clip)anchor=copy;ids.add(copy.id);}if(anchor!=null)select(track,anchor);chooseClips(ids);},"Duplicated clip selection.");
    }
    private void renameProject(){String n=JOptionPane.showInputDialog(this,"Composition title",project.title);if(n!=null&&!n.isBlank())edit(()->project.title=n.strip(),"Composition renamed.");}
    private void renameTrack(StudioProject.Track t){
        String name=JOptionPane.showInputDialog(this,"Track name",t.name);if(name!=null&&!name.isBlank())edit(()->project.renameTrack(t,name),"Track renamed.");
    }
    private void chooseTrackColor(StudioProject.Track t){
        Color c=JColorChooser.showDialog(this,"Color for "+t.name,trackColor(t));
        if(c!=null)edit(()->t.customColor=c.getRGB()&0xffffff,"Track color updated.");
    }
    private void resetTrackColor(StudioProject.Track t){edit(()->t.customColor=-1,"Default track color restored.");}
    private void resizeClip(){
        if(clip==null)return;
        double current=(clip.end-clip.start)/(double)project.bar();
        JSpinner bars=new JSpinner(new SpinnerNumberModel(current,0.25,10000.0,0.25));
        if(JOptionPane.showConfirmDialog(this,bars,"Clip length in bars",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        long end=clip.start+Math.round((Double)bars.getValue()*project.bar());
        if(clip.notes.stream().anyMatch(n->n.end()>end)){message("Cannot shorten through existing notes; split or move the notes first.");return;}
        edit(()->clip.end=end,"Clip resized.");
    }
    private void renameClip(){
        if(clip==null)return;String name=JOptionPane.showInputDialog(this,"Clip name",clip.name);if(name!=null&&!name.isBlank())edit(()->clip.name=name.strip(),"Clip renamed.");
    }
    private void removeTrack(StudioProject.Track t){
        if(JOptionPane.showConfirmDialog(this,"Delete "+t.name+" and all of its clips?","Delete track",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)
            edit(()->{project.tracks.remove(t);project.pruneAutomationFollowers();selectFirst();},"Track deleted.");
    }
    private void removeClip(){
        if(clip==null)return;var group=selectedClipRefs();edit(()->{if(group.isEmpty())track.clips.remove(clip);else group.forEach(r->r.track.clips.remove(r.clip));clip=track.clips.isEmpty()?null:track.clips.getFirst();selectedNotes.clear();chooseClips(clip==null?List.of():List.of(clip.id));},"Clip selection deleted.");
    }
    private void addMarker(){
        String name=JOptionPane.showInputDialog(this,"Marker name","Section "+(project.markers.size()+1));if(name==null||name.isBlank())return;
        edit(()->{project.markers.add(new StudioProject.Marker(playhead,name.strip()));project.markers.sort(Comparator.comparingLong(StudioProject.Marker::tick));},"Marker added.");
    }
    private void markerDialog(){
        DefaultListModel<StudioProject.Marker> model=new DefaultListModel<>();project.markers.forEach(model::addElement);
        JList<StudioProject.Marker> list=new JList<>(model);list.setCellRenderer(new DefaultListCellRenderer(){
            public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean s,boolean f){var m=(StudioProject.Marker)v;return super.getListCellRendererComponent(l,barBeat(m.tick())+"  ·  "+m.name(),i,s,f);}});
        Object[] choices={"Go to","Rename","Delete","Cancel"};int a=JOptionPane.showOptionDialog(this,new JScrollPane(list),"Timeline markers",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
        var m=list.getSelectedValue();if(m==null)return;
        if(a==0)seek(m.tick());if(a==2)edit(()->project.markers.remove(m),"Marker removed.");
        if(a==1){String n=JOptionPane.showInputDialog(this,"Marker name",m.name());if(n!=null&&!n.isBlank())edit(()->project.markers.set(project.markers.indexOf(m),new StudioProject.Marker(m.tick(),n.strip())),"Marker renamed.");}
    }
    private void tempoMapDialog(){
        JList<StudioProject.Tempo> list=new JList<>(project.tempos.toArray(StudioProject.Tempo[]::new));
        list.setSelectedIndex(0);list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){var t=(StudioProject.Tempo)v;return super.getListCellRendererComponent(l,barBeat(t.tick())+" — "+Math.round(60_000_000.0/t.mpq())+" BPM",i,selected,focus);}});
        Object[] choices={"Go to","Edit BPM","Move to cursor","Delete","Cancel"};int action=JOptionPane.showOptionDialog(this,new JScrollPane(list),"Tempo map",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
        var t=list.getSelectedValue();if(t==null)return;
        if(action==0){seek(t.tick());followViewport(timelineScroll,timeline.x(playhead),0);}
        else if(action==1){Integer value=integerPrompt("Edit tempo","BPM",Math.round(60_000_000f/t.mpq()),10,600);if(value!=null)edit(()->project.tempo(t.tick(),value),"Tempo updated.");}
        else if(action==2&&t.tick()!=0&&playhead!=0)edit(()->{project.tempos.remove(t);project.tempo(playhead,Math.round(60_000_000f/t.mpq()));},"Tempo moved.");
        else if(action==3&&t.tick()!=0)edit(()->project.tempos.remove(t),"Tempo deleted.");
    }
    private void addTempo(){
        JSpinner spin=new JSpinner(new SpinnerNumberModel(Math.clamp(project.bpm(playhead),10,600),10,600,1));
        if(JOptionPane.showConfirmDialog(this,spin,"Tempo change at "+barBeat(playhead),JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
            edit(()->project.tempo(playhead,(Integer)spin.getValue()),"Tempo event inserted.");
    }
    private void changeMeter(){changeMeter(playhead);}
    private void changeMeter(long tick){
        var current=project.meterAt(tick);
        JSpinner num=new JSpinner(new SpinnerNumberModel(current.numerator(),1,32,1));JComboBox<Integer> den=new JComboBox<>(new Integer[]{1,2,4,8,16,32});den.setSelectedItem(current.denominator());
        JPanel p=new JPanel();p.add(num);p.add(new JLabel("/"));p.add(den);
        if(JOptionPane.showConfirmDialog(this,p,"Time signature at "+barBeat(tick),JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
            edit(()->project.meter(tick,(Integer)num.getValue(),(Integer)den.getSelectedItem()),"Time signature updated at cursor.");
    }
    private void meterMapDialog(){
        var meters=new ArrayList<StudioProject.Meter>();meters.add(project.meterAt(0));meters.addAll(project.meterChanges);
        JList<StudioProject.Meter> list=new JList<>(meters.toArray(StudioProject.Meter[]::new));list.setSelectedIndex(0);
        list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){var m=(StudioProject.Meter)v;return super.getListCellRendererComponent(l,barBeat(m.tick())+" — "+m.numerator()+"/"+m.denominator(),i,selected,focus);}});
        Object[] choices={"Go to","Edit","Delete","Cancel"};int action=JOptionPane.showOptionDialog(this,new JScrollPane(list),"Time signatures",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
        var m=list.getSelectedValue();if(m==null)return;
        if(action==0){seek(m.tick());followViewport(timelineScroll,timeline.x(playhead),0);}else if(action==1)changeMeter(m.tick());else if(action==2&&m.tick()!=0)edit(()->project.meterChanges.remove(m),"Time signature removed.");
    }
    private void groupClips(){
        if(selectedClips.size()<2){message("Select two or more clips to group.");return;}
        String name=JOptionPane.showInputDialog(this,"Clip group name","Group "+(project.clipGroups.size()+1));
        if(name!=null&&!name.isBlank())edit(()->project.groupClips(name,selectedClips),"Clip group saved.");
    }
    private void ungroupClips(){if(selectedClips.isEmpty())return;edit(()->project.ungroupClips(selectedClips),"Selected clips ungrouped.");}
    private void selectGroup(){
        if(project.clipGroups.isEmpty()){message("No saved clip groups.");return;}
        var groups=project.clipGroups.toArray(StudioProject.ClipGroup[]::new);
        JList<StudioProject.ClipGroup> list=new JList<>(groups);list.setSelectedIndex(0);
        list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){var g=(StudioProject.ClipGroup)v;return super.getListCellRendererComponent(l,g.name()+" ("+g.members().size()+" clips)",i,selected,focus);}});
        if(JOptionPane.showConfirmDialog(this,new JScrollPane(list),"Select clip group",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        var group=list.getSelectedValue();if(group==null)return;
        for(var t:project.tracks)for(var c:t.clips)if(group.members().contains(c.id)){select(t,c);chooseClips(group.members());seek(c.start);followViewport(timelineScroll,timeline.x(playhead),0);return;}
    }
    StudioSnapGrid snapGrid(){return new StudioSnapGrid(project,snapDiv);}
    private long snapped(long tick){return snapGrid().nearest(tick);}

    // One grid renderer for both canvases. Beat accents are drawn only when
    // they coincide with a selectable snap boundary; no competing beat grid.
    private void paintSnapGrid(Graphics2D g,java.util.function.LongToIntFunction toX,long begin,long end,
                               double barPixels,int rulerHeight,int bottom,int labelY){
        StudioSnapGrid grid=snapGrid();
        // At very low zoom, individual subdivisions cannot be distinguished.
        // Show bar lines only, while editing still uses the chosen snap grid.
        if(barPixels/grid.divisions()<3)grid=new StudioSnapGrid(project,1);
        for(long i=grid.floorIndex(begin);;i++){
            long at=grid.tick(i);if(at>end)break;if(at<begin)continue;
            int xx=toX.applyAsInt(at);var measure=grid.barAt(at);boolean bar=at==measure.start();
            g.setColor(bar?new Color(0x607385):(at-measure.start())%measure.beat()==0?new Color(0x455467):new Color(0x3b4a59));
            g.drawLine(xx,bar?0:rulerHeight,xx,bottom);
            if(bar){g.setColor(TEXT);g.drawString(Long.toString(measure.index()+1),xx+5,labelY);}
        }
    }
    static double wheelFactor(MouseWheelEvent e){return Math.pow(1.15,-e.getPreciseWheelRotation());}
    static void scrollWheel(JScrollBar bar,MouseWheelEvent e,int step){
        long next=(long)bar.getValue()+Math.round(e.getPreciseWheelRotation()*step);
        bar.setValue((int)Math.clamp(next,bar.getMinimum(),Math.max(bar.getMinimum(),bar.getMaximum()-bar.getVisibleAmount())));
    }
    static void scrollHorizontal(JScrollPane pane,MouseWheelEvent e){scrollWheel(pane.getHorizontalScrollBar(),e,96);}
    static void anchorScroll(JScrollPane pane,JComponent canvas,int x,int oldLocalX){
        JViewport vp=pane.getViewport();
        Dimension pref=canvas.getPreferredSize(),extent=vp.getExtentSize();
        vp.setViewSize(new Dimension(Math.max(extent.width,pref.width),Math.max(extent.height,pref.height)));
        Point pos=vp.getViewPosition();pos.x=Math.clamp(x-oldLocalX,0,Math.max(0,vp.getViewSize().width-extent.width));
        vp.setViewPosition(pos);canvas.revalidate();canvas.repaint();
    }
    private void zoomTimeline(double f){zoomTimeline(f,timelineScroll.getViewport().getViewPosition().x+timelineScroll.getViewport().getWidth()/2);}
    private void zoomTimeline(double f,int mouseX){
        long at=timeline.tickAt(mouseX);int local=mouseX-timelineScroll.getViewport().getViewPosition().x;
        timelineBarWidth=Math.clamp(timelineBarWidth*f,24,900);anchorScroll(timelineScroll,timeline,timeline.x(at),local);
    }
    private void zoomPiano(double f){zoomPiano(f,pianoScroll.getViewport().getViewPosition().x+pianoScroll.getViewport().getWidth()/2,piano.gridBottom()/2,false);}
    private void zoomPiano(double f,int mouseX,int mouseY,boolean vertical){
        long at=piano.tick(mouseX);int local=mouseX-pianoScroll.getViewport().getViewPosition().x;
        if(vertical){
            double pitch=piano.topPitch-(Math.clamp(mouseY,piano.TOP,piano.gridBottom()-1)-piano.TOP)/(double)piano.NOTE_H;
            piano.NOTE_H=(int)Math.clamp(Math.round(piano.NOTE_H*f),7,34);
            // Ensure small wheel steps still change the integral row height when possible.
            piano.topPitch=Math.clamp((int)Math.round(pitch+(Math.clamp(mouseY,piano.TOP,piano.gridBottom()-1)-piano.TOP)/(double)piano.NOTE_H),0,127);
        }
        rollBeatWidth=Math.clamp(rollBeatWidth*f,16,640);anchorScroll(pianoScroll,piano,piano.x(at),local);
    }
    record RollNote(StudioProject.Track track,StudioProject.Clip owner,EditableNote note){}
    List<RollNote> rollNotes(){
        if(clip==null)return List.of();
        List<RollNote> result=new ArrayList<>();
        if(multiTrackRoll)for(var t:project.tracks)if(rollVisibility(t)==StudioRollScope.Visibility.EDITABLE)for(var c:t.clips)if(c!=clip&&c.start<clip.end&&c.end>clip.start)
            for(var n:c.notes)if(n.end()>clip.start&&n.start()<clip.end)result.add(new RollNote(t,c,n));
        for(var c:rollClips())for(var n:c.notes)result.add(new RollNote(track,c,n));return result;
    }
    List<RollNote> rollNotesIn(long from,long to){
        if(clip==null)return List.of();
        from=Math.max(rollStart(),from);to=Math.min(rollEnd(),to);
        if(to<=from)return List.of();
        List<RollNote> result=new ArrayList<>();
        if(multiTrackRoll)for(var t:project.tracks)if(rollVisibility(t)==StudioRollScope.Visibility.EDITABLE)for(var c:t.clips)
            if(c!=clip&&c.start<to&&c.end>from)for(var n:c.notesIn(from,to))result.add(new RollNote(t,c,n));
        for(var c:rollClips())if(c.start<to&&c.end>from)for(var n:c.notesIn(from,to))result.add(new RollNote(track,c,n));
        return result;
    }
    private List<RollNote> selectedRefs(){
        if(clip==null||selectedNotes.isEmpty())return List.of();
        List<RollNote> result=new ArrayList<>();
        if(multiTrackRoll)for(var t:project.tracks)if(rollVisibility(t)==StudioRollScope.Visibility.EDITABLE)for(var c:t.clips)
            if(c!=clip&&c.start<clip.end&&c.end>clip.start)for(var n:c.notes)
                if(n.end()>clip.start&&n.start()<clip.end&&selectedNotes.contains(n.id())){
                    result.add(new RollNote(t,c,n));if(result.size()==selectedNotes.size())return result;
                }
        for(var c:rollClips())for(var n:c.notes)if(selectedNotes.contains(n.id())){
            result.add(new RollNote(track,c,n));if(result.size()==selectedNotes.size())return result;
        }
        return result;
    }
    private List<EditableNote> selected(){return selectedRefs().stream().map(RollNote::note).toList();}
    private Map<StudioProject.Clip,StudioProject.Track> noteGroups(){
        Map<StudioProject.Clip,StudioProject.Track> groups=new LinkedHashMap<>();
        if(selectedNotes.isEmpty()){for(var c:rollClips())groups.put(c,track);}
        else for(var r:selectedRefs())groups.put(r.owner(),r.track());
        return groups;
    }
    private void transformSelected(java.util.function.BiFunction<StudioProject.Clip,EditableNote,EditableNote> fn){
        for(var c:noteGroups().keySet())c.notes.replaceAll(n->selectedNotes.contains(n.id())?fn.apply(c,n):n);
    }
    private void changeVelocity(int val){
        if(updating)return;var ns=selected();if(ns.isEmpty()){defaultVelocity=val;return;}
        int delta=val-ns.getFirst().velocity();if(delta==0)return;
        noteEdit(()->transformSelected((c,n)->new EditableNote(n.id(),n.pitch(),Math.clamp(n.velocity()+delta,1,127),n.channel(),n.start(),n.end())),"Velocity adjusted.");
    }
    private void deleteNotesOrClip(){
        if(recording)return;var selected=selectedAudioClip();if(selected!=null){removeAudioClip(track,selected);return;}
        if(!selectedNotes.isEmpty()&&clip!=null){
            noteEdit(()->{for(var c:noteGroups().keySet())c.notes.removeIf(n->selectedNotes.contains(n.id()));selectedNotes.clear();},"Selected notes deleted.");
        }else removeClip();
    }
    private void copyNotes(){
        var list=selected();if(list.isEmpty()){message("Select notes in the piano roll first.");return;}
        noteClipboard=List.copyOf(list);multiNoteClipboard=selectedRefs().stream().map(r->new CopiedRollNote(r.track().id,r.note())).toList();message("Copied "+list.size()+" notes.");
    }
    private void pasteNotes(){
        if(clip==null||noteClipboard.isEmpty())return;long min=noteClipboard.stream().mapToLong(EditableNote::start).min().orElse(0);
        var destination=rollClipAt(playhead);if(destination==null)destination=clip;
        pasteNotesInto(destination,min);
    }
    private void pasteNotesInto(StudioProject.Clip destination,long min){
        long at=snapGrid().nearestInRange(playhead,destination.start,destination.end-1);
        noteEdit(()->{selectedNotes.clear();
            for(var n:noteClipboard){long s=at+n.start()-min,end=s+n.end()-n.start();if(end>StudioProject.MAX_TICK)throw new IllegalArgumentException("Paste exceeds timeline limit");
                var nn=EditableNote.create(n.pitch(),n.velocity(),project.channel(track),s,end);destination.notes.add(nn);destination.end=Math.max(destination.end,end);selectedNotes.add(nn.id());}
        },"Notes pasted at cursor.");
    }
    private void selectCurrentPartNotes(){if(clip!=null){selectedNotes.clear();rollClips().forEach(c->c.notes.forEach(n->selectedNotes.add(n.id())));refreshSelection();}}
    private void selectAllNotes(){if(clip!=null){selectedNotes.clear();rollNotes().forEach(r->selectedNotes.add(r.note().id()));refreshSelection();}}
    /** Explicit multi-track paste retains original track identities and exact
     * relative timings. Create a phrase clip if no existing one fits the group. */
    private void pasteNotesAcrossTracks(){
        if(multiNoteClipboard.isEmpty()||clip==null)return;
        var groups=new LinkedHashMap<StudioProject.Track,List<EditableNote>>();
        long earliest=multiNoteClipboard.stream().mapToLong(r->r.note().start()).min().orElse(0),at=snapped(playhead);
        for(var copied:multiNoteClipboard){
            var t=project.tracks.stream().filter(p->p.id.equals(copied.track())).findFirst().orElse(null);
            if(t==null){message("Original paste track no longer exists; no notes changed.");return;}
            var n=copied.note();long start=at+n.start()-earliest,end=at+n.end()-earliest;
            if(start<0||end>StudioProject.MAX_TICK){message("Paste exceeds timeline limit; no notes changed.");return;}
            groups.computeIfAbsent(t,k->new ArrayList<>()).add(EditableNote.create(n.pitch(),n.velocity(),project.channel(t),start,end));
        }
        noteEdit(()->{
            selectedNotes.clear();
            for(var group:groups.entrySet()){
                var t=group.getKey();var ns=group.getValue();long start=ns.stream().mapToLong(EditableNote::start).min().orElseThrow(),end=ns.stream().mapToLong(EditableNote::end).max().orElseThrow();
                var destination=t.clips.stream().filter(c->c.start<=start&&c.end>=end).findFirst().orElse(null);
                if(destination==null)destination=project.addClip(t,"Pasted phrase",start,end);
                destination.notes.addAll(ns);ns.forEach(n->selectedNotes.add(n.id()));
            }
        },"Pasted notes across "+groups.size()+" original track(s).");
    }
    private Integer integerPrompt(String title,String label,int value,int min,int max){
        JSpinner spinner=new JSpinner(new SpinnerNumberModel(value,min,max,1));
        JPanel panel=new JPanel(new GridLayout(0,1,4,4));panel.add(new JLabel(label));panel.add(spinner);
        if(JOptionPane.showConfirmDialog(this,panel,title,JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return null;
        try{spinner.commitEdit();return (Integer)spinner.getValue();}catch(Exception e){error(e);return null;}
    }
    private void transposeClips(Collection<StudioProject.Clip> clips,int semitones){
        if(semitones==0||clips.isEmpty())return;
        var targets=List.copyOf(clips);
        if(targets.stream().flatMap(c->c.notes.stream()).anyMatch(n->n.pitch()+semitones<0||n.pitch()+semitones>127)){message("Transpose would exceed MIDI pitch range; no notes changed.");return;}
        edit(()->{targets.forEach(c->StudioNoteTools.transpose(c,Set.of(),semitones));piano.fitPitch();},"Transposed "+targets.size()+" clip(s) by "+semitones+" semitones.");
    }
    private void transposeDialog(Collection<StudioProject.Clip> clips,String scope){
        var octaves=new JSpinner(new SpinnerNumberModel(0,-10,10,1));var semitones=new JSpinner(new SpinnerNumberModel(0,-11,11,1));
        var panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Octaves (+/−)"));panel.add(octaves);panel.add(new JLabel("Additional semitones (+/−)"));panel.add(semitones);
        panel.add(new JLabel("Changes written notes"));panel.add(new JLabel("Undoable; LOTRO range is checked separately."));
        if(JOptionPane.showConfirmDialog(this,panel,"Transpose "+scope,JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{octaves.commitEdit();semitones.commitEdit();transposeClips(clips,12*(Integer)octaves.getValue()+(Integer)semitones.getValue());}catch(Exception e){error(e);}
    }
    private void transposeNotes(){
        if(clip==null)return;Integer n=integerPrompt("Transpose","Semitones (+/-). Selected notes, or entire clip if none selected.",12,-127,127);
        if(n!=null)noteEdit(()->noteGroups().forEach((c,t)->StudioNoteTools.transpose(c,selectedNotes,n)),"Notes transposed.");
    }
    private void scaleVelocities(){
        if(clip==null)return;Integer n=integerPrompt("Scale velocity","Percentage of existing velocities (selection or entire clip).",100,1,300);
        if(n!=null)noteEdit(()->noteGroups().forEach((c,t)->StudioNoteTools.scaleVelocity(c,selectedNotes,n)),"Velocities scaled proportionally.");
    }
    private void velocityRamp(){
        if(clip==null)return;
        var mode=new JComboBox<>(new String[]{"Absolute MIDI velocity","Relative percentage (preserve accents)"});
        var first=new JSpinner(new SpinnerNumberModel(50,1,127,1));var last=new JSpinner(new SpinnerNumberModel(110,1,127,1));
        mode.addActionListener(e->{int max=mode.getSelectedIndex()==0?127:300;for(var spinner:List.of(first,last)){
            var model=(SpinnerNumberModel)spinner.getModel();model.setMaximum(max);spinner.setValue(Math.min((Integer)spinner.getValue(),max));
        }});
        var panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Ramp type"));panel.add(mode);panel.add(new JLabel("First attack"));panel.add(first);panel.add(new JLabel("Last attack"));panel.add(last);panel.add(new JLabel("Linear over song time"));panel.add(new JLabel("Selection / current clip"));
        if(JOptionPane.showConfirmDialog(this,panel,"Written note velocity ramp",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{
            first.commitEdit();last.commitEdit();var groups=noteGroups();var ids=Set.copyOf(selectedNotes);int a=(Integer)first.getValue(),b=(Integer)last.getValue();
            noteEdit(()->StudioTransforms.ramp(groups,ids,a,b,mode.getSelectedIndex()==1),"Note velocity ramp applied.");
        }catch(Exception ex){error(ex);}
    }
    private void gateNotes(){
        if(clip==null)return;
        Integer n=integerPrompt("Gate note lengths","Length as a percentage (50 = half, 100 = unchanged). LOTRO timing warnings still apply.",80,1,400);
        if(n!=null&&n!=100){var groups=noteGroups();var selection=Set.copyOf(selectedNotes);noteEdit(()->StudioTransforms.gate(groups,selection,n),"Note lengths changed; attacks preserved.");}
    }
    private void extendShortDrumHits(){
        if(clip==null)return;
        var groups=noteGroups();var selection=Set.copyOf(selectedNotes);
        if(groups.values().stream().noneMatch(StudioNoteTools::drumTrack)){message("Select drum notes or a drum clip first.");return;}
        noteEdit(()->{var tempo=new StudioTempoMap(project);
            groups.forEach((c,t)->StudioNoteTools.extendShortDrumHits(t,c,selection,tempo,c.end));
        },"Short drum hits extended where clip bounds and subsequent attacks permit.");
    }
    private void swingNotes(){
        if(clip==null)return;
        if(snapDiv%2!=0){message("Select an even snap division (e.g. 1/8 or 1/16) for swing.");return;}
        Integer n=integerPrompt("Swing grid attacks","Swing ratio (50 = straight, 67 = triplet feel). Only exact offbeat snap positions move.",67,50,75);
        if(n!=null&&n!=50){var groups=noteGroups();var selection=Set.copyOf(selectedNotes);var grid=snapGrid();
            noteEdit(()->StudioTransforms.swing(groups,selection,grid,n),"Swing applied to eligible offbeats; pinned chords and clip limits preserved.");
        }
    }
    private void humanizeNotes(){
        if(clip==null)return;
        JSpinner timing=new JSpinner(new SpinnerNumberModel(18,0,480,1)),vel=new JSpinner(new SpinnerNumberModel(6,0,63,1));
        JCheckBox preserve=new JCheckBox("Keep simultaneous attacks together",true);
        JPanel panel=new JPanel(new GridLayout(0,2,6,6));JLabel timingLabel=new JLabel("Timing variation ± ticks");timingLabel.setToolTipText("Even chord-preserving timing changes can create LOTRO minimum-gap warnings.");timing.setToolTipText(timingLabel.getToolTipText());panel.add(timingLabel);panel.add(timing);panel.add(new JLabel("Velocity variation ± units"));panel.add(vel);panel.add(preserve);panel.add(new JLabel("Recommended for ABC chords"));
        panel.add(new JLabel("ABC: timing = 0 is safest"));panel.add(new JLabel("Timing warnings still apply."));
        if(JOptionPane.showConfirmDialog(this,panel,"Humanize selected notes / clip",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            try{
                timing.commitEdit();vel.commitEdit();int dt=(Integer)timing.getValue(),dv=(Integer)vel.getValue();var groups=noteGroups();var selection=Set.copyOf(selectedNotes);long seed=System.nanoTime();
                noteEdit(()->{if(preserve.isSelected())StudioTransforms.humanize(groups,selection,dt,dv,seed);else groups.forEach((c,t)->StudioNoteTools.humanize(c,selection,dt,dv,seed^c.id.getLeastSignificantBits()));},"Humanized; note lengths preserved.");
            }catch(Exception e){error(e);}
        }
    }
    private void fitNotes(){if(clip!=null)noteEdit(()->{noteGroups().forEach((c,t)->StudioNoteTools.fitRange(t,c,selectedNotes));piano.fitPitch();},"Folded notes by octaves into playable LOTRO range.");}
    private void scaleGuide(){
        JComboBox<String> root=new JComboBox<>(PITCH_CLASSES),type=new JComboBox<>(SCALE_NAMES);root.setSelectedIndex(scaleRoot);type.setSelectedIndex(scaleType);
        JPanel panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Root"));panel.add(root);panel.add(new JLabel("Scale"));panel.add(type);
        if(JOptionPane.showConfirmDialog(this,panel,"Scale guide (visual only)",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){scaleRoot=root.getSelectedIndex();scaleType=type.getSelectedIndex();piano.repaint();}
    }
    private void fitScale(){
        if(clip==null)return;var root=new JComboBox<>(PITCH_CLASSES);root.setSelectedIndex(scaleRoot);var type=new JComboBox<>(Arrays.copyOfRange(SCALE_NAMES,1,SCALE_NAMES.length));type.setSelectedIndex(Math.max(0,scaleType-1));
        JPanel panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Scale root"));panel.add(root);panel.add(new JLabel("Scale"));panel.add(type);panel.add(new JLabel("Nearest playable pitch"));panel.add(new JLabel("Selection or current clip"));
        if(JOptionPane.showConfirmDialog(this,panel,"Fit pitches to scale",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)noteEdit(()->{noteGroups().forEach((c,t)->StudioNoteTools.transform(c,selectedNotes,n->n.move(StudioPatterns.fitPitch(t,n.pitch(),root.getSelectedIndex(),SCALES[type.getSelectedIndex()+1])-n.pitch(),0)));scaleRoot=root.getSelectedIndex();scaleType=type.getSelectedIndex()+1;piano.fitPitch();},"Notes fitted to scale.");
    }
    private void repeatPhrase(){phraseLibrary();}
    private void chordProgression(){
        if(track==null||recording)return;
        var target=track;
        var root=new JComboBox<>(PITCH_CLASSES);root.setSelectedIndex(scaleRoot);
        var scale=new JComboBox<>(StudioProgressions.Scale.values());
        var degrees=new JComboBox<>(new String[]{"1 5 6 4","1 4 5 1","2 5 1","1 6 4 5","1 6 3 7","1 4 5 1 6 7 1"});degrees.setEditable(true);degrees.setToolTipText("Enter custom scale degrees 1–7, separated by spaces");
        var register=new JComboBox<>(java.util.stream.IntStream.rangeClosed(0,127).filter(p->StudioIO.playable(target,p)).boxed().toArray(Integer[]::new));
        register.setRenderer(new DefaultListCellRenderer(){@Override public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){return super.getListCellRendererComponent(l,v==null?"":pitchName((Integer)v),i,selected,focus);}});
        int preferred=selected().isEmpty()?54+target.instrument().octaveDelta*12:selected().getFirst().pitch();
        if(register.getItemCount()==0){message("No playable pitches on this instrument.");return;}
        register.setSelectedItem(java.util.stream.IntStream.range(0,register.getItemCount()).mapToObj(register::getItemAt).min(Comparator.comparingInt(p->Math.abs(p-preferred))).orElse(register.getItemAt(0)));
        var seventh=new JCheckBox("Seventh chords");var close=new JCheckBox("Use inversions for close voice leading",true);
        var pattern=new JComboBox<>(StudioPatterns.Pattern.values());var duration=new JComboBox<>(new String[]{"1 bar","1/2 bar","1/4 bar"});
        var panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Destination"));panel.add(new JLabel(target.name));panel.add(new JLabel("Key"));panel.add(root);panel.add(new JLabel("Scale"));panel.add(scale);panel.add(new JLabel("Scale degrees (editable)"));panel.add(degrees);panel.add(new JLabel("Preferred register"));panel.add(register);panel.add(seventh);panel.add(close);panel.add(new JLabel("Chord pattern"));panel.add(pattern);panel.add(new JLabel("Duration per chord"));panel.add(duration);
        panel.add(new JLabel("Starts at next chord-grid boundary"));panel.add(new JLabel("Follows meter changes; creates a clip"));
        if(JOptionPane.showConfirmDialog(this,panel,"Insert diatonic chord progression",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        try{
            var result=StudioProgressions.build(project,target,root.getSelectedIndex(),(Integer)register.getSelectedItem(),(StudioProgressions.Scale)scale.getSelectedItem(),StudioProgressions.degrees(String.valueOf(degrees.getEditor().getItem())),seventh.isSelected(),close.isSelected(),(StudioPatterns.Pattern)pattern.getSelectedItem(),1<<duration.getSelectedIndex(),playhead,defaultVelocity);
            var phrase=new StudioPhrase(PITCH_CLASSES[root.getSelectedIndex()]+" "+scale.getSelectedItem()+" progression",result.phrase().length(),result.phrase().notes());
            edit(()->select(target,phrase.insert(project,target,result.start())),"Chord progression inserted.");
        }catch(Exception ex){error(ex);}
    }
    private void insertChord(){
        if(clip==null)return;var destination=rollClipAt(playhead);if(destination==null){message("Place the playhead inside a displayed clip before inserting a chord.");return;}
        String[] names={"Major","Minor","Diminished","Augmented","Sus2","Sus4","Major 7","Minor 7","Dominant 7","Power fifth"};
        int[][] intervals={{0,4,7},{0,3,7},{0,3,6},{0,4,8},{0,2,7},{0,5,7},{0,4,7,11},{0,3,7,10},{0,4,7,10},{0,7}};
        JComboBox<String> quality=new JComboBox<>(names);var invert=new JSpinner(new SpinnerNumberModel(0,0,2,1));var pattern=new JComboBox<>(StudioPatterns.Pattern.values());
        int root=selected().isEmpty()?48+track.instrument().octaveDelta*12:selected().getFirst().pitch();
        Integer[] roots=java.util.stream.IntStream.rangeClosed(0,127).filter(p->StudioIO.playable(track,p)).boxed().toArray(Integer[]::new);
        JComboBox<Integer> pitch=new JComboBox<>(roots);pitch.setRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){return super.getListCellRendererComponent(l,v==null?"":piano.keyLabel(track,(Integer)v).replace("D#","Eb").replace("G#","Ab").replace("A#","Bb"),i,selected,focus);}});
        pitch.setSelectedItem(Arrays.stream(roots).min(Comparator.comparingInt(p->Math.abs(p-root))).orElse(null));
        Runnable updateRoots=()->{
            Integer previous=(Integer)pitch.getSelectedItem();int desired=previous==null?root:previous;
            Integer[] valid=Arrays.stream(roots).filter(p->Arrays.stream(StudioPatterns.inversion(intervals[quality.getSelectedIndex()],(Integer)invert.getValue())).allMatch(i->StudioIO.playable(track,p+i))).toArray(Integer[]::new);
            pitch.setModel(new DefaultComboBoxModel<>(valid));pitch.setSelectedItem(Arrays.stream(valid).min(Comparator.comparingInt(p->Math.abs(p-desired))).orElse(null));
        };quality.addActionListener(e->{int max=intervals[quality.getSelectedIndex()].length-1;var model=(SpinnerNumberModel)invert.getModel();model.setMaximum(max);if((Integer)invert.getValue()>max)invert.setValue(max);updateRoots.run();});invert.addChangeListener(e->updateRoots.run());updateRoots.run();
        JComboBox<String> lengths=new JComboBox<>(new String[]{"1/16","1/8","1/4","1/2","1 bar"});lengths.setSelectedIndex(2);
        JPanel panel=new JPanel(new GridLayout(0,2,6,6));panel.add(new JLabel("Root note"));panel.add(pitch);panel.add(new JLabel("Chord"));panel.add(quality);panel.add(new JLabel("Inversion"));panel.add(invert);panel.add(new JLabel("Pattern"));panel.add(pattern);panel.add(new JLabel("Total duration"));panel.add(lengths);
        if(JOptionPane.showConfirmDialog(this,panel,"Insert chord at playhead",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            try{if(pitch.getSelectedItem()==null)throw new IllegalArgumentException("No playable root for this chord and instrument.");int p=(Integer)pitch.getSelectedItem();invert.commitEdit();int[] voicing=StudioPatterns.inversion(intervals[quality.getSelectedIndex()],(Integer)invert.getValue());if(Arrays.stream(voicing).anyMatch(i->!StudioIO.playable(track,p+i)))throw new IllegalArgumentException("This chord does not fit the instrument range. Choose a lower root or a different chord.");long[] durations={240,480,960,1920,project.meterMap().at(playhead).end()-project.meterMap().at(playhead).start()};long at=snapGrid().nearestInRange(playhead,destination.start,destination.end-1);
                noteEdit(()->{var notes=StudioPatterns.insert(track,destination,project.channel(track),p,voicing,(StudioPatterns.Pattern)pattern.getSelectedItem(),at,durations[lengths.getSelectedIndex()],defaultVelocity);
                    selectedNotes.clear();notes.forEach(n->selectedNotes.add(n.id()));piano.fitPitch();},"Chord inserted.");
            }catch(Exception e){error(e);}
        }
    }
    private void quantize(){
        if(clip==null)return;
        noteEdit(()->noteGroups().keySet().forEach(c->c.notes.replaceAll(n->selectedNotes.isEmpty()||selectedNotes.contains(n.id())?n.move(0,snapGrid().nearestInRange(n.start(),c.start,Math.max(c.start,c.end-(n.end()-n.start())))-n.start()):n)),"Note starts quantized.");
    }
    private void alignNearbyAttacks(){
        if(clip==null){message("Select a MIDI clip first.");return;}
        if(recording||recordArming){message("Stop recording before aligning attacks.");return;}
        var groups=noteGroups();
        var panel=new StudioAttackAlignmentPanel(new StudioTempoMap(project),groups,Set.copyOf(selectedNotes),
            options.prefs.getInt("attackWindowMs",StudioAttackAlignment.DEFAULT_MS));
        if(JOptionPane.showConfirmDialog(this,panel,"Align nearby attacks",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{
            panel.window.commitEdit();
            var plan=panel.preview();
            options.prefs.putInt("attackWindowMs",panel.windowMs());
            if(plan.moves().isEmpty()){message(panel.summary());return;}
            int count=plan.moves().size();
            noteEdit(()->plan.apply(groups.keySet()),"Moved "+count+(count==1?" note in ":" notes in ")
                +plan.groups()+(plan.groups()==1?" group.":" groups.")+(plan.blocked()==0?"":" Skipped "+plan.blocked()+"."));
        }catch(java.text.ParseException e){message("Enter an attack window from 1 to "+StudioAttackAlignment.MAX_MS+" ms.");}
    }
    private void navigateBars(int bars){
        if(recording||recordArming||rulerDragging){message("Stop recording or finish scrubbing before navigating bars.");return;}
        navigateTo(project.meterMap().navigate(playing?audio.tick():playhead,bars));
    }
    private void navigateMarker(int direction){
        long at=playing?audio.tick():playhead;
        var marker=project.markers.stream().mapToLong(StudioProject.Marker::tick).filter(t->direction<0?t<at:t>at);
        var next=direction<0?marker.max():marker.min();if(next.isPresent())navigateTo(next.getAsLong());
    }
    private void jog(int delta,boolean bars){
        if(delta==0)return;long at=playing?audio.tick():playhead;
        if(bars){navigateBars(delta);return;}
        var map=project.meterMap();
        for(int i=0;i<Math.abs(delta);i++){
            var bar=map.at(at);long start=bar.start()+(at-bar.start())/bar.beat()*bar.beat();
            if(delta>0)at=Math.min(bar.end(),start+bar.beat());
            else if(at>start)at=start;else if(start>bar.start())at=start-bar.beat();
            else if(at>0){var prev=map.at(at-1);at=prev.start()+(at-1-prev.start())/prev.beat()*prev.beat();}
            at=Math.clamp(at,0,StudioProject.MAX_TICK);
        }
        navigateTo(at);
    }
    private void setLoop(boolean enabled){
        if(recording||recordArming||enabled&&playing&&automationRouting.any(project,automationWriteMode)){if(loopButton!=null)loopButton.setSelected(loop);message("Stop recording or the automation write pass before changing loop.");return;}
        loop=enabled;if(loopButton!=null)loopButton.setSelected(loop);
        if(playing){pauseTransport();playTransport();}syncMidiFeedback();
    }
    private void setPunch(boolean enabled){
        if(recording||recordArming)return;
        if(enabled&&timeRange==null){message("Select a punch range on the arrangement ruler first.");return;}
        punchEnabled=enabled;message(enabled?"Punch recording enabled.":"Punch recording disabled.");syncMidiFeedback();
    }
    private void navigateTo(long target){
        if(recording||recordArming||rulerDragging){message("Stop recording or finish scrubbing before navigating.");return;}
        // Do not silently wrap a requested seek to the song or loop start.
        if(playing&&(target>=project.songEnd()||loop&&clip!=null&&(target<clip.start||target>=clip.end)))pauseTransport();
        seek(target);
        var vp=timelineScroll.getViewport();var preferred=timeline.getPreferredSize();
        if(preferred.width>vp.getViewSize().width)vp.setViewSize(new Dimension(preferred.width,Math.max(preferred.height,vp.getExtentSize().height)));
        timeline.revalidate();followViewport(timelineScroll,timeline.x(playhead),0);
        if(inRoll(playhead))followViewport(pianoScroll,piano.x(playhead),piano.KEY);
    }
    private void seek(long tick){
        if(recording)return;cancelCountIn();boolean resume=playing;if(resume)pauseTransport();playhead=Math.clamp(tick,0,StudioProject.MAX_TICK);updatePosition();timeline.repaint();piano.repaint();if(showTrackPolyphony)headers.repaint();if(resume)playTransport();
    }
    private void updatePosition(){
        var meter=project.meterAt(playhead);meterLabel.setText(meter.numerator()+"/"+meter.denominator());totalGraph.repaint();position.setText(barBeat(playhead)+" / "+totalBars+" bars");
        time.setText(StudioStats.time(project.secondsAt(playhead))+" / "+totalTime+" • "+project.bpm(playhead)+" BPM");
    }
    private void followPlayhead(){
        if(!followToggle.isSelected()||rulerDragging)return;
        followViewport(timelineScroll,timeline.x(playhead),0);
        if(inRoll(playhead))followViewport(pianoScroll,piano.x(playhead),piano.KEY);
    }
    private void followViewport(JScrollPane pane,int x,int pinned){
        var vp=pane.getViewport();int left=vp.getViewPosition().x,w=vp.getExtentSize().width;
        if(w<=pinned+20)return;
        if(x<left+pinned||x>left+w-22){
            int target=Math.clamp(x-pinned-24,0,Math.max(0,vp.getViewSize().width-w));
            vp.setViewPosition(new Point(target,vp.getViewPosition().y));
        }
    }
    private void beginRulerDrag(long at){
        if(recording)return;cancelCountIn();rulerResume=playing;if(playing)pauseTransport();
        rulerDragging=true;moveRulerDrag(at);
    }
    private void moveRulerDrag(long at){
        playhead=Math.clamp(at,0,StudioProject.MAX_TICK);updatePosition();timeline.repaint();piano.repaint();if(showTrackPolyphony)headers.repaint();
    }
    private void endRulerDrag(){
        if(!rulerDragging)return;rulerDragging=false;if(rulerResume)playTransport();rulerResume=false;
    }
    private String barBeat(long tick){
        var bar=project.meterMap().at(tick);long offset=tick-bar.start(),beat=bar.beat();
        var text=StudioText.number(new StringBuilder(20),bar.index()+1,3,'0').append(" : ");
        StudioText.number(text,offset/beat+1,2,'0').append(" : ");
        return StudioText.number(text,offset%beat,3,'0').toString();
    }
    private void togglePlayback(){
        if(playing||countInTimer!=null){pauseTransport();return;}
        if(countInBars==0||recording){playTransport();return;}
        if(track==null){message("Create a track first.");return;}
        if(playhead>=project.songEnd())playhead=0;
        if(loop&&clip!=null&&(playhead<clip.start||playhead>=clip.end))playhead=clip.start;
        startCountIn(countInBars,this::playTransport);
    }
    private void startCountIn(int bars,Runnable next){
        if(bars==0){next.run();return;}
        try{
            audio.prepareClick();var meter=project.meterAt(playhead);int beats=bars*meter.numerator();
            int interval=Math.max(1,(int)Math.round(60000.0/project.bpm(playhead)*4/meter.denominator()));
            int[] elapsed={0};audio.click(true);play.setText("Cancel");message("Count-in 1 / "+beats);
            countInTimer=new javax.swing.Timer(interval,e->{
                int n=++elapsed[0];
                if(n>=beats){cancelCountIn();next.run();}
                else{audio.click(n%meter.numerator()==0);message("Count-in "+(n+1)+" / "+beats);}
            });countInTimer.start();
        }catch(Exception e){cancelCountIn();error(e);}
    }
    private void cancelCountIn(){
        if(countInTimer!=null){countInTimer.stop();countInTimer=null;audio.stop();play.setText("Play");}
        if(recordArming){recordArming=false;record.setText("● Record");}
    }
    private void playTransport(){
        if(playing)return;if(track==null){message("Create a track first.");return;}
        memoryActivity();cancelAuditionTimer();livePlaybackPending=false;lastLivePlaybackRefresh=0;
        if(!recording&&loop&&automationRouting.any(project,automationWriteMode)){message("Disable clip loop or choose Read before an automation write pass.");return;}
        try{
            if(!recording&&playhead>=project.songEnd())playhead=0;
            inputSustain.clear();boolean lp=loop&&!recording&&clip!=null;var playback=recordingPlaybackProject();audio.play(playback,playhead,lp,lp?clip.start:0,lp?clip.end:0,metronome,options.sampleOnsetCorrection,recording&&recordingSession!=null?recordingSession.range.end():0);playing=true;audioClipsPlayback.start(playback,audio::tick,audio::running,detail->SwingUtilities.invokeLater(()->message(detail)));play.setText("Pause");message(recording?"Recording MIDI input…":"Playing");if(!recording)beginAutomationPass();refreshMixControls();syncMidiFeedback();
        }catch(Exception e){playing=false;error(e);}
    }
    private void pauseTransport(){
        audioClipsPlayback.close();
        memoryActivity();cancelAuditionTimer();livePlaybackPending=false;cancelCountIn();
        if(recording){stopTransport();return;}
        if(playing)playhead=audio.tick();finishAutomationPass(playhead);audio.stop();inputSustain.clear();playing=false;play.setText("Play");message("Paused.");updatePosition();refreshMixControls();syncMidiFeedback();
    }
    private void stopTransport(){
        audioClipsPlayback.close();
        memoryActivity();cancelAuditionTimer();livePlaybackPending=false;cancelCountIn();
        long at=playing?audio.tick():playhead;
        if(recording){
            finishTake(at);
        }
        finishAutomationPass(at);audio.stop();inputSustain.clear();playing=false;play.setText("Play");playhead=0;updatePosition();timeline.repaint();piano.repaint();if(showTrackPolyphony)headers.repaint();message("Stopped.");refreshMixControls();syncMidiFeedback();
    }
    void repaintPlayhead(long old,long next){
        if(old==next)return;
        repaintCursor(timeline,timeline.x(old),timeline.x(next));
        if(clip!=null){
            if(inRoll(old))piano.repaint(piano.x(old)-8,0,17,piano.getHeight());
            if(inRoll(next))piano.repaint(piano.x(next)-8,0,17,piano.getHeight());
        }
    }
    private static void repaintCursor(JComponent canvas,int before,int after){
        canvas.repaint(before-8,0,17,canvas.getHeight());
        if(before!=after)canvas.repaint(after-8,0,17,canvas.getHeight());
    }
    private long lastMusicalHealthCheck;
    private Map<UUID,StudioPcm.Level> audioInputLevels(){
        var result=new HashMap<UUID,StudioPcm.Level>();long now=System.nanoTime();
        if(playing&&!recording)return result;
        for(var connection:audio.midiPorts.musicalInputs()){
            if(!(connection.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice device)||!StudioMidiPorts.open(connection))continue;
            var source=StudioMusicalRouting.source(connection);var value=device.inputLevel();
            double peak=-120,rms=-120;
            if(value!=null&&now-value.nanos()<500_000_000L){peak=Math.max(-120,20*Math.log10(Math.max(1e-6,value.peak())));rms=Math.max(-120,20*Math.log10(Math.max(1e-6,value.rms())));}
            var level=new StudioPcm.Level(peak,peak,rms,rms);
            for(var t:project.tracks)if(t.armed&&!t.drums&&t.musicalInput.matches(source,device.midiChannel()))result.merge(t.id,level,StudioAudioClipPlayback::maxLevel);
        }
        return result;
    }
    private Set<UUID> audioMeterTargets(Set<UUID> inputs){
        var result=new HashSet<>(inputs);result.addAll(rawMeterTracks);
        for(var t:project.tracks)if(!t.audioClips.isEmpty())result.add(t.id);
        return Set.copyOf(result);
    }
    private void tick(){
        long healthNow=System.nanoTime();
        if(healthNow-lastMusicalHealthCheck>=1_000_000_000L){
            lastMusicalHealthCheck=healthNow;
            // Java Sound does not expose a portable unplug notification.
            // Detect closed endpoints, never infer disconnection from silence.
            for(var connection:audio.midiPorts.closedMusicalInputs())
                enqueueMusicalFailure(connection.input().id(),connection.generation(),"Input endpoint closed");
        }
        if(playing){
            if(livePlaybackPending&&System.nanoTime()-lastLivePlaybackRefresh>=180_000_000L)refreshLivePlayback();
            if(!playing)return;
            long previous=playhead;boolean liveEdit=recording||automationPassCheckpoint||!automationWrites.isEmpty();
            playhead=audio.tick();audioClipsPlayback.mix(project,playhead);if(!recording)advanceAutomationPass(playhead,System.nanoTime());
            if(recording&&recordingSession!=null){
                try{audio.extendRecordingMetronome(project,playhead);}catch(Exception e){stopTransport();error(e);return;}
                if(recordingPass==null?recordingSession.growTake(playhead):recordingPass.grow(playhead)){
                    totalBars=StudioStats.bars(project);totalTime=StudioStats.time(project.secondsAt(project.songEnd()));
                    timeline.revalidate();piano.revalidate();
                    var vp=timelineScroll.getViewport();var preferred=timeline.getPreferredSize();
                    if(preferred.width>vp.getViewSize().width)vp.setViewSize(new Dimension(preferred.width,Math.max(preferred.height,vp.getExtentSize().height)));
                }
            }
            if(recording&&recordingSession!=null&&playhead>=recordingSession.range.end()){long end=recordingSession.range.end();audioClipsPlayback.close();audio.stop();playing=false;playhead=end;finishTake(end);play.setText("Play");message("Recording range finished.");}
            else if(!audio.running()){
                audioClipsPlayback.close();
                if(recording)finishTake(playhead);else finishAutomationPass(playhead);
                memoryActivity();livePlaybackPending=false;playing=false;play.setText("Play");message("Playback ended.");refreshMixControls();
            }
            updatePosition();
            if(automationWriteMode!=StudioAutomationWrite.Mode.READ){for(var f:trackFaders.values())f.sync();if(masterFader!=null)masterFader.sync();mixer.repaint();}
            if(liveEdit||recording||automationPassCheckpoint||!automationWrites.isEmpty()){timeline.repaint();piano.repaint();}
            else repaintPlayhead(previous,playhead);
            if(showTrackPolyphony)headers.repaint();followPlayhead();
        }
        syncMidiFeedback();
        if((midiDiagnosticsPending||midiStatsPending)&&(System.nanoTime()-lastLearnEdit>150_000_000L)){if(midiDiagnosticsPending)refreshDiagnostics();midiDiagnosticsPending=midiStatsPending=false;refreshStats();timeline.repaint();}
        var pcm=audio.pcmLevel();if(stereoMeter.setLevel(pcm)||options.pcmMonitor&&pcmInfo.getText().isEmpty()||!options.pcmMonitor&&!pcmInfo.getText().isEmpty()){
            String text=!options.pcmMonitor?"":pcm==null?"PCM meters idle":String.format(Locale.ROOT,"PCM L %.1f / R %.1f dBFS · RMS %.1f / %.1f",pcm.leftPeak(),pcm.rightPeak(),pcm.leftRms(),pcm.rightRms());
            if(!text.equals(pcmInfo.getText()))pcmInfo.setText(text);
        }
        long now=System.nanoTime();
        var inputs=audioInputLevels();var meterTargets=audioMeterTargets(inputs.keySet());
        if(!audioMeterTracks.equals(meterTargets)){audioMeterTracks=meterTargets;if(!midiFeedback.anyTouched())rebuildMixer();}
        // If a surface gesture delayed rebuilding, apply the layout once it ends.
        if(mixerLayout!=null&&!mixerLayout.rawInputs().equals(audioMeterTracks)&&!midiFeedback.anyTouched())rebuildMixer();
        for(var t:project.tracks){int route=project.route(t);var pcmTrack=trackPcmMeters.get(t.id);
            if(pcmTrack!=null){
                var raw=inputs.get(t.id);if(raw==null&&recording)raw=rawAudioTakes.inputLevel(t.id);
                if(pcmTrack.input!=(raw!=null)){pcmTrack.input=raw!=null;pcmTrack.repaint();}
                pcmTrack.setToolTipText(raw!=null?"Dry mono input — peak/RMS before fader and pan.":"Track audio / synthesized PCM peak and RMS after gain and pan (maximum of independent outputs).");
                var output=StudioAudioClipPlayback.maxLevel(audio.trackPcmLevel(route),audioClipsPlayback.trackLevel(t.id));
                pcmTrack.setLevel(raw!=null?raw:output);
            }
            var m=meters.get(t.id);if(m!=null)m.pulse(audio.takePeak(route),audio.heldVelocity(route),now);
        }
        if(midiCapture==null&&!soundfontSetupActive)midiDisplay.activity(audio.midiPorts,midiProfiles,project.tracks.size(),i->{var meter=meters.get(project.tracks.get(i).id);return meter==null?0:(int)Math.ceil(meter.value);},System.nanoTime());
        checkIdleMemory(now);
    }
    private void connectInput(Component owner,boolean drumPad){
        if(recording||recordArming||playing){message("Stop playback before changing MIDI connections.");return;}
        var inputs=StudioMidiPorts.ports(true).stream().filter(p->audio.midiPorts.get(p.id())==null&&midiConnections.get(p.id())==null).toList();
        if(inputs.isEmpty()){JOptionPane.showMessageDialog(owner,"No unassigned MIDI inputs detected. Reassign an existing instrument or connect another device.");return;}
        var selected=(StudioMidiPorts.Port)JOptionPane.showInputDialog(owner,"Add a musical input (notes and sustain); existing devices stay connected","Add MIDI input",JOptionPane.QUESTION_MESSAGE,null,inputs.toArray(),inputs.getFirst());
        if(selected==null)return;
        // A previously reassigned endpoint may now be free but its old route
        // belongs to another instrument. Never silently share that identity.
        String route=midiConnections.entries().stream().anyMatch(s->s.keyboard()&&s.routeId().equals(selected.id()))?"@midi-"+UUID.randomUUID():selected.id();
        var port=selected.withRoute(route);
        try{audio.stop();inputSustain.clear();audio.midiPorts.connect(port,null,true,this::enqueueMidi);midiConnections.remember(port,null,true);
            if(drumPad)drumKits.set(route,StudioDrumKits.Kit.identity());else drumKits.forget(route);
            updateMidiStatus();message("Musical input added. Use MIDI Recording Routes and arm tracks to monitor and record.");
            if(drumPad)drumKitDialog(owner,route,selected.name());}
        catch(Exception e){error(owner,e);}
    }
    private record InstrumentRow(String id,String name,StudioMidiPorts.Connection connection,StudioMidiConnections.Saved hardware,StudioAudioInstruments.Entry audio){}
    private StudioMidiPorts.Connection instrumentConnection(String id){
        return audio.midiPorts.musicalInputs().stream().filter(c->StudioMusicalRouting.routeId(c.input()).equals(id)).findFirst().orElse(null);
    }
    private List<InstrumentRow> instrumentRows(){
        var rows=new LinkedHashMap<String,InstrumentRow>();
        for(var e:audioInstruments.entries())rows.put(e.id(),new InstrumentRow(e.id(),e.name(),instrumentConnection(e.id()),null,e));
        for(var e:midiConnections.entries())if(e.keyboard())rows.put(e.routeId(),new InstrumentRow(e.routeId(),e.inputName(),instrumentConnection(e.routeId()),e,null));
        for(var c:audio.midiPorts.musicalInputs()){
            String id=StudioMusicalRouting.routeId(c.input());
            rows.putIfAbsent(id,new InstrumentRow(id,c.input().name(),c,null,null));
        }
        return List.copyOf(rows.values());
    }
    private void addInstrument(Component owner){
        if(recording||recordArming||playing)return;
        Object[] choices={"Hardware MIDI","MIDI drum pad","Audio translator…","Cancel"};
        int selected=JOptionPane.showOptionDialog(owner,"Choose the kind of instrument to connect.","Add instrument",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
        if(selected==0||selected==1)connectInput(owner,selected==1);
        else if(selected==2)configureAudioInstrument(owner,null);
    }
    private void configureAudioInstrument(Component owner,InstrumentRow existing){
        if(recording||recordArming||playing)return;
        String captureId="audio-"+UUID.randomUUID();
        java.util.function.Consumer<String> failed=failure->enqueueMusicalFailure(captureId,-1,failure);
        var connection=existing==null?null:instrumentConnection(existing.id());
        var current=connection!=null&&connection.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice device?device:null;
        try{
            com.digero.maestro.guitar.GuitarMidiDevice.Info info;
            if(existing==null)info=com.digero.maestro.guitar.GuitarToMidi.chooseNewAudioInput(owner,failed,com.digero.maestro.guitar.AudioInstrument.values());
            else{
                var prior=existing.audio()!=null?existing.audio().info(failed):(com.digero.maestro.guitar.GuitarMidiDevice.Info)connection.input().info();
                info=com.digero.maestro.guitar.GuitarToMidi.editSavedAudioInput(owner,failed,current,prior);
            }
            if(info==null)return;
            String id=existing==null?audioInstruments.newId(info.instrument()):existing.id();
            String label=existing==null?info.instrument().liveLabel():existing.name();
            if(existing==null){
                String base=label;int number=2;
                while(instrumentNameUsed(label))label=base+" "+number++;
                String name=JOptionPane.showInputDialog(owner,"Name this instrument (used in routing and PipeWire):",label);
                if(name==null)return;label=name.strip();StudioAudioInstruments.validateName(label);
                if(instrumentNameUsed(label))throw new IllegalArgumentException("Choose a distinct instrument name.");
            }
            // A failed or disconnected stream can be reopened from its saved
            // settings; a replaced physical capture never changes its route.
            connection=instrumentConnection(id);
            current=connection!=null&&connection.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice device?device:null;
            if(com.digero.maestro.guitar.GuitarToMidi.applyIfSameSource(current,info)){
                audioInstruments.save(id,label,info);
                updateMidiStatus();message(label+" settings applied — capture and routing retained.");return;
            }
            audio.stop();inputSustain.clear();
            var port=new StudioMidiPorts.Port(captureId,label,info.forInstance(label),id);
            audio.midiPorts.connect(port,null,true,this::enqueueMidi);
            try{audioInstruments.save(id,label,info);}
            catch(RuntimeException ex){audio.midiPorts.disconnect(captureId);throw ex;}
            if(connection!=null)try{audio.midiPorts.disconnect(connection.input().id());}catch(RuntimeException ex){error(owner,ex);}
            var device=(com.digero.maestro.guitar.GuitarMidiDevice)audio.midiPorts.get(captureId).inputDevice();
            updateMidiStatus();message(label+" connected: "+device.captureDescription()+". Routes and latency retained.");
        }catch(Exception ex){error(owner,ex);}
    }
    private boolean instrumentNameUsed(String name){return instrumentRows().stream().anyMatch(row->row.name().equalsIgnoreCase(name));}
    private void reassignHardware(Component owner,InstrumentRow row){
        if(recording||recordArming||playing||row.hardware()==null)return;
        var old=row.hardware();
        var inputs=StudioMidiPorts.ports(true).stream().filter(p->p.id().equals(old.inputId())||
            audio.midiPorts.get(p.id())==null&&midiConnections.get(p.id())==null).toList();
        if(inputs.isEmpty()){JOptionPane.showMessageDialog(owner,"No available MIDI inputs. Connect the replacement and try again.");return;}
        var initial=inputs.stream().filter(p->p.id().equals(old.inputId())).findFirst().orElse(inputs.getFirst());
        var selected=(StudioMidiPorts.Port)JOptionPane.showInputDialog(owner,"Reassign / reconnect "+row.name()+" — recording routes and latency stay with this instrument.","Reassign MIDI instrument",JOptionPane.QUESTION_MESSAGE,null,inputs.toArray(),initial);
        if(selected==null)return;
        var port=selected.withRoute(row.id());
        if(!old.equals(midiConnections.get(old.inputId()))||!old.inputId().equals(port.id())&&(midiConnections.get(port.id())!=null||audio.midiPorts.get(port.id())!=null)){
            message("Instrument assignment changed while editing. Reopen the manager.");return;
        }
        try{
            audio.stop();inputSustain.clear();
            // A same-endpoint reconnect must release its stale handle first.
            // Different endpoints are opened before releasing the old one.
            boolean same=old.inputId().equals(port.id());
            if(same)audio.midiPorts.disconnect(old.inputId());
            audio.midiPorts.connect(port,null,true,this::enqueueMidi);
            try{midiConnections.reassignMusical(old.inputId(),port);}
            catch(RuntimeException ex){audio.midiPorts.disconnect(port.id());throw ex;}
            if(!same)try{audio.midiPorts.disconnect(old.inputId());}catch(RuntimeException ex){error(owner,ex);}
            updateMidiStatus();message("MIDI instrument reassigned; recording routes and calibration retained.");
        }catch(Exception ex){updateMidiStatus();error(owner,ex);}
    }
    private void disconnectMusicalInput(Component owner,InstrumentRow row){
        if(recording||recordArming||playing)return;
        var c=instrumentConnection(row.id());
        if(row.hardware()!=null)midiConnections.suspend(row.hardware().inputId());
        if(c==null)return;
        audio.stop();inputSustain.clear();
        try{audio.midiPorts.disconnect(c.input().id());}
        catch(RuntimeException ex){error(owner,ex);}
        finally{updateMidiStatus();}
        message("Disconnected "+row.name()+". Saved instrument and routes retained.");
    }
    private void musicalInputsDialog(){
        if(recording||recordArming||playing){message("Stop playback before changing MIDI connections.");return;}
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),"Manage Instruments",Dialog.ModalityType.APPLICATION_MODAL);
        var model=new DefaultListModel<InstrumentRow>();
        var list=new JList<>(model);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((view,row,index,selected,focus)->{
            if(row==null)return new DefaultListCellRenderer().getListCellRendererComponent(view,"",index,selected,focus);
            var c=row.connection();
            String detail=c!=null&&c.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice device?
                device.settingsDescription()+" — "+device.captureDescription():row.audio()!=null?"Saved audio translator":drumKits.get(row.id())!=null?"MIDI drum pad · custom kit":"Hardware MIDI · all incoming channels";
            String status=c!=null&&StudioMidiPorts.open(c)?"Connected":"Disconnected";
            if(row.audio()!=null||c!=null&&c.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice)detail+=" · "+(audioInstruments.recordAudio(row.id())?"Record audio":"Live MIDI");
            return new DefaultListCellRenderer().getListCellRendererComponent(view,row.name()+" — "+status+" — "+detail,index,selected,focus);
        });
        var add=new JButton("Add…");var edit=new JButton("Edit / reconnect…");var disconnect=new JButton("Disconnect");
        var captureMode=new JButton("Recording mode…");var kit=new JButton("Drum kit…");var forget=new JButton("Forget…");var routes=new JButton("Recording routes…");var latency=new JButton("Input latency…");var close=new JButton("Close");
        Runnable enable=()->{
            var row=list.getSelectedValue();edit.setEnabled(row!=null);
            disconnect.setEnabled(row!=null&&row.connection()!=null);forget.setEnabled(row!=null);
            kit.setEnabled(row!=null&&row.hardware()!=null);
            captureMode.setEnabled(row!=null&&(row.audio()!=null||row.connection()!=null&&row.connection().inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice));
        };
        Runnable sync=()->{
            var previous=list.getSelectedValue();var rows=instrumentRows();
            if(!Collections.list(model.elements()).equals(rows)){
                model.clear();rows.forEach(model::addElement);
                if(previous!=null)for(int i=0;i<model.size();i++)if(model.get(i).id().equals(previous.id())){list.setSelectedIndex(i);break;}
                if(list.getSelectedIndex()<0&&model.size()>0)list.setSelectedIndex(0);
            }
            enable.run();list.repaint();
        };
        list.addListSelectionListener(e->enable.run());
        add.addActionListener(e->{addInstrument(dialog);sync.run();});
        edit.addActionListener(e->{
            var row=list.getSelectedValue();if(row==null)return;
            if(row.audio()!=null||row.connection()!=null&&row.connection().inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice)configureAudioInstrument(dialog,row);
            else reassignHardware(dialog,row);
            sync.run();
        });
        list.addMouseListener(new MouseAdapter(){@Override public void mouseClicked(MouseEvent e){
            if(e.getClickCount()==2&&list.getSelectedIndex()>=0){var bounds=list.getCellBounds(list.getSelectedIndex(),list.getSelectedIndex());if(bounds!=null&&bounds.contains(e.getPoint()))edit.doClick();}
        }});
        captureMode.addActionListener(e->{
            var row=list.getSelectedValue();if(row==null||recording||recordArming||playing)return;
            var mode=new JComboBox<>(new String[]{"Live MIDI","Record audio"});
            mode.setSelectedIndex(audioInstruments.recordAudio(row.id())?1:0);
            var offset=new JSpinner(new SpinnerNumberModel(audioInstruments.rawLatency(row.id()),StudioAudioInstruments.RAW_LATENCY_MIN,StudioAudioInstruments.RAW_LATENCY_MAX,1));
            var panel=new JPanel(new GridLayout(0,2,8,6));
            panel.add(new JLabel("Recording mode"));panel.add(mode);
            panel.add(new JLabel("Raw audio correction (ms)"));panel.add(offset);
            panel.add(new JLabel("Positive advances audio; negative delays it."));panel.add(new JLabel("Independent of live MIDI input latency."));
            panel.add(new JLabel("Replace retains old takes until explicitly applied."));panel.add(new JLabel("Punch works with either mode."));
            if(JOptionPane.showConfirmDialog(dialog,panel,"Instrument recording mode",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{
                offset.commitEdit();audio.stop();inputSustain.clear();
                audioInstruments.rawLatency(row.id(),(Integer)offset.getValue());audioInstruments.recordAudio(row.id(),mode.getSelectedIndex()==1);sync.run();
            }catch(Exception ex){error(ex);}
        });
        kit.addActionListener(e->{var row=list.getSelectedValue();if(row==null||row.hardware()==null)return;
            if(drumKits.get(row.id())==null&&JOptionPane.showConfirmDialog(dialog,"Use this MIDI input as a drum pad? Only mapped hits will feed Basic Drum tracks.","Drum pad",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            drumKitDialog(dialog,row.id(),row.name());sync.run();});
        disconnect.addActionListener(e->{var row=list.getSelectedValue();if(row!=null)disconnectMusicalInput(dialog,row);sync.run();});
        forget.addActionListener(e->{
            var row=list.getSelectedValue();if(row==null)return;
            if(JOptionPane.showConfirmDialog(dialog,"Forget "+row.name()+"? Its existing project routes will remain unavailable unless an input with that identity is explicitly restored.","Forget instrument",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)return;
            disconnectMusicalInput(dialog,row);
            if(row.audio()!=null)audioInstruments.forget(row.id());
            if(row.hardware()!=null){midiConnections.forget(row.hardware().inputId());drumKits.forget(row.id());}
            sync.run();
        });
        routes.addActionListener(e->{musicalRoutesDialog(dialog);sync.run();});
        latency.addActionListener(e->{inputLatencyDialog(dialog,null);sync.run();});
        close.addActionListener(e->dialog.dispose());
        var buttons=new JPanel(new FlowLayout(FlowLayout.LEFT));for(var button:new JButton[]{add,edit,captureMode,kit,disconnect,forget,routes,latency,close})buttons.add(button);
        var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));
        panel.add(new JLabel("Saved and connected instruments — edit to reassign or reconnect; disconnect retains the setup."),BorderLayout.NORTH);
        var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(940,240));panel.add(scroll,BorderLayout.CENTER);panel.add(buttons,BorderLayout.SOUTH);
        dialog.setContentPane(panel);dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);dialog.pack();dialog.setLocationRelativeTo(this);
        var timer=new javax.swing.Timer(500,e->sync.run());sync.run();timer.start();
        try{dialog.setVisible(true);}finally{timer.stop();dialog.dispose();}
    }
    private void drumKitDialog(Component owner,String route,String name){
        if(recording||recordArming||playing)return;
        audio.stop();inputSustain.clear();
        var saved=drumKits.get(route);
        var draft=new LinkedHashMap<StudioDrumKits.Hit,Integer>(saved==null?StudioDrumKits.Kit.identity().mapping():saved.mapping());
        var model=new DefaultListModel<StudioDrumKits.Hit>();
        var rows=new JList<>(model);rows.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        String[] channelNames=new String[17];for(int i=0;i<16;i++)channelNames[i]="Channel "+(i+1);channelNames[16]="Any channel";
        var channel=new JComboBox<>(channelNames);channel.setSelectedIndex(9);
        var sourceNote=new JSpinner(new SpinnerNumberModel(36,0,127,1));
        var pitches=new ArrayList<Integer>();pitches.add(StudioDrumKits.IGNORE);
        for(int p=36;p<=72;p++)if(StudioDrumKits.playable(p))pitches.add(p);
        var destination=new JComboBox<>(pitches.toArray(Integer[]::new));
        java.util.function.IntFunction<String> drumName=p->p==StudioDrumKits.IGNORE?"Ignore hit":p+" — "+DrumLabels.name(DrumLabels.Kit.LOTRO,p,0);
        destination.setRenderer((view,value,index,selected,focus)->new DefaultListCellRenderer().getListCellRendererComponent(view,value==null?"":drumName.apply(value),index,selected,focus));
        rows.setCellRenderer((view,value,index,selected,focus)->new DefaultListCellRenderer().getListCellRendererComponent(view,value==null?"":channelNames[value.channel()]+" · note "+value.pitch()+"  →  "+drumName.apply(draft.get(value)),index,selected,focus));
        Runnable refresh=()->{
            var old=rows.getSelectedValue();model.clear();
            draft.keySet().stream().sorted(Comparator.comparingInt(StudioDrumKits.Hit::key)).forEach(model::addElement);
            if(old!=null)rows.setSelectedValue(old,true);rows.repaint();
        };
        rows.addListSelectionListener(e->{var hit=rows.getSelectedValue();if(hit!=null){channel.setSelectedIndex(hit.channel());sourceNote.setValue(hit.pitch());destination.setSelectedItem(draft.get(hit));}});
        var last=new JLabel("Strike a pad to learn its MIDI channel and note, or enter them manually.");
        var learn=new JCheckBox("Learn from next hit",true);
        var set=new JButton("Set mapping");var remove=new JButton("Remove row");
        set.addActionListener(e->{try{
            sourceNote.commitEdit();var hit=new StudioDrumKits.Hit(channel.getSelectedIndex(),(Integer)sourceNote.getValue());
            if(!draft.containsKey(hit)&&draft.size()>=StudioDrumKits.MAX)throw new IllegalArgumentException("Maximum "+StudioDrumKits.MAX+" mappings");
            draft.put(hit,(Integer)destination.getSelectedItem());refresh.run();rows.setSelectedValue(hit,true);
        }catch(Exception ex){error(owner,ex);}});
        remove.addActionListener(e->{var hit=rows.getSelectedValue();if(hit!=null){draft.remove(hit);refresh.run();}});
        var identity=new JButton("Identity kit");identity.addActionListener(e->{draft.clear();draft.putAll(StudioDrumKits.Kit.identity().mapping());refresh.run();});
        var empty=new JButton("Clear kit");empty.addActionListener(e->{draft.clear();refresh.run();});
        var load=new JButton("Load kit…");load.addActionListener(e->{try{
            var names=drumKits.names();if(names.isEmpty()){JOptionPane.showMessageDialog(owner,"No saved live kits.");return;}
            var key=(String)JOptionPane.showInputDialog(owner,"Choose a live kit","Load kit",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.getFirst());
            if(key!=null){draft.clear();draft.putAll(drumKits.load(key).mapping());refresh.run();}
        }catch(Exception ex){error(owner,ex);}});
        var save=new JButton("Save kit…");save.addActionListener(e->{try{
            String key=JOptionPane.showInputDialog(owner,"Kit name");if(key==null)return;
            if(drumKits.names().contains(key.strip())&&JOptionPane.showConfirmDialog(owner,"Replace existing kit?","Save kit",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            drumKits.save(key,new StudioDrumKits.Kit(draft));
        }catch(Exception ex){error(owner,ex);}});
        var delete=new JButton("Delete kit…");delete.addActionListener(e->{try{
            var names=drumKits.names();if(names.isEmpty())return;
            var key=(String)JOptionPane.showInputDialog(owner,"Choose a saved kit to delete","Delete kit",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.getFirst());
            if(key!=null&&JOptionPane.showConfirmDialog(owner,"Delete "+key+"?","Delete kit",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)drumKits.delete(key);
        }catch(Exception ex){error(owner,ex);}});
        var panel=new JPanel(new BorderLayout(8,8));
        var top=new JPanel(new GridLayout(0,2,6,4));
        top.add(new JLabel("Incoming channel"));top.add(channel);top.add(new JLabel("Incoming note (0–127)"));top.add(sourceNote);
        top.add(new JLabel("LOTRO drum sound"));top.add(destination);top.add(learn);top.add(set);
        var header=new JPanel(new BorderLayout(4,4));header.add(last,BorderLayout.NORTH);header.add(top,BorderLayout.CENTER);
        panel.add(header,BorderLayout.NORTH);var scroll=new JScrollPane(rows);scroll.setPreferredSize(new Dimension(640,250));panel.add(scroll);
        var actions=new JPanel(new FlowLayout(FlowLayout.LEFT));for(var button:new JButton[]{remove,identity,empty,load,save,delete})actions.add(button);
        var footer=new JPanel(new BorderLayout());footer.add(actions,BorderLayout.NORTH);
        footer.add(new JLabel("<html>Exact channel rules override Any channel; unmapped hits are ignored. Route the pad to armed Basic Drum tracks.<br>Hit velocity is retained. Saving a kit preset does not apply it to the device until OK.</html>"),BorderLayout.SOUTH);
        panel.add(footer,BorderLayout.SOUTH);refresh.run();
        drumLearn=new DrumLearn(route,m->{
            if(m.getCommand()!=ShortMessage.NOTE_ON||m.getData2()==0)return;
            last.setText("Last hit: channel "+(m.getChannel()+1)+", note "+m.getData1()+", velocity "+m.getData2());
            if(learn.isSelected()){
                var hit=new StudioDrumKits.Hit(m.getChannel(),m.getData1());
                rows.clearSelection();channel.setSelectedIndex(hit.channel());sourceNote.setValue(hit.pitch());
                destination.setSelectedItem(draft.getOrDefault(hit,draft.getOrDefault(new StudioDrumKits.Hit(StudioDrumKits.ANY,hit.pitch()),StudioDrumKits.IGNORE)));
            }
        });
        try{
            Object[] choices={"OK","Cancel","Use as ordinary MIDI"};
            int result=JOptionPane.showOptionDialog(owner,panel,"Drum kit — "+name,JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
            if(result==0){drumKits.set(route,new StudioDrumKits.Kit(draft));message("Drum kit applied to "+name+".");}
            else if(result==2){drumKits.forget(route);message("Ordinary MIDI input restored for "+name+".");}
        }catch(Exception ex){error(owner,ex);}
        finally{drumLearn=null;audio.stop();inputSustain.clear();}
    }
    private record MusicalSourceChoice(String id,String label){@Override public String toString(){return label;}}
    private String musicalFilterLabel(StudioMusicalRouting.Filter filter,List<MusicalSourceChoice> sources){
        String name=sources.stream().filter(s->s.id().equals(filter.source())).map(MusicalSourceChoice::label).findFirst().orElse("Unavailable input: "+filter.source());
        return name+" / "+(filter.channel()<0?"Omni":"Ch "+(filter.channel()+1));
    }
    private StudioMusicalRouting.Rule editMusicalRule(Component owner,StudioMusicalRouting.Rule original,List<MusicalSourceChoice> sources,String trackName){
        var model=new DefaultListModel<StudioMusicalRouting.Filter>();
        original.filters().forEach(model::addElement);
        var list=new JList<>(model);list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setCellRenderer((view,filter,index,selected,focus)->new DefaultListCellRenderer().getListCellRendererComponent(view,musicalFilterLabel(filter,sources),index,selected,focus));
        var input=new JComboBox<>(sources.toArray(MusicalSourceChoice[]::new));
        String[] channels=new String[17];channels[0]="Omni";for(int i=1;i<=16;i++)channels[i]=""+i;
        var channel=new JComboBox<>(channels);
        var add=new JButton("Add input / channel");var remove=new JButton("Remove selected");var reset=new JButton("Use Any / Omni");
        add.addActionListener(e->{
            var source=(MusicalSourceChoice)input.getSelectedItem();
            var filter=new StudioMusicalRouting.Filter(source.id(),channel.getSelectedIndex()-1);
            if(model.contains(filter)){list.setSelectedValue(filter,true);return;}
            if(model.size()>=StudioMusicalRouting.MAX_FILTERS){JOptionPane.showMessageDialog(owner,"Maximum "+StudioMusicalRouting.MAX_FILTERS+" filters per track.");return;}
            // Adding a specific filter to the default unrestricted row narrows
            // the selection instead of leaving an invisible Any / Omni match.
            if(model.size()==1&&model.get(0).equals(StudioMusicalRouting.Filter.ANY))model.clear();
            model.addElement(filter);list.setSelectedValue(filter,true);
        });
        remove.addActionListener(e->{int[] indices=list.getSelectedIndices();for(int i=indices.length-1;i>=0;i--)model.remove(indices[i]);});
        reset.addActionListener(e->{model.clear();model.addElement(StudioMusicalRouting.Filter.ANY);});
        var picker=new JPanel(new GridLayout(0,2,6,4));
        picker.add(new JLabel("Input source"));picker.add(input);picker.add(new JLabel("Incoming channel"));picker.add(channel);
        var buttons=new JPanel(new FlowLayout(FlowLayout.LEFT));buttons.add(add);buttons.add(remove);buttons.add(reset);
        var top=new JPanel(new BorderLayout(4,4));top.add(picker,BorderLayout.NORTH);top.add(buttons,BorderLayout.SOUTH);
        var panel=new JPanel(new BorderLayout(6,6));panel.add(top,BorderLayout.NORTH);
        var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(570,190));panel.add(scroll);
        panel.add(new JLabel("Matches any listed filter, once per event. Remove broad filters to restrict inputs."),BorderLayout.SOUTH);
        while(JOptionPane.showConfirmDialog(owner,panel,"Recording inputs — "+trackName,JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            if(model.isEmpty()){JOptionPane.showMessageDialog(owner,"Select at least one input filter, or cancel. Unarm the track to disable recording.");continue;}
            return StudioMusicalRouting.combine(Collections.list(model.elements()));
        }
        return original;
    }
    private void musicalRoutesDialog(){musicalRoutesDialog(this);}
    private void musicalRoutesDialog(Component owner){
        if(recording||recordArming||playing){message("Stop transport before changing recording routes.");return;}
        if(project.tracks.isEmpty()){message("Create a track before assigning MIDI inputs.");return;}
        var sources=new ArrayList<MusicalSourceChoice>();sources.add(new MusicalSourceChoice("","Any musical input"));
        for(var row:instrumentRows())sources.add(new MusicalSourceChoice(row.id(),row.name()+(row.connection()==null?" (disconnected)":"")));
        for(var instrument:com.digero.maestro.guitar.AudioInstrument.values())
            if(sources.stream().noneMatch(s->s.id().equals(instrument.routeId())))sources.add(new MusicalSourceChoice(instrument.routeId(),instrument.liveLabel()+" (legacy / not connected)"));
        for(var rule:StudioMusicalRouting.snapshot(project).values())for(var filter:rule.filters())
            if(sources.stream().noneMatch(x->x.id().equals(filter.source())))sources.add(new MusicalSourceChoice(filter.source(),"Unavailable input: "+filter.source()));
        var grid=new JPanel(new GridLayout(0,4,6,4));
        for(String label:new String[]{"Destination track","R arm","Input filters","Edit"})grid.add(new JLabel(label));
        record Row(StudioProject.Track track,JCheckBox armed){}
        var rows=new ArrayList<Row>();
        var selected=new LinkedHashMap<StudioProject.Track,StudioMusicalRouting.Rule>();
        for(var t:project.tracks){
            selected.put(t,t.musicalInput);
            var arm=new JCheckBox();arm.setSelected(t.armed);
            var summary=new JLabel();
            Runnable sync=()->{
                var filters=selected.get(t).filters();
                summary.setText(filters.size()==1?musicalFilterLabel(filters.getFirst(),sources):filters.size()+" input / channel filters");
                summary.setToolTipText(filters.stream().map(f->musicalFilterLabel(f,sources)).collect(java.util.stream.Collectors.joining(" | ")));
            };
            sync.run();var edit=new JButton("Edit inputs…");
            edit.addActionListener(e->{selected.put(t,editMusicalRule(owner,selected.get(t),sources,t.name));sync.run();});
            grid.add(new JLabel(t.name));grid.add(arm);grid.add(summary);grid.add(edit);rows.add(new Row(t,arm));
        }
        var panel=new JPanel(new BorderLayout(8,8));
        panel.add(new JLabel("Arm multiple tracks; Edit inputs to select one or more source/channel filters per track."),BorderLayout.NORTH);
        var scroll=new JScrollPane(grid);scroll.setPreferredSize(new Dimension(800,Math.min(420,Math.max(130,(rows.size()+1)*36))));panel.add(scroll);
        panel.add(new JLabel("Routes and R arms are saved with the project. Unconfigured tracks listen to Any / Omni."),BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(owner,panel,"MIDI recording routes",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        boolean changed=rows.stream().anyMatch(row->row.track().armed!=row.armed().isSelected()||!row.track().musicalInput.equals(selected.get(row.track())));
        if(!changed)return;
        audio.stop();inputSustain.clear();checkpoint();
        for(var row:rows){row.track().armed=row.armed().isSelected();row.track().musicalInput=selected.get(row.track());}
        markDirty();
        updateMixButtons();refreshMixControls();syncMidiFeedback();message("Musical recording routes updated — save the project to retain them.");
    }
    private static final String SOUNDFONT_DEFERRED="soundfont.setup.deferred";
    private void updateSoundfontStatus(String description){
        soundInfo.setText(audio.mode());headers.repaint();piano.repaint();message(description);
    }
    /** Only real desktop startup invokes this, not headless regressions or the package probe. */
    void initializeSoundfontPreview(){
        if(!StudioDesktop.isSoundfontFile(StudioDesktop.soundfont())){
            audio.setSoundbank(null,false);
            updateSoundfontStatus("General MIDI preview; set up LOTRO instruments from Transport.");
        }
    }
    private void offerSoundfontSetup(){
        if(!StudioDesktop.isSoundfontFile(StudioDesktop.soundfont())&&!options.prefs.getBoolean(SOUNDFONT_DEFERRED,false))setupSoundfont(true);
    }
    private void selectGeneralMidi(boolean defer){
        stopTransport();audio.setSoundbank(null,false);
        if(defer)options.prefs.putBoolean(SOUNDFONT_DEFERRED,true);
        updateSoundfontStatus("General MIDI preview selected.");
    }
    private void selectInstalledSoundfont(){
        if(!StudioDesktop.isSoundfontFile(StudioDesktop.soundfont())){setupSoundfont(false);return;}
        stopTransport();audio.useBundled();options.prefs.remove(SOUNDFONT_DEFERRED);
        updateSoundfontStatus("Installed LOTRO SoundFont selected (application or user folder).");
    }
    private void setupSoundfont(boolean startup){
        if(soundfontSetupActive)return;
        if(playing||recording||recordArming||exporting||midiFeedback.anyTouched()){
            message("Stop playback, recording or export and release faders before SoundFont setup.");return;
        }
        if(StudioDesktop.isSoundfontFile(StudioDesktop.soundfont())){
            selectInstalledSoundfont();
            if(!startup)JOptionPane.showMessageDialog(this,"A valid LOTRO SoundFont is already installed. No download needed.");
            return;
        }
        try{
            var bank=StudioSoundfontInstaller.distribution();
            soundfontSetupActive=true;
            var result=StudioSoundfontSetup.show(this,bank,StudioDesktop.userSoundfont());
            if(result==StudioSoundfontSetup.Result.INSTALLED)selectInstalledSoundfont();
            else if(result==StudioSoundfontSetup.Result.GENERAL_MIDI||startup)selectGeneralMidi(true);
        }catch(Exception e){
            if(startup)selectGeneralMidi(true);
            error(e);
        }finally{soundfontSetupActive=false;}
    }
    private void chooseSoundfont(){
        var f=chooser("SoundFont 2 (.sf2)","sf2");
        if(f.showOpenDialog(this)==JFileChooser.APPROVE_OPTION){
            if(!StudioDesktop.isSoundfontFile(f.getSelectedFile())){error(new IOException("Select a complete SF2 file, not a Git LFS pointer or partial download."));return;}
            stopTransport();audio.setSoundbank(f.getSelectedFile(),true);updateSoundfontStatus("LOTRO SoundFont selected. It will load on playback.");
        }
    }
    private Map<String,String> latencySources(){
        var sources=new LinkedHashMap<String,String>();
        for(var row:instrumentRows())sources.put(row.id(),row.name()+(row.connection()==null?" (disconnected)":""));
        for(var instrument:com.digero.maestro.guitar.AudioInstrument.values())sources.putIfAbsent(instrument.routeId(),instrument.liveLabel()+" (legacy / not connected)");
        return sources;
    }
    private void inputLatencyDialog(){inputLatencyDialog(this,null);}
    private void inputLatencyDialog(Component owner,String only){
        if(recording||recordArming||playing){message("Stop transport before changing input latency.");return;}
        record Row(String id,JCheckBox inherit,JSpinner offset){}
        var rows=new ArrayList<Row>();var grid=new JPanel(new GridLayout(0,3,8,6));
        for(String label:new String[]{"Musical input","Use global fallback","Offset (ms)"})grid.add(new JLabel(label));
        for(var entry:latencySources().entrySet()){
            if(only!=null&&!only.equals(entry.getKey()))continue;
            Integer value=inputLatency.override(entry.getKey());
            var inherit=new JCheckBox();inherit.setSelected(value==null);
            var offset=new JSpinner(new SpinnerNumberModel(value==null?options.recordingLatencyMillis:value.intValue(),StudioInputLatency.MIN,StudioInputLatency.MAX,1));
            offset.setEnabled(value!=null);inherit.addActionListener(e->offset.setEnabled(!inherit.isSelected()));
            grid.add(new JLabel(entry.getValue()));grid.add(inherit);grid.add(offset);rows.add(new Row(entry.getKey(),inherit,offset));
        }
        var panel=new JPanel(new BorderLayout(8,8));
        var help=new JPanel(new GridLayout(0,1,3,3));
        help.add(new JLabel("Positive values move recorded notes earlier; negative values move them later."));
        help.add(new JLabel("Global fallback: "+options.recordingLatencyMillis+" ms. An explicit 0 ms overrides it."));
        help.add(new JLabel("Attack-/Pitch-timed audio modes already estimate detector delay; use residual latency only."));
        panel.add(help,BorderLayout.NORTH);
        var scroll=new JScrollPane(grid);scroll.setPreferredSize(new Dimension(680,Math.min(400,Math.max(100,(rows.size()+1)*36))));panel.add(scroll);
        panel.add(new JLabel("Saved on this computer by device identity; monitoring is not delayed."),BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(owner,panel,"Musical input latency",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        try{
            for(var row:rows)if(!row.inherit().isSelected())row.offset().commitEdit();
            for(var row:rows)inputLatency.set(row.id(),row.inherit().isSelected()?null:(Integer)row.offset().getValue());
            message("Musical input latency settings saved for the next recording.");
        }catch(Exception e){error(owner,e);}
    }
    private void addAudioReference(StudioProject.Track target,StudioRawAudioTakes.Take take){addAudioReference(target,take,false);}
    private void addAudioReference(StudioProject.Track target,StudioRawAudioTakes.Take take,boolean replacement){
        String path=take.path().toAbsolutePath().normalize().toString();
        var c=new StudioAudioClip(UUID.randomUUID(),take.name()+(replacement?" (replacement take)":"")+(take.complete()?"":" (incomplete)"),path,take.rate(),take.frames(),take.from(),take.to(),take.tick(),false);
        if(c.end(project)>StudioProject.MAX_TICK)throw new IllegalArgumentException("Audio take extends beyond the project limit");
        if(replacement&&StudioAudioReplacement.hasOverlap(project,target.audioClips,c))c=c.mute(true);
        target.audioClips.add(c);
        if(!project.sourcePaths.contains(path))project.sourcePaths.add(path);
    }
    private void applyAudioReplacement(StudioProject.Track target,StudioAudioClip take){
        if(recording||recordArming||projectSave!=null)return;
        pauseTransport();
        if(!project.tracks.contains(target)||!target.audioClips.contains(take))return;
        if(JOptionPane.showConfirmDialog(this,
            "Use the selected audio clip in place of other audible audio over its current interval?\nSuperseded sections remain visible as muted alternatives. Outside portions, MIDI notes and original WAV files are preserved.",
            "Apply audio replacement",JOptionPane.OK_CANCEL_OPTION,JOptionPane.QUESTION_MESSAGE)!=JOptionPane.OK_OPTION)return;
        edit(()->{var next=StudioAudioReplacement.apply(project,target.audioClips,take);target.audioClips.clear();target.audioClips.addAll(next);timeline.selectedAudio=take.id();},"Audio replacement applied; original WAVs retained.");
    }
    private <T> T audioFileTask(String title,String detail,Callable<T> action){
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),title,Dialog.ModalityType.APPLICATION_MODAL);
        var progress=new JProgressBar();progress.setIndeterminate(true);
        var worker=new SwingWorker<T,Void>(){
            protected T doInBackground()throws Exception{return action.call();}
            protected void done(){dialog.dispose();}
        };
        var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        panel.add(new JLabel(detail),BorderLayout.NORTH);panel.add(progress,BorderLayout.CENTER);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.setContentPane(panel);dialog.pack();dialog.setLocationRelativeTo(this);worker.execute();dialog.setVisible(true);
        try{return worker.get();}catch(Exception ex){error(cause(ex));return null;}
    }
    private void collectProjectAudio(){
        if(recording||recordArming||projectSave!=null){message("Finish recording or saving before collecting audio.");return;}
        pauseTransport();
        if(StudioAudioSources.list(project).isEmpty()){message("This project has no audio clip references.");return;}
        var chooser=new JFileChooser(projectFile==null?null:projectFile.toFile().getParentFile());chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose parent folder for portable project copy");
        if(chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        try{
            byte[] snapshot=StudioIO.bytes(project);String name=project.title;Path parent=chooser.getSelectedFile().toPath();
            var result=audioFileTask("Collect project audio","Copying and verifying all referenced recordings; originals are retained…",()->StudioPortableAudio.collect(snapshot,parent,name));
            if(result!=null){message("Portable project saved: "+result);JOptionPane.showMessageDialog(this,"Portable copy created:\n"+result+"\nMove the entire containing folder, including ComposerAudio. The open project was not changed.","Project audio collected",JOptionPane.INFORMATION_MESSAGE);}
        }catch(Exception ex){error(ex);}
    }
    private void recordingLibrary(){
        if(recording||recordArming||projectSave!=null){message("Finish recording or saving before managing recordings.");return;}
        pauseTransport();Path preferred=null;
        for(;;)try{
            var refs=new HashSet<String>();for(var source:StudioAudioSources.list(project))refs.add(source.path());
            var entries=rawAudioTakes.inventory(refs);
            if(entries.isEmpty()){message("No retained recordings found.");return;}
            var list=new JList<>(entries.toArray(StudioRawAudioTakes.CatalogEntry[]::new));list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            var detail=new JTextArea(6,68);detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);
            list.addListSelectionListener(e->{
                var entry=list.getSelectedValue();detail.setText(entry==null?"":entry.path()+"\nProject: "+entry.project()+"\nTracks: "+entry.tracks()+"\nState: "+entry.state()+" • "+String.format(Locale.ROOT,"%.2f MiB",entry.bytes()/1048576.0)+"\n"+(entry.referenced()?"Referenced in the open project.":"Not referenced in the open project; other projects or backups may still use it."));
                detail.setCaretPosition(0);
            });
            int index=0;for(int i=0;i<entries.size();i++)if(entries.get(i).path().equals(preferred)){index=i;break;}
            list.setSelectedIndex(index);list.ensureIndexIsVisible(index);
            var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(760,Math.min(340,Math.max(100,entries.size()*24))));
            var panel=new JPanel(new BorderLayout(6,6));panel.add(new JLabel("Retained recordings — archiving hides takes from ordinary selectors, never deletes or moves audio."),BorderLayout.NORTH);
            panel.add(scroll);panel.add(new JScrollPane(detail),BorderLayout.SOUTH);
            Object[] actions={"Add at cursor…","Recover copy…","Archive / restore","Refresh","Close"};
            int choice=JOptionPane.showOptionDialog(this,panel,"Recording Library",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,actions,actions[4]);
            var entry=list.getSelectedValue();if(entry!=null)preferred=entry.path();
            if(choice<0||choice==4)return;if(choice==3||entry==null)continue;
            if(choice==2){
                if(JOptionPane.showConfirmDialog(this,entry.archived()?"Restore this recording to normal take selectors?":"Archive this recording? Existing project references continue to work. No file is moved or deleted.","Recording archive",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)continue;
                rawAudioTakes.archive(entry.path(),!entry.archived());continue;
            }
            var target=track;if(target==null||target.drums){message("Select a melodic track before adding or recovering a recording.");return;}
            long at=playhead;var original=project;
            StudioRawAudioTakes.Take take;
            if(choice==0){
                take=rawAudioTakes.catalogTake(entry.path(),at);
                if(JOptionPane.showConfirmDialog(this,"Add the retained sample range to "+target.name+" at the current cursor?"+(take.complete()?"":"\nThis is an incomplete take."),"Add recording",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)continue;
            }else{
                if(JOptionPane.showConfirmDialog(this,"Close any other Composer instances before recovering. This creates a repaired copy of complete PCM frames, never changes the original, and places it at the cursor. Original synchronization cannot be recovered automatically. Continue?","Recover interrupted recording",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)continue;
                String projectName=project.title;String trackName=target.name;UUID id=target.id;
                take=audioFileTask("Recover recording","Recovering complete source samples into a separate WAV…",()->rawAudioTakes.recover(entry.path(),id,at,projectName,trackName));
            }
            if(take!=null&&project==original&&project.tracks.contains(target)&&!recording&&!recordArming&&projectSave==null){
                edit(()->{addAudioReference(target,take);target.audioCollapsed=false;},"Recording added at cursor; align recovered audio manually if needed.");
                preferred=take.path();
            }
        }catch(Exception ex){error(ex);return;}
    }
    private void manageAudioSources(String preferred){
        if(recording||recordArming||projectSave!=null){message("Finish recording or saving before managing audio sources.");return;}
        pauseTransport();
        for(;;){
            var sources=StudioAudioSources.list(project);
            if(sources.isEmpty()){message("This project has no audio clip references.");return;}
            var statuses=new LinkedHashMap<StudioAudioSources.Source,String>();
            for(var source:sources)statuses.put(source,StudioAudioSources.status(source));
            var list=new JList<>(sources.toArray(StudioAudioSources.Source[]::new));list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.setCellRenderer(new DefaultListCellRenderer(){
                @Override public Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus){
                    super.getListCellRendererComponent(owner,value,index,selected,focus);
                    if(value instanceof StudioAudioSources.Source source)setText(statuses.get(source)+" — "+source);
                    return this;
                }
            });
            var details=new JTextArea(6,65);details.setEditable(false);details.setLineWrap(true);details.setWrapStyleWord(true);
            list.addListSelectionListener(e->{
                var source=list.getSelectedValue();
                details.setText(source==null?"":statuses.get(source)+"\n"+source.path()+"\nMono • "+source.rate()+" Hz • "+source.frames()+" frames • "+String.format(Locale.ROOT,"%.3f s",source.frames()/(double)source.rate())+"\n"+source.clips()+" clip reference(s) on: "+String.join(", ",source.tracks()));
                details.setCaretPosition(0);
            });
            int index=0;
            if(preferred==null)for(int i=0;i<sources.size();i++){if(!statuses.get(sources.get(i)).startsWith("Present")){index=i;break;}}
            else for(int i=0;i<sources.size();i++)if(sources.get(i).path().equals(preferred)){index=i;break;}
            list.setSelectedIndex(index);list.ensureIndexIsVisible(index);
            var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(690,Math.min(300,Math.max(90,sources.size()*25))));
            var panel=new JPanel(new BorderLayout(6,6));panel.add(new JLabel("Project audio sources — original recordings are never changed."),BorderLayout.NORTH);panel.add(scroll);panel.add(new JScrollPane(details),BorderLayout.SOUTH);
            Object[] actions={"Relink selected…","Refresh","Close"};
            int choice=JOptionPane.showOptionDialog(this,panel,"Manage Audio Sources",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,actions,actions[2]);
            var source=list.getSelectedValue();if(source!=null)preferred=source.path();
            timeline.invalidateWaves();
            if(choice<0||choice==2)return;
            if(choice==1||source==null)continue;
            var chooser=new JFileChooser();chooser.setDialogTitle("Locate original recording");
            Path old=Path.of(source.path());if(old.getParent()!=null&&Files.isDirectory(old.getParent()))chooser.setCurrentDirectory(old.getParent().toFile());
            if(chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)continue;
            Path candidate=chooser.getSelectedFile().toPath();
            var original=project;var verified=verifyAudioSource(source,candidate);
            if(verified==null||project!=original)continue;
            if(JOptionPane.showConfirmDialog(this,"The file has the expected sample rate and full length. This does not prove it contains the same performance.\nRelink all "+source.clips()+" clip reference(s) to:\n"+verified.path()+"?\nTrim, position and mute state are preserved.","Confirm audio source",JOptionPane.OK_CANCEL_OPTION,JOptionPane.QUESTION_MESSAGE)!=JOptionPane.OK_OPTION)continue;
            if(recording||recordArming||projectSave!=null||project!=original)return;
            edit(()->{
                try{StudioAudioSources.relink(project,verified);}
                catch(IOException ex){throw new java.io.UncheckedIOException(ex);}
                if(audioClipboard!=null&&audioClipboard.source().equals(source.path()))audioClipboard=null;
                timeline.invalidateWaves();
            },"Audio source relinked; all clip edits retained.");
            preferred=verified.path().toString();
        }
    }
    private StudioAudioSources.Verified verifyAudioSource(StudioAudioSources.Source source,Path candidate){
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),"Verify audio source",Dialog.ModalityType.APPLICATION_MODAL);
        var progress=new JProgressBar();progress.setIndeterminate(true);
        var cancel=new JButton("Cancel");
        var worker=new SwingWorker<StudioAudioSources.Verified,Void>(){
            protected StudioAudioSources.Verified doInBackground()throws Exception{return StudioAudioSources.verify(source,candidate);}
            protected void done(){dialog.dispose();}
        };
        cancel.addActionListener(e->{worker.cancel(true);dialog.dispose();});
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){worker.cancel(true);dialog.dispose();}});
        var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        panel.add(new JLabel("Checking format and reading original samples…"),BorderLayout.NORTH);panel.add(progress);panel.add(cancel,BorderLayout.SOUTH);
        dialog.setContentPane(panel);dialog.pack();dialog.setLocationRelativeTo(this);worker.execute();dialog.setVisible(true);
        try{return worker.get();}catch(CancellationException ex){return null;}catch(Exception ex){error(ex.getCause()==null?ex:ex.getCause());return null;}
    }
    private void addRecordedAudio(StudioProject.Track target){
        if(recording||recordArming||target.drums)return;pauseTransport();
        try{
            var takes=rawAudioTakes.forTrack(target.id);
            if(takes.isEmpty()){message("No finalized recordings for "+target.name);return;}
            Object chosen=JOptionPane.showInputDialog(this,"Select an original recording. This creates a new audio reference, not a copy of the WAV.","Add recorded audio",JOptionPane.PLAIN_MESSAGE,null,takes.toArray(),takes.getLast());
            if(chosen instanceof StudioRawAudioTakes.Take take)edit(()->addAudioReference(target,take),"Audio take added to timeline.");
        }catch(IOException ex){error(ex);}
    }
    private void replaceAudioClip(StudioProject.Track t,StudioAudioClip old,StudioAudioClip next){
        int index=t.audioClips.indexOf(old);if(index<0)throw new IllegalArgumentException("Audio clip no longer exists");
        if(next.end(project)>StudioProject.MAX_TICK)throw new IllegalArgumentException("Audio extends beyond the project limit");
        t.audioClips.set(index,next);
    }
    private StudioAudioClip selectedAudioClip(){
        if(track==null||clip!=null||timeline.selectedAudio==null)return null;
        return track.audioClips.stream().filter(c->c.id().equals(timeline.selectedAudio)).findFirst().orElse(null);
    }
    private void copyAudioClip(StudioAudioClip c){
        audioClipboard=c;clipClipboard=null;clipGroupClipboard=List.of();message("Audio clip copied (original WAV retained).");
    }
    private void cutAudioClip(StudioProject.Track t,StudioAudioClip c){
        if(recording||recordArming)return;copyAudioClip(c);removeAudioClip(t,c);message("Audio clip cut; paste at the cursor to restore the reference.");
    }
    private void pasteAudioClip(StudioProject.Track t,long at){
        if(t==null||t.drums||audioClipboard==null||recording||recordArming)return;
        var c=audioClipboard;
        try{
            var pasted=new StudioAudioClip(UUID.randomUUID(),c.name(),c.source(),c.rate(),c.frames(),c.from(),c.to(),at,c.muted());
            if(pasted.end(project)>StudioProject.MAX_TICK)throw new IllegalArgumentException("Pasted audio exceeds timeline limit");
            edit(()->{t.audioClips.add(pasted);if(!project.sourcePaths.contains(pasted.source()))project.sourcePaths.add(pasted.source());t.audioCollapsed=false;select(t,null);timeline.selectedAudio=pasted.id();},"Audio reference pasted at cursor.");
        }catch(IllegalArgumentException ex){message(ex.getMessage());}
    }
    private void splitAudioClip(StudioProject.Track t,StudioAudioClip c){
        if(recording||recordArming)return;
        try{
            var halves=c.split(project,playhead);
            edit(()->{int i=t.audioClips.indexOf(c);if(i<0)throw new IllegalArgumentException("Audio clip no longer exists");t.audioClips.set(i,halves.getFirst());t.audioClips.add(i+1,halves.getLast());timeline.selectedAudio=halves.getLast().id();},"Audio clip split; original recording retained.");
        }catch(IllegalArgumentException ex){message(ex.getMessage());}
    }
    private void removeAudioClip(StudioProject.Track t,StudioAudioClip c){
        if(recording||recordArming)return;
        edit(()->{t.audioClips.remove(c);timeline.selectedAudio=null;},"Audio reference removed; original WAV retained.");
    }
    private void audioClipBounds(StudioProject.Track t,StudioAudioClip c){
        pauseTransport();
        var position=new JTextField(String.format(Locale.ROOT,"%.6f",project.secondsAt(c.start())*1000),16);
        var from=new JTextField(String.format(Locale.ROOT,"%.6f",c.from()*1000.0/c.rate()),16);
        var to=new JTextField(String.format(Locale.ROOT,"%.6f",c.to()*1000.0/c.rate()),16);
        var panel=new JPanel(new GridLayout(0,2,8,6));
        panel.add(new JLabel("Arrangement start (ms, may be negative)"));panel.add(position);panel.add(new JLabel("Source start (ms)"));panel.add(from);panel.add(new JLabel("Source end (ms)"));panel.add(to);
        panel.add(new JLabel("Negative start hides audio before time zero."));panel.add(new JLabel(String.format(Locale.ROOT,"Source length: %.6f ms",c.frames()*1000.0/c.rate())));
        if(JOptionPane.showConfirmDialog(this,panel,"Align / trim audio clip",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{
            double pos=Double.parseDouble(position.getText().strip()),first=Double.parseDouble(from.getText().strip()),last=Double.parseDouble(to.getText().strip());
            if(!Double.isFinite(pos)||!Double.isFinite(first)||!Double.isFinite(last))throw new IllegalArgumentException("Enter finite millisecond values.");
            long a=Math.round(first*c.rate()/1000),b=Math.round(last*c.rate()/1000);
            if(a<0||b>c.frames()||a>=b)throw new IllegalArgumentException("Source trim must be within the recording, with end after start.");
            var next=c.trim(a,b,c.start()).align(project,pos/1000);edit(()->replaceAudioClip(t,c,next),"Audio clip aligned / trimmed.");
        }catch(Exception ex){error(ex);}
    }
    private void translateAudioClip(StudioProject.Track target,StudioAudioClip c){
        if(recording||recordArming||projectSave!=null||target.drums)return;pauseTransport();
        var original=project;
        if(target.clips.stream().anyMatch(k->k.name.equals("Translated — "+c.path().getFileName()))&&JOptionPane.showConfirmDialog(this,"A translation from this source exists on the track. Insert another MIDI clip?","Retranslate audio",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        var take=StudioOfflineTranslation.choose(this,target.name+" — "+barBeat(c.start()),c.path(),c.from(),c.to());
        if(take==null||project!=original||!project.tracks.contains(target)||!target.audioClips.contains(c)||recording||recordArming||projectSave!=null)return;
        edit(()->{var created=StudioOfflineTranslation.insert(project,target,c.start(),take);select(target,created);},"Translated trimmed audio — mute the source clip if needed.");
    }
    private void translateAudio(){
        if(recording||recordArming||projectSave!=null){message("Finish recording or saving before translating audio.");return;}
        if(track==null||track.drums){message("Select a melodic destination track first.");return;}
        pauseTransport();
        var target=track;var original=project;long anchor=playhead;Path initial=null;long from=0,to=Long.MAX_VALUE;
        if(!target.audioClips.isEmpty()){
            var choices=new ArrayList<Object>();choices.add("Browse audio / original recordings…");choices.addAll(target.audioClips);
            Object choice=JOptionPane.showInputDialog(this,"Choose an edited audio clip, or browse other audio.","Translate audio",JOptionPane.PLAIN_MESSAGE,null,choices.toArray(),choices.getLast());
            if(choice==null)return;if(choice instanceof StudioAudioClip c){translateAudioClip(target,c);return;}
        }
        try{
            var available=rawAudioTakes.forTrack(target.id);
            if(!available.isEmpty()){
                var choices=new ArrayList<Object>();choices.add("Browse audio file…");choices.addAll(available);
                Object chosen=JOptionPane.showInputDialog(this,"Choose a recorded take for "+target.name+" or browse a file.","Translate audio",JOptionPane.PLAIN_MESSAGE,null,choices.toArray(),choices.getLast());
                if(chosen==null)return;
                if(chosen instanceof StudioRawAudioTakes.Take captured){
                    if(!captured.complete()&&JOptionPane.showConfirmDialog(this,"This take is incomplete: "+captured.failure()+"\nTranslate the retained audio?","Incomplete audio",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)return;
                    initial=captured.path();anchor=captured.tick();from=captured.from();to=captured.to();
                    if(project.sourcePaths.contains(initial.toAbsolutePath().normalize().toString())&&JOptionPane.showConfirmDialog(this,"This audio source was already used in this project. Insert another MIDI clip?","Retranslate audio",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
                }
            }
        }catch(IOException ex){error(ex);return;}
        final long start=anchor;
        var take=StudioOfflineTranslation.choose(this,target.name+" — "+barBeat(start),initial,from,to);
        if(take==null)return;
        if(project!=original||!project.tracks.contains(target)||recording||recordArming||projectSave!=null){message("Project or transport changed; translation was not inserted.");return;}
        edit(()->{var created=StudioOfflineTranslation.insert(project,target,start,take);select(target,created);},"Translated "+take.result().notes().size()+" audio notes.");
    }
    private void recordingSettings(){
        if(recording||recordArming)return;
        var mode=new JComboBox<>(StudioRecording.Mode.values());mode.setSelectedItem(options.recordingMode);
        var latency=new JSpinner(new SpinnerNumberModel(options.recordingLatencyMillis,-250,500,1));
        var count=new JSpinner(new SpinnerNumberModel(options.recordingCountIn,0,2,1));
        var punch=new JCheckBox("Punch in/out at selected time range",punchEnabled);
        JPanel panel=new JPanel(new GridLayout(0,2,8,6));panel.add(new JLabel("Recording mode"));panel.add(mode);panel.add(new JLabel("Global input latency fallback (ms)"));panel.add(latency);panel.add(new JLabel("Recording count-in (bars)"));panel.add(count);panel.add(punch);panel.add(new JLabel("Shift+drag arrangement ruler to select range"));var controllers=new JCheckBox("Record keyboard controllers in automation modes",options.recordControllers);panel.add(controllers);panel.add(new JLabel("CC, pitch bend, pressure on selected A-armed track; Read records notes only"));
        if(JOptionPane.showConfirmDialog(this,panel,"Recording settings",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{latency.commitEdit();count.commitEdit();options.recordingMode=(StudioRecording.Mode)mode.getSelectedItem();options.recordingLatencyMillis=(Integer)latency.getValue();options.recordingCountIn=(Integer)count.getValue();punchEnabled=punch.isSelected();options.recordControllers=controllers.isSelected();options.save();}catch(Exception e){error(e);}
    }
    private void startRecording(){
        if(automationWriteMode!=StudioAutomationWrite.Mode.READ){
            if(playing){stopTransport();return;}
            if(!automationRouting.any(project,automationWriteMode)){message("Arm A on a track or Master before recording automation.");return;}
            playTransport();return;
        }
        cancelCountIn();
        if(playing)pauseTransport();
        if(!audio.hasInput()){musicalInputsDialog();if(!audio.hasInput())return;}
        var armed=project.tracks.stream().filter(x->x.armed).toList();
        if(armed.isEmpty()){message("Arm one or more tracks in the mixer or MIDI Recording Routes first.");return;}
        if(punchEnabled&&timeRange==null){message("Select a punch range with Shift+drag on the arrangement ruler.");return;}
        if(playhead>=StudioProject.MAX_TICK){message("Move the playhead earlier before recording.");return;}
        var range=StudioRecording.captureRange(playhead,punchEnabled?timeRange:null);
        if(punchEnabled&&playhead>=range.start())playhead=range.start();
        recordArming=true;record.setText("● Count-in");
        startCountIn(options.recordingCountIn,()->beginRecording(armed,range));
    }
    private void beginRecording(List<StudioProject.Track> armed,StudioRecording.Range range){
        recordArming=false;inputSustain.clear();
        try{
            var pads=new HashSet<String>();
            for(var row:instrumentRows())if(drumKits.get(row.id())!=null)pads.add(row.id());
            if(!pads.isEmpty()&&options.recordingMode==StudioRecording.Mode.REPLACE){
                var sources=audio.midiPorts.musicalInputs().stream().filter(StudioMidiPorts::open).map(StudioMusicalRouting::source).toList();
                if(armed.stream().anyMatch(t->sources.stream().noneMatch(s->StudioRecordingPass.eligible(t,s,pads)
                    &&t.musicalInput.filters().stream().anyMatch(filter->filter.source().isEmpty()||filter.source().equals(s.routeId()))))){
                    record.setText("● Record");message("Replace cancelled: an armed track has no eligible connected input. Route drum pads to Basic Drum tracks.");return;
                }
            }
            var connected=audio.midiPorts.musicalInputs().stream().filter(StudioMidiPorts::open).toList();
            var rawPlans=StudioRawAudioTakes.plan(connected,armed,audioInstruments);
            boolean anyRaw=audioInstruments.entries().stream().anyMatch(e->audioInstruments.recordAudio(e.id()))||connected.stream().anyMatch(c->c.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice&&audioInstruments.recordAudio(StudioMusicalRouting.routeId(c.input())));
            if(anyRaw){
                if(armed.stream().anyMatch(t->rawPlans.stream().noneMatch(p->p.targets().contains(t.id))&&connected.stream().noneMatch(c->{
                    var source=StudioMusicalRouting.source(c);
                    if(c.inputDevice() instanceof com.digero.maestro.guitar.GuitarMidiDevice d)
                        return !audioInstruments.recordAudio(source.routeId())&&StudioRecordingPass.eligible(t,source,pads)&&t.musicalInput.matches(source,d.midiChannel());
                    return StudioRecordingPass.eligible(t,source,pads)&&t.musicalInput.filters().stream().anyMatch(filter->filter.source().isEmpty()||filter.source().equals(source.routeId()));
                }))){
                    record.setText("● Record");message("Recording cancelled: an armed track has no eligible MIDI or audio input.");return;
                }
                if(options.recordingMode==StudioRecording.Mode.REPLACE){
                    var seen=new HashSet<UUID>();
                    if(rawPlans.stream().flatMap(p->p.targets().stream()).anyMatch(id->!seen.add(id))){
                        record.setText("● Record");message("Replace requires at most one raw audio source per destination. Use Overdub for multiple sources on the same track.");return;
                    }
                }
            }
            checkpoint();
            rawMeterTracks=rawPlans.stream().flatMap(p->p.targets().stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());
            boolean replaceAudio=options.recordingMode==StudioRecording.Mode.REPLACE;
            rawReplaceTracks=replaceAudio?rawMeterTracks:Set.of();
            recordingPass=new StudioRecordingPass(project,armed,range,punchEnabled,options.recordingMode,options.recordingLatencyMillis,StudioMusicalRouting.snapshot(project),inputLatency.snapshot(latencySources().keySet()),pads,rawMeterTracks);
            recordingSession=recordingPass.takes.getFirst();
            track=recordingSession.track;clip=recordingSession.take;selectedNotes.clear();piano.fitPitch();recording=true;refreshAll();
            var capturedProject=project;long capturedGeneration=documentGeneration;
            rawAudioTakes.start(rawPlans,new StudioTempoMap(project),range,detail->SwingUtilities.invokeLater(()->message(detail)),(plan,take)->SwingUtilities.invokeLater(()->{
                if(project!=capturedProject||documentGeneration!=capturedGeneration)return;
                var targets=project.tracks.stream().filter(t->plan.targets().contains(t.id)).toList();if(targets.isEmpty())return;
                try{if(!recording)checkpoint();for(var target:targets)addAudioReference(target,take,replaceAudio);markDirty();if(!recording)refreshAll();else{timeline.revalidate();headers.revalidate();timeline.repaint();headers.repaint();}}catch(Exception ex){error(ex);}
            }),project.title,id->project.tracks.stream().filter(t->t.id.equals(id)).map(t->t.name).findFirst().orElse("Track"));
            playTransport();
            if(!playing){rawAudioTakes.abort("Transport did not start");rawReplaceTracks=Set.of();recordingPass.abort();recordingPass=null;recordingSession=null;recording=false;rawMeterTracks=Set.of();record.setText("● Record");selectFirst();refreshAll();return;}
            rawAudioTakes.transportStarted(audio.startClock());
            record.setText("● Recording");message("Recording to "+armed.size()+" armed track(s) • "+(rawPlans.isEmpty()?"":rawPlans.size()+" audio source(s) • ")+options.recordingMode+" • stop to finish the takes.");
        }catch(Exception e){
            rawAudioTakes.abort("Recording start failed: "+e);rawMeterTracks=Set.of();rawReplaceTracks=Set.of();
            if(playing){audio.stop();playing=false;play.setText("Play");}
            if(recordingPass!=null)recordingPass.abort();
            recordingPass=null;recordingSession=null;recording=false;record.setText("● Record");selectFirst();refreshAll();error(e);
        }
    }
    private List<StudioRecording> activeTakes(){
        var session=recordingSession;if(session==null)return List.of();
        return recordingPass!=null&&recordingPass.takes.getFirst()==session?recordingPass.takes:List.of(session);
    }
    private StudioProject recordingPlaybackProject()throws Exception{
        var session=recordingSession;if(!recording||session==null)return project;
        if(rawReplaceTracks.isEmpty()&&activeTakes().stream().noneMatch(t->t.mode==StudioRecording.Mode.REPLACE))return project;
        var snapshot=StudioIO.decode(StudioIO.bytes(project));
        for(var take:activeTakes()){
            var t=snapshot.tracks.get(project.tracks.indexOf(take.track));
            if(take.mode==StudioRecording.Mode.REPLACE)
                for(var c:t.clips)if(!c.id.equals(take.take.id))StudioRecording.erase(c,take.range.start(),take.range.end());
            if(rawReplaceTracks.contains(t.id)){
                var kept=new ArrayList<StudioAudioClip>();
                for(var c:t.audioClips)kept.addAll(StudioAudioReplacement.outside(snapshot,c,take.range.start(),take.range.end()));
                t.audioClips.clear();t.audioClips.addAll(kept);
            }
        }
        return snapshot;
    }
    record MusicalFailure(String id,long generation,String reason){}
    record PendingMidi(StudioMidiPorts.Event event,long tick,StudioRecording session,long receivedAt,MusicalFailure failure){
        PendingMidi(StudioMidiPorts.Event event,long tick,StudioRecording session,long receivedAt){this(event,tick,session,receivedAt,null);}
    }
    private final StudioMidiInbox<PendingMidi> midiInbox=new StudioMidiInbox<>();
    private void enqueueMidi(StudioMidiPorts.Event event){
        long receivedAt=System.nanoTime(),at=playing?audio.tick():playhead;var session=recordingSession;
        // A stopped finite sequencer reports a frozen end tick. Do not record
        // further attacks into the last latency-compensated tick of a take.
        if(session!=null&&playing&&!audio.running())session=null;
        if(midiInbox.offer(new PendingMidi(event,at,session,receivedAt)))SwingUtilities.invokeLater(this::drainMidiInbox);
    }
    private void enqueueMusicalFailure(String id,long generation,String reason){
        long at=playing?audio.tick():playhead;
        if(midiInbox.offer(new PendingMidi(null,at,recordingSession,System.nanoTime(),new MusicalFailure(id,generation,reason))))
            SwingUtilities.invokeLater(this::drainMidiInbox);
    }
    private void handleMusicalFailure(PendingMidi pending){
        var failure=pending.failure();var connection=audio.midiPorts.get(failure.id());
        if(connection==null||!connection.keyboard()||failure.generation()>=0&&failure.generation()!=connection.generation())return;
        var source=StudioMusicalRouting.source(connection);
        // A marker from an earlier take must never use that take's tick for a
        // later pass. All normal MIDI ahead of this marker was already drained.
        long at=pending.session()==recordingSession?pending.tick():(playing?audio.tick():playhead);
        String detail=failure.reason();
        try{audio.midiPorts.disconnect(connection.input().id());}
        catch(RuntimeException ex){detail+="; close: "+ex;}
        for(var release:inputSustain.releaseSource(source)){
            var destination=project.tracks.stream().filter(t->t.id.equals(release.track())).findFirst().orElse(null);
            if(destination!=null)try{audio.monitor(project,destination,release.pitch(),0,false);}
            catch(Exception ex){detail+="; monitor release unavailable";}
        }
        if(recording&&recordingSession!=null){
            int released=recordingPass==null?recordingSession.releaseSource(source,at):recordingPass.releaseSource(source,at);
            if(released>0){markDirty();piano.repaint();timeline.repaint();}
        }
        // Preserve saved connections, filters and calibration for a later
        // manual reconnect. Never silently restart a failed capture.
        updateMidiStatus();
        var survivors=audio.midiPorts.musicalInputs().stream().filter(StudioMidiPorts::open).map(StudioMusicalRouting::source).toList();
        boolean stop=recording&&(recordingPass==null?survivors.isEmpty():!recordingPass.canContinueAfterFailure(source,survivors))
            ||recordArming&&survivors.isEmpty();
        String label=connection.input().name()+" stopped: "+detail;
        if(stop){stopTransport();message(label+" — take stopped to protect recording.");}
        else message(label+(recording?" — other routed inputs continue recording.":" — other connections retained."));
    }
    private void drainMidiInbox(){
        try{
            var batch=midiInbox.take();
            if(batch.overflow()){
                // The dropped batch may include note-offs, touch-ups or pedal
                // releases. Do not continue a potentially incomplete take.
                if(playing||recording||recordArming||countInTimer!=null)stopTransport();else{cancelAuditionTimer();audio.stop();inputSustain.clear();}
                resetMidiGesture();pendingTouchReleases.clear();midiFaderAddresses.clear();midiAbsolutePositions.clear();midiPickup.clear();
                for(var port:audio.midiPorts.connections()){midiLearn.clearState(port.input().id());midiFeedback.clear(port.input().id());midiDisplay.clear(port.input().id());}
                for(var binding:midiBindings().values())if(binding.target().continuous()&&binding.mode().absolute()&&!binding.feedback())midiPickup.add(binding.source());
                message("MIDI input overrun — transport stopped and held input reset. Check the surface connection and CPU load.");
                return;
            }
            for(var pending:batch.events()){
                if(pending.failure()!=null){handleMusicalFailure(pending);continue;}
                var event=pending.event();if(!audio.midiPorts.active(event))continue;
                midiMonitor.accept(event.port().name(),event.keyboard(),event.message());
                if(soundfontSetupActive)continue;
                if(event.keyboard()){memoryActivity();inputNote(StudioMusicalRouting.source(event),event.message(),pending.tick(),pending.session(),event.estimatedAgeNanos());}
                else if(midiCapture!=null){if(midiCapture.port.id().equals(event.port().id()))midiCapture.accept(event.message());}
                else surfaceInput(event.port().id(),event.port().name(),event.message(),pending.tick(),pending.session(),pending.receivedAt());
            }
        }finally{if(midiInbox.more())SwingUtilities.invokeLater(this::drainMidiInbox);}
    }
    private void updateMidiStatus(){
        var musical=audio.midiPorts.musicalInputs();long surfaces=audio.midiPorts.connections().stream().filter(c->!c.keyboard()).count();
        refreshSurfaceLayerIndicator();
        inputInfo.setText("MIDI: "+(musical.isEmpty()?"no musical input":musical.size()==1?musical.getFirst().input().name():musical.size()+" musical inputs")+(surfaces==0?"":" · "+surfaces+" surface"+(surfaces==1?"":"s"))+(automationLayers.isEmpty()?"":" · Auto "+automationLayers.size()));
        inputInfo.setToolTipText(audio.midiPorts.connections().stream().map(c->c.input().name()+(!c.keyboard()?(automationLayers.contains(c.input().id())?" · Automation: "+StudioAutomation.label(selectedSurfaceLane()):" · Mixer"):"")+(midiProfiles.enabled(c.input().id())?" · tracks "+midiProfiles.firstTrack(c.input().id())+"–"+(midiProfiles.firstTrack(c.input().id())+7):"")).collect(java.util.stream.Collectors.joining(" | ")));
    }
    private void disconnectMidi(){
        stopTransport();for(var c:audio.midiPorts.connections()){clearMidiInputState(c.input().id());midiFeedback.clear(c.input().id());midiDisplay.clear(c.input().id());}
        audio.disconnect();for(var saved:midiConnections.entries())if(saved.keyboard())midiConnections.suspend(saved.inputId());else midiConnections.forget(saved.inputId());midiCapture=null;updateMidiStatus();
    }
    private void surfaceDialog(){
        if(recording||recordArming||playing){message("Stop playback before changing MIDI connections.");return;}
        while(true){
            var inputs=StudioMidiPorts.ports(true).stream().filter(p->{var c=audio.midiPorts.get(p.id());var saved=midiConnections.get(p.id());return (c==null||!c.keyboard())&&(saved==null||!saved.keyboard());}).toList();
            var in=new JComboBox<>(inputs.toArray(StudioMidiPorts.Port[]::new));
            var outputs=new ArrayList<Object>();outputs.add("None (input only)");outputs.addAll(StudioMidiPorts.ports(false));
            var out=new JComboBox<>(outputs.toArray());var connected=new JTextArea(5,48);connected.setEditable(false);
            connected.setText(audio.midiPorts.connections().stream().map(c->(c.keyboard()?"Keyboard: ":"Surface: ")+c.input().name()+(c.output()==null?"":" → "+c.output().name())).collect(java.util.stream.Collectors.joining("\n")));
            Runnable sync=()->{var p=(StudioMidiPorts.Port)in.getSelectedItem();var c=p==null?null:audio.midiPorts.get(p.id());out.setSelectedIndex(0);if(c!=null&&c.output()!=null)for(int i=1;i<out.getItemCount();i++)if(((StudioMidiPorts.Port)out.getItemAt(i)).id().equals(c.output().id()))out.setSelectedIndex(i);};
            in.addActionListener(e->sync.run());sync.run();
            var panel=new JPanel(new BorderLayout(8,8));var form=new JPanel(new GridLayout(0,1,4,4));
            form.add(new JLabel("Control surface input (not the musical keyboard)"));form.add(in);
            form.add(new JLabel("Optional feedback output: explicitly select the SAME physical surface"));form.add(out);
            form.add(new JLabel("Choose None for input only. Connections are remembered; configure presets in MIDI surface profiles."));panel.add(form,BorderLayout.NORTH);panel.add(new JScrollPane(connected));
            Object[] buttons={"Connect / update","Disconnect selected","Manage saved surfaces…","Close"};
            int answer=JOptionPane.showOptionDialog(this,panel,"MIDI control surfaces",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,buttons,buttons[0]);
            if(answer==2){savedSurfacesDialog();continue;}
            if(answer!=0&&answer!=1)return;var port=(StudioMidiPorts.Port)in.getSelectedItem();if(port==null)continue;
            if(!surfaceManagementReady(port.id()))continue;
            try{
                if(answer==1){audio.midiPorts.disconnect(port.id());midiConnections.forget(port.id());}
                else{var output=out.getSelectedItem() instanceof StudioMidiPorts.Port p?p:null;audio.midiPorts.connect(port,output,false,this::enqueueMidi);midiConnections.remember(port,output,false);}
                midiFeedback.clear(port.id());midiDisplay.clear(port.id());clearMidiInputState(port.id());updateMidiStatus();
                message(answer==1?"Surface disconnected.":"Surface connected. Configure a surface profile or use MIDI Learn.");
            }catch(Exception ex){error(ex);}
        }
    }
    private StudioSavedSurfaces savedSurfaces(){
        return new StudioSavedSurfaces(midiConnections,midiProfiles,midiLearn,midiDisplay,audio.midiPorts);
    }
    private boolean surfaceManagementReady(String selected){
        // A powered-off controller may have lost its final touch-release
        // packet. Allow explicitly repairing that missing port, but never
        // change routing while another surface is being touched or recording.
        boolean missing=StudioMidiPorts.ports(true).stream().noneMatch(p->p.id().equals(selected));
        if(playing||recording||recordArming||!automationWrites.isEmpty()||midiCapture!=null||midiFeedback.anyTouchedExcept(missing?selected:null)){
            message("Stop transport and release all connected faders before managing saved surfaces.");return false;
        }
        return true;
    }
    private void savedSurfacesDialog(){
        if(playing||recording||recordArming){message("Stop transport before managing saved surfaces.");return;}
        var manager=savedSurfaces();
        while(true){
            var inputs=StudioMidiPorts.ports(true);var outputs=StudioMidiPorts.ports(false);
            var entries=manager.entries(inputs,outputs);
            if(entries.isEmpty()){JOptionPane.showMessageDialog(this,"No saved control surfaces. Connect a surface first.","Manage saved surfaces",JOptionPane.INFORMATION_MESSAGE);return;}
            var list=new JList<>(entries.toArray(StudioSavedSurfaces.Entry[]::new));
            list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);list.setVisibleRowCount(Math.min(7,entries.size()));
            var details=new JTextArea(3,60);details.setEditable(false);details.setLineWrap(true);details.setWrapStyleWord(true);
            Runnable refresh=()->{
                var entry=list.getSelectedValue();
                details.setText(entry==null?"Select a saved surface.":"Input: "+entry.name()+"\nSaved feedback output: "+entry.output()+"\n"+entry.state()+" · "+entry.bank()+" · "+entry.mappings()+" custom mapping(s)");
                details.setCaretPosition(0);
            };
            list.addListSelectionListener(e->refresh.run());list.setSelectedIndex(0);refresh.run();
            var panel=new JPanel(new BorderLayout(8,8));
            panel.add(new JLabel("<html>Missing or outdated device IDs retain their setup and bank position.<br>Reassign the same physical controller to its current input, or forget a setup to free its bank.</html>"),BorderLayout.NORTH);
            var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(780,Math.min(150,Math.max(65,entries.size()*25+12))));panel.add(scroll);
            panel.add(new JScrollPane(details),BorderLayout.SOUTH);
            Object[] buttons={"Reassign / reconnect…","Forget saved surface…","Close"};
            int answer=JOptionPane.showOptionDialog(this,panel,"Manage saved surfaces",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,buttons,buttons[2]);
            if(answer!=0&&answer!=1)return;
            var entry=list.getSelectedValue();if(entry==null||!surfaceManagementReady(entry.id()))continue;
            if(answer==1){
                if(JOptionPane.showConfirmDialog(this,"Forget "+entry.name()+"?\nThis disconnects it and removes its saved profile, learned mappings (including cross-surface layer targets) and display settings.\nIts bank position will be free. Export a surface configuration backup first if needed.","Forget saved surface",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)continue;
                if(!surfaceManagementReady(entry.id()))continue;
                try{var changed=manager.forget(entry.id());changed.forEach(this::resetMidiMapping);clearMidiInputState(entry.id());midiFeedback.clear(entry.id());midiDisplay.clear(entry.id());surfaceBankChanged();message("Forgot saved surface and released its bank position.");}
                catch(Exception ex){error(ex);}continue;
            }
            var available=StudioMidiPorts.ports(true).stream().filter(p->!manager.keyboard(p.id())).toList();
            if(available.isEmpty()){JOptionPane.showMessageDialog(this,"No available control surface inputs. Power on the controller and try again.");continue;}
            var input=new JComboBox<>(available.toArray(StudioMidiPorts.Port[]::new));input.setSelectedIndex(-1);
            var choices=new ArrayList<Object>();choices.add("None (input only)");choices.addAll(StudioMidiPorts.ports(false));
            var output=new JComboBox<>(choices.toArray());
            var reassign=new JPanel(new GridLayout(0,1,4,4));
            reassign.add(new JLabel("Saved surface: "+entry.name()+" · "+entry.bank()));
            reassign.add(new JLabel("Old input ID: "+entry.id()));
            reassign.add(new JLabel("Select the current input of the SAME physical controller:"));reassign.add(input);
            reassign.add(new JLabel("Feedback output — explicitly select the SAME controller, or None:"));reassign.add(output);
            reassign.add(new JLabel("<html>Profile, bank position, custom mappings and display settings follow the new input.<br>Feedback is never paired by name alone.</html>"));
            if(JOptionPane.showConfirmDialog(this,reassign,"Reassign or reconnect saved surface",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)continue;
            var current=(StudioMidiPorts.Port)input.getSelectedItem();if(current==null){message("Choose the replacement input explicitly.");continue;}
            var paired=output.getSelectedItem() instanceof StudioMidiPorts.Port p?p:null;
            boolean replace=!current.id().equals(entry.id())&&manager.hasSettings(current.id());
            String warning=replace?"\nThe replacement input already has its own profile or mappings/display settings. Continue to discard those settings and move the selected saved setup instead?":"\nThe saved setup will follow this input.";
            if(JOptionPane.showConfirmDialog(this,"Move "+entry.name()+"\nto "+current.name()+"\nFeedback: "+(paired==null?"None (input only)":paired.name())+warning+"\nConfirm that these endpoints belong to the intended physical controller.","Confirm surface reassignment",JOptionPane.OK_CANCEL_OPTION,replace?JOptionPane.WARNING_MESSAGE:JOptionPane.QUESTION_MESSAGE)!=JOptionPane.OK_OPTION)continue;
            if(!surfaceManagementReady(entry.id()))continue;
            // Refresh enumeration before committing a modal selection.
            if(StudioMidiPorts.ports(true).stream().noneMatch(p->p.id().equals(current.id())&&p.name().equals(current.name()))||
               paired!=null&&StudioMidiPorts.ports(false).stream().noneMatch(p->p.id().equals(paired.id())&&p.name().equals(paired.name()))){
                message("The selected MIDI endpoint changed. Select the current input/output again.");continue;
            }
            try{
                var changed=manager.reassign(entry.id(),current,paired,replace,this::enqueueMidi);
                changed.forEach(this::resetMidiMapping);clearMidiInputState(entry.id());clearMidiInputState(current.id());
                midiFeedback.clear(entry.id());midiFeedback.clear(current.id());midiDisplay.clear(entry.id());midiDisplay.clear(current.id());
                surfaceBankChanged();message("Reassigned saved surface to "+current.name()+"; retained the saved setup and bank position.");
            }catch(Exception ex){
                // Failed opening does not erase saved settings (the old live
                // handle may have been closed to release the MIDI driver).
                if(audio.midiPorts.get(entry.id())==null){clearMidiInputState(entry.id());midiFeedback.clear(entry.id());midiDisplay.clear(entry.id());}
                updateMidiStatus();error(ex);
            }
        }
    }
    private void restoreMidiConnections(){
        if(recording||recordArming||playing||midiFeedback.anyTouched()){message("Stop playback and release faders before restoring MIDI connections.");return;}
        if(midiConnections.empty()){message("No saved MIDI connections. Connect devices once to remember them.");return;}
        var connected=audio.midiPorts.connections().stream().map(c->c.input().id()).collect(java.util.stream.Collectors.toSet());
        var result=midiConnections.restore(audio.midiPorts,StudioMidiPorts.ports(true),StudioMidiPorts.ports(false),this::enqueueMidi);
        for(var c:audio.midiPorts.connections())if(!connected.contains(c.input().id())){midiFeedback.clear(c.input().id());midiDisplay.clear(c.input().id());clearMidiInputState(c.input().id());}
        updateMidiStatus();message("MIDI: restored "+result.restored()+" connection(s), "+result.unavailable()+" unavailable. Use Manage Instruments or Manage Saved Surfaces to reassign changed IDs.");
    }
    private void midiProfilesDialog(){
        if(recording||recordArming||playing||midiFeedback.anyTouched()){message("Stop playback and release faders before configuring profiles.");return;}
        var inputs=new ArrayList<>(audio.midiPorts.connections().stream().filter(c->!c.keyboard()).map(StudioMidiPorts.Connection::input).toList());
        for(String id:midiProfiles.configuredPorts())if(inputs.stream().noneMatch(p->p.id().equals(id)))inputs.add(new StudioMidiPorts.Port(id,"Disconnected: "+midiProfiles.config(id).type()+" (position "+midiProfiles.config(id).order()+")",null));
        if(inputs.isEmpty()){message("Connect MIDI control surfaces first.");return;}
        var in=new JComboBox<>(inputs.toArray(StudioMidiPorts.Port[]::new));var type=new JComboBox<>(StudioMidiProfiles.Type.values());
        var order=new JSpinner(new SpinnerNumberModel(1,1,8,1));
        var bend=new JComboBox<>(new StudioMidiLearn.Mode[]{StudioMidiLearn.Mode.ABSOLUTE,StudioMidiLearn.Mode.SIGNED_PITCH_BEND});
        var feedback=new JCheckBox("Send hardware feedback (paired output required)");
        var overrides=new JCheckBox("Existing custom mappings override factory defaults");overrides.setToolTipText("Explicitly learned automation buttons override factory button assignments. Compact Layer A/B always respect learned assignments.");
        var colors=new JCheckBox("Extender: match track colors (hardware palette)");
        var meters=new JCheckBox("Extender: MIDI velocity activity meters");
        var compactEncoder=new JComboBox<>(StudioMidiProfiles.CompactEncoder.values());compactEncoder.setToolTipText("Compact notes 46 backward / 47 forward. Layer A/B default to previous/next bank; existing custom assignments remain.");
        var note=new JLabel("Bank positions are eight strips each. Position 1 = first eight tracks.");
        Runnable enable=()->{var t=(StudioMidiProfiles.Type)type.getSelectedItem();bend.setEnabled(t.pitchBend());colors.setEnabled(t.display());meters.setEnabled(t.display());compactEncoder.setEnabled(t==StudioMidiProfiles.Type.COMPACT_MC);};
        Runnable refresh=()->{
            var port=(StudioMidiPorts.Port)in.getSelectedItem();var c=midiProfiles.config(port.id());
            type.setSelectedItem(c.type());order.setValue(c.type()==StudioMidiProfiles.Type.NONE?midiProfiles.availableOrder(port.id()):c.order());
            var defaultBend=midiLearn.bindings.values().stream().filter(b->b.source().port().equals(port.id())&&b.source().kind()==StudioMidiLearn.Kind.PITCH_BEND).map(StudioMidiLearn.Binding::mode).findFirst().orElse(System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("linux")?StudioMidiLearn.Mode.SIGNED_PITCH_BEND:StudioMidiLearn.Mode.ABSOLUTE);
            bend.setSelectedItem(c.type()==StudioMidiProfiles.Type.NONE?defaultBend:c.bend());
            feedback.setSelected(c.type()==StudioMidiProfiles.Type.NONE?audio.midiPorts.get(port.id())!=null&&audio.midiPorts.get(port.id()).output()!=null:c.feedback());
            overrides.setSelected(c.customOverrides());colors.setSelected(c.type()==StudioMidiProfiles.Type.NONE||c.colors());meters.setSelected(c.type()==StudioMidiProfiles.Type.NONE||c.meters());compactEncoder.setSelectedItem(c.compactEncoder());
            enable.run();
            note.setText("Suggested: "+StudioMidiProfiles.suggested(port.name())+" · bank positions = groups of eight.");
        };
        in.addActionListener(e->refresh.run());type.addActionListener(e->enable.run());refresh.run();
        var panel=new JPanel(new GridLayout(0,1,4,4));panel.add(new JLabel("Connected or saved surface"));panel.add(in);panel.add(note);
        panel.add(new JLabel("Exact hardware operating mode (confirm before enabling)"));panel.add(type);
        panel.add(new JLabel("Position in shared bank (1 = tracks 1–8, 2 = 9–16, etc.)"));panel.add(order);
        panel.add(new JLabel("Pitch-bend input encoding (not output)"));panel.add(bend);panel.add(feedback);panel.add(overrides);panel.add(colors);panel.add(meters);panel.add(new JLabel("Compact right-side encoder (notes 46/47)"));panel.add(compactEncoder);
        panel.add(new JLabel("Custom maps stay saved; use Manage saved surfaces to reassign or forget old IDs."));
        if(JOptionPane.showConfirmDialog(this,panel,"MIDI surface profiles",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{
            order.commitEdit();var port=(StudioMidiPorts.Port)in.getSelectedItem();
            var config=new StudioMidiProfiles.Config((StudioMidiProfiles.Type)type.getSelectedItem(),(Integer)order.getValue(),(StudioMidiLearn.Mode)bend.getSelectedItem(),feedback.isSelected(),overrides.isSelected(),colors.isSelected(),meters.isSelected(),(StudioMidiProfiles.CompactEncoder)compactEncoder.getSelectedItem());
            if(config.feedback()&&(audio.midiPorts.get(port.id())==null||audio.midiPorts.get(port.id()).output()==null)&&config.type()!=StudioMidiProfiles.Type.NONE)message("No paired output; profile input works, feedback needs pairing.");
            midiProfiles.configure(port.id(),config);midiFeedback.clear(port.id());midiDisplay.clear(port.id());clearMidiInputState(port.id());
            midiProfiles.clamp(project.tracks.size());surfaceBankChanged();
        }catch(Exception ex){error(ex);}
    }
    private void surfaceBankChanged(){
        resetMidiGesture();syncMidiFeedback();
        int first=midiProfiles.offset()+1,last=Math.min(project.tracks.size(),midiProfiles.offset()+midiProfiles.width());
        message("MIDI surface bank: tracks "+first+"–"+Math.max(first,last));
        updateMidiStatus();
    }
    void stepSurfaceBank(int direction,boolean page){
        if(midiFeedback.anyTouched()||recording||recordArming||!automationWrites.isEmpty()){message("Release faders and stop recording or automation writing before changing surface banks.");return;}
        if(midiProfiles.step(direction,page,project.tracks.size()))surfaceBankChanged();
    }
    private Map<StudioMidiLearn.Source,StudioMidiLearn.Binding> midiBindings(){return midiProfiles.effective(midiLearn.bindings);}
    private StudioMidiLearn.Binding midiBinding(StudioMidiLearn.Source source){return midiProfiles.binding(source,midiLearn.bindings);}
    private void midiDisplayDialog(){
        var surfaces=audio.midiPorts.connections().stream().filter(c->!c.keyboard()&&c.output()!=null).toList();
        if(surfaces.isEmpty()){message("Connect a surface and pair its physical feedback output first.");return;}
        var inputs=surfaces.stream().map(StudioMidiPorts.Connection::input).toArray(StudioMidiPorts.Port[]::new);
        var in=new JComboBox<>(inputs);var mode=new JComboBox<>(StudioMidiDisplay.Mode.values());var first=new JSpinner(new SpinnerNumberModel(1,1,64,1));
        Runnable refresh=()->{var p=(StudioMidiPorts.Port)in.getSelectedItem();var c=midiDisplay.config(p.id());mode.setSelectedItem(c.mode());first.setValue(c.firstTrack());};
        in.addActionListener(e->refresh.run());refresh.run();
        var panel=new JPanel(new GridLayout(0,1,4,4));panel.add(new JLabel("Surface with a paired output"));panel.add(in);
        panel.add(new JLabel("Experimental text protocol (leave Off for devices without screens)"));panel.add(mode);
        panel.add(new JLabel("First track displayed (8 consecutive track slots)"));panel.add(first);
        panel.add(new JLabel("Top: track name. Bottom: track number and level. Requires MCU-compatible displays."));
        if(JOptionPane.showConfirmDialog(this,panel,"MIDI display labels",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION)try{
            first.commitEdit();var p=(StudioMidiPorts.Port)in.getSelectedItem();
            if(midiProfiles.enabled(p.id())){message("This profile manages display labels automatically. Change its profile settings instead.");return;}
            midiDisplay.configure(p.id(),new StudioMidiDisplay.Config((StudioMidiDisplay.Mode)mode.getSelectedItem(),(Integer)first.getValue()));
        }catch(Exception ex){error(ex);}
    }
    private void midiMonitorDialog(){
        var area=new JTextArea(19,83);area.setEditable(false);area.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));
        var trace=new JCheckBox("Automation fader trace");
        Runnable refresh=()->{area.setText(trace.isSelected()?midiMonitor.faderText():midiMonitor.text());area.setCaretPosition(area.getDocument().getLength());};
        var panel=new JPanel(new BorderLayout(6,6));panel.add(new JLabel("MIDI input/output (last 2000 messages), or automation fader trace (8000 events). Select/copy the log."),BorderLayout.NORTH);panel.add(new JScrollPane(area));
        var clear=new JButton("Clear log");clear.addActionListener(e->midiMonitor.clear());trace.addActionListener(e->refresh.run());
        var controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.add(clear);controls.add(trace);panel.add(controls,BorderLayout.SOUTH);
        // Coalesce bursts so a long monitor history does not delay the event queue.
        boolean[] pending={false};var timer=new javax.swing.Timer(100,e->{if(pending[0]&&area.getSelectionStart()==area.getSelectionEnd()){pending[0]=false;refresh.run();}});
        midiMonitor.changed(()->pending[0]=true);refresh.run();timer.start();try{JOptionPane.showMessageDialog(this,panel,"MIDI monitor",JOptionPane.PLAIN_MESSAGE);}finally{timer.stop();midiMonitor.changed(null);}
    }
    private String bindingLabel(StudioMidiLearn.Binding b){
        var c=audio.midiPorts.get(b.source().port());return (c==null?"Disconnected "+b.source().port().substring(0,Math.min(8,b.source().port().length())):c.input().name())+" · "+b+(b.target()==StudioMidiLearn.Target.AUTOMATION_LAYER?" → "+surfaceName(b.layerPort()):"")+(midiBinding(b.source())!=b?" · profile overrides":"");
    }
    private void surfaceConfig(boolean restore){
        if(playing||recording||recordArming||midiFeedback.anyTouched()){message("Stop transport and release faders before changing surface configuration.");return;}
        var f=chooser("Composer surface configuration (.cmpsurface)","cmpsurface");
        if((restore?f.showOpenDialog(this):f.showSaveDialog(this))!=JFileChooser.APPROVE_OPTION)return;
        try{
            Path path=f.getSelectedFile().toPath();
            if(restore){
                var data=StudioSurfaceConfig.open(path);
                if(JOptionPane.showConfirmDialog(this,"Replace all saved mappings and profiles with "+data.bindings().size()+" mappings and "+data.profiles().size()+" profiles? Device connections are not changed.","Import surface configuration",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
                for(var b:midiBindings().values())resetMidiMapping(b.source());
                midiLearn.replace(data.bindings());midiProfiles.replace(data.profiles());automationLayers.clear();
                for(var c:audio.midiPorts.connections()){midiFeedback.clear(c.input().id());midiDisplay.clear(c.input().id());clearMidiInputState(c.input().id());}
                surfaceBankChanged();message("Surface configuration imported; verify physical device IDs and feedback pairing.");
            }else{
                if(!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cmpsurface"))path=path.resolveSibling(path.getFileName()+".cmpsurface");
                if(Files.exists(path)&&JOptionPane.showConfirmDialog(this,"Replace "+path.getFileName()+"?","Export surface configuration",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
                StudioIO.protect(project,path);StudioIO.atomic(path,StudioSurfaceConfig.encode(midiLearn,midiProfiles));message("Surface configuration saved.");
            }
        }catch(Exception e){error(e);}
    }
    private void midiLearnDialog(){
        if(recording||recordArming||playing){message("Stop playback before learning MIDI controls.");return;}
        while(true){
            var bindings=List.copyOf(midiLearn.bindings.values());var list=new JList<>(bindings.toArray(StudioMidiLearn.Binding[]::new));list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean s,boolean f){return super.getListCellRendererComponent(l,v instanceof StudioMidiLearn.Binding b?bindingLabel(b):v,i,s,f);}});
            var pane=new JScrollPane(list);pane.setPreferredSize(new Dimension(770,220));var panel=new JPanel(new BorderLayout(5,5));
            panel.add(new JLabel("<html>Learn distinct controls on each connected surface. Track slots follow track-list order.<br>Learned maps remain saved even when overridden by a profile. Learned automation buttons override overlapping factory buttons. No keyboard notes are intercepted.</html>"),BorderLayout.NORTH);panel.add(pane);
            Object[] buttons={"Learn new…","Edit selected…","Remove selected","Connect surfaces…","Fader encoding…","Close"};
            if(!bindings.isEmpty())list.setSelectedIndex(0);
            int answer=JOptionPane.showOptionDialog(this,panel,"MIDI learn",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,buttons,buttons[0]);
            if(answer==3){surfaceDialog();continue;}if(answer<0||answer==5)return;
            var existing=list.getSelectedValue();if(answer==2){if(existing!=null){midiLearn.clear(existing.source());resetMidiMapping(existing.source());midiLearn.save();}continue;}
            if(answer==4){
                if(existing==null){message("Select any mapping on the device first.");continue;}
                String port=existing.source().port();
                var modes=new StudioMidiLearn.Mode[]{StudioMidiLearn.Mode.ABSOLUTE,StudioMidiLearn.Mode.SIGNED_PITCH_BEND};
                var chosen=(StudioMidiLearn.Mode)JOptionPane.showInputDialog(this,"Change all pitch-bend faders on this device only. Choose signed / ALSA wrap if the monitor wraps at half travel.","Fader encoding",JOptionPane.QUESTION_MESSAGE,null,modes,existing.mode()==modes[1]?modes[1]:modes[0]);
                if(chosen!=null){int changed=0;
                    for(var b:bindings)if(b.source().port().equals(port)&&b.source().kind()==StudioMidiLearn.Kind.PITCH_BEND&&b.mode()!=chosen){
                        midiLearn.bind(new StudioMidiLearn.Binding(b.source(),b.target(),b.slot(),chosen,b.output(),b.banked(),b.surfacePort()));resetMidiMapping(b.source());changed++;
                    }
                    midiLearn.save();message("Updated "+changed+" pitch-bend mappings on this device.");
                }continue;
            }
            if(answer==1&&existing==null)continue;
            var surfaces=audio.midiPorts.connections().stream().filter(c->!c.keyboard()).toList();
            if(surfaces.isEmpty()){message("Connect a MIDI control surface first.");surfaceDialog();continue;}
            StudioMidiPorts.Connection selected;
            if(answer==1){selected=audio.midiPorts.get(existing.source().port());if(selected==null){message("Reconnect that surface before editing this mapping.");continue;}}
            else{
                var ports=surfaces.stream().map(StudioMidiPorts.Connection::input).toList();
                var port=(StudioMidiPorts.Port)JOptionPane.showInputDialog(this,"Which connected surface?","Learn MIDI control",JOptionPane.QUESTION_MESSAGE,null,ports.toArray(),ports.getFirst());if(port==null)continue;
                selected=audio.midiPorts.get(port.id());
            }
            var capture=new StudioMidiCapture(selected.input(),selected.output()!=null,answer==1?existing:null,surfaces.stream().map(StudioMidiPorts.Connection::input).toList());
            midiCapture=capture;
            try{
                if(JOptionPane.showConfirmDialog(this,capture,"Learn MIDI control — "+selected.input().name(),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)continue;
                var binding=capture.binding();var previous=midiLearn.bindings.get(binding.source());
                if(previous!=null&&(answer!=1||!previous.source().equals(existing.source()))&&JOptionPane.showConfirmDialog(this,"Replace the existing mapping for "+binding.source()+"?","MIDI learn conflict",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)continue;
                if(binding.hasFeedback()){
                    var packet=StudioMidiFeedback.packet(binding,selected.input().name(),0);
                    for(var other:midiBindings().values())if(other.hasFeedback()&&other.source().port().equals(binding.source().port())&&!other.source().equals(binding.source())&&(answer!=1||!other.source().equals(existing.source()))){
                        var second=StudioMidiFeedback.packet(other,selected.input().name(),0);
                        if(packet.getStatus()==second.getStatus()&&(packet.getCommand()==ShortMessage.PITCH_BEND||packet.getData1()==second.getData1()))throw new IllegalArgumentException("Another mapping controls the same feedback address. Disable its feedback first.");
                    }
                }
                if(answer==1){midiLearn.clear(existing.source());resetMidiMapping(existing.source());}
                midiLearn.bind(binding);resetMidiMapping(binding.source());midiLearn.save();message("MIDI learned: "+binding+(midiBinding(binding.source())!=binding?" (profile currently takes priority)":""));
            }catch(Exception ex){error(ex);}finally{midiCapture=null;}
        }
    }
    StudioProject.Track midiTrack(StudioMidiLearn.Binding b){
        int index=midiProfiles.trackIndex(b);return b.slot()==0?track:index>=0&&index<project.tracks.size()?project.tracks.get(index):null;
    }
    private void updateFaderAddress(StudioMidiLearn.Binding b,StudioProject.Track t){
        if(!b.target().continuous()||b.target().jog())return;
        var next=new FaderAddress(t==null||b.target()==StudioMidiLearn.Target.MASTER?null:t.id,relativeFader(b,t),surfaceAutomationCC(b));
        var prior=midiFaderAddresses.put(b.source(),next);
        if(prior!=null&&!prior.equals(next)){
            if(b.source().equals(lastLearnSource))resetMidiGesture();
            if(b.feedback())midiFeedback.invalidatePosition(b.source());else if(b.mode().absolute())midiPickup.add(b.source());
        }
    }
    private int selectedSurfaceLane(){return laneMode==0?7:piano.automationCC();}
    private int surfaceAutomationCC(StudioMidiLearn.Binding b){
        if(b.target()==StudioMidiLearn.Target.MASTER&&automationWriteMode==StudioAutomationWrite.Mode.MASTER)return selectedSurfaceLane();
        if(b.target()==StudioMidiLearn.Target.LEVEL&&automationLayers.contains(b.source().port()))return selectedSurfaceLane();
        if(playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ){
            if(b.target()==StudioMidiLearn.Target.PAN)return 10;
            if(b.target()==StudioMidiLearn.Target.LEVEL&&!relativeMode(midiTrack(b)))return 7;
        }
        return -1;
    }
    private boolean canWriteAutomation(StudioProject.Track source){
        return playing&&!recording&&!recordArming&&!loop&&!automationRouting.targets(project,automationWriteMode,source).isEmpty();
    }
    private StudioProject.Track automationInputTrack(StudioMidiLearn.Binding b){return b.target()==StudioMidiLearn.Target.MASTER?null:midiTrack(b);}
    private int masterAutomationValue(long tick){
        var reference=track!=null?track:project.tracks.stream().findFirst().orElse(null);
        int cc=selectedSurfaceLane();
        return reference==null?0:(int)Math.round(reference.controlAt(cc,Math.max(0,tick))*127.0/StudioAutomation.max(cc));
    }
    private String surfaceName(String port){
        var c=audio.midiPorts.get(port);return c==null?port:c.input().name();
    }
    int surfaceLayerFaderCount(String port){
        return (int)midiBindings().values().stream().filter(b->b.source().port().equals(port)&&b.target()==StudioMidiLearn.Target.LEVEL&&midiTrack(b)!=null).count();
    }
    private void refreshSurfaceLayerIndicator(){
        int count=automationLayers.size();String text="Layers: "+count;
        if(!surfaceLayersButton.getText().equals(text))surfaceLayersButton.setText(text);
        surfaceLayersButton.setForeground(count==0?UIManager.getColor("Button.foreground"):ACCENT);
        String tooltip=count==0?"All surfaces on Mixer layer. Click to select Automation for individual surfaces."
            :count+" surface(s) on Automation: "+StudioAutomation.label(selectedSurfaceLane())+". Curve-following motors pause during writes. Click to see or change each device.";
        if(!Objects.equals(surfaceLayersButton.getToolTipText(),tooltip))surfaceLayersButton.setToolTipText(tooltip);
        boolean active=count>0||automationWriteMode!=StudioAutomationWrite.Mode.READ;
        automationToggle.setForeground(active?GOLD:UIManager.getColor("ToggleButton.foreground"));
        String automationTooltip=(automationToggle.isSelected()?"Hide automation controls and show velocity lane.":"Show automation controls.")+" View only; hardware routing stays unchanged. "+automationWriteMode+" · "+count+" automation surface(s) · "+StudioAutomation.label(selectedSurfaceLane());
        if(!Objects.equals(automationToggle.getToolTipText(),automationTooltip))automationToggle.setToolTipText(automationTooltip);
    }
    private void surfaceLayersDialog(){
        var surfaces=audio.midiPorts.connections().stream().filter(c->!c.keyboard()).toList();
        if(surfaces.isEmpty()){message("Connect MIDI control surfaces first.");return;}
        var panel=new JPanel(new BorderLayout(4,8));
        panel.add(new JLabel("<html>Checked = Automation; unchecked = Mixer (Level / REL).<br>Track faders on checked devices follow the selected piano-roll lane: "+StudioAutomation.label(selectedSurfaceLane())+".<br>In write modes, armed mixer faders write volume and pan knobs write pan. Master mode uses the master fader for the selected lane. Stop playback and release faders before switching.</html>"),BorderLayout.NORTH);
        var rows=new JPanel(new GridLayout(0,1,2,4));var choices=new LinkedHashMap<String,JCheckBox>();
        for(var c:surfaces){
            String port=c.input().id();int count=surfaceLayerFaderCount(port);
            var box=new JCheckBox(c.input().name()+" ("+count+" mapped track faders in current bank)",automationLayers.contains(port));
            choices.put(port,box);rows.add(box);
        }
        panel.add(rows,BorderLayout.CENTER);
        if(JOptionPane.showConfirmDialog(this,panel,"MIDI surface layers",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION){
            choices.forEach((port,box)->{if(audio.midiPorts.get(port)!=null&&box.isSelected()!=automationLayers.contains(port))setSurfaceAutomationLayer(port,box.isSelected());});
        }
    }
    boolean setSurfaceAutomationLayer(String port,boolean enabled){
        if(enabled==automationLayers.contains(port))return true;
        if(playing||recording||recordArming||midiFeedback.anyTouched()){message("Stop transport and release faders before changing surface layers.");return false;}
        if(enabled)automationLayers.add(port);else automationLayers.remove(port);
        resetMidiGesture();syncMidiFeedback();updateMidiStatus();
        int count=surfaceLayerFaderCount(port);
        message(surfaceName(port)+": "+(enabled?"Automation — "+StudioAutomation.label(selectedSurfaceLane())+(count==0?" (no mapped faders in current bank)":" ("+count+" track faders)"):"Mixer — Level / REL"));
        return true;
    }
    private void toggleAutomationLayer(StudioMidiLearn.Binding binding){
        String port=binding.layerPort();
        if(!binding.surfacePort().isEmpty()){
            var c=audio.midiPorts.get(port);
            if(c==null||c.keyboard()){message("Automation destination surface is not connected: "+surfaceName(port));return;}
        }
        setSurfaceAutomationLayer(port,!automationLayers.contains(port));
    }
    private boolean relativeMode(StudioProject.Track t){return t==null?relativeMaster:relativeTracks.contains(t.id);}
    private boolean relativeFader(StudioMidiLearn.Binding b,StudioProject.Track t){
        return b.target()==StudioMidiLearn.Target.MASTER?automationWriteMode!=StudioAutomationWrite.Mode.MASTER&&relativeMaster:b.target()==StudioMidiLearn.Target.LEVEL&&t!=null&&surfaceAutomationCC(b)<0&&relativeMode(t);
    }
    boolean allTracksRelative(){return !project.tracks.isEmpty()&&project.tracks.stream().allMatch(this::relativeMode);}
    private boolean relativeModeChangeAllowed(){
        if(recording||recordArming||midiFeedback.anyTouched()||trackFaders.values().stream().anyMatch(f->f.changing)||masterFader!=null&&masterFader.changing){
            message("Release faders and stop recording before switching Level / REL.");return false;
        }
        return true;
    }
    private void relativeModeChanged(java.util.function.Predicate<StudioMidiLearn.Binding> affected){
        resetMidiGesture();
        for(var b:midiBindings().values())if(affected.test(b)){
            if(b.feedback())midiFeedback.invalidatePosition(b.source());
            else if(b.mode().absolute())midiPickup.add(b.source());
        }
        refreshMixControls();syncMidiFeedback();
    }
    private boolean setRelativeMode(StudioProject.Track target,boolean relative){
        if(relativeMode(target)==relative)return true;
        if(!relativeModeChangeAllowed())return false;
        if(target==null)relativeMaster=relative;else if(relative)relativeTracks.add(target.id);else relativeTracks.remove(target.id);
        relativeModeChanged(b->target==null?b.target()==StudioMidiLearn.Target.MASTER:b.target()==StudioMidiLearn.Target.LEVEL&&midiTrack(b)==target);
        return true;
    }
    private void toggleAllRelativeMode(){
        if(project.tracks.isEmpty()||!relativeModeChangeAllowed())return;
        boolean relative=!allTracksRelative();relativeTracks.clear();
        if(relative)for(var t:project.tracks)relativeTracks.add(t.id);
        relativeModeChanged(b->b.target()==StudioMidiLearn.Target.LEVEL);
        message(relative?"All tracks switched to REL.":"All tracks switched to Level.");
    }
    int midiValue(StudioMidiLearn.Binding b,StudioProject.Track t){
        if(b.target()==StudioMidiLearn.Target.MASTER)return automationWriteMode==StudioAutomationWrite.Mode.MASTER?masterAutomationValue(playing?audio.tick():playhead):relativeMaster?StudioVelocity.peak(project.tracks):project.masterLevel;
        if(t==null)return -1;
        int cc=surfaceAutomationCC(b);if(cc>=0)return (int)Math.round(t.controlAt(cc,playing?audio.tick():playhead)*127.0/StudioAutomation.max(cc));
        return b.target()==StudioMidiLearn.Target.PAN?t.pan:relativeMode(t)?StudioVelocity.peak(List.of(t)):t.level;
    }
    int midiIndicatorValue(StudioMidiLearn.Binding b,StudioProject.Track t){
        if(b.target().continuous())return midiValue(b,t);
        return (switch(b.target()){
            case PLAY->playing;case STOP->!playing&&!recording&&!recordArming;
            case RECORD->recording||recordArming||playing&&automationRouting.any(project,automationWriteMode);case HOME->playhead==0;
            case MUTE->t!=null&&t.mute;case SOLO->t!=null&&t.solo;case ARM->t!=null&&trackArmActive(t);case SELECT->t!=null&&t==track;case PAN_CENTER->t!=null&&t.pan==64;
            case TRACK_REL->t!=null&&relativeMode(t);case MASTER_REL->relativeMaster;case ALL_TRACKS_REL->allTracksRelative();case LOOP->loop;case PUNCH->punchEnabled;case AUTOMATION_LAYER->automationLayers.contains(b.layerPort());
            case AUTO_READ->automationWriteMode==StudioAutomationWrite.Mode.READ;case AUTO_WRITE->automationWriteMode==StudioAutomationWrite.Mode.WRITE;
            case AUTO_TOUCH->automationWriteMode==StudioAutomationWrite.Mode.TOUCH;case AUTO_LATCH->automationWriteMode==StudioAutomationWrite.Mode.LATCH;case AUTO_MASTER->automationWriteMode==StudioAutomationWrite.Mode.MASTER;case MASTER_ARM->automationRouting.master(automationWriteMode);
            default->false;
        })?127:0;
    }
    void syncMidiFeedback(){
        refreshSurfaceLayerIndicator();if(midiCapture!=null||soundfontSetupActive)return;long now=System.nanoTime();
        if(!midiFeedback.anyTouched())midiProfiles.clamp(project.tracks.size());
        var effective=midiBindings();for(var b:effective.values())syncMidiFeedback(b,now,effective.values());
        Map<String,Integer> displayLanes=new HashMap<>();for(String port:automationLayers)displayLanes.put(port,selectedSurfaceLane());
        midiDisplay.sync(audio.midiPorts,project,midiProfiles,now,relativeTracks,displayLanes,playing?audio.tick():playhead);
    }
    private boolean automationFaderWriting(StudioMidiLearn.Binding b){
        return surfaceAutomationCC(b)>=0&&(b.target()==StudioMidiLearn.Target.MASTER||midiTrack(b)!=null)&&canWriteAutomation(automationInputTrack(b));
    }
    private boolean writeMotorSilent(String port,String name){
        return midiProfiles.config(port).type()==StudioMidiProfiles.Type.EXTENDER_MC
            ||StudioMidiProfiles.suggested(name)==StudioMidiProfiles.Type.EXTENDER_MC;
    }
    /** During writes, never follow the timeline with a motor. On the Extender
     * even an exact-position touch-up acknowledgement can interrupt hardware
     * reporting for roughly 500 ms. Keep it entirely motor-silent until stop.
     * Other surfaces retain exact physical-position release acknowledgements. */
    private void syncMidiFeedback(StudioMidiLearn.Binding b,long now,Collection<StudioMidiLearn.Binding> effective){
        updateFaderAddress(b,midiTrack(b));if(!b.hasFeedback())return;
        boolean writing=automationFaderWriting(b);midiFeedback.suspendMotor(b,writing);
        var c=audio.midiPorts.get(b.source().port());if(c==null||c.output()==null)return;
        if(writing&&b.feedback()&&writeMotorSilent(b.source().port(),c.input().name()))return;
        Integer releaseRaw=writing?midiFeedback.writeReleasePosition(b):null;
        if(writing&&b.feedback()&&releaseRaw==null)return;
        int value=midiIndicatorValue(b,midiTrack(b));if(value<0){if(b.feedback()&&!midiProfiles.generated(b))return;value=0;}
        if(b.feedback()&&releaseRaw==null&&!midiFeedback.due(b,value,now))return;
        try{
            var packet=releaseRaw==null?StudioMidiFeedback.packet(b,c.input().name(),value):StudioMidiFeedback.rawPositionPacket(b,c.input().name(),releaseRaw);
            if(midiProfiles.generated(b)&&midiTrack(b)==null&&b.output()==StudioMidiLearn.Feedback.MC_RING)packet.setMessage(ShortMessage.CONTROL_CHANGE,0,packet.getData1(),0);
            if(!b.feedback()&&!midiFeedback.indicatorDue(b,packet))return;
            boolean conflict=false;for(var other:effective)if(other!=b&&other.hasFeedback()&&other.source().port().equals(b.source().port())){
                var second=StudioMidiFeedback.packet(other,c.input().name(),0);
                if(packet.getStatus()==second.getStatus()&&(packet.getCommand()==ShortMessage.PITCH_BEND||packet.getData1()==second.getData1())){conflict=true;break;}
            }
            long sentAt=System.nanoTime();
            if(!conflict&&audio.midiPorts.send(c.input().id(),packet)){
                if(releaseRaw!=null)midiFeedback.writeReleaseSent(b,releaseRaw,sentAt);else if(b.feedback())midiFeedback.sent(b,value,sentAt);else midiFeedback.indicatorSent(b,packet,sentAt);
                midiMonitor.output(c.output().name(),packet);
                if(b.feedback()&&surfaceAutomationCC(b)>=0)midiMonitor.fader(c.output().name(),"OUT",packet,playing?audio.tick():playhead,releaseRaw!=null?"Release acknowledgement, exact raw "+releaseRaw:"Curve/idle motor position "+value);
            }
        }
        catch(Exception ex){message("MIDI feedback unavailable: "+ex.getMessage());}
    }
    boolean surfaceInput(String port,String name,ShortMessage m,long rawTick,StudioRecording captured){
        return surfaceInput(port,name,m,rawTick,captured,System.nanoTime());
    }
    private boolean surfaceInput(String port,String name,ShortMessage m,long rawTick,StudioRecording captured,long receivedAt){
        var source=StudioMidiLearn.source(port,m);if(source==null)return false;
        int raw=StudioMidiLearn.raw(m);long now=System.nanoTime();
        var position=StudioMidiFeedback.touchedPosition(name,source);
        if(position!=null){var mapped=midiBinding(position);if(mapped!=null&&(mapped.feedback()||midiProfiles.generated(mapped))){
            boolean held=midiFeedback.touched(position),released=midiFeedback.touch(position,raw!=0,now);
            if((released||raw!=0&&!held)&&position.equals(lastLearnSource))resetMidiGesture();
            boolean writing=automationFaderWriting(mapped);
            if(raw!=0)pendingTouchReleases.remove(position);
            if(released&&automationWriteMode==StudioAutomationWrite.Mode.TOUCH){
                if(writing)pendingTouchReleases.put(position,new TouchRelease(rawTick,now));
                else releaseAutomation(position,playing?rawTick:playhead);
            }
            if(writing)midiMonitor.fader(name,"IN",m,rawTick,raw!=0?"Touch down":released?(writeMotorSilent(port,name)?"Touch up: motor silent for write pass":"Touch up: acknowledge physical position"):"Duplicate touch up",receivedAt);
            if(released&&mapped.feedback())syncMidiFeedback(mapped,now,midiBindings().values());
            return true;
        }}
        var b=midiBinding(source);if(b==null)return false;
        if(midiFeedback.indicatorEcho(port,m,now)&&(!b.target().continuous()&&b.mode()==StudioMidiLearn.Mode.TOGGLE||raw!=0))return true;
        if(!b.target().continuous()){
            if(!midiLearn.pressed(b,raw))return true;var t=midiTrack(b);
            switch(b.target()){
                case PLAY->togglePlayback();case STOP->stopTransport();case HOME->seek(0);
                case RECORD->{if(recording||recordArming)stopTransport();else startRecording();}
                case JOG_BAR_FORWARD->jog(1,true);case JOG_BAR_BACKWARD->jog(-1,true);
                case JOG_BEAT_FORWARD->jog(1,false);case JOG_BEAT_BACKWARD->jog(-1,false);
                case BAR_START->navigateBars(0);case NEXT_BAR->navigateBars(1);case PREVIOUS_MARKER->navigateMarker(-1);case NEXT_MARKER->navigateMarker(1);case LOOP->setLoop(!loop);case PUNCH->setPunch(!punchEnabled);case AUTOMATION_LAYER->toggleAutomationLayer(b);
                case AUTO_READ->setAutomationMode(StudioAutomationWrite.Mode.READ);case AUTO_WRITE->setAutomationMode(StudioAutomationWrite.Mode.WRITE);
                case AUTO_TOUCH->setAutomationMode(StudioAutomationWrite.Mode.TOUCH);case AUTO_LATCH->setAutomationMode(StudioAutomationWrite.Mode.LATCH);case AUTO_MASTER->setAutomationMode(StudioAutomationWrite.Mode.MASTER);case MASTER_ARM->toggleMasterArm();case BACK_5_BARS->navigateBars(-5);case FORWARD_5_BARS->navigateBars(5);
                case BACK_10_BARS->navigateBars(-10);case FORWARD_10_BARS->navigateBars(10);
                case TRACK_REL->{if(t!=null)setRelativeMode(t,!relativeMode(t));}
                case MASTER_REL->setRelativeMode(null,!relativeMaster);
                case ALL_TRACKS_REL->toggleAllRelativeMode();
                case MUTE->{if(t!=null)mixUpdate(t,true,()->t.mute=!t.mute);}
                case SOLO->{if(t!=null)mixUpdate(t,true,()->t.solo=!t.solo);}
                case ARM->{if(t!=null)toggleTrackArm(t);}
                case SELECT->{if(t!=null&&t!=track)selectTrack(t);}
                case PAN_CENTER->{if(t!=null){
                    if(playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ){if(canWriteAutomation(t))writeAutomation(b.source(),t,10,rawTick,64,now);}
                    else if(!recording&&t.pan!=64)mixUpdate(t,true,()->t.pan=64);
                }}
                case BANK_LEFT->stepSurfaceBank(-1,true);case BANK_RIGHT->stepSurfaceBank(1,true);
                case CHANNEL_LEFT->stepSurfaceBank(-1,false);case CHANNEL_RIGHT->stepSurfaceBank(1,false);
                default->{}
            }
            return true;
        }
        boolean liveWrite=automationFaderWriting(b);
        if(liveWrite?midiFeedback.writeEcho(b,raw,receivedAt):midiFeedback.echo(b,raw,now,StudioMidiFeedback.hasFactoryTouch(name,source))){
            if(liveWrite)midiMonitor.fader(name,"IN",m,rawTick,"Ignored exact motor echo",receivedAt);return true;
        }
        if(b.target().jog()){jog(StudioMidiLearn.delta(b.mode(),raw),b.target()==StudioMidiLearn.Target.JOG_BAR);return true;}
        var t=midiTrack(b);updateFaderAddress(b,t);int current=midiValue(b,t);if(current<0){if(liveWrite)midiMonitor.fader(name,"IN",m,rawTick,"No track in bank",receivedAt);return true;}
        boolean relative=relativeFader(b,t);
        int layerCC=surfaceAutomationCC(b),cc=layerCC>=0?layerCC:b.target()==StudioMidiLearn.Target.PAN?10:7;
        var sourceTrack=automationInputTrack(b);
        boolean writing=layerCC>=0&&liveWrite;
        if(writing&&sourceTrack!=null){
            var active=automationWrites.get(new StudioAutomationWrite.Key(sourceTrack.id,cc));
            current=(int)Math.round((active==null?sourceTrack.controlAt(cc,Math.max(0,rawTick)):active.stroke().value)*127.0/StudioAutomation.max(cc));
        }
        int value=StudioMidiLearn.value(b,raw,current);
        if(!b.feedback()&&b.mode().absolute()){
            Integer previous=midiAbsolutePositions.put(source,value);
            if(midiPickup.contains(source)){
                if(Math.abs(value-current)<=1||previous!=null&&(previous<=current&&value>=current||previous>=current&&value<=current))midiPickup.remove(source);
                else{if(liveWrite)midiMonitor.fader(name,"IN",m,rawTick,"Waiting for nonmotor pickup",receivedAt);return true;}
            }
        }
        midiFeedback.input(b,value,raw,now);
        if(liveWrite)pendingTouchReleases.remove(source);
        int written=(int)Math.round(value*StudioAutomation.max(cc)/127.0);
        if(liveWrite)midiMonitor.fader(name,"IN",m,rawTick,"Accepted "+StudioAutomation.label(cc)+" = "+written+" ("+(midiFeedback.touched(source)?"touch down":"no touch")+") → "+(sourceTrack==null?"Master / all tracks":sourceTrack.name),receivedAt);
        if(recording||recordArming||value==current&&!writing)return true;
        if(layerCC>=0){
            if(playing){if(writing)writeAutomation(b.source(),sourceTrack,cc,rawTick,written,now);return true;}
            if(b.target()==StudioMidiLearn.Target.MASTER||t==null)return true;
            if(lastLearnEdit==0||now-lastLearnEdit>300_000_000L||!source.equals(lastLearnSource))checkpoint();
            lastLearnEdit=now;lastLearnSource=source;t.automationPoint(cc,playhead,written);markDirty();monitorAutomation(t,cc,written);piano.repaint();midiDiagnosticsPending=true;return true;
        }
        if(playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ&&b.target()!=StudioMidiLearn.Target.MASTER)return true;
        if(relative){
            if(current==0)return true;value=Math.max(1,value);if(value==current)return true;
            var target=b.target()==StudioMidiLearn.Target.MASTER?null:t;
            if(playing&&!canLiveEdit())pauseTransport();
            if(midiVelocityGesture==null||midiVelocityTrack!=target||!source.equals(lastLearnSource)||!midiFeedback.touched(source)&&now-lastLearnEdit>300_000_000L){
                checkpoint();midiVelocityGesture=new StudioVelocity(target==null?project.tracks:List.of(target));midiVelocityTrack=target;
            }
            midiVelocityGesture.apply(value);markDirty();lastLearnEdit=now;lastLearnSource=source;queueLivePlayback();
            refreshMixControls();refreshSelection();midiStatsPending=true;return true;
        }
        if(lastLearnEdit==0||now-lastLearnEdit>300_000_000L||!source.equals(lastLearnSource))checkpoint();
        lastLearnEdit=now;lastLearnSource=source;
        switch(b.target()){case MASTER->project.masterLevel=value;case LEVEL->t.level=value;case PAN->t.pan=value;default->{}}markDirty();
        audio.syncMix(project);refreshMixControls();midiDiagnosticsPending=true;return true;
    }
    private void setAutomationMode(StudioAutomationWrite.Mode mode){
        if(mode==null||mode==automationWriteMode)return;
        if(playing||recording||recordArming||midiFeedback.anyTouched()){automationMode.setSelectedItem(automationWriteMode);message("Stop transport and release faders before changing automation mode.");return;}
        if(mode!=StudioAutomationWrite.Mode.MASTER)automationRouting.masterArmed=false;
        automationWriteMode=mode;automationMode.setSelectedItem(mode);
        record.setToolTipText(mode==StudioAutomationWrite.Mode.READ?"Record musical MIDI notes on R-armed tracks":"Start/stop an automation pass on A-armed tracks");
        updateMixButtons();refreshMixControls();message("Automation mode: "+mode);syncMidiFeedback();
    }
    private void publishAutomationOverrides(){
        Set<Integer> routes=new HashSet<>();for(var active:automationWrites.values()){var s=active.stroke();routes.add(project.route(s.track)*130+s.lane);}
        audio.automationOverrides(routes);
    }
    private void beginAutomationPass(){
        automationPassCheckpoint=false;pendingTouchReleases.clear();uiAutomationTouches.clear();
        if(automationWriteMode!=StudioAutomationWrite.Mode.WRITE)return;
        long tick=audio.tick(),now=System.nanoTime();
        for(var b:midiBindings().values()){
            int cc=surfaceAutomationCC(b);var t=midiTrack(b);
            if(b.target()==StudioMidiLearn.Target.LEVEL&&cc>=0&&t!=null&&canWriteAutomation(t)&&!automationWrites.containsKey(new StudioAutomationWrite.Key(t.id,cc))&&audio.midiPorts.get(b.source().port())!=null&&!audio.midiPorts.get(b.source().port()).keyboard())writeAutomation(b.source(),t,cc,tick,t.controlAt(cc,tick),now);
        }
    }
    private void writeAutomation(StudioMidiLearn.Source source,StudioProject.Track leader,int cc,long tick,int value,long now){
        if(!canWriteAutomation(leader))return;
        var targets=automationRouting.targets(project,automationWriteMode,leader);
        tick=Math.clamp(tick,0,project.songEnd());
        boolean freshRoute=false;var changed=new ArrayList<StudioProject.Track>();
        for(var t:targets){
            var key=new StudioAutomationWrite.Key(t.id,cc);var active=automationWrites.get(key);
            boolean fresh=active==null;
            if(fresh||active.stroke().value!=value)changed.add(t);
            if(fresh){
                if(!automationPassCheckpoint){checkpoint();automationPassCheckpoint=true;}
                active=new ActiveAutomation(new StudioAutomationWrite.Stroke(t,cc,tick,value),source,now);freshRoute=true;
            }else active.stroke().change(tick,value);
            automationWrites.put(key,new ActiveAutomation(active.stroke(),source,now));
        }
        markDirty();if(freshRoute){publishAutomationOverrides();if(cc==7||cc==10)audio.syncMix(project);}
        for(var t:changed)monitorAutomation(t,cc,value,false);
        piano.repaint();
    }
    private StudioMidiLearn.Source uiAutomationSource(StudioProject.Track t,int cc){
        return new StudioMidiLearn.Source("composer-ui:"+(t==null?"master":t.id.toString())+":"+cc,StudioMidiLearn.Kind.CC,0,0);
    }
    private void uiAutomationChange(StudioProject.Track t,int cc,int value,boolean held){
        var source=uiAutomationSource(t,cc);long at=playing?audio.tick():playhead;
        if(held)uiAutomationTouches.add(source);else uiAutomationTouches.remove(source);
        if(canWriteAutomation(t))writeAutomation(source,t,cc,at,value,System.nanoTime());
        if(!held&&automationWriteMode==StudioAutomationWrite.Mode.TOUCH)releaseAutomation(source,at);
    }
    private void uiAutomationRelease(StudioProject.Track t,int cc){
        var source=uiAutomationSource(t,cc);uiAutomationTouches.remove(source);
        if(automationWriteMode==StudioAutomationWrite.Mode.TOUCH)releaseAutomation(source,playing?audio.tick():playhead);
    }
    private void advanceAutomationPass(long tick,long now){
        // Ignore momentary capacitive-sensor dropouts. A genuine touch-up
        // restores the old curve at the captured release tick after a short
        // grace period; continued movement or re-touch cancels that release.
        for(var e:List.copyOf(pendingTouchReleases.entrySet()))if(now-e.getValue().at()>=TOUCH_RELEASE_GRACE){
            pendingTouchReleases.remove(e.getKey());releaseAutomation(e.getKey(),e.getValue().tick());
        }
        for(var e:List.copyOf(automationWrites.entrySet())){
            var active=e.getValue();
            if(automationWriteMode==StudioAutomationWrite.Mode.TOUCH&&!pendingTouchReleases.containsKey(active.source())&&!midiFeedback.touched(active.source())&&!uiAutomationTouches.contains(active.source())&&now-active.lastInput()>300_000_000L)endAutomationStroke(e.getKey(),tick,true);
            else {active.stroke().advance(tick);markDirty();}
        }
    }
    private void releaseAutomation(StudioMidiLearn.Source source,long tick){
        for(var e:List.copyOf(automationWrites.entrySet()))if(e.getValue().source().equals(source))endAutomationStroke(e.getKey(),tick,true);
    }
    private void endAutomationStroke(StudioAutomationWrite.Key key,long tick,boolean restoreAudio){
        var active=automationWrites.remove(key);if(active==null)return;
        var stroke=active.stroke();int old=stroke.finish(tick,project.songEnd());markDirty();publishAutomationOverrides();
        if(restoreAudio)monitorAutomation(stroke.track,stroke.lane,old);
        piano.repaint();
    }
    private void finishAutomationPass(long tick){
        for(var e:List.copyOf(automationWrites.entrySet())){
            var released=pendingTouchReleases.get(e.getValue().source());
            endAutomationStroke(e.getKey(),released==null?tick:Math.min(tick,released.tick()),false);
        }
        pendingTouchReleases.clear();uiAutomationTouches.clear();
        if(automationPassCheckpoint){automationPassCheckpoint=false;refreshDiagnostics();refreshStats();timeline.repaint();}
    }
    private void monitorAutomation(StudioProject.Track t,int cc,int value){monitorAutomation(t,cc,value,true);}
    private void monitorAutomation(StudioProject.Track t,int cc,int value,boolean refreshMix){
        try{if(refreshMix&&(cc==7||cc==10))audio.syncMix(project);if(!java.awt.GraphicsEnvironment.isHeadless())audio.monitorAutomation(project,t,cc,value);}
        catch(Exception e){message("MIDI automation monitor unavailable: "+e.getMessage());}
    }
    private void inputNote(ShortMessage m,long at,StudioRecording captured){inputNote(StudioMusicalRouting.Source.LEGACY,m,at,captured,0);}
    private void inputNote(ShortMessage m,long at,StudioRecording captured,long estimatedAgeNanos){inputNote(StudioMusicalRouting.Source.LEGACY,m,at,captured,estimatedAgeNanos);}
    private void inputNote(StudioMusicalRouting.Source source,ShortMessage m,long at,StudioRecording captured,long estimatedAgeNanos){
        if(audioInstruments.recordAudio(source.routeId()))return; // raw-only sources do not write or monitor translated MIDI
        var session=recordingSession;int cc=StudioAutomation.laneFor(m);
        if(drumLearn!=null&&drumLearn.route().equals(source.routeId())){drumLearn.capture().accept(m);return;}
        var kit=drumKits.get(source.routeId());
        if(kit!=null){
            if(automationWriteMode!=StudioAutomationWrite.Mode.READ)return;
            int command=m.getCommand();
            if(command!=ShortMessage.NOTE_ON&&command!=ShortMessage.NOTE_OFF&&!(command==ShortMessage.CONTROL_CHANGE&&(m.getData1()==120||m.getData1()==123)))return;
        }
        if(automationWriteMode!=StudioAutomationWrite.Mode.READ){
            if(options.recordControllers&&cc>=0&&cc!=64&&track!=null&&canWriteAutomation(track)){
                var control=new StudioMidiLearn.Source("composer-keyboard:"+source.id()+":"+m.getChannel()+":"+cc,StudioMidiLearn.Kind.CC,0,0);
                writeAutomation(control,track,cc,at,StudioAutomation.input(m),System.nanoTime());
            }
            return;
        }
        // Do not let a stale queued edge enter a different recording pass.
        if(captured!=session&&(captured!=null||session!=null))return;
        List<StudioRecording> takes=session==null?List.of():recordingPass!=null&&recordingPass.takes.getFirst()==session
            ?recordingPass.destinations(source,m.getChannel()):List.of(session);
        List<StudioProject.Track> targets=session!=null?takes.stream().map(s->s.track).toList():project.tracks.stream()
            .filter(t->t.armed&&t.musicalInput.matches(source,m.getChannel())).toList();
        if(kit!=null){takes=takes.stream().filter(t->t.track.instrument()==LotroInstrument.BASIC_DRUM).toList();targets=targets.stream().filter(t->t.instrument()==LotroInstrument.BASIC_DRUM).toList();}
        // Read monitors supported keyboard expression but does not store automation.
        if(kit==null&&cc>=0&&cc!=64){
            if(cc!=7&&cc!=10)for(var t:targets)monitorAutomation(t,cc,StudioAutomation.input(m));
            return;
        }
        for(var physical:inputSustain.accept(source,m)){
            var edge=kit==null?physical:kit.map(physical);if(edge==null)continue;
            for(var t:targets){
                boolean firstOrLast=inputSustain.monitor(source,t.id,edge);
                if(firstOrLast||kit!=null&&edge.on())try{
                    // A drum hit must retrigger even if another pad mapped to
                    // that sound is still held. Retain physical release counts.
                    if(!firstOrLast)audio.monitor(project,t,edge.pitch(),0,false);
                    audio.monitor(project,t,edge.pitch(),edge.velocity(),edge.on());
                }catch(Exception e){message("Input monitor unavailable: "+e.getMessage());}
            }
            for(var take:takes)take.accept(source,edge,at,estimatedAgeNanos);
            if(!takes.isEmpty()){markDirty();piano.repaint();timeline.repaint();}
        }
    }
    private void finishTake(long at){
        rawAudioTakes.stop(at);rawMeterTracks=Set.of();rawReplaceTracks=Set.of();
        var takes=activeTakes();recordingSession=null;recordingPass=null;recording=false;record.setText("● Record");inputSustain.clear();
        if(!takes.isEmpty()){
            for(var take:takes)take.finish(at);
            var first=takes.stream().filter(s->s.track.clips.contains(s.take)).findFirst().orElse(takes.getFirst());
            track=first.track;clip=first.track.clips.contains(first.take)?first.take:first.track.clips.stream().findFirst().orElse(null);
            chooseClips(clip==null?List.of():List.of(clip.id));project.pruneGroups();dirty=true;refreshAll();
        }
    }
    private void setTimeRange(long a,long b){
        a=Math.clamp(a,0,StudioProject.MAX_TICK);b=Math.clamp(b,0,StudioProject.MAX_TICK);if(a==b)return;timeRange=new StudioRecording.Range(Math.min(a,b),Math.max(a,b));timeline.repaint();piano.repaint();message("Time range: "+barBeat(timeRange.start())+" — "+barBeat(timeRange.end()));
    }
    private void rangeDialog(){
        if(recording)return;long a=timeRange==null?playhead:timeRange.start(),b=timeRange==null?Math.min(StudioProject.MAX_TICK,a+project.bar()):timeRange.end();
        var first=new JSpinner(new SpinnerNumberModel(a,0L,StudioProject.MAX_TICK,1L));var last=new JSpinner(new SpinnerNumberModel(b,0L,StudioProject.MAX_TICK,1L));
        var p=new JPanel(new GridLayout(0,2,6,6));p.add(new JLabel("Start tick"));p.add(first);p.add(new JLabel("End tick"));p.add(last);
        if(JOptionPane.showConfirmDialog(this,p,"Time range",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)try{first.commitEdit();last.commitEdit();setTimeRange((Long)first.getValue(),(Long)last.getValue());}catch(Exception e){error(e);}
    }
    private void selectRangeNotes(){if(timeRange==null){message("Select a time range first.");return;}selectedNotes.clear();for(var r:rollNotes())if(r.note().start()<timeRange.end()&&r.note().end()>timeRange.start())selectedNotes.add(r.note().id());refreshSelection();}
    private void eraseRange(){if(track==null||timeRange==null)return;var t=track;var r=timeRange;if(JOptionPane.showConfirmDialog(this,"Erase written notes within the range on "+t.name+"?","Erase time range",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)noteEdit(()->t.clips.forEach(c->StudioRecording.erase(c,r.start(),r.end())),"Time range erased.");}
    private void slipClip(){if(clip==null)return;var c=clip;Integer delta=integerPrompt("Slip clip","Move written notes within fixed clip boundaries (ticks).",0,-Math.toIntExact(StudioProject.MAX_TICK),Math.toIntExact(StudioProject.MAX_TICK));if(delta!=null){long offset=project.slipDelta(c,delta,snapGrid());if(offset!=0)noteEdit(()->project.slip(c,offset),"Clip notes slipped.");}}
    private void mixUpdate(StudioProject.Track t,boolean history,Runnable action){
        if(recording&&history){message("Stop recording before changing track state.");updateMixButtons();return;}
        if(history)checkpoint();action.run();audio.syncMix(project);refreshMixControls();refreshSelection();refreshDiagnostics();refreshStats();title();
    }
    /** Discrete surface actions and continuous knobs must invalidate the same controls. */
    private void refreshMixControls(){
        updateAllTracksModeButton();
        for(var f:trackFaders.values())f.sync();if(masterFader!=null)masterFader.sync();
        headers.repaint();mixer.repaint();
    }
    private void updateAllTracksModeButton(){if(allTracksModeButton!=null){allTracksModeButton.setText(allTracksRelative()?"All LEVEL":"All REL");allTracksModeButton.setEnabled(!project.tracks.isEmpty());}}
    private void updateMixButtons(){
        for(var t:project.tracks){var buttons=mixButtons.get(t.id);if(buttons!=null){buttons[2].setText(armLabel());buttons[2].setToolTipText(armTooltip(t));boolean[] states={t.mute,t.solo,trackArmActive(t)};
            for(int i=0;i<3;i++){
                var b=buttons[i];b.setSelected(states[i]);
                b.setBackground(states[i]?activeMixColor(i):UIManager.getColor("ToggleButton.background"));
                b.setForeground(states[i]?Color.WHITE:UIManager.getColor("ToggleButton.foreground"));

            }}}
        if(masterArmButton!=null){
            boolean visible=automationWriteMode==StudioAutomationWrite.Mode.MASTER;
            if(masterArmButton.isVisible()!=visible){masterArmButton.setVisible(visible);mixer.revalidate();}
            masterArmButton.setSelected(automationRouting.master(automationWriteMode));
            masterArmButton.setBackground(masterArmButton.isSelected()?ACTIVE_RED:UIManager.getColor("ToggleButton.background"));
        }
        headers.repaint();mixer.repaint();
    }
    private String armLabel(){return automationWriteMode==StudioAutomationWrite.Mode.READ?"R":"A";}
    private boolean trackArmActive(StudioProject.Track t){return automationWriteMode==StudioAutomationWrite.Mode.READ?t.armed:automationRouting.armed(project,t);}
    private String armTooltip(StudioProject.Track t){
        if(automationWriteMode==StudioAutomationWrite.Mode.READ)return "Arm musical MIDI note recording; set source/channel in MIDI Recording Routes";
        var leader=project.automationRoot(t);
        return leader!=null&&leader!=t?"Automation follows "+leader.name+"; toggle the leader's A arm":"Arm automation writing for this track and its followers";
    }
    private void armNote(StudioProject.Track t){if(recordArming)cancelCountIn();audio.stop();inputSustain.clear();t.armed=!t.armed;}
    private void toggleTrackArm(StudioProject.Track t){
        if(automationWriteMode==StudioAutomationWrite.Mode.READ){if(playing||recording||recordArming){message("Stop transport before changing note arms.");updateMixButtons();return;}mixUpdate(t,true,()->armNote(t));syncMidiFeedback();return;}
        if(playing||recording||recordArming||midiFeedback.anyTouched()){message("Stop transport and release faders before changing automation arms.");updateMixButtons();return;}
        automationRouting.toggle(project,t);updateMixButtons();refreshMixControls();syncMidiFeedback();
    }
    private void toggleMasterArm(){
        if(automationWriteMode!=StudioAutomationWrite.Mode.MASTER)return;
        if(playing||recording||recordArming||midiFeedback.anyTouched()){message("Stop transport and release faders before changing Master automation arm.");updateMixButtons();return;}
        automationRouting.masterArmed=!automationRouting.masterArmed;
        updateMixButtons();refreshMixControls();syncMidiFeedback();
        message(automationRouting.masterArmed?"Master A armed — master fader writes the selected lane to all tracks during playback.":"Master automation disarmed.");
    }
    private void automationFollowersDialog(StudioProject.Track selected){
        if(selected==null){message("Select an automation leader track first.");return;}
        if(playing||recording||recordArming||midiFeedback.anyTouched()){message("Stop transport and release faders before changing automation followers.");return;}
        var leader=project.automationRoot(selected);if(leader==null)return;
        JPanel panel=new JPanel(new BorderLayout(6,8));
        panel.add(new JLabel("<html>Choose tracks that mirror live automation writes from this leader.<br>Existing curves are preserved until a write pass; followers do not write independently.<br>Arm the leader's A button to record to the group.</html>"),BorderLayout.NORTH);
        JPanel rows=new JPanel(new GridLayout(0,1,2,4));var choices=new LinkedHashMap<StudioProject.Track,JCheckBox>();
        for(var t:project.tracks)if(t!=leader&&project.automationTargets(t).size()<=1){
            var other=project.automationRoot(t);String label=t.name+(other!=null&&other!=t&&other!=leader?" (currently follows "+other.name+")":"");
            var box=new JCheckBox(label,leader.id.equals(t.automationLeader));choices.put(t,box);rows.add(box);
        }
        if(choices.isEmpty()){message("No eligible follower tracks.");return;}
        var scroll=new JScrollPane(rows);scroll.setPreferredSize(new Dimension(350,Math.min(320,choices.size()*28+8)));panel.add(scroll);
        var copy=new JCheckBox("Copy existing leader curves now (replace matching lanes)");panel.add(copy,BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(this,panel,"Automation followers — "+leader.name,JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
            var followers=choices.entrySet().stream().filter(e->e.getValue().isSelected()).map(Map.Entry::getKey).toList();
            edit(()->{project.setAutomationFollowers(leader,followers);if(copy.isSelected())project.copyLeaderAutomation(leader,followers);},"Automation followers updated.");
            syncMidiFeedback();
        }
    }
    private JToggleButton[] mixControls(StudioProject.Track t){
        var buttons=new JToggleButton[]{toggle("M",t.mute,v->mixUpdate(t,true,()->t.mute=v)),toggle("S",t.solo,v->mixUpdate(t,true,()->t.solo=v)),toggle(armLabel(),trackArmActive(t),v->toggleTrackArm(t))};
        buttons[2].setToolTipText(armTooltip(t));
        for(int i=0;i<buttons.length;i++){
            String hex=String.format("#%06x",activeMixColor(i).getRGB()&0xffffff);
            buttons[i].putClientProperty("FlatLaf.style","selectedBackground: "+hex+"; selectedForeground: #ffffff");
        }
        return buttons;
    }
    private void createBus(){
        String name=JOptionPane.showInputDialog(this,"Name of logical mixer bus:","New bus");if(name!=null&&!name.isBlank())edit(()->{var bus=project.addBus(name);if(track!=null)track.busId=bus.id;},"Mixer bus created; selected track assigned.");
    }
    private void assignBus(StudioProject.Track t){
        List<Object> choices=new ArrayList<>();choices.add("Master (no bus)");choices.addAll(project.buses);
        Object current=project.bus(t);Object choice=JOptionPane.showInputDialog(this,"Route "+t.name+" to a mixer bus. Bus gain, mute and solo affect playback and exports.","Mixer routing",JOptionPane.PLAIN_MESSAGE,null,choices.toArray(),current==null?choices.getFirst():current);
        if(choice!=null)edit(()->t.busId=choice instanceof StudioProject.Bus b?b.id:null,"Mixer routing updated.");
    }
    private void manageBuses(){
        if(project.buses.isEmpty()){createBus();return;}
        var bus=(StudioProject.Bus)JOptionPane.showInputDialog(this,"Choose logical mixer bus","Mixer buses",JOptionPane.PLAIN_MESSAGE,null,project.buses.toArray(),project.buses.getFirst());if(bus==null)return;
        JPanel panel=new JPanel(new BorderLayout(8,8));var name=new JTextField(bus.name);panel.add(name,BorderLayout.NORTH);
        var list=new JPanel(new GridLayout(0,1));Map<StudioProject.Track,JCheckBox> checks=new LinkedHashMap<>();
        for(var t:project.tracks){var cb=new JCheckBox(t.name,bus.id.equals(t.busId));checks.put(t,cb);list.add(cb);}
        var scroll=new JScrollPane(list);scroll.setPreferredSize(new Dimension(300,Math.min(350,project.tracks.size()*30+10)));panel.add(scroll);var actions=new Object[]{"Apply membership","Delete bus","Cancel"};
        int choice=JOptionPane.showOptionDialog(this,panel,"Bus membership (checked tracks become members)",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,actions,actions[0]);
        if(choice==0){String n=name.getText().strip();if(n.isEmpty()||n.length()>120||project.buses.stream().anyMatch(b->b!=bus&&b.name.equalsIgnoreCase(n))){message("Invalid or duplicate bus name.");return;}edit(()->{bus.name=n;checks.forEach((t,cb)->{if(cb.isSelected())t.busId=bus.id;else if(bus.id.equals(t.busId))t.busId=null;});},"Mixer bus membership updated.");}
        if(choice==1&&JOptionPane.showConfirmDialog(this,"Delete this bus? Member tracks will route directly to master.","Delete mixer bus",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)edit(()->project.removeBus(bus),"Mixer bus deleted.");
    }
    final class BusStrip extends JPanel {
        BusStrip(StudioProject.Bus b){
            super(new BorderLayout(3,3));setBackground(new Color(0x2b3e48));setBorder(new EmptyBorder(4,7,3,7));setMinimumSize(new Dimension(110,148));setMaximumSize(new Dimension(110,Integer.MAX_VALUE));setPreferredSize(new Dimension(110,220));
            var title=new JLabel(b.name,JLabel.CENTER);title.setForeground(ACCENT);title.setToolTipText("Logical bus: "+b.name);
            var mute=toggle("M",b.mute,v->mixUpdate(null,true,()->b.mute=v));var solo=toggle("S",b.solo,v->mixUpdate(null,true,()->b.solo=v));
            mute.setToolTipText("Mute all member tracks");solo.setToolTipText("Solo all member tracks");
            JToggleButton[] bs={mute,solo};for(int i=0;i<bs.length;i++){final int index=i;var button=bs[i];
                button.putClientProperty("FlatLaf.style",String.format("selectedBackground: #%06x; selectedForeground: #ffffff",activeMixColor(i).getRGB()&0xffffff));
                Runnable paint=()->{button.setBackground(button.isSelected()?activeMixColor(index):UIManager.getColor("ToggleButton.background"));button.setForeground(button.isSelected()?Color.WHITE:UIManager.getColor("ToggleButton.foreground"));};
                button.addItemListener(e->paint.run());button.addActionListener(e->{if(recording)button.setSelected(index==0?b.mute:b.solo);});paint.run();}
            var top=new JPanel(new GridLayout(2,1));var row=new JPanel(new GridLayout(1,2,3,0));row.add(mute);row.add(solo);top.add(title);top.add(row);add(top,BorderLayout.NORTH);
            var slider=new JSlider(JSlider.VERTICAL,0,127,b.level);var value=new JLabel("Bus "+b.level,JLabel.CENTER);boolean[] changing={false};slider.addChangeListener(e->{if(recording){if(slider.getValue()!=b.level)slider.setValue(b.level);return;}if(!changing[0]){checkpoint();changing[0]=true;}b.level=slider.getValue();markDirty();value.setText("Bus "+b.level);audio.syncMix(project);if(!slider.getValueIsAdjusting()){changing[0]=false;refreshDiagnostics();refreshStats();timeline.repaint();}});
            add(slider);add(value,BorderLayout.SOUTH);
        }
    }
    // Keep existing Swing controls (and their meters/UI delegates) during
    // note, clip, tempo and other non-structural edits. Rebuild when the
    // identity, order, labels, routing, or meter configuration actually changes.
    private record MixerTrack(StudioProject.Track track,UUID id,String name,int color,int customColor,UUID busId,boolean drums){}
    private record MixerBus(StudioProject.Bus bus,String name,int level,boolean mute,boolean solo){}
    private record MixerLayout(List<MixerTrack> tracks,List<MixerBus> buses,boolean pcm,boolean isolated,Set<UUID> rawInputs){}
    private MixerLayout mixerLayout;
    private MixerLayout mixerLayout(){
        return new MixerLayout(project.tracks.stream().map(t->new MixerTrack(t,t.id,t.name,t.color,t.customColor,t.busId,t.drums)).toList(),
            project.buses.stream().map(b->new MixerBus(b,b.name,b.level,b.mute,b.solo)).toList(),options.pcmMonitor,options.perTrackPcm,audioMeterTracks);
    }
    private void refreshMixer(){
        audioMeterTracks=audioMeterTargets(audioInputLevels().keySet());
        if(!Objects.equals(mixerLayout,mixerLayout())){rebuildMixer();return;}
        // An unrelated editor command ends any previous relative baseline,
        // just as rebuilding the old controls did.
        for(var f:trackFaders.values()){f.changing=false;f.gesture=null;}
        if(masterFader!=null){masterFader.changing=false;masterFader.gesture=null;}
        refreshMixControls();
    }
    private void rebuildMixer(){
        mixer.removeAll();meters.clear();trackPcmMeters.clear();mixButtons.clear();trackFaders.clear();relativeTracks.retainAll(project.tracks.stream().map(t->t.id).toList());
        for(var t:project.tracks)mixer.add(new Strip(t));
        for(var b:project.buses)mixer.add(new BusStrip(b));mixer.add(new MasterStrip());mixer.add(Box.createHorizontalGlue());mixerLayout=mixerLayout();mixer.revalidate();mixer.repaint();
    }
    final class MixerPanel extends JPanel implements Scrollable {
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(800,230);}
        public int getScrollableUnitIncrement(Rectangle r,int o,int d){return 40;}
        public int getScrollableBlockIncrement(Rectangle r,int o,int d){return Math.max(40,r.width-80);}
        public boolean getScrollableTracksViewportWidth(){return getParent()!=null&&getPreferredSize().width<getParent().getWidth();}
        public boolean getScrollableTracksViewportHeight(){return true;}
    }
    final class Strip extends JPanel{
        Strip(StudioProject.Track t){
            super(new BorderLayout(3,2));setBackground(PANEL);setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,0,1,LINE),new EmptyBorder(4,7,3,7)));
            boolean pcmVisible=options.pcmMonitor&&options.perTrackPcm||audioMeterTracks.contains(t.id);
            int width=pcmVisible?176:140;setMinimumSize(new Dimension(width,148));setPreferredSize(new Dimension(width,220));setMaximumSize(new Dimension(width,Integer.MAX_VALUE));
            JPanel top=new JPanel(new BorderLayout());top.setBackground(PANEL);JLabel name=new JLabel(t.name,JLabel.CENTER);name.setForeground(trackColor(t));name.setFont(name.getFont().deriveFont(Font.BOLD));name.setToolTipText(t.name);
            name.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){selectTrack(t);if(SwingUtilities.isRightMouseButton(e)){var menu=new JPopupMenu();var followers=new JMenuItem("Automation followers…");followers.addActionListener(a->automationFollowersDialog(t));menu.add(followers);menu.show(name,e.getX(),e.getY());}else if(e.getClickCount()==2)renameTrack(t);}});
            top.add(name,BorderLayout.NORTH);var b=mixControls(t);mixButtons.put(t.id,b);JPanel row=new JPanel(new GridLayout(1,3,3,0));row.setBackground(PANEL);
            for(var button:b){button.setMargin(new Insets(1,1,1,1));row.add(button);}top.add(row);add(top,BorderLayout.NORTH);
            JPanel center=new JPanel(new BorderLayout(4,0));center.setBackground(PANEL);JPanel panPanel=new JPanel(new BorderLayout());panPanel.setBackground(PANEL);panPanel.setPreferredSize(new Dimension(55,58));
            PanKnob pan=new PanKnob(t);panPanel.add(pan,BorderLayout.NORTH);center.add(panPanel,BorderLayout.WEST);
            MixFader fader=new MixFader(t);trackFaders.put(t.id,fader);
            JPanel modeRow=new JPanel(new FlowLayout(FlowLayout.CENTER,0,0));modeRow.setOpaque(false);modeRow.add(fader.mode);panPanel.add(modeRow,BorderLayout.CENTER);center.add(fader.slider,BorderLayout.CENTER);VelocityMeter vm=new VelocityMeter();meters.put(t.id,vm);if(pcmVisible){var pcm=new StereoMeter();pcm.setToolTipText("Isolated track PCM peak/RMS in dBFS, after track/bus/master gain and pan.");trackPcmMeters.put(t.id,pcm);var right=new JPanel(new FlowLayout(FlowLayout.LEFT,0,0));right.setLayout(new BorderLayout(2,0));right.setOpaque(false);right.add(vm,BorderLayout.WEST);right.add(pcm,BorderLayout.CENTER);center.add(right,BorderLayout.EAST);}else center.add(vm,BorderLayout.EAST);center.add(fader.value,BorderLayout.SOUTH);add(center);
            JPanel foot=new JPanel(new BorderLayout());foot.setBackground(trackColor(t));JLabel subtitle=new JLabel(project.bus(t)==null?String.format("TRACK %02d",project.trackNumber(t)):String.format("%02d · %s",project.trackNumber(t),project.bus(t).name),JLabel.CENTER);subtitle.setForeground(contrast(trackColor(t)));subtitle.setToolTipText((project.portCount()>1?"MIDI port "+(project.port(t)+1)+", channel ":"MIDI channel ")+(project.channel(t)+1)+(t.drums?" (GM drums)":""));subtitle.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(SwingUtilities.isRightMouseButton(e)||e.getClickCount()==2)chooseTrackColor(t);}});foot.add(subtitle);add(foot,BorderLayout.SOUTH);
        }
    }
    final class MasterStrip extends JPanel{
        MasterStrip(){
            super(new BorderLayout());setBackground(new Color(0x2d4051));setBorder(new EmptyBorder(5,9,5,9));setMinimumSize(new Dimension(110,148));setMaximumSize(new Dimension(110,Integer.MAX_VALUE));setPreferredSize(new Dimension(110,210));
            JLabel title=new JLabel("MASTER",JLabel.CENTER);title.setForeground(ACCENT);title.setFont(title.getFont().deriveFont(Font.BOLD));
            masterFader=new MixFader(null);JPanel top=new JPanel();top.setLayout(new BoxLayout(top,BoxLayout.Y_AXIS));top.setOpaque(false);title.setAlignmentX(Component.CENTER_ALIGNMENT);top.add(title);top.add(masterFader.mode);allTracksModeButton=btn("All REL",StudioFrame.this::toggleAllRelativeMode);allTracksModeButton.setMargin(new Insets(1,2,1,2));allTracksModeButton.setAlignmentX(Component.CENTER_ALIGNMENT);allTracksModeButton.setToolTipText("Switch every track between Level and REL; master mode stays independent.");top.add(allTracksModeButton);updateAllTracksModeButton();masterArmButton=toggle("A",automationRouting.master(automationWriteMode),v->toggleMasterArm());masterFader.mode.setAlignmentX(Component.CENTER_ALIGNMENT);masterArmButton.setAlignmentX(Component.CENTER_ALIGNMENT);masterArmButton.setToolTipText("Arm Master automation broadcast to all tracks");masterArmButton.putClientProperty("FlatLaf.style","selectedBackground: #e85b69; selectedForeground: #ffffff");masterArmButton.setVisible(automationWriteMode==StudioAutomationWrite.Mode.MASTER);top.add(masterArmButton);add(top,BorderLayout.NORTH);
            add(masterFader.slider);stereoMeter.setVisible(options.pcmMonitor);add(stereoMeter,BorderLayout.EAST);add(masterFader.value,BorderLayout.SOUTH);
        }
    }
    final class StereoMeter extends JComponent{
        StudioPcm.Level level;boolean input;
        boolean setLevel(StudioPcm.Level value){if(Objects.equals(level,value))return false;level=value;repaint();return true;}
        StereoMeter(){setPreferredSize(new Dimension(36,110));setToolTipText("Actual stereo master output: dBFS peak bars and RMS ticks (−60 to 0 dBFS). Velocity meters remain separate.");}
        @Override protected void paintComponent(Graphics gr){
            var g=graphics(gr);int h=Math.max(1,getHeight()-17);g.setColor(BG);g.fillRect(0,0,getWidth(),getHeight());g.setFont(getFont().deriveFont(9f));
            for(int i=0;i<2;i++){int x=3+i*16;double peak=level==null?-120:i==0?level.leftPeak():level.rightPeak(),rms=level==null?-120:i==0?level.leftRms():level.rightRms();
                int ph=(int)Math.round(h*Math.clamp((peak+60)/60,0,1)),rh=(int)Math.round(h*Math.clamp((rms+60)/60,0,1));g.setColor(LINE);g.fillRect(x,0,12,h);g.setColor(peak>=-1?ACTIVE_RED:peak>=-6?GOLD:ACCENT);g.fillRect(x,h-ph,12,ph);g.setColor(Color.WHITE);if(rh>0)g.drawLine(x,h-rh,x+11,h-rh);g.setColor(DIM);g.drawString(input?(i==0?"I":"N"):(i==0?"L":"R"),x+3,getHeight()-4);}
            g.dispose();
        }
    }
    /** Gray = conventional CC7/level; green = scale written note velocities. */
    final class MixFader{
        final StudioProject.Track target;
        final JSlider slider=new JSlider(JSlider.VERTICAL,0,127,100);
        final JLabel value=new JLabel("",JLabel.CENTER);
        final JToggleButton mode=new JToggleButton("REL");
        boolean syncing,changing;
        StudioVelocity gesture;
        MixFader(StudioProject.Track target){
            this.target=target;slider.setOpaque(false);value.setForeground(DIM);
            mode.setMargin(new Insets(1,1,1,1));mode.setPreferredSize(new Dimension(54,24));mode.setFocusable(false);mode.putClientProperty("FlatLaf.style","selectedBackground: #297a54; selectedForeground: #ffffff");
            mode.setSelected(relative());mode.addActionListener(e->{
                if(!setRelativeMode(target,mode.isSelected()))mode.setSelected(relative());
            });
            slider.addChangeListener(e->changed());sync();
        }
        boolean masterAutomation(){return target==null&&automationWriteMode==StudioAutomationWrite.Mode.MASTER;}
        boolean trackAutomation(){return target!=null&&playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ;}
        boolean relative(){return !masterAutomation()&&relativeMode(target);}
        Collection<StudioProject.Track> tracks(){return target==null?project.tracks:List.of(target);}
        int current(){
            if(masterAutomation())return masterAutomationValue(playing?audio.tick():playhead);
            if(trackAutomation())return target.controlAt(7,Math.max(0,audio.tick()));
            return relative()?StudioVelocity.peak(tracks()):target==null?project.masterLevel:target.level;
        }
        void sync(){
            if(changing)return;syncing=true;
            try{boolean auto=masterAutomation()||trackAutomation(),rel=!auto&&relative();mode.setSelected(rel);mode.setText(masterAutomation()?"AUTO":rel?"REL":"LEVEL");int v=current();slider.setMinimum(rel&&v>0?1:0);slider.setValue(v);
                mode.setEnabled(!auto);slider.setEnabled(auto?canWriteAutomation(target):!rel||v>0);
                mode.setToolTipText(auto?"Automation: arm A to write during playback.":"Level / relative note velocity");
                slider.setToolTipText(auto?(masterAutomation()?StudioAutomation.label(selectedSurfaceLane())+" — all tracks":"Track volume automation")+" · "+v:rel?"Loudest written note velocity: "+v:"Level (affects playback and export): "+v);
                value.setText((masterAutomation()?"Auto ":rel?"Vel ":"Level ")+v);
            }finally{syncing=false;}
        }
        void changed(){
            if(syncing)return;
            int v=slider.getValue();
            if(masterAutomation()||trackAutomation()){
                if(canWriteAutomation(target)){int cc=masterAutomation()?selectedSurfaceLane():7;uiAutomationChange(target,cc,(int)Math.round(v*StudioAutomation.max(cc)/127.0),slider.getValueIsAdjusting());value.setText((masterAutomation()?"Auto ":"Level ")+v);}
                else sync();
                return;
            }
            if(recording&&relative()){sync();return;}
            if(!changing){
                if(v==current())return;
                if(relative()){if(playing&&!canLiveEdit())pauseTransport();gesture=new StudioVelocity(tracks());if(gesture.maximum==0){sync();return;}}
                if(!recording)checkpoint();changing=true;
            }
            if(relative()){
                gesture.apply(v);markDirty();queueLivePlayback();value.setText("Vel "+v);piano.repaint();timeline.repaint();
            }else{if(target==null)project.masterLevel=v;else target.level=v;markDirty();value.setText("Level "+v);audio.syncMix(project);}
            if(!slider.getValueIsAdjusting()){
                boolean rel=relative();changing=false;gesture=null;sync();
                if(rel){if(livePlaybackPending)refreshLivePlayback();refreshSelection();for(var f:trackFaders.values())f.sync();if(masterFader!=null)masterFader.sync();message("Written note velocities scaled.");}
                if(!rel)refreshDiagnostics();refreshStats();timeline.repaint();
            }
        }
    }
    final class PanKnob extends JComponent{
        final StudioProject.Track t;int start,y;boolean changed;
        PanKnob(StudioProject.Track t){
            this.t=t;setPreferredSize(new Dimension(90,58));setToolTipText("Drag vertically to pan; double-click center.");
            MouseAdapter mouse=new MouseAdapter(){
                public void mousePressed(MouseEvent e){if(e.getClickCount()==2){if(auto()){if(canWriteAutomation(t))uiAutomationChange(t,10,64,false);}else mixUpdate(t,true,()->t.pan=64);repaint();return;}start=panValue();y=e.getY();changed=false;}
                public void mouseDragged(MouseEvent e){int v=Math.clamp(start+(y-e.getY())*2,0,127);if(auto()){if(canWriteAutomation(t))uiAutomationChange(t,10,v,true);repaint();return;}if(v==t.pan)return;if(!changed){if(!recording)checkpoint();changed=true;}t.pan=v;markDirty();audio.syncMix(project);repaint();headers.repaint();}
                public void mouseReleased(MouseEvent e){if(auto())uiAutomationRelease(t,10);}
            };addMouseListener(mouse);addMouseMotionListener(mouse);
        }
        boolean auto(){return playing&&automationWriteMode!=StudioAutomationWrite.Mode.READ;}
        int panValue(){return auto()?t.controlAt(10,Math.max(0,audio.tick())):t.pan;}
        @Override protected void paintComponent(Graphics gr){
            Graphics2D g=graphics(gr);int x=getWidth()/2,y=25,r=17;
            g.setColor(new Color(0x111a22));g.fillOval(x-r,y-r,r*2,r*2);g.setStroke(new BasicStroke(2));g.setColor(LINE);g.drawOval(x-r,y-r,r*2,r*2);
            int pan=panValue();double angle=Math.toRadians(-135+pan/127.0*270-90);g.setColor(ACCENT);g.setStroke(new BasicStroke(2.6f));g.drawLine(x,y,x+(int)(Math.cos(angle)*(r-4)),y+(int)(Math.sin(angle)*(r-4)));
            String text=pan==64?"PAN  C":"PAN  "+(pan<64?"L "+Math.round((64-pan)*100f/64):"R "+Math.round((pan-64)*100f/63));g.setFont(getFont().deriveFont(10f));g.setColor(DIM);g.drawString(text,x-g.getFontMetrics().stringWidth(text)/2,54);g.dispose();
        }
    }
    final class VelocityMeter extends JComponent{
        double value;int peak;long expiry;
        VelocityMeter(){setPreferredSize(new Dimension(28,120));setToolTipText("MIDI note velocity (0–127), with configurable peak hold. Not audio dB.");}
        void pulse(int attack,int held,long now){
            double previous=value;int previousPeak=peak;
            if(now>=expiry)peak=0;
            if(attack>0&&attack>=peak&&options.peakMillis>0){peak=attack;expiry=now+options.peakMillis*1_000_000L;}
            if(options.peakMillis==0)peak=0;
            value=options.holdSustain&&held>0?held:Math.max(attack,value*.83);if(value<.01)value=0;if(Double.compare(previous,value)!=0||previousPeak!=peak)repaint();
        }
        @Override protected void paintComponent(Graphics gr){
            Graphics2D g=graphics(gr);int h=getHeight()-9,w=11;int count=Math.max(1,h/7);
            for(int i=0;i<count;i++){
                double fraction=(i+1)/(double)count;g.setColor(fraction*127<=value?(fraction>.86?GOLD:ACCENT):new Color(0x34414c));
                g.fillRoundRect(2,getHeight()-5-(i+1)*h/count,w,Math.max(2,h/count-2),2,2);
            }
            if(peak>0){int y=getHeight()-5-(int)Math.round(peak*h/127.0);g.setColor(Color.WHITE);g.fillRect(1,Math.max(0,y),13,2);}
            g.setColor(DIM);g.setFont(getFont().deriveFont(9f));g.drawString("127",14,10);g.drawString("0",15,getHeight()-4);g.dispose();
        }
    }
    static Graphics2D graphics(Graphics g){
        Graphics2D a=(Graphics2D)g.create();a.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        a.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);return a;
    }
    private static final String[] MIDI_PITCH_CLASSES={"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"};
    private static final String[] MIDI_PITCH_NAMES=new String[128];
    static{for(int i=0;i<MIDI_PITCH_NAMES.length;i++)MIDI_PITCH_NAMES[i]=MIDI_PITCH_CLASSES[i%12]+(i/12-1);}
    static String pitchName(int pitch){return pitch>=0&&pitch<128?MIDI_PITCH_NAMES[pitch]:MIDI_PITCH_CLASSES[Math.floorMod(pitch,12)]+(Math.floorDiv(pitch,12)-1);}
    static String limited(Graphics2D g,String text,int width){if(g.getFontMetrics().stringWidth(text)<=width)return text;String s=text;while(!s.isEmpty()&&g.getFontMetrics().stringWidth(s+"…")>width)s=s.substring(0,s.length()-1);return s+"…";}
    static String compactName(String name){return StudioTrackNames.compact(name,false);}
    static final int RULER=47,ROW=59,HEAD=220,AUDIO_HEADER=23,AUDIO_LANE=59;
    private record AudioLaneCache(List<StudioAudioClip> clips,List<?> tempos,List<StudioAudioLanes.Lane> lanes){}
    private final Map<StudioProject.Track,AudioLaneCache> audioLaneCache=new WeakHashMap<>();
    int midiHeight(StudioProject.Track t){return t.midiCollapsed?29:ROW;}
    List<StudioAudioLanes.Lane> audioLanes(StudioProject.Track t){
        if(t.audioClips.isEmpty())return List.of();
        var cached=audioLaneCache.get(t);
        if(cached==null||!cached.clips().equals(t.audioClips)||!cached.tempos().equals(project.tempos)){
            cached=new AudioLaneCache(List.copyOf(t.audioClips),List.copyOf(project.tempos),StudioAudioLanes.layout(t.audioClips,c->c.end(project)));audioLaneCache.put(t,cached);
        }
        return cached.lanes();
    }
    List<StudioAudioLanes.Lane> visibleAudioLanes(StudioProject.Track t){return t.audioCollapsed?List.of():audioLanes(t);}
    int rowHeight(StudioProject.Track t){return midiHeight(t)+(t.audioClips.isEmpty()||t.audioCollapsed?0:AUDIO_HEADER+visibleAudioLanes(t).size()*AUDIO_LANE);}
    void foldAudio(StudioProject.Track t){
        if(t.audioClips.isEmpty()||projectSave!=null)return;
        t.audioCollapsed=!t.audioCollapsed;
        if(t.audioCollapsed&&t==track&&timeline.selectedAudio!=null)timeline.selectedAudio=null;
        markDirty();headers.revalidate();timeline.revalidate();timelineScroll.revalidate();headers.repaint();timeline.repaint();
    }
    int rowTop(int i){int y=RULER;for(int n=0;n<i&&n<project.tracks.size();n++)y+=rowHeight(project.tracks.get(n));return y;}
    int rowAt(int y){if(y<RULER)return -1;int top=RULER;for(int n=0;n<project.tracks.size();n++){top+=rowHeight(project.tracks.get(n));if(y<top)return n;}return project.tracks.size();}
    int rowsHeight(){return Math.max(RULER+29,rowTop(project.tracks.size()));}
    void fold(StudioProject.Track t){
        if(projectSave!=null)return;
        if(t==null){if(project.tracks.isEmpty())return;boolean all=project.tracks.stream().allMatch(k->k.midiCollapsed);project.tracks.forEach(k->k.midiCollapsed=!all);}
        else t.midiCollapsed=!t.midiCollapsed;
        markDirty();headers.revalidate();timeline.revalidate();timelineScroll.revalidate();headers.repaint();timeline.repaint();
    }
    // In compact mode both small controls fit in the original 29-pixel row.
    int audioFoldTop(StudioProject.Track t){return t.midiCollapsed?15:29;}
    boolean audioFoldHit(StudioProject.Track t,int x,int relative){
        return !t.audioClips.isEmpty()&&x>=0&&x<18&&relative>=audioFoldTop(t)&&relative<midiHeight(t);
    }
    int rulerTop(){return timelineScroll.getViewport().getViewPosition().y;}
    long graphDuration(){return Math.max(1,Math.max(project.songEnd(),totalPolyphony.points().isEmpty()?0:totalPolyphony.points().lastKey()));}
    void jumpToPeak(){
        if(totalPolyphony.peak()==0){message("No audible notes.");return;}
        seek(totalPolyphony.peakTick());followViewport(timelineScroll,timeline.x(playhead),0);
        if(inRoll(playhead))followViewport(pianoScroll,piano.x(playhead),piano.KEY);
        message("Peak polyphony: "+totalPolyphony.peak()+" / 64 at "+barBeat(playhead));
    }
    final class TotalPolyphonyGraph extends JComponent{
        StudioStats.Polyphony rendered;long renderedDuration;int[] bins;
        final JButton peakButton=btn("Peak",StudioFrame.this::jumpToPeak);
        TotalPolyphonyGraph(){
            setPreferredSize(new Dimension(240,70));setMinimumSize(new Dimension(100,62));setLayout(null);peakButton.setMargin(new Insets(0,4,0,4));peakButton.setToolTipText("Jump to first peak audible polyphony");add(peakButton);
            setToolTipText("Estimated LOTRO audible voices (sample ring-out and release); click or drag to seek.");
            MouseAdapter mouse=new MouseAdapter(){
                long at(MouseEvent e){return Math.round(Math.clamp((e.getX()-45)/(double)Math.max(1,getWidth()-55),0,1)*graphDuration());}
                public void mousePressed(MouseEvent e){if(!runMouseCommand(e)&&SwingUtilities.isLeftMouseButton(e))beginRulerDrag(at(e));}
                public void mouseDragged(MouseEvent e){if(rulerDragging)moveRulerDrag(at(e));}
                public void mouseReleased(MouseEvent e){if(rulerDragging){moveRulerDrag(at(e));endRulerDrag();}}
            };addMouseListener(mouse);addMouseMotionListener(mouse);
        }
        @Override public void doLayout(){peakButton.setBounds(268,0,50,20);}
        @Override protected void paintComponent(Graphics gr){
            Graphics2D g=graphics(gr);int w=getWidth(),h=getHeight(),left=45,right=w-10,base=h-8,top=22;
            g.setColor(PANEL);g.fillRect(0,0,w,h);if(right<=left||base<=top){g.dispose();return;}
            var data=totalPolyphony;int max=data.peak()>48?Math.max(64,data.peak()):Math.max(8,Math.ceilDiv(data.peak(),8)*8);long duration=graphDuration();
            g.setFont(getFont().deriveFont(10f));g.setColor(TEXT);g.drawString("TOTAL POLYPHONY  •  "+data.at(playhead)+" now  •  "+data.peak()+"/64 peak",8,14);
            g.setColor(DIM);g.drawString(Integer.toString(max),9,top+9);g.drawString("0",9,base);
            g.setColor(LINE);g.drawLine(left,top,right,top);g.drawLine(left,base,right,base);
            // Preserve narrow spikes at zoomed-out scales by taking a maximum per pixel.
            if(rendered!=data||renderedDuration!=duration||bins==null||bins.length!=right-left){
                rendered=data;renderedDuration=duration;bins=new int[right-left];int prior=0;long from=0;
                for(var point:data.points().entrySet()){
                    long to=point.getKey();int a=(int)Math.clamp(from*bins.length/duration,0,bins.length-1),b=(int)Math.clamp(to*bins.length/duration,0,bins.length);
                    if(to>from)for(int i=a;i<Math.max(a+1,b);i++)bins[i]=Math.max(bins[i],prior);
                    from=to;prior=point.getValue();
                }
            }
            if(max>=64){int limitY=base-(int)Math.round(64*(base-top)/(double)max);g.setColor(ACTIVE_RED);g.drawLine(left,limitY,right,limitY);}for(int i=0;i<bins.length;i++)if(bins[i]>0){g.setColor(bins[i]>64?ACTIVE_RED:ACCENT);int height=Math.max(1,(int)Math.round(bins[i]*(base-top)/(double)max));g.drawLine(left+i,base,left+i,base-height);}
            int cursor=left+(int)Math.round(Math.clamp(playhead/(double)duration,0,1)*(right-left));g.setColor(GOLD);g.drawLine(cursor,top,cursor,base);g.dispose();
        }
    }
    final class TrackHeaders extends JComponent{
        StudioProject.Track reorderSource;int reorderTarget=-1;boolean foldPressed;
        TrackHeaders(){
            setOpaque(true);
            setFocusable(true);setToolTipText("Click +/- to fold MIDI or audio take lanes independently; drag the track number to reorder.");
            MouseAdapter mouse=new MouseAdapter(){
                public void mousePressed(MouseEvent e){
                    requestFocusInWindow();if(recording||runMouseCommand(e))return;if(e.getY()<rulerTop()+RULER){if(SwingUtilities.isLeftMouseButton(e)&&e.getX()>getWidth()-30)fold(null);return;}int i=rowAt(e.getY());if(i<0||i>=project.tracks.size())return;
                    var t=project.tracks.get(i);int relative=e.getY()-rowTop(i),main=midiHeight(t);
                    if(SwingUtilities.isLeftMouseButton(e)&&audioFoldHit(t,e.getX(),relative)){foldAudio(t);return;}
                    if(relative>=main){
                        int lane=(relative-main-AUDIO_HEADER)/AUDIO_LANE;var lanes=visibleAudioLanes(t);
                        if(relative>=main+AUDIO_HEADER&&lane>=0&&lane<lanes.size()&&SwingUtilities.isLeftMouseButton(e)){
                            var items=lanes.get(lane).clips();var chosen=items.stream().filter(c->c.start()<=playhead&&playhead<c.end(project)).findFirst().orElse(items.getFirst());
                            select(t,null);if(track==t&&clip==null){timeline.selectedAudio=chosen.id();timeline.repaint();repaint();}
                        }
                        return;
                    }
                    if(SwingUtilities.isLeftMouseButton(e)&&e.getX()<18){reorderSource=t;reorderTarget=i;foldPressed=true;return;}selectTrack(t);
                    if(SwingUtilities.isRightMouseButton(e)){
                        JPopupMenu menu=new JPopupMenu();
                        JMenuItem rename=new JMenuItem("Rename track");rename.addActionListener(a->renameTrack(t));menu.add(rename);
                        JMenuItem route=new JMenuItem("Assign to mixer bus…");route.addActionListener(a->assignBus(t));menu.add(route);
                        JMenuItem followers=new JMenuItem("Automation followers…");followers.addActionListener(a->automationFollowersDialog(t));menu.add(followers);
                        JMenuItem transpose=new JMenuItem("Transpose track…");transpose.addActionListener(a->transposeDialog(t.clips,"track"));menu.add(transpose);
                        JMenuItem color=new JMenuItem("Track color…");color.addActionListener(a->chooseTrackColor(t));menu.add(color);
                        JMenuItem resetColor=new JMenuItem("Reset track color");resetColor.addActionListener(a->resetTrackColor(t));menu.add(resetColor);
                        JMenuItem duplicate=new JMenuItem("Duplicate track");duplicate.addActionListener(a->duplicateTrack());menu.add(duplicate);
                        JMenuItem up=new JMenuItem("Move up");up.addActionListener(a->reorderTrack(-1));menu.add(up);
                        JMenuItem down=new JMenuItem("Move down");down.addActionListener(a->reorderTrack(1));menu.add(down);
                        JMenuItem delete=new JMenuItem("Delete track");delete.addActionListener(a->removeTrack(t));menu.add(delete);menu.show(TrackHeaders.this,e.getX(),e.getY());return;
                    }
                    int rowY=e.getY()-rowTop(i);boolean compact=midiHeight(t)<ROW;int buttonStart=compact?getWidth()-72:27,buttonWidth=compact?23:31;
                    if(SwingUtilities.isLeftMouseButton(e)&&rowY<31&&e.getX()<41){reorderSource=t;reorderTarget=i;}
                    else if((compact||rowY>31)&&e.getX()>=buttonStart&&e.getX()<buttonStart+3*buttonWidth){
                        int b=(e.getX()-buttonStart)/buttonWidth;if(b==0)mixUpdate(t,true,()->t.mute=!t.mute);else if(b==1)mixUpdate(t,true,()->t.solo=!t.solo);else if(b==2)toggleTrackArm(t);
                    }else if(e.getClickCount()==2)renameTrack(t);
                }
                public void mouseDragged(MouseEvent e){
                    if(reorderSource!=null){reorderTarget=Math.clamp(rowAt(e.getY()),0,project.tracks.size()-1);repaint();}
                }
                public void mouseReleased(MouseEvent e){
                    var source=reorderSource;int target=reorderTarget;boolean wasFold=foldPressed;foldPressed=false;reorderSource=null;reorderTarget=-1;
                    if(wasFold&&source!=null&&target==project.tracks.indexOf(source)){fold(source);return;}
                    if(source!=null&&target>=0&&target!=project.tracks.indexOf(source))edit(()->project.moveTrack(source,target),"Track reordered.");
                    else repaint();
                }
            };addMouseListener(mouse);addMouseMotionListener(mouse);
        }
        @Override public Dimension getPreferredSize(){return new Dimension(HEAD,rowsHeight());}
        @Override public String getToolTipText(MouseEvent e){
            if(e.getY()<rulerTop()+RULER)return "Fold or expand all MIDI track areas";
            int row=rowAt(e.getY());if(row<0||row>=project.tracks.size())return "Tracks";
            var t=project.tracks.get(row);int relative=e.getY()-rowTop(row),y=relative-midiHeight(t);
            if(audioFoldHit(t,e.getX(),relative))return "Show / hide audio take lanes (does not mute playback)";
            if(y>=0&&y<AUDIO_HEADER)return "Audio takes";
            if(y>=AUDIO_HEADER){var lanes=visibleAudioLanes(t);int i=(y-AUDIO_HEADER)/AUDIO_LANE;if(i<lanes.size())return lanes.get(i).source();}
            return t.name+" — drag number to reorder";
        }
        @Override protected void paintComponent(Graphics gr){
            var g=graphics(gr);g.setColor(PANEL);g.fillRect(0,0,getWidth(),getHeight());g.setColor(new Color(0x263746));g.fillRect(0,0,getWidth(),RULER);
            g.setColor(DIM);g.setFont(getFont().deriveFont(Font.BOLD,11));g.drawString("TRACKS   /   "+project.tracks.size(),13,19);g.drawString("NAME   •   MUTE   SOLO   ARM",13,36);
            for(int i=0;i<project.tracks.size();i++){
                var t=project.tracks.get(i);int y=rowTop(i),h=rowHeight(t);if(!g.getClipBounds().intersects(0,y,getWidth(),h))continue;int main=midiHeight(t);boolean compact=main<ROW;
                g.setColor(t==track?new Color(0x34495b):PANEL);g.fillRect(0,y,getWidth(),h-1);
                g.setColor(trackColor(t));g.fillRect(0,y,4,h-1);g.setFont(getFont().deriveFont(Font.BOLD,11));g.drawString(compact?"+":"−",6,y+(compact?12:19));g.drawString(String.format("%02d",i+1),19,y+19);
                g.setColor(TEXT);g.drawString(limited(g,compact?compactName(t.name):t.name,getWidth()-(compact?116:48)),42,y+19);
                g.setFont(getFont().deriveFont(10f));
                if(!compact){
                    String sub=audio.isLotro()?t.instrument().friendlyName:t.drums?"DRUMS":String.valueOf(MidiInstrument.fromId(t.program));g.setColor(DIM);
                    if(!showTrackPolyphony)g.drawString(limited(g,sub,88),129,y+47);
                    else{var meter=polyphony.get(t.id);int count=meter==null?0:meter.at(playhead),peak=meter==null?0:meter.peak();
                        for(int k=0;k<6;k++){g.setColor(k<count?(count>6?ACTIVE_RED:trackColor(t)):LINE);g.fillRect(130+k*13,y+32,10,6);}
                        g.setColor(count>6?GOLD:DIM);g.drawString("P "+count+"/6 · max "+peak,129,y+51);}
                }
                String[] names={"M","S",armLabel()};boolean[] active={t.mute,t.solo,trackArmActive(t)};
                for(int j=0;j<3;j++){int x=compact?getWidth()-72+j*23:27+j*31,by=compact?4:32,bw=compact?21:26;g.setColor(active[j]?activeMixColor(j):new Color(0x182430));g.fillRoundRect(x,y+by,bw,21,6,6);g.setColor(active[j]?Color.WHITE:DIM);g.drawString(names[j],x+(bw-7)/2,y+by+15);}
                if(!t.audioClips.isEmpty()){
                    g.setColor(new Color(0x72c9ce));g.setFont(getFont().deriveFont(Font.BOLD,11));
                    g.drawString(t.audioCollapsed?"+":"−",6,y+(compact?25:46));
                }
                if(!t.audioClips.isEmpty()&&!t.audioCollapsed){
                    int ay=y+main;g.setColor(new Color(0x263f48));g.fillRect(4,ay,getWidth()-4,AUDIO_HEADER);
                    g.setColor(new Color(0x72c9ce));g.setFont(getFont().deriveFont(Font.BOLD,11));
                    g.drawString("Audio takes ("+audioLanes(t).size()+")",13,ay+16);
                    int index=0;for(var lane:visibleAudioLanes(t)){
                        int ly=ay+AUDIO_HEADER+index*AUDIO_LANE;
                        boolean selected=lane.clips().stream().anyMatch(c->c.id().equals(timeline.selectedAudio));
                        g.setColor(selected?new Color(0x31535d):new Color(0x20343e));g.fillRect(4,ly,getWidth()-4,AUDIO_LANE-1);
                        g.setColor(new Color(0x72c9ce));g.setFont(getFont().deriveFont(Font.BOLD,10));g.drawString("TAKE "+(++index),13,ly+17);
                        g.setColor(TEXT);g.drawString(limited(g,lane.name(),getWidth()-25),13,ly+33);
                        g.setColor(DIM);long muted=lane.clips().stream().filter(StudioAudioClip::muted).count();
                        g.drawString(lane.clips().size()+" clip(s)"+(muted==0?"":" · "+muted+" muted"),13,ly+48);
                        g.setColor(LINE);g.drawLine(4,ly+AUDIO_LANE-1,getWidth(),ly+AUDIO_LANE-1);
                    }
                }
                g.setColor(LINE);g.drawLine(0,y+h-1,getWidth(),y+h-1);
            }
            if(reorderSource!=null&&reorderTarget>=0){g.setColor(GOLD);g.fillRect(0,rowTop(reorderTarget),getWidth(),3);}
            int top=rulerTop();g.setColor(new Color(0x263746));g.fillRect(0,top,getWidth(),RULER);
            g.setColor(DIM);g.setFont(getFont().deriveFont(Font.BOLD,11));g.drawString("TRACKS   /   "+project.tracks.size(),13,top+19);g.drawString("NAME   •   MUTE   SOLO   ARM",13,top+36);
            g.setColor(LINE);g.fillRoundRect(getWidth()-27,top+6,22,22,5,5);g.setColor(TEXT);g.drawString(project.tracks.stream().allMatch(t->t.midiCollapsed)?"+":"−",getWidth()-20,top+22);
            g.dispose();
        }
    }
    static int edgeStep(int pointer,int low,int high){
        final int margin=24;
        if(high-low<margin*2)return 0;
        if(pointer<low+margin)return -Math.clamp(4+(low+margin-pointer)*2,4,48);
        if(pointer>high-margin)return Math.clamp(4+(pointer-high+margin)*2,4,48);
        return 0;
    }
    /** Keep the last pointer in viewport coordinates, not the moving canvas's coordinates. */
    final class EdgeDrag{
        final JScrollPane pane;final JComponent canvas;
        final javax.swing.Timer timer;
        MouseAdapter handler;Point pointer;int modifiers;boolean advancing;
        EdgeDrag(JScrollPane pane,JComponent canvas){this.pane=pane;this.canvas=canvas;timer=new javax.swing.Timer(45,e->advance());}
        void capture(MouseEvent e,MouseAdapter m){
            if(advancing||!options.edgeScroll)return;
            Point vp=pane.getViewport().getViewPosition();pointer=new Point(e.getX()-vp.x,e.getY()-vp.y);modifiers=e.getModifiersEx();handler=m;
            if(!timer.isRunning())timer.start();
        }
        void stop(){timer.stop();pointer=null;handler=null;}
        void advance(){
            if(pointer==null||handler==null||!options.edgeScroll){stop();return;}
            if(canvas==piano&&!(rulerDragging||piano.marqueeOrigin!=null||(piano.pressed!=null&&piano.dragged&&!piano.velocityDrag))){stop();return;}
            if(canvas==timeline&&!(rulerDragging||timeline.drag!=null||timeline.rangeDragging)){stop();return;}
            JViewport vp=pane.getViewport();Point old=vp.getViewPosition(),next=new Point(old);Dimension size=vp.getExtentSize();
            int lowX=canvas==piano?piano.KEY:0;
            next.x=Math.clamp(next.x+edgeStep(pointer.x,lowX,size.width),0,Math.max(0,vp.getViewSize().width-size.width));
            int pitchShift=0;
            if(!rulerDragging){
                if(canvas==timeline)next.y=Math.clamp(next.y+edgeStep(pointer.y,RULER,size.height),0,Math.max(0,vp.getViewSize().height-size.height));
                else if(canvas==piano&&(piano.marqueeOrigin!=null||!piano.resize)){
                    int step=edgeStep(pointer.y,piano.TOP,piano.gridBottom());int shift=step==0?0:step<0?1:-1;
                    int before=piano.topPitch;piano.topPitch=Math.clamp(before+shift,0,127);pitchShift=piano.topPitch-before;
                    if(piano.marqueeOrigin!=null)piano.marqueeOrigin.translate(0,pitchShift*piano.NOTE_H);
                    else piano.pressY+=pitchShift*piano.NOTE_H;
                }
            }
            if(next.equals(old)&&pitchShift==0)return;
            vp.setViewPosition(next);Point pos=vp.getViewPosition();
            advancing=true;
            try{handler.mouseDragged(new MouseEvent(canvas,MouseEvent.MOUSE_DRAGGED,System.currentTimeMillis(),modifiers,pointer.x+pos.x,pointer.y+pos.y,0,false,MouseEvent.NOBUTTON));}
            finally{advancing=false;}
        }
    }
    final class Timeline extends JComponent{
        StudioAudioClip audioDrag,audioGhost;StudioProject.Track audioOwner;int audioPress,audioEdge;UUID selectedAudio;
        final Map<String,StudioAudioFiles.Wave> waves=new LinkedHashMap<>(16,.75f,true);final Set<String> wavePending=new HashSet<>();
        StudioProject.Clip drag;StudioProject.Track dragTrack,ghostTrack;int pressX,pressY;long ghost;boolean moved,copyDrag,slipping,rangeDragging;long slipOffset,rangeStart,rangeEnd;
        EdgeDrag edge;List<ClipRef> dragGroup=List.of();boolean toggleClip,toggledExisting,rangeSelecting;int resizeEdge;long resizeStart,resizeEnd;
        Timeline(){
            setOpaque(true);setFocusable(true);
            MouseAdapter mouse=new MouseAdapter(){
                public void mousePressed(MouseEvent e){
                    requestFocusInWindow();if(recording||runMouseCommand(e))return;long at=snapped(tickAt(e.getX()));
                    if(e.getY()<rulerTop()+RULER){if(SwingUtilities.isLeftMouseButton(e)){if(gesture("timeRange",e)){rangeDragging=true;rangeStart=rangeEnd=at;}else beginRulerDrag(at);}return;}
                    int i=rowAt(e.getY());if(i>=project.tracks.size()||i<0)return;
                    var t=project.tracks.get(i);boolean audioArea=e.getY()>=rowTop(i)+midiHeight(t);var c=audioArea?null:hit(t,e.getX());
                    var ac=hitAudio(t,e.getX(),e.getY(),i);
                    if(ac!=null){select(t,null);if(track!=t)return;selectedAudio=ac.id();repaint();
                        if(SwingUtilities.isRightMouseButton(e)){audioPopup(t,ac,e);return;}
                        if(SwingUtilities.isLeftMouseButton(e)){audioDrag=audioGhost=ac;audioOwner=t;audioPress=e.getX();int right=x(ac.end(project)),left=x(ac.start()),width=right-left;audioEdge=width>12&&Math.abs(e.getX()-left)<=6?-1:width>12&&Math.abs(e.getX()-right)<=6?1:0;}
                        return;
                    }
                    selectedAudio=null;
                    if(audioArea){
                        select(t,null);if(track!=t||clip!=null)return;seek(Math.max(0,tickAt(e.getX())));
                        if(SwingUtilities.isRightMouseButton(e)){
                            JPopupMenu pop=new JPopupMenu();
                            if(audioClipboard!=null){JMenuItem paste=new JMenuItem("Paste audio clip here");paste.addActionListener(a->pasteAudioClip(t,playhead));pop.add(paste);}
                            JMenuItem raw=new JMenuItem("Add recorded audio…");raw.addActionListener(a->addRecordedAudio(t));pop.add(raw);pop.show(Timeline.this,e.getX(),e.getY());
                        }
                        return;
                    }
                    var old=new LinkedHashSet<>(selectedClips);var oldClip=clip;var oldTrack=track;
                    toggleClip=c!=null&&gesture("selectClip",e);toggledExisting=c!=null&&old.contains(c.id);
                    rangeSelecting=c!=null&&oldClip!=null&&gesture("rangeClip",e);
                    Collection<UUID> ids=c==null?List.of():List.of(c.id);
                    if(c!=null&&!SwingUtilities.isRightMouseButton(e)){
                        if(rangeSelecting){int low=Math.min(i,project.tracks.indexOf(oldTrack)),high=Math.max(i,project.tracks.indexOf(oldTrack));long begin=Math.min(c.start,oldClip.start),end=Math.max(c.end,oldClip.end);Set<UUID> rangeIds=new LinkedHashSet<>();for(int row=low;row<=high;row++)for(var k:project.tracks.get(row).clips)if(k.start<end&&k.end>begin)rangeIds.add(k.id);ids=rangeIds;}
                        else if(toggleClip||toggledExisting){old.add(c.id);ids=old;}
                    }
                    select(t,c,ids);
                    if(track!=t||clip!=c)return; // selection may be blocked by an active MIDI fader
                    selectedNotes.clear();refreshSelection();
                    if(SwingUtilities.isRightMouseButton(e)){
                        if(c!=null){JPopupMenu pop=new JPopupMenu();
                            JMenuItem rename=new JMenuItem("Rename clip");rename.addActionListener(a->renameClip());pop.add(rename);
                            JMenuItem transpose=new JMenuItem("Transpose clip…");transpose.addActionListener(a->transposeDialog(List.of(c),"clip"));pop.add(transpose);
                            JMenuItem slip=new JMenuItem("Slip clip…");slip.addActionListener(a->slipClip());pop.add(slip);
                            JMenuItem size=new JMenuItem("Resize clip…");size.addActionListener(a->resizeClip());pop.add(size);
                            JMenuItem split=new JMenuItem("Split at cursor");split.addActionListener(a->splitClip());pop.add(split);
                            JMenuItem dup=new JMenuItem("Duplicate clip");dup.addActionListener(a->duplicateClip());pop.add(dup);
                            JMenuItem copy=new JMenuItem("Copy clip");copy.addActionListener(a->copyClip());pop.add(copy);
                            JMenuItem merge=new JMenuItem("Merge with next clip");merge.addActionListener(a->mergeClip());pop.add(merge);
                            JMenuItem stretch=new JMenuItem("Stretch timing…");stretch.addActionListener(a->stretchClip());pop.add(stretch);
                            JMenuItem del=new JMenuItem("Delete clip");del.addActionListener(a->removeClip());pop.add(del);pop.show(Timeline.this,e.getX(),e.getY());}
                        else {seek(at);JPopupMenu pop=new JPopupMenu();if(clipClipboard!=null||audioClipboard!=null){JMenuItem paste=new JMenuItem("Paste clip here");paste.addActionListener(a->pasteClip());pop.add(paste);}if(!t.drums){JMenuItem raw=new JMenuItem("Add recorded audio…");raw.addActionListener(a->addRecordedAudio(t));pop.add(raw);}if(pop.getComponentCount()>0)pop.show(Timeline.this,e.getX(),e.getY());}
                        return;
                    }
                    if(c==null){lastRollLocation=at;seek(at);if(e.getClickCount()==2)createClip(t,at);}
                    else{if(e.getClickCount()==2){editor.collapse(false);layoutPanes();}drag=c;dragTrack=t;ghostTrack=t;dragGroup=selectedClipRefs();pressX=e.getX();pressY=e.getY();ghost=c.start;moved=false;copyDrag=gesture("copyDrag",e);resizeEdge=gesture("resizeDrag",e)?(e.getX()-x(c.start)<=x(c.end)-e.getX()?-1:1):0;resizeStart=c.start;resizeEnd=c.end;slipping=resizeEdge==0&&gesture("slipDrag",e);slipOffset=0;}
                }
                public void mouseDragged(MouseEvent e){
                    if(audioDrag!=null){if(edge==null)edge=new EdgeDrag(timelineScroll,Timeline.this);edge.capture(e,this);previewAudio(e.getX());return;}
                    if(rulerDragging||drag!=null||rangeDragging){if(edge==null)edge=new EdgeDrag(timelineScroll,Timeline.this);edge.capture(e,this);}
                    if(rangeDragging){rangeEnd=snapped(tickAt(e.getX()));repaint();return;}
                    if(rulerDragging){moveRulerDrag(snapped(tickAt(e.getX())));return;}
                    if(drag==null)return;moved|=Math.abs(e.getX()-pressX)>4||Math.abs(e.getY()-pressY)>4;
                    if(moved){
                        if(slipping){slipOffset=project.slipDelta(drag,tickAt(e.getX()-pressX),snapGrid());repaint();return;}
                        if(resizeEdge!=0){long delta=tickAt(e.getX()-pressX);
                            if(resizeEdge<0){long max=drag.notes.stream().mapToLong(EditableNote::start).min().orElse(drag.end-1);resizeStart=snapGrid().nearestInRange(drag.start+delta,0,Math.min(drag.end-1,max));}
                            else {long min=drag.notes.stream().mapToLong(EditableNote::end).max().orElse(drag.start+1);resizeEnd=snapGrid().nearestInRange(drag.end+delta,Math.max(drag.start+1,min),StudioProject.MAX_TICK);}
                            repaint();return;
                        }
                        copyDrag=gesture("copyDrag",e);
                        int anchor=project.tracks.indexOf(dragTrack),lo=dragGroup.stream().mapToInt(r->project.tracks.indexOf(r.track)).min().orElse(anchor),hi=dragGroup.stream().mapToInt(r->project.tracks.indexOf(r.track)).max().orElse(anchor);
                        int row=Math.clamp(rowAt(e.getY()),anchor-lo,project.tracks.size()-1-(hi-anchor));ghostTrack=project.tracks.get(row);
                        long begin=dragGroup.stream().mapToLong(r->r.clip.start).min().orElse(drag.start),end=dragGroup.stream().mapToLong(r->r.clip.end).max().orElse(drag.end);
                        ghost=snapGrid().nearestInRange(drag.start+tickAt(e.getX()-pressX),drag.start-begin,drag.start+StudioProject.MAX_TICK-end);repaint();
                    }
                }
                public void mouseReleased(MouseEvent e){
                    if(edge!=null)edge.stop();
                    if(audioDrag!=null){var old=audioDrag;var owner=audioOwner;var next=audioGhost;audioDrag=audioGhost=null;audioOwner=null;if(next!=null&&!next.equals(old))edit(()->replaceAudioClip(owner,old,next),"Audio clip aligned / trimmed.");else if(SwingUtilities.isLeftMouseButton(e))seek(Math.max(0,tickAt(e.getX())));repaint();return;}
                    if(rangeDragging){rangeDragging=false;setTimeRange(rangeStart,snapped(tickAt(e.getX())));repaint();return;}
                    if(rulerDragging){moveRulerDrag(snapped(tickAt(e.getX())));endRulerDrag();return;}
                    if(slipping){var c=drag;long delta=slipOffset;slipping=false;drag=null;dragTrack=null;ghostTrack=null;dragGroup=List.of();moved=false;if(c!=null&&delta!=0)noteEdit(()->project.slip(c,delta),"Clip notes slipped.");else repaint();return;}
                    if(drag!=null&&resizeEdge!=0&&moved){var c=drag;var t=dragTrack;long start=resizeStart,end=resizeEnd;drag=null;dragTrack=null;ghostTrack=null;dragGroup=List.of();moved=false;resizeEdge=0;
                        if(start!=c.start||end!=c.end)edit(()->{project.resizeBounds(t,c,start,end);select(t,c);},"Clip resized without changing notes.");else repaint();return;}
                    resizeEdge=0;var c=drag;var t=dragTrack;var target=ghostTrack;long start=ghost;boolean copy=copyDrag||gesture("copyDrag",e);boolean commit=drag!=null&&moved&&(copy||drag.start!=ghost||t!=target);
                    var group=dragGroup;boolean wasMoved=moved;drag=null;dragTrack=null;ghostTrack=null;dragGroup=List.of();moved=false;
                    if(commit){long dt=start-c.start;int dy=project.tracks.indexOf(target)-project.tracks.indexOf(t);
                        edit(()->{List<UUID> ids=new ArrayList<>();StudioProject.Clip anchor=null;for(var r:group){var dest=project.tracks.get(project.tracks.indexOf(r.track)+dy);var item=r.clip;StudioProject.Clip result;if(copy)result=project.copyTo(dest,item,item.start+dt);else{project.moveTo(r.track,dest,item,item.start+dt);result=item;}if(item==c)anchor=result;ids.add(result.id);}select(target,anchor);chooseClips(ids);},copy?"Clip selection copied.":"Clip selection moved.");
                    }else if(c!=null&&!wasMoved&&!rangeSelecting){
                        if(toggleClip&&toggledExisting&&selectedClips.size()>1){var ids=new LinkedHashSet<>(selectedClips);ids.removeAll(project.expandGroups(List.of(c.id)));var next=selectedClipRefs().stream().filter(r->ids.contains(r.clip.id)).findFirst().orElse(null);if(next!=null)select(next.track,next.clip,ids);}
                        else if(!toggleClip){chooseClips(List.of(c.id));if(SwingUtilities.isLeftMouseButton(e))seek(snapped(tickAt(e.getX())));}repaint();
                    }else repaint();
                }
            };addMouseListener(mouse);addMouseMotionListener(mouse);
        }
        int audioTop(StudioProject.Track t,int row){return rowTop(row)+midiHeight(t)+AUDIO_HEADER+4;}
        StudioAudioClip hitAudio(StudioProject.Track t,int at,int yy,int row){
            int offset=yy-(audioTop(t,row)-4);if(offset<0)return null;
            var lanes=visibleAudioLanes(t);int index=offset/AUDIO_LANE;
            if(index>=lanes.size()||offset%AUDIO_LANE<4||offset%AUDIO_LANE>=AUDIO_LANE-4)return null;
            var clips=lanes.get(index).clips();
            for(int j=clips.size()-1;j>=0;j--){var c=clips.get(j);if(at>=x(c.start())&&at<Math.max(x(c.start())+5,x(c.end(project))))return c;}
            return null;
        }
        void previewAudio(int at){
            if(Math.abs(at-audioPress)<3)return;var c=audioDrag;long delta=tickAt(at-audioPress);
            try{
                if(audioEdge==0){
                    long start=Math.min(c.start()+delta,StudioProject.MAX_TICK-1);
                    double seconds=start>=0?project.secondsAt(start):start*(double)project.tempos.getFirst().mpq()/StudioProject.PPQ/1_000_000;
                    audioGhost=c.align(project,seconds);
                }else if(audioEdge<0){
                    long start=Math.clamp(c.start()+delta,0,c.end(project)-1);
                    long sample=c.from()+Math.round((project.secondsAt(start)-project.secondsAt(c.start()))*c.rate());
                    sample=Math.clamp(sample,0,c.to()-1);
                    long actual=StudioStats.tickAtSeconds(project,Math.max(0,project.secondsAt(c.start())+(sample-c.from())/(double)c.rate()));
                    var next=c.trim(sample,c.to(),actual);if(next.end(project)<=StudioProject.MAX_TICK)audioGhost=next;
                }else{
                    long end=Math.clamp(c.end(project)+delta,c.start()+1,StudioProject.MAX_TICK);
                    long sample=c.from()+Math.round((project.secondsAt(end)-project.secondsAt(c.start()))*c.rate());
                    var next=c.trim(c.from(),Math.clamp(sample,c.from()+1,c.frames()),c.start());if(next.end(project)<=StudioProject.MAX_TICK)audioGhost=next;
                }
            }catch(IllegalArgumentException ignored){}repaint();
        }
        void audioPopup(StudioProject.Track t,StudioAudioClip c,MouseEvent e){
            JPopupMenu pop=new JPopupMenu();
            JMenuItem translate=new JMenuItem("Translate…");translate.addActionListener(a->translateAudioClip(t,c));pop.add(translate);
            JMenuItem source=new JMenuItem("Manage audio source…");source.addActionListener(a->manageAudioSources(c.source()));pop.add(source);
            JMenuItem split=new JMenuItem("Split at cursor");split.addActionListener(a->splitAudioClip(t,c));pop.add(split);
            JMenuItem replace=new JMenuItem("Apply audio replacement…");replace.addActionListener(a->applyAudioReplacement(t,c));pop.add(replace);
            JMenuItem cut=new JMenuItem("Cut audio clip");cut.addActionListener(a->cutAudioClip(t,c));pop.add(cut);
            JMenuItem copy=new JMenuItem("Copy audio clip");copy.addActionListener(a->copyAudioClip(c));pop.add(copy);
            JMenuItem bounds=new JMenuItem("Align / trim…");bounds.addActionListener(a->audioClipBounds(t,c));pop.add(bounds);
            JMenuItem mute=new JMenuItem(c.muted()?"Unmute audio":"Mute audio");mute.addActionListener(a->edit(()->replaceAudioClip(t,c,c.mute(!c.muted())),"Audio clip mute changed."));pop.add(mute);
            JMenuItem delete=new JMenuItem("Remove audio clip");delete.addActionListener(a->removeAudioClip(t,c));pop.add(delete);
            pop.show(this,e.getX(),e.getY());
        }
        long waveGeneration;
        String waveKey(StudioAudioClip c){return c.source()+"|"+c.frames()+"|"+c.rate();}
        void invalidateWaves(){waveGeneration++;waves.clear();repaint();}
        StudioAudioFiles.Wave wave(StudioAudioClip c){
            String key=waveKey(c);if(waves.containsKey(key))return waves.get(key);
            long generation=waveGeneration;
            if(wavePending.size()>=4||!wavePending.add(key))return null;
            new SwingWorker<StudioAudioFiles.Wave,Void>(){
                protected StudioAudioFiles.Wave doInBackground()throws Exception{return StudioAudioFiles.waveform(c);}
                protected void done(){wavePending.remove(key);if(generation!=waveGeneration){repaint();return;}try{waves.put(key,get());}catch(Exception ex){waves.put(key,null);}
                    while(waves.size()>24)waves.remove(waves.keySet().iterator().next());repaint();}
            }.execute();return null;
        }
        void paintAudio(Graphics2D g,Rectangle bounds,StudioProject.Track t,StudioAudioClip c,int row,int lane){
            int y=audioTop(t,row)+lane*AUDIO_LANE,bottom=y+AUDIO_LANE-8,h=bottom-y;
            if(bottom<bounds.y||y>bounds.y+bounds.height)return;
            int xx=x(c.start()),right=Math.max(xx+5,x(c.end(project))),w=right-xx;
            if(right<bounds.x||xx>bounds.x+bounds.width)return;
            var wave=wave(c);boolean unavailable=wave==null&&waves.containsKey(waveKey(c));Color ink=unavailable?ACTIVE_RED:c.muted()||!project.audible(t)?new Color(0x8c9aa4):new Color(0x72c9ce);
            g.setColor(new Color(0x24474d));g.fillRoundRect(xx,y,w,h,5,5);g.setColor(c.id().equals(selectedAudio)?GOLD:ink);g.drawRoundRect(xx,y,w,h,5,5);
            var old=g.getClip();g.clipRect(xx+1,y+1,Math.max(1,w-2),Math.max(1,h-2));
            g.setFont(getFont().deriveFont(Font.BOLD,10));g.drawString(limited(g,(unavailable?"Audio unavailable: ":"Audio: ")+c.name()+(c.muted()?" (muted)":""),Math.max(1,w-8)),xx+4,y+12);
            if(h>18&&wave!=null){
                int top=y+15,mid=(top+bottom)/2,amp=Math.max(1,(bottom-top)/2-1);
                double start=project.secondsAt(c.start());g.setColor(ink);
                for(int pixel=Math.max(xx+1,bounds.x);pixel<Math.min(right,bounds.x+bounds.width);pixel++){
                    long a=Math.clamp(c.from()+Math.round((project.secondsAt(Math.max(c.start(),tickAt(pixel)))-start)*c.rate()),c.from(),c.to()-1);
                    long b=Math.clamp(c.from()+Math.round((project.secondsAt(Math.max(c.start(),tickAt(pixel+1)))-start)*c.rate()),a+1,c.to());
                    int i=(int)Math.min(wave.min().length-1,a/wave.step()),end=(int)Math.min(wave.max().length-1,(b-1)/wave.step());
                    short lo=0,hi=0;for(int bin=i;bin<=end;bin++){lo=(short)Math.min(lo,wave.min()[bin]);hi=(short)Math.max(hi,wave.max()[bin]);}
                    g.drawLine(pixel,mid-(int)(hi/32768.0*amp),pixel,mid-(int)(lo/32768.0*amp));
                }
            }
            g.setClip(old);
        }
        long tickAt(int x){return Math.round(x*project.bar()/timelineBarWidth);}
        int x(long tick){return (int)Math.round(tick*timelineBarWidth/project.bar());}
        StudioProject.Clip hit(StudioProject.Track t,int x){
            for(int i=t.clips.size()-1;i>=0;i--){var c=t.clips.get(i);if(x>=x(c.start)&&x<x(c.end))return c;}return null;
        }
        @Override public Dimension getPreferredSize(){return new Dimension(Math.max(900,x(Math.max(project.length(),playhead)+project.bar()*2)),rowsHeight());}
        @Override protected void paintComponent(Graphics gr){
            var g=graphics(gr);Rectangle bounds=g.getClipBounds();g.setColor(BG);g.fillRect(bounds.x,bounds.y,bounds.width,bounds.height);
            g.setColor(new Color(0x263746));g.fillRect(bounds.x,0,bounds.width,RULER);
            // Paint the selected track behind the grid (rather than erasing
            // its bar and snap lines after the grid has been rendered).
            int selectedRow=project.tracks.indexOf(track);
            if(selectedRow>=0){g.setColor(new Color(0x163d4c));g.fillRect(bounds.x,rowTop(selectedRow),bounds.width,rowHeight(track)-1);}
            long bar=project.bar();long start=project.meterMap().at(tickAt(bounds.x-70)).start(),limit=Math.max(0,tickAt(bounds.x+bounds.width)+bar);
            g.setFont(getFont().deriveFont(11f));
            paintSnapGrid(g,this::x,start,limit,timelineBarWidth,RULER,getHeight(),37);
            for(var m:project.markers){
                int xx=x(m.tick());if(xx+Math.max(42,g.getFontMetrics().stringWidth(m.name())+12)<bounds.x||xx>bounds.x+bounds.width)continue;g.setColor(GOLD);g.fillRoundRect(xx+1,3,Math.max(42,g.getFontMetrics().stringWidth(m.name())+12),18,5,5);
                g.setColor(BG);g.drawString(m.name(),xx+7,16);g.setColor(new Color(0xe8bb6960,true));g.drawLine(xx,23,xx,getHeight());
            }
            for(var t:project.tempos){if(t.tick()==0)continue;int xx=x(t.tick());g.setColor(ACCENT);g.drawString("♩ "+Math.round(60_000_000.0/t.mpq()),xx+5,25);}
            for(var m:project.meterChanges){int xx=x(m.tick());g.setColor(GOLD);g.drawString(m.numerator()+"/"+m.denominator(),xx+5,13);}
            for(int i=0;i<project.tracks.size();i++){
                var t=project.tracks.get(i);int y=rowTop(i),h=rowHeight(t);
                if(y+h<bounds.y||y>bounds.y+bounds.height)continue;
                g.setColor(LINE);g.drawLine(bounds.x,y+h-1,bounds.x+bounds.width,y+h-1);
                boolean audible=project.audible(t);
                int midiHeight=midiHeight(t);
                for(var c:t.clips){
                    int clipHeight=midiHeight;
                    long s=c.start;int xx=x(s)+2,w=Math.max(5,x(c.end)-xx);
                    if(xx+w<bounds.x||xx>bounds.x+bounds.width)continue;
                    Color color=trackColor(t);Color fill=audible?color:new Color(0x71808e);
                    g.setColor(new Color(fill.getRed(),fill.getGreen(),fill.getBlue(),selectedClips.contains(c.id)?100:52));g.fillRoundRect(xx,y+4,w,clipHeight-8,9,9);
                    g.setColor(selectedClips.contains(c.id)?GOLD:fill);g.setStroke(new BasicStroke(selectedClips.contains(c.id)?2f:1f));g.drawRoundRect(xx,y+4,w,clipHeight-8,9,9);
                    g.setColor(fill);g.fillRoundRect(xx+1,y+5,Math.max(2,w-2),19,7,7);g.setColor(contrast(fill));g.setFont(getFont().deriveFont(Font.BOLD,11));var group=project.groupFor(c.id);g.drawString(limited(g,group==null?c.name:"["+group.name()+"] "+c.name,Math.max(1,w-12)),xx+6,y+19);
                    if(clipHeight<ROW)continue;
                    int lo=c.lowPitch(),hi=Math.max(lo+12,c.highPitch());
                    g.setColor(fill);
                    var previewClip=g.getClip();g.clipRect(xx+1,y+24,Math.max(1,w-2),clipHeight-28);
                    long offset=slipping&&c==drag?slipOffset:0;
                    long visibleFrom=tickAt(bounds.x-4)-offset,visibleTo=tickAt(bounds.x+bounds.width+4)-offset+1;
                    for(var n:c.notesIn(visibleFrom,visibleTo)){
                        int nx=x(s+n.start()-c.start+offset),nw=Math.max(2,x(s+n.end()-c.start+offset)-nx);
                        if(showTrackVelocities){int height=Math.max(1,(int)Math.round(n.velocity()*(clipHeight-30)/127.0));g.fillRect(nx,y+clipHeight-5-height,2,height);}
                        else{int ny=y+clipHeight-10-(int)((n.pitch()-lo)*25.0/(hi-lo));g.fillRect(nx,ny,nw,2);}
                    }
                    g.setClip(previewClip);
                }
                if(!t.audioClips.isEmpty()&&!t.audioCollapsed){
                    int ay=y+midiHeight;g.setColor(new Color(0x263f48));g.fillRect(bounds.x,ay,bounds.width,AUDIO_HEADER-1);
                    var lanes=visibleAudioLanes(t);
                    for(int lane=0;lane<lanes.size();lane++){
                        int ly=ay+AUDIO_HEADER+lane*AUDIO_LANE;g.setColor(LINE);g.drawLine(bounds.x,ly+AUDIO_LANE-1,bounds.x+bounds.width,ly+AUDIO_LANE-1);
                        for(var c:lanes.get(lane).clips())paintAudio(g,bounds,t,c==audioDrag&&audioGhost!=null?audioGhost:c,i,lane);
                    }
                }
            }
            for(var issue:issues){
                if(x(issue.tick())>bounds.x+bounds.width)break;
                if(x(issue.end())+7<bounds.x)continue;
                int row=-1;for(int i=0;i<project.tracks.size();i++)if(project.tracks.get(i).id.equals(issue.trackId())){row=i;break;}
                if(row<0)continue;int a=x(issue.tick()),b=x(issue.end()),y=rowTop(row)+midiHeight(project.tracks.get(row))-6;
                if(Math.max(b,a+7)<bounds.x||a>bounds.x+bounds.width||y+3<bounds.y||y-7>bounds.y+bounds.height)continue;g.setColor(issue.kind()==StudioDiagnostics.Kind.POLYPHONY?new Color(0xff8585):GOLD);
                g.fillRect(a,y,Math.max(5,b-a),3);g.fillPolygon(new int[]{a,a+7,a},new int[]{y-7,y,y},3);
            }
            if(drag!=null&&moved&&resizeEdge!=0){int row=project.tracks.indexOf(dragTrack),y=rowTop(row),h=midiHeight(dragTrack);g.setColor(GOLD);g.setStroke(new BasicStroke(2));g.drawRoundRect(x(resizeStart)+2,y+4,Math.max(5,x(resizeEnd)-x(resizeStart)-2),h-8,8,8);}
            else if(drag!=null&&moved&&!slipping&&ghostTrack!=null){int dy=project.tracks.indexOf(ghostTrack)-project.tracks.indexOf(dragTrack);long dt=ghost-drag.start;g.setColor(GOLD);g.setStroke(new BasicStroke(2));for(var r:dragGroup){int row=project.tracks.indexOf(r.track)+dy,y=rowTop(row),h=midiHeight(project.tracks.get(row));g.drawRoundRect(x(r.clip.start+dt)+2,y+4,Math.max(5,x(r.clip.end+dt)-x(r.clip.start+dt)-2),h-8,8,8);}}
            int top=rulerTop();
            if(top>0){
                Graphics2D ruler=(Graphics2D)g.create();ruler.translate(0,top);ruler.clipRect(bounds.x,0,bounds.width,RULER);
                ruler.setColor(new Color(0x263746));ruler.fillRect(bounds.x,0,bounds.width,RULER);ruler.setFont(getFont().deriveFont(11f));
                paintSnapGrid(ruler,this::x,start,limit,timelineBarWidth,RULER,RULER,37);
                for(var m:project.markers){int xx=x(m.tick());if(xx+Math.max(42,ruler.getFontMetrics().stringWidth(m.name())+12)<bounds.x||xx>bounds.x+bounds.width)continue;ruler.setColor(GOLD);ruler.fillRoundRect(xx+1,3,Math.max(42,ruler.getFontMetrics().stringWidth(m.name())+12),18,5,5);ruler.setColor(BG);ruler.drawString(m.name(),xx+7,16);}
                for(var t:project.tempos)if(t.tick()!=0){ruler.setColor(ACCENT);ruler.drawString("♩ "+Math.round(60_000_000.0/t.mpq()),x(t.tick())+5,25);}
                ruler.dispose();
            }
            if(rangeDragging||timeRange!=null){long a=rangeDragging?Math.min(rangeStart,rangeEnd):timeRange.start(),b=rangeDragging?Math.max(rangeStart,rangeEnd):timeRange.end();g.setColor(new Color(0x3868d9c1,true));g.fillRect(x(a),top,Math.max(1,x(b)-x(a)),getHeight()-top);g.setColor(ACCENT);g.drawLine(x(a),top,x(a),getHeight());g.drawLine(x(b),top,x(b),getHeight());}
            g.setColor(ACCENT);g.setStroke(new BasicStroke(2));int cursor=x(playhead);g.drawLine(cursor,top+22,cursor,getHeight());g.fillPolygon(new int[]{cursor-6,cursor+6,cursor},new int[]{top+22,top+22,top+31},3);
            g.dispose();
        }
    }
    final class PianoCanvas extends JComponent implements Scrollable{
        int topPitch=72,NOTE_H=12;final int KEY=100,TOP=25,VEL=53;
        Long automationTick,automationOriginal;
        StudioProject.Track automationOwner;
        int automationValue,automationLane,automationPressX;
        long automationBase;
        void cancelAutomationDrag(){automationTick=null;automationOriginal=null;automationOwner=null;}
        boolean automationCollision(){return automationOwner!=null&&automationTick!=null&&!Objects.equals(automationTick,automationOriginal)&&automationOwner.automation(automationLane).containsKey(automationTick);}
        NavigableMap<Long,Integer> automationPreview(StudioProject.Track t,int cc){
            var points=t.automation(cc);
            if(automationTick==null||automationOwner!=t||automationLane!=cc||automationCollision())return points;
            var preview=new TreeMap<>(points);
            if(automationOriginal!=null)preview.remove(automationOriginal);
            preview.put(automationTick,automationValue);return preview;
        }
        int automationCC(){return StudioAutomation.LANES[Math.max(0,laneMode-1)];}
        long automationTime(int x){return snapGrid().nearestInRange(tick(x),rollStart(),rollEnd()-1);}
        int automationAt(int y){return Math.clamp((int)Math.round((getHeight()-5-y)*StudioAutomation.max(automationCC())/(double)Math.max(1,getHeight()-gridBottom()-12)),0,StudioAutomation.max(automationCC()));}
        int automationY(int value){return getHeight()-5-(int)Math.round(value*(double)Math.max(1,getHeight()-gridBottom()-12)/StudioAutomation.max(automationCC()));}
        EditableNote pressed;
        StudioProject.Clip pressedOwner;
        Rectangle marquee;Point marqueeOrigin;Set<UUID> marqueeBase=Set.of();EdgeDrag edge;
        boolean resize,velocityDrag,auditionDrag;StudioProject.Track auditionTrack;int pressX,pressY,previewVelocity;long delta;int pitchDelta;boolean dragged;
        PianoCanvas(){
            setOpaque(true);setFocusable(true);
            MouseAdapter mouse=new MouseAdapter(){
                public void mouseWheelMoved(MouseWheelEvent e){
                    if(gesture("zoom",e))zoomPiano(wheelFactor(e),e.getX(),e.getY(),true);
                    else if(gesture("horizontalScroll",e))scrollHorizontal(pianoScroll,e);
                    else{topPitch=Math.clamp(topPitch-e.getWheelRotation()*3,0,127);repaint();}
                    e.consume();
                }
                public void mousePressed(MouseEvent e){
                    requestFocusInWindow();
                    if(recording||runMouseCommand(e)||clip==null)return;
                    if(e.getY()<TOP){if(SwingUtilities.isLeftMouseButton(e)&&e.getX()>=keyLeft()+KEY)beginRulerDrag(snapped(tick(e.getX())));return;}
                    int bottom=gridBottom();boolean vel=e.getY()>=bottom;
                    if(e.getX()<keyLeft()+KEY){if(!vel&&SwingUtilities.isLeftMouseButton(e))audition(track,pitchAt(e.getY()),defaultVelocity,playhead);return;}
                    if(vel&&displayLaneMode()>0){
                        if(tick(e.getX())>=rollEnd())return;
                        var owner=controllerTarget();if(owner==null)return;
                        int cc=automationCC();var points=owner.automation(cc);long at=automationTime(e.getX());
                        Long near=points.keySet().stream().filter(k->k>=rollStart()&&k<rollEnd()&&Math.abs(x(k)-e.getX())<=8&&Math.abs(automationY(points.get(k))-e.getY())<=9)
                            .min(Comparator.comparingInt(k->Math.abs(x(k)-e.getX())+Math.abs(automationY(points.get(k))-e.getY()))).orElse(null);
                        if(SwingUtilities.isRightMouseButton(e)){if(near!=null){long remove=near;edit(()->points.remove(remove),"Automation point removed from "+owner.name+".");}return;}
                        if(SwingUtilities.isLeftMouseButton(e)){
                            if(near==null&&points.containsKey(at))near=at;
                            automationOwner=owner;automationLane=cc;automationOriginal=near;automationTick=near==null?at:near;
                            automationBase=automationTick;automationPressX=e.getX();automationValue=automationAt(e.getY());repaint();
                        }return;
                    }
                    boolean cycle=!vel&&SwingUtilities.isLeftMouseButton(e)&&gesture("cycleNote",e);
                    var hit=vel?velocityHit(e.getX(),e.getY()):cycle?cycleNoteHit(e.getX(),e.getY()):noteHit(e.getX(),e.getY());pressed=hit==null?null:hit.note();pressedOwner=hit==null?null:hit.owner();
                    auditionDrag=false;auditionTrack=null;
                    if(pressed!=null){
                        if(SwingUtilities.isRightMouseButton(e)){UUID id=pressed.id();var owner=pressedOwner;pressed=null;noteEdit(()->owner.notes.removeIf(n->n.id().equals(id)),"Note deleted.");return;}
                        boolean toggle=gesture("selectNote",e);
                        if(cycle){selectedNotes.clear();selectedNotes.add(pressed.id());}
                        else if(toggle){if(!selectedNotes.add(pressed.id()))selectedNotes.remove(pressed.id());}
                        else if(!selectedNotes.contains(pressed.id())){selectedNotes.clear();selectedNotes.add(pressed.id());}
                        pressX=e.getX();pressY=e.getY();delta=0;pitchDelta=0;dragged=false;velocityDrag=vel;
                        previewVelocity=pressed.velocity();resize=!vel&&Math.abs(e.getX()-x(pressed.end()))<7;
                        auditionDrag=!vel&&!toggle&&SwingUtilities.isLeftMouseButton(e)&&selectedNotes.size()==1;
                        if(auditionDrag){auditionTrack=hit.track();audition(auditionTrack,pressed.pitch(),pressed.velocity(),pressed.start());}
                        refreshSelection();return;
                    }
                    boolean placing=placementHeld||gesture("placeNote",e);boolean addMarquee=gesture("marqueeAdd",e);boolean selecting=gesture("marquee",e)||addMarquee;
                    if(!vel&&SwingUtilities.isLeftMouseButton(e)&&(selecting||(!draw&&!placing))){
                        marqueeOrigin=e.getPoint();marqueeBase=addMarquee?Set.copyOf(selectedNotes):Set.of();
                        selectedNotes.clear();selectedNotes.addAll(marqueeBase);marquee=new Rectangle(e.getX(),e.getY(),1,1);refreshSelection();return;
                    }
                    selectedNotes.clear();refreshSelection();
                    if(!vel&&(draw||placing)&&SwingUtilities.isLeftMouseButton(e)&&!selecting&&tick(e.getX())<rollEnd()){
                        long at=drawNoteStart(e.getX());var owner=rollClipAt(at);if(owner==null)return;
                        long end=Math.min(owner.end,snapGrid().next(at));
                        int pitch=pitchAt(e.getY());noteEdit(()->{var n=EditableNote.create(pitch,defaultVelocity,project.channel(track),at,end);owner.notes.add(n);selectedNotes.add(n.id());},"Note inserted.");audition(track,pitch,defaultVelocity,at);
                    }
                }
                public void mouseDragged(MouseEvent e){
                    if(rulerDragging||marqueeOrigin!=null||automationTick!=null||(pressed!=null&&!velocityDrag)){if(edge==null)edge=new EdgeDrag(pianoScroll,PianoCanvas.this);edge.capture(e,this);}
                    if(rulerDragging){moveRulerDrag(snapped(tick(Math.max(keyLeft()+KEY,e.getX()))));return;}
                    if(automationTick!=null){
                        automationValue=automationAt(e.getY());
                        long shift=Math.round((e.getX()-automationPressX)*StudioProject.PPQ/rollBeatWidth);
                        automationTick=Math.abs(e.getX()-automationPressX)<=3?automationBase:snapGrid().nearestInRange(automationBase+shift,rollStart(),rollEnd()-1);
                        repaint();return;
                    }
                    if(marqueeOrigin!=null){
                        int x=Math.min(marqueeOrigin.x,e.getX()),y=Math.min(marqueeOrigin.y,e.getY());
                        marquee=new Rectangle(x,y,Math.max(1,Math.abs(e.getX()-marqueeOrigin.x)),Math.max(1,Math.abs(e.getY()-marqueeOrigin.y)));
                        selectedNotes.clear();selectedNotes.addAll(marqueeBase);
                        for(var r:rollNotesIn(tick(marquee.x-5),tick(marquee.x+marquee.width+5)+1)){var n=r.note();if(marquee.intersects(new Rectangle(x(Math.max(rollStart(),n.start())),py(n.pitch()),Math.max(4,x(Math.min(rollEnd(),n.end()))-x(Math.max(rollStart(),n.start()))),NOTE_H)))selectedNotes.add(n.id());}
                        refreshSelection();return;
                    }
                    if(pressed==null||!selectedNotes.contains(pressed.id()))return;
                    dragged=true;
                    if(velocityDrag){previewVelocity=velocityAt(e.getY());}
                    else{
                        long amount=Math.round((e.getX()-pressX)*StudioProject.PPQ/rollBeatWidth);
                        if(resize)delta=snapGrid().nearestInRange(pressed.end()+amount,pressed.start()+1,pressedOwner.end)-pressed.end();
                        else delta=snapped(pressed.start()+amount)-pressed.start();
                        pitchDelta=(int)Math.round((pressY-e.getY())/(double)NOTE_H);
                        var notes=selected();
                        if(!resize&&!notes.isEmpty()){
                            long low=selectedRefs().stream().mapToLong(r->r.owner().start-r.note().start()).max().orElse(0),high=selectedRefs().stream().mapToLong(r->r.owner().end-r.note().end()).min().orElse(0);
                            delta=snapGrid().nearestInRange(pressed.start()+amount,pressed.start()+low,pressed.start()+high)-pressed.start();
                            int lo=notes.stream().mapToInt(EditableNote::pitch).min().orElse(0),hi=notes.stream().mapToInt(EditableNote::pitch).max().orElse(127);
                            pitchDelta=Math.clamp(pitchDelta,-lo,127-hi);
                        }
                    }repaint();
                }
                public void mouseReleased(MouseEvent e){
                    if(edge!=null)edge.stop();
                    if(rulerDragging){moveRulerDrag(snapped(tick(Math.max(keyLeft()+KEY,e.getX()))));endRulerDrag();return;}
                    if(automationTick!=null){
                        long at=automationTick;int value=automationValue,cc=automationLane;Long original=automationOriginal;var owner=automationOwner;boolean collision=automationCollision();cancelAutomationDrag();
                        if(!project.tracks.contains(owner)||owner!=controllerTarget()||displayLaneMode()==0||cc!=automationCC()){repaint();return;}
                        if(collision){message("Automation point already exists at that tick; no points changed.");repaint();return;}
                        if(original!=null&&original==at&&Objects.equals(owner.automation(cc).get(original),value)){repaint();return;}
                        edit(()->{if(original!=null)owner.automation(cc).remove(original);owner.automationPoint(cc,at,value);},"Automation point set on "+owner.name+".");return;
                    }
                    if(marqueeOrigin!=null){marqueeOrigin=null;marquee=null;refreshSelection();return;}
                    if(pressed==null)return;
                    var n=pressed;boolean commit=dragged&&selectedNotes.contains(n.id());boolean v=velocityDrag,r=resize;long dt=delta;int dp=pitchDelta,dv=previewVelocity-n.velocity();
                    boolean single=auditionDrag;var target=auditionTrack;auditionDrag=false;auditionTrack=null;
                    pressed=null;dragged=false;resize=false;velocityDrag=false;
                    if(commit){noteEdit(()->transformSelected((owner,note)->{
                        if(!selectedNotes.contains(note.id()))return note;
                        if(v)return new EditableNote(note.id(),note.pitch(),Math.clamp(note.velocity()+dv,1,127),note.channel(),note.start(),note.end());
                        if(r)return note.resize(Math.clamp(note.end()+dt,note.start()+1,owner.end));
                        return note.move(dp,dt);
                    }),v?"Note velocity edited.":r?"Note length edited.":"Notes moved.");if(single&&!v&&!r&&(dp!=0||dt!=0))audition(target,n.pitch()+dp,n.velocity(),n.start()+dt);}else repaint();
                }
            };addMouseListener(mouse);addMouseMotionListener(mouse);addMouseWheelListener(mouse);
        }
        String keyLabel(StudioProject.Track t,int p){
            if(t==null)return pitchName(p);
            if(t.drums&&!audio.isLotro()){
                String name=DrumLabels.name(DrumLabels.Kit.MIDI,p,0);return name==null||name.equals("Unknown")?"Drum "+p:name;
            }
            if(t.instrument()==LotroInstrument.BASIC_DRUM||t.drums){
                String name=DrumLabels.name(DrumLabels.Kit.LOTRO,p,t.instrument().octaveDelta*12);return name==null?"Unmapped "+p:name;
            }
            if(t.instrument()==LotroInstrument.BASIC_COWBELL||t.instrument()==LotroInstrument.MOOR_COWBELL)return t.instrument().friendlyName;
            return pitchName(p);
        }
        void drawKeyLabel(Graphics2D g,int pitch,int key,int y){
            Font old=g.getFont();String name=keyLabel(track,pitch);
            float size=Math.max(5,Math.min(17,NOTE_H-2));g.setFont(old.deriveFont(size));
            while(size>5&&g.getFontMetrics().stringWidth(name)>KEY-8){size-=.5f;g.setFont(old.deriveFont(size));}
            FontMetrics fm=g.getFontMetrics();int baseline=y+(NOTE_H-fm.getHeight())/2+fm.getAscent();
            g.drawString(limited(g,name,KEY-8),key+4,Math.min(y+NOTE_H-1,baseline));g.setFont(old);
        }
        void fitPitch(){
            if(clip==null||rollClips().stream().allMatch(c->c.notes.isEmpty())){int center=track==null?54:54+track.instrument().octaveDelta*12;topPitch=Math.clamp(center+Math.max(1,(gridBottom()-TOP+NOTE_H-1)/NOTE_H)/2,12,127);}
            else{int avg=(int)rollClips().stream().flatMap(c->c.notes.stream()).mapToInt(EditableNote::pitch).average().orElse(60);int rows=Math.max(1,(gridBottom()-TOP+NOTE_H-1)/NOTE_H);topPitch=Math.clamp(avg+rows/2,12,127);}
        }
        void fitVisiblePitches(){
            if(clip==null){fitPitch();return;}
            var pitches=new ArrayList<Integer>();for(var r:rollNotes())pitches.add(r.note().pitch());
            for(var t:project.tracks)if(ghostTrack(t))for(var n:t.notes())if(n.start()<rollEnd()&&n.end()>rollStart())pitches.add(n.pitch());
            if(pitches.isEmpty()){fitPitch();return;}
            int low=Collections.min(pitches),high=Collections.max(pitches);
            int space=Math.max(NOTE_H*3,gridBottom()-TOP);
            NOTE_H=Math.clamp(space/(high-low+3),7,34);
            int rows=Math.max(1,space/NOTE_H);
            topPitch=Math.clamp(high+Math.max(0,(rows-(high-low+1))/2),0,127);
        }
        int gridBottom(){return Math.max(TOP+NOTE_H*3,getHeight()-VEL);}
        int pitchAt(int y){return Math.clamp(topPitch-(y-TOP)/NOTE_H,0,127);}
        int py(int pitch){return TOP+(topPitch-pitch)*NOTE_H;}
        int x(long tick){return KEY+(int)Math.round((tick-rollStart())*rollBeatWidth/StudioProject.PPQ);}
        long tick(int x){return Math.max(0,rollStart()+Math.round((x-KEY)*StudioProject.PPQ/rollBeatWidth));}
        long drawNoteStart(int pixel){
            StudioSnapGrid grid=snapGrid();long at=grid.floor(tick(pixel));
            // Pixel rounding can map a painted boundary back to one tick
            // before it. Select the cell whose rendered left edge was hit.
            for(long next=grid.next(at);next<rollEnd()&&x(next)<=pixel;next=grid.next(at))at=next;
            long position=Math.clamp(tick(pixel),rollStart(),rollEnd()-1);
            for(var c:rollClips())if(x(c.start)<=pixel&&c.start>position)position=c.start;
            var owner=rollClipAt(position);
            return owner==null?Math.clamp(at,rollStart(),rollEnd()-1):Math.clamp(at,owner.start,owner.end-1);
        }
        int velocityAt(int y){return Math.clamp((int)Math.round((getHeight()-5-y)*127.0/Math.max(1,getHeight()-gridBottom()-12)),1,127);}
        int keyLeft(){return pianoScroll==null?0:pianoScroll.getViewport().getViewPosition().x;}
        List<RollNote> noteHits(int x,int y){
            if(clip==null)return List.of();
            return rollNotesIn(tick(x-6),tick(x+2)+1).reversed().stream().filter(r->{var n=r.note();return y>=py(n.pitch())&&y<py(n.pitch())+NOTE_H&&x>=x(Math.max(rollStart(),n.start()))&&x<=Math.max(x(n.start())+4,x(Math.min(rollEnd(),n.end())));}).toList();
        }
        RollNote noteHit(int x,int y){
            var hits=noteHits(x,y);
            return hits.stream().filter(r->selectedNotes.contains(r.note().id())).findFirst().orElse(hits.isEmpty()?null:hits.getFirst());
        }
        RollNote cycleNoteHit(int x,int y){
            var hits=noteHits(x,y);if(hits.isEmpty())return null;
            for(int i=0;i<hits.size();i++)if(selectedNotes.contains(hits.get(i).note().id()))return hits.get((i+1)%hits.size());
            return hits.getFirst();
        }
        int velocityY(int value){return getHeight()-5-Math.max(2,(int)Math.round(value*Math.max(1,getHeight()-gridBottom()-12)/127.0));}
        RollNote velocityHit(int x,int y){
            return rollNotesIn(tick(x-9),tick(x+9)+1).reversed().stream().filter(r->r.note().start()>=rollStart()&&Math.abs(x(r.note().start())-x)<=8)
                .min(Comparator.<RollNote>comparingInt(r->Math.abs(x(r.note().start())-x)*2+Math.abs(velocityY(r.note().velocity())-y))
                    .thenComparingInt(r->selectedNotes.contains(r.note().id())?0:1)).orElse(null);
        }
        private void paintAutomation(Graphics2D g,Rectangle b,StudioProject.Track t,boolean target){
            int cc=automationCC(),max=StudioAutomation.max(cc);var points=automationPreview(t,cc);
            if(!target&&points.isEmpty())return;
            var curve=t.curve(cc);int initial=t.initialControl(cc);
            // Start a few pixels outside the damage region so antialiased
            // curve segments crossing its edges match a full repaint.
            int first=Math.max(Math.max(x(rollStart()),b.x-4),keyLeft()+KEY),last=Math.min(x(rollEnd()),b.x+b.width+4);
            Color color=trackColor(t);g.setStroke(new BasicStroke(target?2f:1f));g.setColor(target?color:new Color(color.getRed(),color.getGreen(),color.getBlue(),ghostTrack(t)?75:135));
            if(first>last)return;
            long from=Math.max(rollStart(),tick(first-5)),to=Math.min(rollEnd(),tick(last+5));
            if(from>to)return;
            int prev=automationY(StudioAutomation.value(points,initial,curve,tick(first),max));
            if(curve==StudioAutomation.Curve.STEP){
                int px=first;
                long startTick=Math.clamp(tick(first),rollStart(),rollEnd()),endTick=Math.clamp(tick(last+1),startTick,rollEnd());
                for(var point:points.subMap(startTick,false,endTick,true).entrySet()){
                    int xx=Math.clamp(x(point.getKey()),first,last),yy=automationY(point.getValue());
                    g.drawLine(px,prev,xx,prev);g.drawLine(xx,prev,xx,yy);px=xx;prev=yy;
                }
                g.drawLine(px,prev,last,prev);
            }else for(int xx=first+1;xx<=last;xx++){int yy=automationY(StudioAutomation.value(points,initial,curve,tick(xx),max));g.drawLine(xx-1,prev,xx,yy);prev=yy;}
            for(var point:points.subMap(from,true,to,true).entrySet()){
                if(point.getKey()>=rollEnd())continue;
                int xx=x(point.getKey()),yy=automationY(point.getValue());if(xx<first-4||xx>last+4)continue;
                if(target)g.fillOval(xx-3,yy-3,7,7);else g.drawOval(xx-2,yy-2,5,5);
            }
            if(target&&automationOwner==t&&automationTick!=null){
                g.setColor(automationCollision()?ACTIVE_RED:GOLD);g.drawOval(x(automationTick)-5,automationY(automationValue)-5,10,10);
            }
        }
        @Override public Dimension getPreferredSize(){return new Dimension(clip==null?900:Math.max(900,x(rollEnd())+12),Math.max(140,pianoScroll==null?200:pianoScroll.getViewport().getHeight()));}
        @Override public Dimension getPreferredScrollableViewportSize(){return new Dimension(900,250);}
        @Override public int getScrollableUnitIncrement(Rectangle r,int orientation,int direction){return 42;}
        @Override public int getScrollableBlockIncrement(Rectangle r,int orientation,int direction){return Math.max(42,r.width-72);}
        @Override public boolean getScrollableTracksViewportWidth(){return getParent()!=null&&getPreferredSize().width<getParent().getWidth();}
        @Override public boolean getScrollableTracksViewportHeight(){return true;}
        @Override protected void paintComponent(Graphics gr){
            var g=graphics(gr);Rectangle b=g.getClipBounds();int bottom=gridBottom();g.setColor(BG);g.fillRect(b.x,b.y,b.width,b.height);
            if(clip==null){g.setColor(DIM);g.drawString("Select or create a clip in Arrangement to edit its notes.",20,36);g.dispose();return;}
            g.setColor(new Color(0x263746));g.fillRect(b.x,0,b.width,TOP);g.setFont(getFont().deriveFont(10f));
            for(int p=topPitch;p>=0&&py(p)<bottom;p--){
                int y=py(p);boolean black=Set.of(1,3,6,8,10).contains(p%12);
                boolean outside=showRange&&!StudioIO.playable(track,p);
                int pc=Math.floorMod(p-scaleRoot,12);boolean inScale=scaleType>0&&Arrays.stream(SCALES[scaleType]).anyMatch(v->v==pc);
                g.setColor(outside?new Color(0x35272b):inScale?new Color(0x24403c):black?new Color(0x18212d):new Color(0x222e3a));g.fillRect(KEY,y,Math.max(0,getWidth()-KEY),Math.min(NOTE_H,bottom-y));
                g.setColor(p%12==0?new Color(0x526579):LINE);g.drawLine(KEY,y,getWidth(),y);
                g.setColor(black?new Color(0x344251):new Color(0xc2d2dd));g.fillRect(keyLeft(),y,KEY-2,Math.min(NOTE_H-1,bottom-y));
                g.setColor(black?TEXT:BG);drawKeyLabel(g,p,keyLeft(),y);
            }
            long begin=Math.max(rollStart(),project.meterMap().at(tick(b.x-70)).start()),end=Math.min(rollEnd(),tick(b.x+b.width)+project.bar());
            paintSnapGrid(g,this::x,begin,end,project.bar()*rollBeatWidth/StudioProject.PPQ,TOP,bottom,17);
            if(hasAdjacentSpan()){
                var breaks=new TreeSet<Long>();
                for(var c:rollClips()){if(c.start>rollStart())breaks.add(c.start);if(c.end<rollEnd())breaks.add(c.end);}
                for(long boundary:breaks){
                    int xx=x(boundary);if(xx<keyLeft()+KEY||xx>b.x+b.width||xx<b.x)continue;
                    g.setColor(GOLD);g.setStroke(new BasicStroke(2));g.drawLine(xx,0,xx,TOP-1);
                    g.fillPolygon(new int[]{xx-4,xx+4,xx},new int[]{0,0,7},3);
                }
                g.setStroke(new BasicStroke(1));
            }
            // Shade area outside the selected clip span.
            g.setColor(new Color(0x101820));g.fillRect(x(rollEnd())+1,TOP,Math.max(0,getWidth()-x(rollEnd())-1),bottom-TOP);
            Shape old=g.getClip();g.clipRect(keyLeft()+KEY,TOP,Math.max(0,getWidth()-keyLeft()-KEY),Math.max(0,bottom-TOP));
            if(timeRange!=null&&timeRange.start()<rollEnd()&&timeRange.end()>rollStart()){int left=x(Math.max(rollStart(),timeRange.start())),right=x(Math.min(rollEnd(),timeRange.end()));g.setColor(new Color(0x2868d9c1,true));g.fillRect(left,TOP,Math.max(1,right-left),bottom-TOP);}
            long visibleFrom=Math.max(rollStart(),tick(b.x-8)),visibleTo=Math.min(rollEnd(),tick(b.x+b.width+8)+1);
            for(var t:project.tracks)if(ghostTrack(t))for(var c:t.clips)if(c.start<visibleTo&&c.end>visibleFrom)for(var n:c.notesIn(visibleFrom,visibleTo)){
                Color gc=trackColor(t);g.setColor(new Color(gc.getRed(),gc.getGreen(),gc.getBlue(),105));
                int xx=x(Math.max(rollStart(),n.start())),yy=py(n.pitch())+2;
                if(yy+NOTE_H<TOP||yy>bottom)continue;
                g.drawRoundRect(xx,yy,Math.max(4,x(Math.min(n.end(),rollEnd()))-xx),NOTE_H-4,4,4);
            }
            var visibleNotes=rollNotesIn(visibleFrom,visibleTo);
            var drawNotes=pressed!=null&&dragged&&!velocityDrag&&delta!=0
                ?rollNotesIn(Math.min(visibleFrom,visibleFrom-delta),resize?visibleTo:Math.max(visibleTo,visibleTo-delta)):visibleNotes;
            for(var r:drawNotes.stream().sorted(Comparator.comparing(r->selectedNotes.contains(r.note().id()))).toList()){var n=r.note();
                boolean selected=selectedNotes.contains(n.id());long s=n.start(),e=n.end();int pitch=n.pitch();
                if(selected&&pressed!=null&&dragged&&!velocityDrag){if(resize)e=Math.clamp(e+delta,s+1,r.owner().end);else{s+=delta;e+=delta;pitch+=pitchDelta;}}
                if(e<=rollStart()||s>=rollEnd())continue;int xx=x(Math.max(rollStart(),s)),w=Math.max(4,x(Math.min(rollEnd(),e))-xx-1),yy=py(pitch)+2;
                if(yy< -NOTE_H||yy>bottom||xx+w<b.x||xx>b.x+b.width)continue;
                g.setColor(showRange&&!StudioIO.playable(r.track(),pitch)?new Color(0xe39864):trackColor(r.track()));g.fillRoundRect(xx,yy,w,NOTE_H-4,5,5);g.setColor(selected?GOLD:contrast(trackColor(r.track()))==Color.WHITE?DIM:new Color(0x172630));g.setStroke(new BasicStroke(selected?2f:1f));g.drawRoundRect(xx,yy,w,NOTE_H-4,5,5);
                if(w>12&&NOTE_H>=9){
                    g.setColor(contrast(trackColor(r.track())));Font oldFont=g.getFont();String label=keyLabel(r.track(),pitch);
                    float size=Math.max(5,Math.min(24,NOTE_H-6));g.setFont(oldFont.deriveFont(size));
                    while(size>5&&(g.getFontMetrics().stringWidth(label)>w-6||g.getFontMetrics().getHeight()>NOTE_H-4)){size-=.5f;g.setFont(oldFont.deriveFont(size));}
                    FontMetrics fm=g.getFontMetrics();if(fm.stringWidth(label)<=w-6&&fm.getHeight()<=NOTE_H-4)g.drawString(label,xx+3,yy+(NOTE_H-4-fm.getHeight())/2+fm.getAscent());g.setFont(oldFont);
                }
            }
            if(marquee!=null){g.setColor(new Color(0x5068d9c1,true));g.fill(marquee);g.setColor(ACCENT);g.setStroke(new BasicStroke(1));g.draw(marquee);}
            g.setClip(old);
            g.setColor(new Color(0x192530));g.fillRect(b.x,bottom,b.width,getHeight()-bottom);g.setColor(LINE);g.drawLine(b.x,bottom,b.x+b.width,bottom);
            g.setColor(DIM);g.drawString("VEL 127",5,bottom+13);g.drawString("0",5,getHeight()-5);int height=Math.max(1,getHeight()-bottom-12);
            if(displayLaneMode()==0)for(var r:visibleNotes.stream().sorted(Comparator.comparingInt((RollNote r)->r.note().velocity()).reversed()).toList()){var n=r.note();if(n.start()<rollStart())continue;
                int xx=x(n.start());if(xx+5<b.x||xx>b.x+b.width)continue;boolean sel=selectedNotes.contains(n.id());int v=n.velocity();if(sel&&pressed!=null&&dragged&&velocityDrag)v=Math.clamp(v+previewVelocity-pressed.velocity(),1,127);
                int h=Math.max(2,(int)Math.round(v*height/127.0));g.setColor(sel?GOLD:trackColor(r.track()));g.fillRoundRect(xx,getHeight()-5-h,5,h,3,3);
            }
            else{
                // Render reference curves first and the only editable curve last.
                var target=controllerTarget();
                for(var other:controllerOverlays())paintAutomation(g,b,other,false);
                if(target!=null)paintAutomation(g,b,target,true);

            }
            // Fixed keyboard and lane label remain visible during horizontal scrolling.
            int key=keyLeft();g.setColor(new Color(0x263746));g.fillRect(key,0,KEY,TOP);
            for(int p=topPitch;p>=0&&py(p)<bottom;p--){
                int y=py(p);boolean black=Set.of(1,3,6,8,10).contains(p%12);
                g.setColor(black?new Color(0x344251):new Color(0xc2d2dd));g.fillRect(key,y,KEY-2,Math.min(NOTE_H-1,bottom-y));
                g.setColor(black?TEXT:BG);drawKeyLabel(g,p,key,y);
            }
            g.setColor(new Color(0x192530));g.fillRect(key,bottom,KEY,getHeight()-bottom);g.setColor(DIM);g.drawString(displayLaneMode()==0?"VEL 127":automationCC()==StudioAutomation.BEND?"BEND 16383":automationCC()==StudioAutomation.PRESSURE?"PRESS 127":"CC"+automationCC()+" 127",key+5,bottom+13);g.drawString("0",key+5,getHeight()-5);
            if(displayLaneMode()>0&&controllerTarget()!=null){var target=controllerTarget();g.setColor(trackColor(target));g.drawString(limited(g,target.name,KEY-10),key+5,bottom+27);}
            g.setColor(ACCENT);if(playhead>=rollStart()&&playhead<=rollEnd()&&x(playhead)>=key+KEY){g.setStroke(new BasicStroke(2));g.drawLine(x(playhead),0,x(playhead),getHeight());}
            g.dispose();
        }
    }
}
