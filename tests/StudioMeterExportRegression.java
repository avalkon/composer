package com.digero.maestro.noteedit;

import java.util.*;

public final class StudioMeterExportRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var p=StudioProject.blank();var track=p.tracks.getFirst();
        var clip=p.addClip(track,"Mixed meter",0,7680);
        clip.notes.add(EditableNote.create(60,85,p.channel(track),0,960));
        clip.notes.add(EditableNote.create(62,90,p.channel(track),2400,3360));
        clip.notes.add(EditableNote.create(64,90,p.channel(track),4800,5760));
        p.meter(0,3,4);p.meter(2880,5,8);p.meter(5280,4,4);
        byte[] before=StudioIO.bytes(p);
        var out=StudioIO.prepareAbc(p,StudioOrganic.Mode.DIRECT,false,true,false);
        check(out.text().contains("M: 3/4"),"Use initial /4 meter");
        check(out.warnings().stream().anyMatch(s->s.contains("Meter map converted to 3/4")),"Explain conversion");
        check(Arrays.equals(before,StudioIO.bytes(p)),"Original notes and maps unchanged");
        var manual=StudioIO.decode(before);manual.meterChanges.clear();
        check(out.text().equals(StudioIO.prepareAbc(manual).text()),"Matches manual rebar with untouched notes");
        boolean rejected=false;try{StudioIO.prepareAbc(p);}catch(Exception e){rejected=true;}check(rejected,"Conversion can be disabled");
        p.meter(0,6,8);p.tempo(3840,90);
        before=StudioIO.bytes(p);
        out=StudioIO.prepareAbc(p,StudioOrganic.Mode.DIRECT,true,true,false);
        check(out.text().contains("M: 4/4"),"Non-quarter initial denominator becomes 4/4");
        check(out.warnings().stream().anyMatch(s->s.contains("Tempo map converted")),"Both conversions run");
        check(Arrays.equals(before,StudioIO.bytes(p)),"Both maps untouched");
        manual=StudioIO.decode(before);manual.meterChanges.clear();manual.meter(0,4,4);
        check(out.text().equals(StudioIO.prepareAbc(manual,StudioOrganic.Mode.DIRECT,true).text()),"Equivalent to manual meter conversion then tempo flatten");
        System.out.println("StudioMeterExportRegression passed");
    }
}
