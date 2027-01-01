package com.digero.maestro.noteedit;

import javax.sound.midi.*;
import com.digero.common.abc.LotroInstrument;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicIntegerArray;

/** Java Sound transport. Audio is lazily opened and explicitly closed. */
public final class StudioAudio implements AutoCloseable {
    private final List<Synthesizer> synths=new ArrayList<>();
    private volatile List<Receiver> outputs=List.of();
    private volatile boolean multiPort;
    private volatile Sequencer sequence;
    record StartClock(long tick,long nanos){}
    private volatile StartClock startClock;
    StartClock startClock(){return startClock;}
    private boolean playbackMetronome,playbackCorrectOnsets;
    private long recordingClockEnd, recordingClickThrough;
    private static final long CLICK_LOOKAHEAD=StudioProject.PPQ*32L;
    private boolean pcmEnabled,isolatedPcm;
    private Map<Integer,Integer> pcmIndices=Map.of();
    private List<Integer> openedRoutes=List.of();
    private List<Set<Integer>> openedPrograms=List.of();
    private final List<javax.sound.sampled.AudioInputStream> pcmStreams=new ArrayList<>();
    private StudioPcm.Monitor pcmMonitor;
    void usePcm(boolean value){usePcm(value,false);}
    void usePcm(boolean value,boolean isolated){if(value!=pcmEnabled||isolated!=isolatedPcm){closeTransport();pcmEnabled=value;isolatedPcm=value&&isolated;}}
    StudioPcm.Level trackPcmLevel(int route){if(pcmMonitor==null||!isolatedPcm)return null;var levels=pcmMonitor.streamLevels;int index=pcmIndices.getOrDefault(route,-1);return index>=0&&index<levels.length?levels[index]:null;}
    /** Route ordinary channel messages to independently rendered stems. */
    static Receiver portReceiver(Map<Integer,Receiver> channels){return new Receiver(){
        public void send(MidiMessage m,long stamp){if(m instanceof ShortMessage s){var receiver=channels.get(s.getChannel());if(receiver!=null)receiver.send(m,stamp);}else for(var receiver:channels.values())receiver.send(m,stamp);}
        public void close(){for(var receiver:channels.values())receiver.close();}
    };}
    StudioPcm.Level pcmLevel(){return pcmMonitor==null?null:pcmMonitor.level;}
    File soundbankFile(){return soundbank;}
    final StudioMidiPorts midiPorts;
    public StudioAudio(){this(new StudioMidiPorts());}
    StudioAudio(StudioMidiPorts midiPorts){this.midiPorts=Objects.requireNonNull(midiPorts);}
    private final AtomicIntegerArray peaks=new AtomicIntegerArray(StudioMidiRouting.MAX_ROUTES);
    private final StudioVelocityActivity activity=new StudioVelocityActivity();
    // Publish a single immutable routing snapshot to the audio thread. Allocate
    // only the ports actually in use (not 64 x 16 channels for every fader move).
    private record MixState(int[] levels,int[] pans,int[] busLevels,boolean[] audible,boolean[] volumeAuto,boolean[] panAuto,LotroInstrument[] instruments,int master){
        static MixState empty(){return new MixState(new int[16],new int[16],new int[16],new boolean[16],new boolean[16],new boolean[16],new LotroInstrument[16],100);}
    }
    private volatile MixState mix=MixState.empty();
    private volatile Set<Integer> automationOverrides=Set.of();
    void automationOverrides(Set<Integer> routes){automationOverrides=Set.copyOf(routes);}
    private volatile boolean ringOutBank;
    private final StudioMetronome click=new StudioMetronome();
    private File soundbank=bundledSoundfont();
    private boolean lotro=true;
    private boolean bundled=true;
    public static File bundledSoundfont(){return StudioDesktop.soundfont();}
    public static boolean isSoundfontFile(File file){return StudioDesktop.isSoundfontFile(file);}
    public String mode(){return !lotro?"General MIDI":bundled?(isSoundfontFile(soundbank)?"LOTRO · installed SoundFont":"LOTRO · SoundFont missing"):"LOTRO · custom SoundFont";}
    public void useBundled(){setSoundbank(bundledSoundfont(),true);bundled=true;}
    private final Receiver metered=new Receiver(){
        @Override public void send(MidiMessage message,long timestamp){
            List<Receiver> receivers=outputs;if(receivers.isEmpty())return;
            if(multiPort){
                var routed=StudioMidiRouting.decode(message);
                if(routed!=null){dispatch(receivers,routed.route(),routed.message(),timestamp);return;}
                // The sequencer emits ordinary channel resets at stop, seek,
                // loop and end. Apply them to that channel on every port.
                if(message instanceof ShortMessage m){
                    if(m.getCommand()==ShortMessage.CONTROL_CHANGE&&(m.getData1()==120||m.getData1()==121||m.getData1()==123))
                        for(int port=0;port<receivers.size();port++)dispatch(receivers,16*port+m.getChannel(),m,timestamp);
                    return;
                }
                return;
            }
            if(message instanceof ShortMessage m)dispatch(receivers,m.getChannel(),m,timestamp);
            else receivers.getFirst().send(message,timestamp);
        }
        @Override public void close(){}
    };
    private void dispatch(List<Receiver> receivers,int route,ShortMessage m,long timestamp){
        int port=route/16,ch=route%16;var state=mix;if(port>=receivers.size()||route>=state.audible.length)return;
        int lane=StudioAutomation.laneFor(m);if(lane>=0&&automationOverrides.contains(route*130+lane))return;
        MidiMessage message=m;
        if(m.getCommand()==ShortMessage.NOTE_ON&&m.getData2()>0){
            if(!state.audible[route])return;peak(route,m.getData2());activity.on(route,m.getData1(),m.getData2());
        }else if(m.getCommand()==ShortMessage.NOTE_OFF||m.getCommand()==ShortMessage.NOTE_ON)activity.off(route,m.getData1());
        if(m.getCommand()==ShortMessage.CONTROL_CHANGE&&(m.getData1()==120||m.getData1()==123))activity.clear(route);
        if(m.getCommand()==ShortMessage.CONTROL_CHANGE&&(m.getData1()==7||m.getData1()==10)){
            try{message=new ShortMessage(m.getCommand(),ch,m.getData1(),m.getData1()==7?(state.volumeAuto[route]?StudioIO.scaleLevel(m.getData2(),state.busLevels[route],state.master):state.levels[route]):(state.panAuto[route]?m.getData2():state.pans[route]));}
            catch(InvalidMidiDataException ignored){}
        }
        StudioRingOut.send(receivers.get(port),message,timestamp,state.instruments[route],ringOutBank);
    }
    public boolean isLotro(){return lotro;}
    public boolean hasInput(){return midiPorts.hasKeyboard();}
    public void setSoundbank(File file,boolean lotro){closeTransport();soundbank=file;this.lotro=lotro;bundled=false;}
    private final MetaEventListener clickListener=m->{if(m.getType()==0x7f&&StudioMetronome.isEvent(m.getData()))click.click(StudioMetronome.accent(m.getData()));};
    private void ensureOpen(StudioProject p)throws Exception{
        int ports=p.portCount();List<Integer> routes=isolatedPcm?p.tracks.stream().map(p::route).toList():List.of();
        if(isolatedPcm&&routes.size()>16)throw new MidiUnavailableException("Per-track PCM metering supports up to 16 tracks in this preview. Select master PCM or normal MIDI for larger projects.");
        int count=isolatedPcm?Math.max(1,routes.size()):ports;
        var programs=soundbank==null?List.<Set<Integer>>of():StudioSoundbank.programs(p,lotro,isolatedPcm);
        if((!pcmEnabled||pcmMonitor!=null&&pcmMonitor.alive)&&openedRoutes.equals(routes)&&openedPrograms.equals(programs)&&synths.size()==count&&synths.stream().allMatch(Synthesizer::isOpen)&&sequence!=null&&sequence.isOpen())return;
        closeTransport();
        try{
            if(lotro&&!isSoundfontFile(soundbank))
                throw new MidiUnavailableException("LOTRO SoundFont missing or invalid. Choose Transport > SoundFonts > Set up LotRO SoundFont, select a complete custom SF2, or use General MIDI. A Git LFS pointer is not an SF2.");
            Soundbank bank=soundbank==null?null:MidiSystem.getSoundbank(soundbank);
            if(soundbank!=null&&bank==null)throw new MidiUnavailableException("Soundbank not supported.");
            if(lotro)for(var instrument:LotroInstrument.values())
                if(bank.getInstrument(new Patch(0,instrument.midi.id()))==null)throw new MidiUnavailableException("SoundFont missing LOTRO patch: "+instrument.friendlyName);
            var open=new ArrayList<Receiver>();
            for(int port=0;port<count;port++){
                var synth=MidiSystem.getSynthesizer();synths.add(synth);Set<Integer> needed=bank==null?null:programs.get(port);
                if(pcmEnabled)pcmStreams.add(StudioPcm.open(synth,bank,needed));else StudioPcm.openPlayback(synth,bank,needed);
                open.add(synth.getReceiver());if(!isolatedPcm)outputs=List.copyOf(open);
            }
            if(isolatedPcm){
                var indices=new HashMap<Integer,Integer>();var grouped=new ArrayList<Map<Integer,Receiver>>();for(int port=0;port<ports;port++)grouped.add(new HashMap<>());
                for(int i=0;i<routes.size();i++){int route=routes.get(i);indices.put(route,i);grouped.get(route/16).put(route%16,open.get(i));}
                outputs=grouped.stream().map(StudioAudio::portReceiver).toList();pcmIndices=Map.copyOf(indices);
            }
            openedRoutes=List.copyOf(routes);openedPrograms=programs;if(pcmEnabled)pcmMonitor=new StudioPcm.Monitor(pcmStreams);
            ringOutBank=lotro&&StudioRingOut.supports(soundbank,bank);
            sequence=MidiSystem.getSequencer(false);if(sequence==null)throw new MidiUnavailableException("No sequencer");
            sequence.open();sequence.getTransmitter().setReceiver(metered);
            sequence.addMetaEventListener(clickListener);
        }catch(Exception e){closeTransport();if(ports>1)throw new MidiUnavailableException("Could not open "+ports+" independent synthesizer ports: "+e.getMessage());throw e;}
    }
    public void prepareClick()throws Exception{click.prepare();}
    public void click(boolean accent){click.click(accent);}
    public void play(StudioProject p,long tick,boolean loop,long loopStart,long loopEnd)throws Exception{play(p,tick,loop,loopStart,loopEnd,false);}
    public void play(StudioProject p,long tick,boolean loop,long loopStart,long loopEnd,boolean metronome)throws Exception{
        play(p,tick,loop,loopStart,loopEnd,metronome,false);
    }
    void play(StudioProject p,long tick,boolean loop,long loopStart,long loopEnd,boolean metronome,boolean correctOnsets)throws Exception{
        play(p,tick,loop,loopStart,loopEnd,metronome,correctOnsets,0);
    }
    void play(StudioProject p,long tick,boolean loop,long loopStart,long loopEnd,boolean metronome,boolean correctOnsets,long recordingEnd)throws Exception{
        ensureOpen(p);stop();multiPort=p.portCount()>1;syncMix(p);
        playbackMetronome=metronome;playbackCorrectOnsets=correctOnsets;
        long start=loop&&loopStart<loopEnd&&(tick<loopStart||tick>=loopEnd)?loopStart:tick;
        Sequence data=StudioIO.playbackSequence(p,lotro,loop,loopStart,loopEnd,correctOnsets,start);
        recordingClockEnd=recordingEnd;
        if(recordingEnd>0)StudioIO.extendRecordingClock(data,recordingEnd);
        if(metronome){
            click.prepare();
            if(recordingEnd>0)recordingClickThrough=StudioIO.addMetronome(p,data,start,Math.min(recordingEnd,start+CLICK_LOOKAHEAD));
            else StudioIO.addMetronome(p,data);
        }
        installPlayback(p,data,tick,loop,loopStart,loopEnd,false);
    }
    /** Called on the transport UI timer; insert only future beats into the
     * running sequence. The end marker keeps the sequencer clock advancing. */
    void extendRecordingMetronome(StudioProject p,long at)throws InvalidMidiDataException{
        if(recordingClockEnd<=0||!playbackMetronome||!running()||recordingClickThrough>=recordingClockEnd
            ||recordingClickThrough>at+CLICK_LOOKAHEAD/2)return;
        recordingClickThrough=StudioIO.addMetronome(p,sequence.getSequence(),Math.max(at+1,recordingClickThrough),
                Math.min(recordingClockEnd,at+CLICK_LOOKAHEAD));
    }
    /** Replace the scheduled notes without pausing the UI transport or reopening any synths.
     * Prepare the new snapshot first, then capture the running clock immediately before swapping it. */
    void refreshPlayback(StudioProject p)throws Exception{
        var s=sequence;if(s==null||!s.isRunning())return;
        boolean loop=s.getLoopCount()==Sequencer.LOOP_CONTINUOUSLY;
        long loopStart=s.getLoopStartPoint(),loopEnd=loop?s.getLoopEndPoint()+1:0;
        Sequence data=StudioIO.playbackSequence(p,lotro,loop,loopStart,loopEnd,playbackCorrectOnsets,s.getTickPosition());
        if(playbackMetronome)StudioIO.addMetronome(p,data);
        if(!s.isRunning())return; // Do not restart a song that finished while rendering.
        s.stop();long at=s.getTickPosition();
        // Routed SysEx notes are not tracked by Java Sound's own note-off cache.
        // Release old notes on all logical routes without cutting their release tails.
        for(var t:p.tracks){int route=p.route(t);control(route,64,0);control(route,123,0);activity.clear(route);}
        installPlayback(p,data,at,loop,loopStart,loopEnd,true);
    }
    private void installPlayback(StudioProject p,Sequence data,long tick,boolean loop,long loopStart,long loopEnd,boolean resume)throws Exception{
        sequence.setSequence(data);
        syncMix(p);
        sequence.setLoopCount(0);sequence.setLoopStartPoint(0);sequence.setLoopEndPoint(-1);
        if(loop&&loopStart<loopEnd&&loopEnd<=sequence.getTickLength()){
            sequence.setLoopStartPoint(loopStart);sequence.setLoopEndPoint(loopEnd-1);sequence.setLoopCount(Sequencer.LOOP_CONTINUOUSLY);
            if(tick<loopStart||tick>=loopEnd)tick=loopStart;
        }
        sequence.setTickPosition(Math.clamp(tick,0,sequence.getTickLength()));syncMixAt(p,sequence.getTickPosition());for(var t:p.tracks)program(p,t);
        for(var t:p.tracks)for(int cc:t.automationLanes())if(cc!=7&&cc!=10)sendAutomation(p,t,cc,t.controlAt(cc,sequence.getTickPosition()));
        if(resume){
            if(sequence.getTickPosition()>=sequence.getTickLength())return;
            // Seeking does not chase notes, including routed notes. Rearticulate
            // notes spanning the new cursor once, rather than leaving them silent.
            resumeHeldNotes(data,sequence.getTickPosition(),loop?loopStart:0,p);
        }
        long startTick=sequence.getTickPosition(),before=System.nanoTime();
        sequence.start();
        long after=System.nanoTime();startClock=new StartClock(startTick,before+(after-before)/2);
    }
    private void resumeHeldNotes(Sequence data,long at,long from,StudioProject p)throws InvalidMidiDataException{
        var midiTracks=data.getTracks();
        for(int i=0;i<p.tracks.size();i++){
            var t=p.tracks.get(i);if(!p.audible(t))continue;
            var held=new HashMap<Integer,ArrayDeque<Integer>>();var lane=midiTracks[i+1];
            for(int j=0;j<lane.size();j++){
                var e=lane.get(j);if(e.getTick()>at)break;if(e.getTick()<from)continue;
                MidiMessage msg=e.getMessage();if(multiPort){var routed=StudioMidiRouting.decode(msg);if(routed==null)continue;msg=routed.message();}
                if(!(msg instanceof ShortMessage m))continue;
                int cmd=m.getCommand(),pitch=m.getData1();
                if(cmd==ShortMessage.NOTE_ON&&m.getData2()>0){if(e.getTick()<at)held.computeIfAbsent(pitch,k->new ArrayDeque<>()).add(m.getData2());}
                else if(cmd==ShortMessage.NOTE_OFF||cmd==ShortMessage.NOTE_ON){var q=held.get(pitch);if(q!=null&&!q.isEmpty())q.removeFirst();}
            }
            for(var entry:held.entrySet())if(!entry.getValue().isEmpty()&&(!lotro||!StudioRingOut.oneShot(t.instrument(),entry.getKey())))dispatch(outputs,p.route(t),new ShortMessage(ShortMessage.NOTE_ON,p.channel(t),entry.getKey(),entry.getValue().getLast()),-1);
        }
    }
    public void syncMix(StudioProject p){syncMixAt(p,running()?tick():0);}
    private void syncMixAt(StudioProject p,long at){
        int routes=p.portCount()*16;
        int[] l=new int[routes],pan=new int[routes],buses=new int[routes];boolean[] a=new boolean[routes],va=new boolean[routes],pa=new boolean[routes];Arrays.fill(pan,64);
        LotroInstrument[] instruments=new LotroInstrument[routes];
        for(var t:p.tracks){int ch=p.route(t);l[ch]=StudioIO.effectiveLevel(p,t,at);buses[ch]=p.busLevel(t);pan[ch]=t.controlAt(10,at);a[ch]=p.audible(t);va[ch]=!t.volumeAutomation.isEmpty();pa[ch]=!t.panAutomation.isEmpty();instruments[ch]=t.instrument();}
        boolean[] before=mix.audible;mix=new MixState(l,pan,buses,a,va,pa,instruments,p.masterLevel);
        if(!outputs.isEmpty()){
            for(var t:p.tracks){int ch=p.route(t);control(ch,7,l[ch]);control(ch,10,pan[ch]);if(ch<before.length&&before[ch]&&!a[ch]){activity.clear(ch);peaks.set(ch,0);control(ch,120,0);control(ch,123,0);}}
        }
        if(sequence!=null&&sequence.isOpen()&&sequence.getSequence()!=null&&sequence.getSequence().getTracks().length==p.tracks.size()+1)
            for(int i=0;i<p.tracks.size();i++)sequence.setTrackMute(i+1,!p.audible(p.tracks.get(i)));
    }
    private void sendAutomation(StudioProject p,StudioProject.Track t,int cc,int value)throws InvalidMidiDataException{
        if(p.port(t)<outputs.size())outputs.get(p.port(t)).send(StudioAutomation.message(p.channel(t),cc,value),-1);
    }
    void monitorAutomation(StudioProject p,StudioProject.Track t,int cc,int value)throws Exception{
        ensureOpen(p);if(!running())program(p,t);if(p.audible(t))sendAutomation(p,t,cc,cc==7?StudioIO.scaleLevel(value,p.busLevel(t),p.masterLevel):value);
    }
    public void monitor(StudioProject p,StudioProject.Track t,int pitch,int velocity,boolean on)throws Exception{
        if(on)endPreview();
        if(lotro&&!StudioIO.playable(t,pitch))return;
        if(lotro)pitch=StudioIO.lotroPitch(t,pitch);
        ensureOpen(p);syncMix(p);int route=p.route(t),ch=p.channel(t);
        if(on&&!running())program(p,t);
        if(on&&p.audible(t)){peak(route,velocity);activity.on(route,pitch,velocity);}else if(!on)activity.off(route,pitch);
        if(!on||p.audible(t))StudioRingOut.send(outputs.get(route/16),new ShortMessage(on?ShortMessage.NOTE_ON:ShortMessage.NOTE_OFF,ch,pitch,on?velocity:0),-1,t.instrument(),ringOutBank);
    }
    // The release captures the exact receiver and mapped pitch. A stale timer
    // must never reopen a bank or release a newer attack of the same pitch.
    private Runnable previewOff;
    private long previewGeneration;
    void endPreview(){previewGeneration++;var off=previewOff;previewOff=null;if(off!=null)off.run();}
    Runnable preview(StudioProject p,StudioAudition.Request request)throws Exception{
        if(running())return ()->{};
        endPreview();
        var t=request.track();if(!p.tracks.contains(t)||!p.audible(t)||lotro&&!StudioIO.playable(t,request.pitch()))return ()->{};
        ensureOpen(p);syncMixAt(p,request.tick());program(p,t);
        int pitch=lotro?StudioIO.lotroPitch(t,request.pitch()):request.pitch(),route=p.route(t),channel=p.channel(t);
        var receiver=outputs.get(route/16);var instrument=t.instrument();boolean ring=ringOutBank;
        var on=new ShortMessage(ShortMessage.NOTE_ON,channel,pitch,request.velocity());var off=new ShortMessage(ShortMessage.NOTE_OFF,channel,pitch,0);
        StudioRingOut.send(receiver,on,-1,instrument,ring);peak(route,request.velocity());activity.on(route,pitch,request.velocity());
        Runnable release=()->{try{StudioRingOut.send(receiver,off,-1,instrument,ring);}catch(RuntimeException ignored){}activity.off(route,pitch);};
        previewOff=release;long generation=previewGeneration;
        // A Swing timer can outlive the audition. Its callback must not hold
        // the old receiver (and hence the synth/SoundFont) after endPreview.
        return ()->{if(previewGeneration==generation)endPreview();};
    }
    private void peak(int ch,int v){peaks.getAndAccumulate(ch,v,Math::max);}
    public int takePeak(int channel){return peaks.getAndSet(channel,0);}
    public int heldVelocity(int channel){return activity.held(channel);}
    private void program(StudioProject p,StudioProject.Track t)throws InvalidMidiDataException{
        outputs.get(p.port(t)).send(new ShortMessage(ShortMessage.PROGRAM_CHANGE,p.channel(t),lotro?t.instrument().midi.id():t.program,0),-1);
    }
    private void control(int route,int cc,int v){try{outputs.get(route/16).send(new ShortMessage(ShortMessage.CONTROL_CHANGE,route%16,cc,v),-1);}catch(Exception ignored){}}
    public boolean running(){return sequence!=null&&sequence.isOpen()&&sequence.isRunning();}
    public long tick(){var s=sequence;return s==null?0:s.getTickPosition();}
    public void stop(){
        recordingClockEnd=recordingClickThrough=0;
        automationOverrides=Set.of();endPreview();
        // Gervill ignores All Sound Off for already-released voices. Kill held
        // one-shots before the sequencer's stop cleanup and once more after it
        // has stopped producing events. Ordinary playback/end-of-song does not
        // call this method, so the final one-shot tails can finish naturally.
        for(int i=0;i<outputs.size()*16;i++)control(i,120,0);
        if(sequence!=null&&sequence.isOpen())sequence.stop();click.stop();
        for(int i=0;i<outputs.size()*16;i++){control(i,120,0);control(i,123,0);control(i,121,0);
            try{outputs.get(i/16).send(StudioAutomation.message(i%16,StudioAutomation.BEND,8192),-1);outputs.get(i/16).send(StudioAutomation.message(i%16,StudioAutomation.PRESSURE,0),-1);}catch(Exception ignored){}
        }
        for(int i=0;i<peaks.length();i++)peaks.set(i,0);activity.clearAll();
    }
    public void disconnect(){midiPorts.close();}
    private void closeTransport(){
        stop();ringOutBank=false;click.close();
        var oldMonitor=pcmMonitor;pcmMonitor=null;
        if(oldMonitor!=null)oldMonitor.close();
        for(var stream:pcmStreams)try{stream.close();}catch(IOException ignored){}pcmStreams.clear();
        if(sequence!=null){
            var old=sequence;sequence=null;old.removeMetaEventListener(clickListener);
            for(var tx:old.getTransmitters())tx.close();
            try{old.setSequence((Sequence)null);}catch(InvalidMidiDataException ignored){}finally{old.close();}
        }
        var receivers=outputs;outputs=List.of();for(var r:receivers)r.close();for(var synth:synths)synth.close();synths.clear();
        // A blocked PCM read may only wake when the streams/synths are
        // closed. Give its worker a second opportunity to release the mix.
        if(oldMonitor!=null&&oldMonitor.thread.isAlive())oldMonitor.awaitStopped();
        multiPort=false;pcmIndices=Map.of();openedRoutes=List.of();openedPrograms=List.of();mix=MixState.empty();
    }
    /** A different document must not retain the previous song's synths/bank.
     * MIDI controller connections are independent of audio resources. */
    void releasePlayback(){closeTransport();}
    String memoryStatus(){return "Synthesizers: "+synths.size()+"; PCM streams: "+pcmStreams.size()+"; sequencer: "+(sequence!=null)+"; audition: "+(previewOff!=null);}
    boolean audioIdle(){if(running()||previewOff!=null)return false;for(int route=0;route<outputs.size()*16;route++)if(activity.held(route)>0)return false;return true;}
    @Override public void close(){disconnect();closeTransport();}
}
