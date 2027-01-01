package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;

public final class VocalPitchRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void feed(VocalPitchTracker t,int rate,int note,double seconds,double amplitude,double vibrato,Random noise){
        float[] x=new float[(int)(rate*seconds)];double phase=0;
        for(int i=0;i<x.length;i++){
            double f=440*Math.pow(2,(note-69+vibrato*Math.sin(2*Math.PI*5*i/rate))/12);
            phase+=2*Math.PI*f/rate;
            x[i]=(float)(noise!=null?amplitude*(noise.nextDouble()*2-1):amplitude*(Math.sin(phase)+.4*Math.sin(2*phase)+.2*Math.sin(3*phase)));
        }
        t.accept(x,x.length);
    }
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000}){
            var edges=new ArrayList<ShortMessage>();
            var t=new VocalPitchTracker(rate,1,.008,StatefulGuitarTracker.Options.DEFAULT,edges::add);
            feed(t,rate,60,.3,.08,0,new Random(7));check(edges.isEmpty(),"Unvoiced noise rejected");
            feed(t,rate,45,.5,.08,0,null);
            feed(t,rate,45,.8,.08,.45,null);
            check(edges.size()==1&&edges.getFirst().getData1()==45,"Stable note with vibrato");
            feed(t,rate,50,.5,.1,0,null);
            check(edges.size()==3&&edges.get(1).getCommand()==ShortMessage.NOTE_OFF&&edges.get(2).getData1()==50,"Legato pitch transition");
            feed(t,rate,50,.2,0,0,null);check(edges.size()==4,"Silence releases");
            feed(t,rate,50,.5,.06,0,null);check(edges.size()==5,"New phrase retriggers");
            t.reset();check(edges.size()==6&&edges.getLast().getCommand()==ShortMessage.NOTE_OFF,"Reset releases");
            check(edges.stream().allMatch(e->e.getChannel()==1),"Independent output channel");
            edges.clear();feed(t,rate,36,.6,.08,0,null);t.reset();
            check(edges.size()==2&&edges.getFirst().getData1()==36,"Low vocal pitch");
            edges.clear();feed(t,rate,84,.5,.08,0,null);t.reset();
            check(edges.size()==2&&edges.getFirst().getData1()==84,"High vocal pitch");
        }
        System.out.println("VocalPitchRegression passed");
    }
}
