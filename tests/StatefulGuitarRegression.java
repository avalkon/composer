package com.digero.maestro.guitar;
import javax.sound.midi.ShortMessage;
import java.util.*;
public final class StatefulGuitarRegression {
    private static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    private static void feed(StatefulGuitarTracker t,int rate,double cents,double sec,double amp,int... pitches){
        float[] x=new float[(int)(rate*sec)];
        for(int i=0;i<x.length;i++)for(int n:pitches){double phase=2*Math.PI*440*Math.pow(2,(n-69+cents/100)/12)*i/rate;
            x[i]+=(float)(amp/pitches.length*(.42*Math.sin(phase)+Math.sin(2*phase)+.95*Math.sin(3*phase)+.57*Math.sin(4*phase)));}
        t.accept(x,x.length);
    }
    private static Set<Integer> active(List<ShortMessage> m){Set<Integer> s=new TreeSet<>();for(var e:m){check(e.getChannel()==2,"channel");if(e.getCommand()==ShortMessage.NOTE_ON)check(e.getData2()>0&&s.add(e.getData1()),"duplicate note-on");else check(e.getCommand()==ShortMessage.NOTE_OFF&&s.remove(e.getData1()),"unpaired note-off");}return s;}
    private static long attacks(List<ShortMessage> m,int pitch){return m.stream().filter(e->e.getCommand()==ShortMessage.NOTE_ON&&e.getData1()==pitch).count();}
    public static void main(String[] args){for(int rate:new int[]{22050,24000}){
        var m=new ArrayList<ShortMessage>();var o=new StatefulGuitarTracker.Options(-34,.12,.5,3,6,3,2);
        var t=new StatefulGuitarTracker(rate,2,.012,o,m::add);
        feed(t,rate,-34,.2,0);check(m.isEmpty(),"silence");
        feed(t,rate,-34,.4,.04,50);check(active(m).equals(Set.of(50)),"rich detuned D3 "+active(m));
        feed(t,rate,-34,.035,.018,50);feed(t,rate,-34,.25,.09,50);
        check(attacks(m,50)==2,"same pitch retrigger "+attacks(m,50));
        check(active(m).equals(Set.of(50)),"held D3");
        var v=m.stream().filter(e->e.getCommand()==ShortMessage.NOTE_ON).map(ShortMessage::getData2).toList();check(v.get(1)>v.get(0),"velocity dynamics "+v);
        feed(t,rate,-34,.2,0);check(active(m).isEmpty(),"release");
        feed(t,rate,-34,.4,.16,45,50);check(active(m).equals(Set.of(45,50)),"detuned A2+D3 "+active(m));
        t.reset();check(active(m).isEmpty(),"reset");t.reset();check(active(m).isEmpty(),"reset twice");
    }System.out.println("StatefulGuitarRegression passed");}
}
