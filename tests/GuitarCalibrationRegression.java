package com.digero.maestro.guitar;
import java.util.UUID;
import java.util.prefs.Preferences;
public final class GuitarCalibrationRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        for(int rate:new int[]{22050,24000}){
            var t=new GuitarTuning(rate);
            for(int n:new int[]{35,40,45,50,55,59,64}){
                float[] x=new float[rate/3];double f=440*Math.pow(2,(n-69-.34)/12.);
                for(int i=0;i<x.length;i++){double p=2*Math.PI*f*i/rate;x[i]=(float)(.045*Math.sin(p)+.1*Math.sin(2*p)+.08*Math.sin(3*p));}
                t.accept(x,x.length);
                check(t.reading().note()==n&&Math.abs(t.reading().cents()+34)<2,"Detuned pitch "+n);
                t.accept(new float[rate/6],rate/6);
            }
            check(Math.abs(t.reading().offset()+34)<2&&t.reading().note()==-1,"Stable tuning estimate and silence");
        }
        check(java.util.Arrays.equals(GuitarTranscriber.Mode.selectable(),new GuitarTranscriber.Mode[]{
            GuitarTranscriber.Mode.MONO,GuitarTranscriber.Mode.STATEFUL,GuitarTranscriber.Mode.TIMED,GuitarTranscriber.Mode.ADAPTIVE}),"Only supported live modes selectable");
        for(var mode:GuitarTranscriber.Mode.values()){
            var expected=mode==GuitarTranscriber.Mode.POLY||mode==GuitarTranscriber.Mode.HYBRID?GuitarTranscriber.Mode.STATEFUL:mode;
            check(mode.selectableReplacement()==expected,"Live replacement for "+mode);
            var p=new GuitarProfiles.Profile(mode,.012,StatefulGuitarTracker.Options.DEFAULT);
            check(GuitarProfiles.Profile.decode(p.encode()).equals(p),"Legacy and current profile decoding "+mode);
        }
        var root=Preferences.userRoot().node("composer-tests/guitar-"+UUID.randomUUID());
        try{
            var store=new GuitarProfiles(root);
            var p=new GuitarProfiles.Profile(GuitarTranscriber.Mode.STATEFUL,.012,new StatefulGuitarTracker.Options(-34,.09,.5,3,6,3,1.8));
            store.save("Custom Shop neck",p);
            check(store.names().size()==1&&store.load("Custom Shop neck").equals(p),"Profile round trip");
            store.save("Custom Shop neck",new GuitarProfiles.Profile(GuitarTranscriber.Mode.MONO,.02,StatefulGuitarTracker.Options.DEFAULT));
            check(store.load("Custom Shop neck").mode()==GuitarTranscriber.Mode.MONO,"Profile overwrite");
            store.delete("Custom Shop neck");check(store.names().isEmpty(),"Profile deletion");
        }finally{root.removeNode();root.flush();}
        System.out.println("GuitarCalibrationRegression passed");
    }
}
