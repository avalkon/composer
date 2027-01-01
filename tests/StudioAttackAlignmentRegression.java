package com.digero.maestro.noteedit;

import java.util.*;
import javax.swing.*;

/** Headless coverage for the edit, its preview and the LOTRO timing check. */
public final class StudioAttackAlignmentRegression {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static EditableNote add(StudioProject.Clip clip,int pitch,long tick,long length){
        var note=EditableNote.create(pitch,40+pitch,2,tick,tick+length);
        clip.notes.add(note);
        return note;
    }
    private static StudioAttackAlignment index(StudioProject p,StudioProject.Track t,StudioProject.Clip c){
        return new StudioAttackAlignment(new StudioTempoMap(p),Map.of(c,t),Set.of(),false);
    }
    private static List<Long> starts(StudioProject.Clip clip){
        return clip.notes.stream().map(EditableNote::start).toList();
    }
    public static void main(String[] args)throws Exception{
        drumTake();
        chordsAndRolls();
        tempoChanges();
        selectionAndBounds();
        multiTrackSpacing();
        SwingUtilities.invokeAndWait(StudioAttackAlignmentRegression::multiTrackPreview);
        System.out.println("StudioAttackAlignmentRegression passed");
    }
    private static void drumTake(){
        var p=StudioProject.blank();
        var t=p.addTrack("Kit",true);
        var c=p.addClip(t,"Take",0,3840);
        var rec=new StudioRecording(p,t,c,new StudioRecording.Range(0,3840),StudioRecording.Mode.OVERDUB,0);
        int[] keys={56,46,57};
        long[] ticks={1000,1008,1022};
        for(int i=0;i<keys.length;i++){
            rec.accept(new StudioRecording.Edge(9,keys[i],70+i,true),ticks[i]);
            rec.accept(new StudioRecording.Edge(9,keys[i],0,false),ticks[i]);
        }
        rec.finish(1600);
        var tempo=new StudioTempoMap(p);
        check(StudioDiagnostics.timing(t.name,c.notes,p.bar(),tempo::microsAt,t.id).stream()
            .filter(i->i.kind()==StudioDiagnostics.Kind.RAPID_ATTACK).count()==2,"Two rapid attacks before cleanup");
        var before=List.copyOf(c.notes);
        var plan=index(p,t,c).plan(20);
        check(plan.groups()==1&&plan.moves().size()==3&&c.notes.equals(before),"Read-only preview of three hits");
        plan.apply(List.of(c));
        for(int i=0;i<3;i++)check(c.notes.get(i).equals(before.get(i).move(0,1010-ticks[i])),
            "Off-grid mean, original IDs, pitches, velocities, channels and gates");
        check(StudioDiagnostics.timing(t.name,c.notes,p.bar(),tempo::microsAt,t.id).isEmpty(),"Both warnings cleared");
        check(index(p,t,c).plan(20).moves().isEmpty(),"Already aligned hits stay put");
        p.validate();
    }
    private static void chordsAndRolls(){
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();
        add(c,55,730,400);add(c,48,700,200);add(c,52,700,220); // unsorted, two voices together
        add(c,49,1400,180);add(c,53,1430,180);add(c,56,1460,180); // do not chain two 15.6 ms gaps
        add(c,62,1900,8);add(c,62,1912,140); // flam
        add(c,64,2400,200);
        var plan=index(p,t,c).plan(20);
        check(plan.groups()==2,"Two groups, no flam or singleton");
        plan.apply(List.of(c));
        check(starts(c).equals(List.of(710L,710L,710L,1415L,1415L,1460L,1900L,1912L,2400L)),
            "Each note has one vote and the entire window is bounded");
        p.validate();
    }
    private static void tempoChanges(){
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();
        p.tempo(1000,60);
        add(c,48,976,200);add(c,52,1012,200); // each 12.5 ms from the change
        var input=index(p,t,c);
        check(input.plan(24).moves().isEmpty(),"Window uses elapsed time");
        input.plan(25).apply(List.of(c));
        check(starts(c).equals(List.of(1000L,1000L)),"Mean in milliseconds across a tempo change");
        c.notes.clear();p.tempo(1000,240);
        add(c,48,884,116);add(c,52,904,300);
        var guarded=index(p,t,c).plan(20);
        check(guarded.blocked()==1&&guarded.moves().isEmpty(),"Do not introduce a short note at a tempo change");
        for(int bad:new int[]{0,61})try{
            input.plan(bad);throw new AssertionError("Invalid window accepted");
        }catch(IllegalArgumentException expected){}
    }
    private static void selectionAndBounds(){
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();
        var a=add(c,48,400,180);var anchor=add(c,52,400,160);var b=add(c,55,420,180);
        var input=new StudioAttackAlignment(new StudioTempoMap(p),Map.of(c,t),Set.of(a.id(),b.id()),false);
        var plan=input.plan(20);
        check(plan.moves().keySet().equals(Set.of(b.id())),"Unselected chord member pins its attack");
        plan.apply(List.of(c));
        check(c.notes.get(1).equals(anchor)&&c.notes.getLast().start()==400,"Only the late selected note moved");
        c.notes.clear();
        var other=p.addClip(t,"Other take",0,3840);
        add(other,48,200,215);add(c,52,400,150);add(c,48,420,150);
        add(c,50,800,200);add(c,55,820,160);add(other,50,1005,120);
        var outside=List.copyOf(other.notes);
        index(p,t,c).plan(20).apply(List.of(c));
        check(starts(c).equals(List.of(415L,415L,805L,805L))&&outside.equals(other.notes),
            "Respect earlier and later same-pitch notes in other clips");
        var left=p.addClip(t,"Left",4200,4400);var right=p.addClip(t,"Right",4400,4800);
        add(left,48,4390,10);add(right,52,4400,120);
        var separate=new StudioAttackAlignment(new StudioTempoMap(p),Map.of(left,t,right,t),Set.of(),false).plan(20);
        check(separate.blocked()==1&&separate.moves().isEmpty(),"Cannot move a group past clip edges");
        p.validate();
    }
    private static void multiTrackSpacing(){
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();
        var t2=p.addTrack("Second",false);var c2=p.addClip(t2,"Second",0,3840);
        add(c,48,0,116);add(c,52,120,116);add(c,55,400,116);add(c,56,520,116);
        add(c2,60,90,116);add(c2,64,430,116);
        var tempo=new StudioTempoMap(p);
        var plan=new StudioAttackAlignment(tempo,Map.of(c,t,c2,t2),Set.of(),true).plan(20);
        plan.apply(List.of(c,c2));
        check(starts(c).equals(List.of(0L,116L,404L,520L))&&starts(c2).equals(List.of(116L,404L)),
            "Constrain the common tick to preserve spacing on each track");
        check(StudioDiagnostics.timing(t.name,c.notes,p.bar(),tempo::microsAt,t.id).isEmpty(),
            "Aligning across tracks must not introduce rapid attacks");
    }
    private static void multiTrackPreview(){
        var p=StudioProject.blank();var t=p.tracks.getFirst();var c=t.clips.getFirst();
        var t2=p.addTrack("Second",false);var c2=p.addClip(t2,"Second",0,3840);
        var a=add(c,48,1000,180);var b=add(c2,48,1030,250);
        var panel=new StudioAttackAlignmentPanel(new StudioTempoMap(p),Map.of(c,t,c2,t2),Set.of(a.id(),b.id()),20);
        check(panel.preview().moves().isEmpty(),"Independent tracks by default");
        panel.together.doClick(0);
        check(panel.preview().groups()==1,"Same pitch on different tracks can align");
        panel.window.setValue(10);
        check(panel.preview().moves().isEmpty(),"Narrower window refreshes count");
        var field=((JSpinner.DefaultEditor)panel.window.getEditor()).getTextField();
        field.setText("16");
        check(panel.preview().moves().size()==2&&c.notes.getFirst().equals(a)&&c2.notes.getFirst().equals(b),
            "Typing a new window previews without editing");
        panel.preview().apply(List.of(c,c2));
        check(c.notes.getFirst().start()==1015&&c2.notes.getFirst().start()==1015,"Multi-track alignment");
        p.validate();
    }
}
