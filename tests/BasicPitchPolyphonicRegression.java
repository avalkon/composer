package com.digero.maestro.guitar;

import java.util.*;

public final class BasicPitchPolyphonicRegression {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static final int RATE=22050;
    private static final OfflineTranscriber.Settings GUITAR=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,true,0,.008);
    private static OfflineTranscriber.Note note(int pitch,int a,int b){return new OfflineTranscriber.Note(pitch,90,BasicPitchDecoder.sample(a),BasicPitchDecoder.sample(b));}
    private static boolean admitted(float[] audio,List<BasicPitchDecoder.Event> events,boolean independence,OfflineTranscriber.Settings settings){
        return BasicPitchAdmission.select(events,audio,settings,.5,true,.001,()->false,p->{},null,independence).contains(events.getLast());
    }
    public static void main(String[] args){
        // A3 (220 Hz) already sounding; A4 independently enters four frames
        // later. The lower fundamental is stable and the upper tone persists.
        var parent=new BasicPitchDecoder.Event(10,90,57,.8);
        var child=new BasicPitchDecoder.Event(14,80,69,.43);
        var events=List.of(parent,child);
        float[] independent=new float[RATE*2],coupled=new float[RATE*2];
        for(int i=(int)BasicPitchDecoder.sample(10);i<BasicPitchDecoder.sample(90);i++){
            double phase=2*Math.PI*220*i/RATE;
            coupled[i]=(float)(.12*Math.sin(phase)+.012*Math.sin(phase*2));
            independent[i]=(float)(.12*Math.sin(phase)+(i<BasicPitchDecoder.sample(14)?.012:.075)*Math.sin(phase*2));
        }
        check(!admitted(independent,events,false,GUITAR),"baseline changed");
        check(admitted(independent,events,true,GUITAR),"independent attack not recovered");
        check(!admitted(coupled,events,true,GUITAR),"constant overtone recovered");
        check(!admitted(independent,events,true,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GUITAR,false,0,.008)),"mono behavior changed");
        check(!admitted(independent,List.of(parent,new BasicPitchDecoder.Event(10,80,69,.43)),true,GUITAR),"co-onset recovered");
        // Direct neighbors and lower-note partials interfere. A distant
        // higher note has no ordinary harmonic in the lower search region.
        check(BasicPitchContourRefiner.interferes(60,63),"local neighbor");
        check(BasicPitchContourRefiner.interferes(69,57),"octave partial");
        check(!BasicPitchContourRefiner.interferes(57,69),"higher pitch should not block lower");
        var a=note(57,10,90);var far=note(76,20,70);var near=note(60,30,60);
        var all=List.of(a,far,near);
        check(BasicPitchContourRefiner.localConflicts(all,()->false)[0]==60,"missed later overlapping neighbor");
        byte[][] ridge=new byte[100][264];
        for(int i=0;i<100;i++)ridge[i][108+(i<35?0:i<40?1:i<45?2:3)]=(byte)230;
        var input=new OfflineTranscriber.Result(RATE,RATE*2,List.of(a,far));
        var old=BasicPitchContourRefiner.refine(input,ridge,GUITAR,()->false,p->{});
        check(old.equals(input),"old overlap guard changed");
        var diag=new BasicPitchDiagnostics();
        var out=BasicPitchContourRefiner.refine(input,ridge,GUITAR,()->false,p->{},diag,true);
        check(out.notes().size()==3&&out.notes().contains(far)&&out.notes().stream().anyMatch(n->n.pitch()==58),"distant overlap slide not recovered: "+out);
        check(out.notes().get(1).equals(far)&&out.notes().getLast().pitch()==58,"polyphonic result not chronological");
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("contour_overlap","distant_overlap_allowed")),"missing overlap diagnostic");
        var blocked=new OfflineTranscriber.Result(RATE,RATE*2,all);
        check(BasicPitchContourRefiner.refine(blocked,ridge,GUITAR,()->false,p->{},null,true).notes().equals(all),"nearby competitor allowed split");
        System.out.println("BasicPitchPolyphonicRegression passed");
    }
}
