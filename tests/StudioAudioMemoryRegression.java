package com.digero.maestro.noteedit;

import com.digero.common.abc.LotroInstrument;
import java.io.File;
import java.util.*;
import javax.sound.midi.*;

public class StudioAudioMemoryRegression {
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static void model(){
        var p=new StudioProject();
        var lute=p.addTrack("Lute",false);lute.lotro=LotroInstrument.LUTE_OF_AGES.name();
        var drum=p.addTrack("Drum",true);var harp=p.addTrack("Harp",false);harp.lotro=LotroInstrument.BASIC_HARP.name();harp.mute=true;
        int l=LotroInstrument.LUTE_OF_AGES.midi.id(),d=LotroInstrument.BASIC_DRUM.midi.id(),h=LotroInstrument.BASIC_HARP.midi.id();
        check(StudioSoundbank.programs(p,true,true).equals(List.of(Set.of(l),Set.of(0,d),Set.of(h))),"Isolated programs include drums and muted/empty tracks");
        check(StudioSoundbank.programs(p,true,false).equals(List.of(Set.of(l,d,h,0))),"Master port program union");
        var plan=StudioSoundbank.programs(p,true,true);harp.lotro=LotroInstrument.BASIC_FLUTE.name();
        check(!StudioSoundbank.programs(p,true,true).equals(plan),"Instrument change invalidates plan");
        for(int i=0;i<15;i++)p.addTrack("Extra "+i,false);
        check(StudioSoundbank.programs(p,true,false).size()==2,"Multiport patch sets");
        check(StudioSoundbank.programs(new StudioProject(),true,true).equals(List.of(Set.of())),"Empty project plan");

        var c=p.addClip(lute,"Notes",0,960);var a=EditableNote.create(60,90,0,0,480);var b=EditableNote.create(62,120,0,480,900);
        check(c.peakVelocity()==0,"Empty peak");c.notes.addAll(List.of(a,b));
        check(c.peakVelocity()==120&&StudioVelocity.peak(List.of(lute))==120,"Cached peak");
        c.notes.set(1,EditableNote.create(62,40,0,480,900));check(c.peakVelocity()==90,"Set invalidates peak");
        c.notes.replaceAll(n->new EditableNote(n.id(),n.pitch(),20,n.channel(),n.start(),n.end()));check(c.peakVelocity()==20,"Bulk replace invalidates peak");
        c.notes.subList(0,1).clear();check(c.peakVelocity()==20,"Sublist mutation");c.notes.removeIf(n->true);check(c.peakVelocity()==0,"Remove invalidates peak");
        check(StudioStats.time(3661.234).equals("61:01.234"),"Long elapsed time formatting");
        check(StudioMidiDisplay.field("Aé").equals("Ae     "),"Display normalization and padding");
        var profiles=new StudioMidiProfiles(StudioTestPreferences.fresh());var learn=new StudioMidiLearn(StudioTestPreferences.fresh());
        var initial=profiles.effective(learn.bindings);check(initial==profiles.effective(learn.bindings),"Stable mapping snapshot reused");
        profiles.configure("surface",new StudioMidiProfiles.Config(StudioMidiProfiles.Type.COMPACT_MC,1,StudioMidiLearn.Mode.ABSOLUTE,true,false,true,true));
        var configured=profiles.effective(learn.bindings);check(configured!=initial&&!configured.isEmpty()&&configured==profiles.effective(learn.bindings),"Profile changes invalidate mapping cache");
    }
    /** No sound device is required to check that audio shutdown drops the
     * actual Java Sound sequence and receiver, even after repeated refreshes. */
    static void transportCleanup()throws Exception{
        var audio=new StudioAudio();
        var sequenceField=StudioAudio.class.getDeclaredField("sequence");sequenceField.setAccessible(true);
        var outputsField=StudioAudio.class.getDeclaredField("outputs");outputsField.setAccessible(true);
        try{
            for(int i=0;i<12;i++){
                var seq=MidiSystem.getSequencer(false);seq.open();
                var data=new Sequence(Sequence.PPQ,960);data.createTrack().add(new MidiEvent(new ShortMessage(ShortMessage.NOTE_ON,0,60,90),0));
                seq.setSequence(data);
                final boolean[] closed={false};var receiver=new Receiver(){public void send(MidiMessage m,long stamp){}public void close(){closed[0]=true;}};
                var transmitter=seq.getTransmitter();transmitter.setReceiver(receiver);
                sequenceField.set(audio,seq);outputsField.set(audio,List.of(receiver));
                audio.releasePlayback();
                check(!seq.isOpen()&&seq.getSequence()==null&&seq.getTransmitters().isEmpty()&&closed[0],"Release detaches sequence, transmitter and output receiver");
                check(sequenceField.get(audio)==null&&((List<?>)outputsField.get(audio)).isEmpty(),"No audio snapshot retained");
            }
        }finally{audio.close();}
    }
    static void queue(){
        var queue=new StudioMidiInbox<Integer>(256);
        check(queue.offer(0),"First packet schedules drain");
        for(int i=1;i<256;i++)check(!queue.offer(i),"One drain for a burst");
        var first=queue.take();check(!first.overflow()&&first.events().size()==StudioMidiInbox.BATCH&&first.events().getFirst()==0&&first.events().getLast()==127,"First FIFO batch");
        check(queue.more(),"Schedule next batch");
        var second=queue.take();check(second.events().getFirst()==128&&second.events().getLast()==255&&!queue.more()&&queue.size()==0,"Second FIFO batch and idle");
        check(queue.offer(99)&&queue.more(),"A new burst schedules after idle");
        for(int i=0;i<256;i++)queue.offer(i);
        check(queue.size()==0&&queue.overruns()==1&&queue.take().overflow(),"Flood remains bounded and reports dropped batch");
        check(!queue.more()&&queue.offer(100)&&queue.take().events().equals(List.of(100))&&!queue.more(),"Queue resumes normally after explicit overrun");
        check(!StudioMemory.shouldTrim(StudioMemory.IDLE_THRESHOLD-1,StudioMemory.IDLE_DELAY,StudioMemory.TRIM_INTERVAL),"No automatic collection for normal heap");
        check(!StudioMemory.shouldTrim(StudioMemory.IDLE_THRESHOLD,StudioMemory.IDLE_DELAY-1,StudioMemory.TRIM_INTERVAL),"No collection without idle period");
        check(!StudioMemory.shouldTrim(StudioMemory.IDLE_THRESHOLD,StudioMemory.IDLE_DELAY,StudioMemory.TRIM_INTERVAL-1),"Throttle idle collection");
        check(StudioMemory.shouldTrim(StudioMemory.IDLE_THRESHOLD,StudioMemory.IDLE_DELAY,StudioMemory.TRIM_INTERVAL),"High committed heap is eligible only after idle and cooldown");
        var snapshot=StudioMemory.snapshot();check(snapshot.used()>=0&&snapshot.committed()>=snapshot.used()&&snapshot.report().contains("committed"),"Heap diagnostic separates used and committed");
    }
    static void velocityIndex()throws Exception{
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();c.end=3840;
        c.notes.clear();c.notes.add(EditableNote.create(60,90,0,0,960));c.notes.add(EditableNote.create(64,45,0,960,1920));
        var index=StudioNoteList.class.getDeclaredField("index");index.setAccessible(true);
        c.notesIn(0,3840);Object first=index.get(c.notes);
        var gesture=new StudioVelocity(List.of(t));gesture.apply(120);
        check(c.notesIn(0,3840).equals(c.notes)&&c.notes.getFirst().velocity()==120&&c.notes.getLast().velocity()==60,"Indexed queries return current velocities");
        check(index.get(c.notes)==first&&c.peakVelocity()==120,"REL retains geometry index and invalidates peak");
        var unchanged=c.notes.getFirst();gesture.apply(120);check(c.notes.getFirst()==unchanged&&index.get(c.notes)==first,"Identical fader value does not recreate notes or index");
        gesture.apply(90);check(c.notes.getFirst().velocity()==90&&c.notes.getLast().velocity()==45&&index.get(c.notes)==first,"Immutable fader baseline preserved");
        c.notes.set(0,c.notes.getFirst().move(0,120));c.notesIn(0,3840);check(index.get(c.notes)!=first,"Geometry edits still invalidate index");
        gesture.apply(80);check(c.notes.getFirst().start()==0&&c.notesIn(0,3840).equals(c.notes),"Gesture fallback restores baseline after geometry change");
    }
    static void mixerReuse()throws Exception{
        var frame=StudioTestPreferences.frame();
        try{
            frame.project=StudioPerformanceBenchmark.song(10,1000);
            StudioNavigationRegression.invoke(frame,"selectFirst");StudioNavigationRegression.invoke(frame,"refreshAll");
            var track=frame.project.tracks.getFirst();var clip=track.clips.getFirst();var fader=frame.trackFaders.get(track.id);var master=frame.masterFader;
            for(int i=0;i<8;i++){
                clip.notes.set(0,clip.notes.getFirst().move(0,i==0?0:1));
                StudioNavigationRegression.invoke(frame,"refreshAll");
                check(frame.trackFaders.get(track.id)==fader&&frame.masterFader==master,"Nonstructural edit retains mixer controls");
            }
            track.name="Renamed track";StudioNavigationRegression.invoke(frame,"refreshAll");
            check(frame.trackFaders.get(track.id)!=fader&&frame.masterFader!=master,"Structural label change rebuilds controls");
            fader=frame.trackFaders.get(track.id);
            frame.project=StudioIO.decode(StudioIO.bytes(frame.project));StudioNavigationRegression.invoke(frame,"selectFirst");StudioNavigationRegression.invoke(frame,"refreshAll");
            check(frame.trackFaders.get(track.id)!=fader,"Restored model does not reuse controls with stale track references");
            check(frame.memoryReport().contains("MIDI backlog:")&&frame.memoryReport().contains("Undo:"),"Memory report covers bounded retained structures");
        }finally{frame.audio.close();}
    }
    static void real(File file)throws Exception{
        var bank=MidiSystem.getSoundbank(file);
        int lute=LotroInstrument.LUTE_OF_AGES.midi.id(),drum=LotroInstrument.BASIC_DRUM.midi.id();
        var a=MidiSystem.getSynthesizer();var b=MidiSystem.getSynthesizer();
        try(var as=StudioPcm.open(a,bank,Set.of(lute));var bs=StudioPcm.open(b,bank,Set.of(drum,0))){
            check(a.getLoadedInstruments().length>0&&Arrays.stream(a.getLoadedInstruments()).allMatch(i->i.getPatch().getProgram()==lute),"Only lute loaded");
            check(Arrays.stream(b.getLoadedInstruments()).allMatch(i->Set.of(drum,0).contains(i.getPatch().getProgram())),"Only percussion and kit fallback loaded");
            var ar=a.getReceiver();var br=b.getReceiver();
            ar.send(new ShortMessage(ShortMessage.PROGRAM_CHANGE,0,lute,0),-1);
            br.send(new ShortMessage(ShortMessage.PROGRAM_CHANGE,9,drum,0),-1);
            ar.send(new ShortMessage(ShortMessage.CONTROL_CHANGE,0,10,0),-1);
            br.send(new ShortMessage(ShortMessage.CONTROL_CHANGE,9,10,127),-1);
            ar.send(new ShortMessage(ShortMessage.NOTE_ON,0,60,100),-1);
            br.send(new ShortMessage(ShortMessage.NOTE_ON,9,60,100),-1);
            var mix=new StudioPcm.Mix(List.of(as,bs));byte[] out=new byte[4096];double left=-120,right=-120;
            for(int i=0;i<20;i++){mix.read(out,0,out.length);left=Math.max(left,mix.levels[0].leftPeak());right=Math.max(right,mix.levels[1].rightPeak());}
            check(left>-60&&right>-60,"Selective melodic and drum patches really sound on independent streams");
        }finally{a.close();b.close();}
        System.out.println("PASS: real selectively loaded LOTRO melodic and percussion PCM.");
    }
    public static void main(String[] args)throws Exception{
        model();queue();velocityIndex();transportCleanup();
        javax.swing.SwingUtilities.invokeAndWait(()->{try{mixerReuse();}catch(Exception e){throw new RuntimeException(e);}});
        System.out.println("PASS: selective audio plans, bounded MIDI inbox, velocity index reuse, mixer reuse, memory diagnostics and sequencer cleanup.");
        if(args.length>0)real(new File(args[0]));
    }
}
