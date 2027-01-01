package com.digero.maestro.guitar;

import javax.sound.midi.*;
import java.nio.file.*;
import java.util.*;

public final class BasicPitchAccuracyRegression {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void msg(Track t,int command,int pitch,int value,long tick)throws Exception{
        var m=new ShortMessage();m.setMessage(command,0,pitch,value);t.add(new MidiEvent(m,tick));
    }
    private static void checkSignedTiming(BasicPitchReferenceScorer.Reference ref)throws Exception{
        var detected=List.of(new BasicPitchReferenceScorer.Note(60,.04,.55),new BasicPitchReferenceScorer.Note(60,.56,1.55));
        var both=BasicPitchReferenceScorer.score(detected,ref.notes(),.025,null);
        check(both.early()==1&&both.late()==1&&both.exact()==0&&Math.abs(both.attackSigned())<1e-9
                &&Math.abs(both.attackAbs()-.02)<1e-9,"opposite errors must cancel only in the signed sum");
        var exact=BasicPitchReferenceScorer.score(ref.notes(),ref.notes(),.025,null);
        check(exact.exact()==2&&exact.early()==0&&exact.late()==0,"exact attacks");
        Path dir=Files.createTempDirectory("composer-signed-");
        try{
            // Unequal match counts exercise match-weighted aggregation.
            try(var scorer=BasicPitchReferenceScorer.open(Map.of("a.wav",ref),dir)){
                var early=new OfflineTranscriber.Note(60,90,40,550);
                var late=new OfflineTranscriber.Note(60,90,570,1550);
                scorer.record("a","a.wav","M","GUITAR",new OfflineTranscriber.Result(1000,2000,List.of(early,late)));
                scorer.record("b","a.wav","M","GUITAR",new OfflineTranscriber.Result(1000,2000,List.of(late)));
                scorer.record("c","a.wav","N","GUITAR",new OfflineTranscriber.Result(1000,2000,List.of()));
            }
            var takes=Files.readAllLines(dir.resolve("reference-scores.csv"));
            check(takes.getFirst().endsWith("attack_mean_signed_ms,attack_early,attack_exact,attack_late")
                    &&takes.get(1).endsWith(",5.000000,1,0,1")&&takes.getLast().endsWith(",,,,0,0,0"),"per-take timing CSV");
            var totals=Files.readAllLines(dir.resolve("reference-aggregate.csv"));
            check(totals.stream().anyMatch(row->row.startsWith("M,125,all,2,")&&row.endsWith(",10.000000,1,0,2")),"weighted mean");
            var pairs=Files.readAllLines(dir.resolve("reference-matched-125ms.csv"));
            check(pairs.size()==4&&pairs.get(1).endsWith(",-10.000000")&&pairs.get(2).endsWith(",20.000000"),"paired attack signs");
        }finally{
            try(var paths=Files.list(dir)){for(var file:paths.toList())Files.delete(file);}
            Files.delete(dir);
        }
    }
    private static void checkDiagnosticAlignment()throws Exception{
        var base=new ArrayList<OfflineTranscriber.Note>();
        var changed=new ArrayList<OfflineTranscriber.Note>();
        var notes=new ArrayList<BasicPitchReferenceScorer.Note>();
        int[] lag={40,45,50,50,55,60};
        for(int i=0;i<lag.length;i++){
            notes.add(new BasicPitchReferenceScorer.Note(60,i,i+.25));
            base.add(new OfflineTranscriber.Note(60,90,i*1000+lag[i],i*1000+lag[i]+250));
            changed.add(new OfflineTranscriber.Note(60,90,i*1000+85,i*1000+335));
        }
        var ref=new BasicPitchReferenceScorer.Reference(Path.of("fixture.mid"),1,0,notes,0);
        var baseline=new OfflineTranscriber.Result(1000,6000,base);
        var other=new OfflineTranscriber.Result(1000,6000,changed);
        Path dir=Files.createTempDirectory("composer-alignment-");
        try{
            try(var scorer=BasicPitchReferenceScorer.open(Map.of("a.wav",ref),dir)){
                var offset=scorer.alignment("a.wav",baseline);
                check(offset.count()==6&&Math.abs(offset.seconds()-.05)<1e-9,"median baseline shift");
                var sparse=scorer.alignment("a.wav",new OfflineTranscriber.Result(1000,6000,base.subList(0,4)));
                check(sparse.seconds()==0&&sparse.status().equals("insufficient_matches"),"sparse fit");
                scorer.record("a","a.wav","SHORT_TRANSITIONS","GUITAR",baseline,offset);
                scorer.record("a","a.wav","RAPID_REPEATS","GUITAR",other,offset);
            }
            var drift=Files.readAllLines(dir.resolve("reference-alignment.csv"));
            check(drift.get(1).contains(",6,50.000000,5.000000,6.454972,6,50.000000,estimated"),"dispersion "+drift);
            check(drift.get(2).contains(",6,85.000000,0.000000,0.000000,6,50.000000,estimated"),"refitted to another mode");
            var fixed=Files.readAllLines(dir.resolve("reference-aggregate.csv"));
            var adjusted=Files.readAllLines(dir.resolve("reference-adjusted-aggregate.csv"));
            check(fixed.get(1).startsWith("SHORT_TRANSITIONS,25,all,1,6,6,0,6,6,"),"fixed scores changed");
            check(adjusted.get(1).startsWith("SHORT_TRANSITIONS,25,all,1,6,6,6,0,0,"),"adjustment sign");
            check(adjusted.stream().anyMatch(r->r.startsWith("RAPID_REPEATS,25,all,1,6,6,0,6,6,")),"per-mode correction leaked");
            check(adjusted.stream().anyMatch(r->r.startsWith("RAPID_REPEATS,50,all,1,6,6,6,0,0,")&&r.endsWith(",35.000000,0,0,6")),"adjusted residual");
            check(baseline.notes().getFirst().startSample()==40&&ref.notes().getFirst().start()==0,"alignment mutated source");
        }finally{
            try(var paths=Files.list(dir)){for(var file:paths.toList())Files.delete(file);}
            Files.delete(dir);
        }
    }
    public static void main(String[] args)throws Exception{
        var seq=new Sequence(Sequence.PPQ,480);var tempo=seq.createTrack();var notes=seq.createTrack();
        var change=new MetaMessage();change.setMessage(0x51,new byte[]{0x0f,0x42,0x40},3);tempo.add(new MidiEvent(change,480));
        msg(notes,ShortMessage.NOTE_ON,60,80,0);msg(notes,ShortMessage.NOTE_OFF,60,0,480);
        msg(notes,ShortMessage.NOTE_ON,60,80,480);msg(notes,ShortMessage.PITCH_BEND,0,64,500);msg(notes,ShortMessage.NOTE_ON,60,0,960);
        var ref=BasicPitchReferenceScorer.read(seq,Path.of("fixture.mid"),1,.05);
        check(ref.notes().size()==2&&ref.bends()==1,"MIDI pairing/bend count");
        check(Math.abs(ref.notes().getLast().end()-1.55)<1e-9,"tempo map or offset");
        var a=List.of(new BasicPitchReferenceScorer.Note(60,.06,.54),new BasicPitchReferenceScorer.Note(60,.56,.8),new BasicPitchReferenceScorer.Note(60,.9,1.2));
        var unmatched=new ArrayList<String>();
        var s=BasicPitchReferenceScorer.score(a,ref.notes(),.025,(kind,n)->unmatched.add(kind));
        check(s.matched()==2&&s.releaseMatched()==1&&unmatched.equals(List.of("extra")),"one-to-one / release scoring");
        checkSignedTiming(ref);
        checkDiagnosticAlignment();
        int rate=22050;var settings=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
        var n=new OfflineTranscriber.Note(57,90,BasicPitchDecoder.sample(10),BasicPitchDecoder.sample(90));
        var input=new OfflineTranscriber.Result(rate,rate*2,List.of(n));
        byte[][] ridge=new byte[100][264];
        for(int i=0;i<100;i++)ridge[i][108+(i<35?0:i<40?1:i<45?2:3)]=(byte)230;
        ridge[41][110]=(byte)103;ridge[42][110]=(byte)103;
        Arrays.fill(ridge[26],(byte)0);ridge[26][109]=(byte)230;
        check(BasicPitchContourRefiner.refine(input,ridge,settings,()->false,p->{},null,true).equals(input),"strict mode changed");
        var trace=new BasicPitchDiagnostics();
        var smooth=BasicPitchContourRefiner.refine(input,ridge,settings,()->false,p->{},trace,true,true);
        check(smooth.notes().size()==2&&smooth.notes().getLast().pitch()==58,"short confidence gap/jitter not tolerated");
        ridge[43][110]=(byte)103;
        check(BasicPitchContourRefiner.refine(input,ridge,settings,()->false,p->{},null,true,true).equals(input),"long confidence gap accepted");
        ridge[43][110]=(byte)230;ridge[41][104]=(byte)110;
        check(BasicPitchContourRefiner.refine(input,ridge,settings,()->false,p->{},null,true,true).equals(input),"competing peak accepted");
        System.out.println("BasicPitchAccuracyRegression passed");
    }
}
