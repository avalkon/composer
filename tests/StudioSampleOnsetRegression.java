package com.digero.maestro.noteedit;

import com.digero.common.abc.LotroInstrument;
import javax.sound.midi.*;
import java.nio.file.*;
import java.util.*;
import java.util.prefs.Preferences;

public class StudioSampleOnsetRegression {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private record Song(StudioProject p,StudioProject.Track track,StudioProject.Clip clip){
        EditableNote note(int sample,long start,long end){
            var n=EditableNote.create(sample+12*track.instrument().octaveDelta,90,0,start,end);
            clip.notes.add(n);return n;
        }
        StudioSampleOnsets.Plan plan(long bar,long... boundaries){
            return StudioSampleOnsets.plan(track,track.notes(),new StudioTempoMap(p),bar,boundaries);
        }
    }
    static Song song(LotroInstrument i){
        var p=new StudioProject();var t=p.addTrack(i.friendlyName,false);t.lotro=i.name();t.program=i.midi.id();
        return new Song(p,t,p.addClip(t,"Timing",0,7680));
    }
    static Song fiddle(){return song(LotroInstrument.BARDIC_FIDDLE);}
    static long event(Sequence seq,int pitch,int command){
        for(var t:seq.getTracks())for(int i=0;i<t.size();i++){
            var e=t.get(i);if(e.getMessage() instanceof ShortMessage m&&m.getCommand()==command&&m.getData1()==pitch)return e.getTick();
        }throw new AssertionError("Missing MIDI event "+pitch+" "+command);
    }
    static void planner(){
        check(StudioSampleOnsets.entryCount()==96,"Full supplied timing table");
        check(StudioSampleOnsets.delayMillis(LotroInstrument.BARDIC_FIDDLE,58)==68&&
            StudioSampleOnsets.delayMillis(LotroInstrument.LONELY_MOUNTAIN_FIDDLE,72)==106&&
            StudioSampleOnsets.delayMillis(LotroInstrument.BASIC_BAGPIPE,50)==78&&
            StudioSampleOnsets.delayMillis(LotroInstrument.BASIC_FLUTE,36)==42&&
            StudioSampleOnsets.delayMillis(LotroInstrument.BASIC_BASSOON,38)==14&&
            StudioSampleOnsets.delayMillis(LotroInstrument.BASIC_HARP,58)==0,"Instrument/sample keys, not sounding pitch");
        var s=fiddle();var a=s.note(58,960,1440);var b=s.note(60,1920,2400);var zero=s.note(64,0,240);
        var plan=s.plan(0);check(plan.start(a)==829&&plan.start(b)==1920&&plan.start(zero)==0,"Full measured correction; unmapped and song start unchanged");
        check(plan.requested()==2&&plan.applied()==1,"Applied/skipped counters");
        s=fiddle();a=s.note(59,960,1440);b=s.note(61,960,1440);plan=s.plan(0);
        check(plan.start(a)==941&&plan.start(b)==941,"Equal-delay chord remains a simultaneous attack");
        s=fiddle();a=s.note(59,960,1440);b=s.note(60,960,1440);plan=s.plan(0);
        check(plan.applied()==0,"Don't split a chord into a 10 ms fast attack");
        s=fiddle();a=s.note(58,960,1440);b=s.note(59,960,1440);var c=s.note(60,960,1440);plan=s.plan(0);
        check(plan.start(a)==829&&plan.start(b)==960&&plan.start(c)==960,"Safe 68 ms subgroup, unsafe 10 ms subgroup skipped");
        s=fiddle();s.note(60,480,520);a=s.note(58,640,1000);check(s.plan(0).start(a)==640,"No new rapid attack after prior pitch");
        s=fiddle();s.note(58,400,900);a=s.note(58,960,1450);check(s.plan(0).start(a)==960,"No early same-pitch reattack before previous release");
        s=fiddle();for(int pitch=36;pitch<42;pitch++)s.note(pitch,480,900);a=s.note(58,960,1440);
        check(s.plan(0).start(a)==960,"No new seventh simultaneous pitch");
        s=fiddle();a=s.note(58,960,1440);s.track.automationPoint(7,900,40);
        check(s.plan(0).start(a)==960,"No anticipation of authored controller change");
        s=fiddle();s.p.tempo(960,60);a=s.note(58,1000,1440);plan=s.plan(0);
        var tempo=new StudioTempoMap(s.p);check(plan.start(a)<960&&Math.abs(tempo.microsAt(a.start())-tempo.microsAt(plan.start(a))-68000)<522,"Elapsed ms across a tempo change");
        s=fiddle();a=s.note(58,960,1440);check(s.plan(0,900).start(a)==960&&s.plan(0,800).start(a)==829,"Never cross a seek/loop edge");
        s=fiddle();a=s.note(59,3840,4400);check(s.plan(0).start(a)<3840&&s.plan(s.p.bar()).start(a)==3840,"ABC cannot introduce a sub-60 ms bar fragment");
        System.out.println("PASS: 96 sample delay entries, full-ms onset planning, tempo changes, chords, rapid attacks, overlaps, polyphony, automation and boundaries.");
    }
    static void integration()throws Exception{
        var s=fiddle();s.note(58,960,1440);byte[] before=StudioIO.bytes(s.p);
        var plain=StudioIO.playbackSequence(s.p,true,false,0,0);
        var corrected=StudioIO.playbackSequence(s.p,true,false,0,0,true,0);
        check(event(plain,58,ShortMessage.NOTE_ON)==960&&event(corrected,58,ShortMessage.NOTE_ON)==829,"LOTRO playback sample pitch and corrected onset");
        check(event(corrected,58,ShortMessage.NOTE_OFF)==1440,"Note release is unchanged");
        check(event(StudioIO.playbackSequence(s.p,true,false,0,0,true,900),58,ShortMessage.NOTE_ON)==960,"Playback at seek boundary does not lose attack");
        check(event(StudioIO.playbackSequence(s.p,true,true,0,900,true,0),58,ShortMessage.NOTE_ON)==960,"Do not drag post-loop note into loop");
        check(event(StudioIO.playbackSequence(s.p,false,false,0,0,true,0),70,ShortMessage.NOTE_ON)==960,"GM playback unchanged");
        check(event(StudioIO.sequence(s.p,true,false,true,true),58,ShortMessage.NOTE_ON)==829,"WAV uses same corrected sequence");
        Path dir=Files.createTempDirectory("composer-onset-");
        try{
            Path midi=dir.resolve("authored.mid"),performance=dir.resolve("corrected.mid");
            StudioIO.exportMidi(s.p,midi);StudioIO.exportMidi(s.p,performance,true);
            check(event(MidiSystem.getSequence(midi.toFile()),70,ShortMessage.NOTE_ON)==960&&event(MidiSystem.getSequence(performance.toFile()),70,ShortMessage.NOTE_ON)==829,"Explicit MIDI correction preserves sounding pitch/program format");
            var abc=StudioIO.prepareAbc(s.p,StudioOrganic.Mode.DIRECT,false,true);
            var regular=StudioIO.prepareAbc(s.p);
            var note=AbcDocumentIO.readText(abc.text()).layers.getFirst().notes.getFirst();
            var regularNote=AbcDocumentIO.readText(regular.text()).layers.getFirst().notes.getFirst();
            check(Math.abs(note.start()-829)<=2&&Math.abs(regularNote.start()-960)<=2,"Direct ABC round-trip preserves advance");
            check(abc.warnings().stream().anyMatch(w->w.contains("1 of 1 mapped notes advanced")),"ABC reports applied corrections");
            s.p.tempo(480,90);
            check(StudioIO.prepareAbc(s.p,StudioOrganic.Mode.DIRECT,true,true).warnings().stream().anyMatch(w->w.contains("sample onset correction")),"Correction applied after tempo flattening");
            s.p.tempo(480,120);s.p.tempos.removeIf(t->t.tick()==480);
            check(Arrays.equals(before,StudioIO.bytes(s.p)),"Project bytes, note positions and stored timing unchanged");
            for(var mode:List.of(StudioOrganic.Mode.SINGLE,StudioOrganic.Mode.MULTI2)){
                var organic=StudioIO.prepareAbc(s.p,mode,false,true);
                check(organic.text().contains("%%organic")&&organic.warnings().stream().anyMatch(w->w.contains("1 of 1 mapped notes advanced")),"Organic timing accepts compensated performance input: "+mode);
            }
            check(Arrays.equals(before,StudioIO.bytes(s.p)),"Organic export leaves project unchanged");
        }finally{try(var files=Files.list(dir)){for(var f:files.toList())Files.deleteIfExists(f);}Files.deleteIfExists(dir);}
        Preferences prefs=Preferences.userRoot().node("composer/sample-onset-test-"+UUID.randomUUID());
        try{var o=new StudioOptions(prefs);check(!o.sampleOnsetCorrection&&!o.sampleOnsetMidi,"Default off");
            o.sampleOnsetCorrection=true;o.sampleOnsetMidi=true;o.save();var restored=new StudioOptions(prefs);
            check(restored.sampleOnsetCorrection&&restored.sampleOnsetMidi,"Options persist independently of project");
        }finally{prefs.removeNode();}
        System.out.println("PASS: sample onset correction in playback, WAV timing, opt-in MIDI, direct and Maestro organic ABC, project immutability and preferences.");
    }
    public static void main(String[] args)throws Exception{planner();integration();}
}
