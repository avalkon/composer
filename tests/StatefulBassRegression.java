package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;

/** Synthetic streaming tests for the bass configuration of the shared tracker. */
public final class StatefulBassRegression {
    record Edge(int command,int pitch,int velocity,int sample,long age,String source) {
        long placement(int rate){return sample*1_000_000_000L/rate-age;}
        String signature(){return command+":"+pitch+":"+velocity+":"+age+":"+source;}
    }
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void add(float[] x,int rate,double begin,double end,int pitch,double amplitude){
        int start=(int)(begin*rate),stop=(int)(end*rate);
        for(int i=start;i<stop;i++){
            double phase=2*Math.PI*440*Math.pow(2,(pitch-69)/12.0)*(i-start)/rate;
            x[i]+=(float)(amplitude*(Math.sin(phase)+.65*Math.sin(2*phase)+.3*Math.sin(3*phase)));
        }
    }
    static List<Edge> run(float[] x,int rate,int chunk){
        var events=new ArrayList<Edge>();int[] at={0};StatefulGuitarTracker[] t=new StatefulGuitarTracker[1];
        t[0]=new StatefulGuitarTracker(rate,2,.008,StatefulGuitarTracker.Options.DEFAULT,true,false,true,(m,age)->{
            check(m.getChannel()==2,"Channel");events.add(new Edge(m.getCommand(),m.getData1(),m.getData2(),at[0],age,t[0].timingSource()));
        });
        for(int i=0;i<x.length;i+=chunk){int n=Math.min(chunk,x.length-i);at[0]=i+n;t[0].accept(Arrays.copyOfRange(x,i,i+n),n);}
        t[0].reset();t[0].reset();return events;
    }
    static List<Integer> attacks(List<Edge> edges){return edges.stream().filter(e->e.command()==ShortMessage.NOTE_ON).map(Edge::pitch).toList();}
    static void paired(List<Edge> edges,int rate){
        var active=new HashMap<Integer,Long>();var last=new HashMap<Integer,Long>();
        for(var e:edges){
            check(e.age()>=0&&e.age()<=250_000_000L,"Bounded age");long at=e.placement(rate);
            check(at>=last.getOrDefault(e.pitch(),0L),"Nondecreasing pitch placement");last.put(e.pitch(),at);
            if(e.command()==ShortMessage.NOTE_ON)check(e.velocity()>0&&active.put(e.pitch(),at)==null,"Paired onset");
            else check(e.command()==ShortMessage.NOTE_OFF&&active.remove(e.pitch())!=null,"Paired release");
        }
        check(active.isEmpty(),"Reset releases all notes");
    }
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000}){
            var attacks=new FastGuitarOnsets(rate,.008,2);
            for(int i=0;i<rate/3;i++){
                double t=i/(double)rate;
                attacks.accept(t>=.10&&t<.12||t>=.20&&t<.22?.08:0);
            }
            long a=attacks.closestTo(rate/10,0,attacks.position(),rate/30);
            long b=attacks.closestTo(rate/5,0,attacks.position(),rate/30);
            check(a>=0&&b>a,"Separate physical transient candidates");
            check(attacks.closestTo((a+b)/2,0,attacks.position(),rate/10)==-1,"Ambiguous equally close transients rejected");
            attacks.reset();check(attacks.closestTo(0,0,rate,rate)==-1,"Candidate reset");
            var x=new float[rate*6];int[] notes={23,28,33,38,43,64};
            for(int j=0;j<notes.length;j++)add(x,rate,.2+j*.9,.75+j*.9,notes[j],.06);
            var isolated=run(x,rate,1);paired(isolated,rate);
            check(attacks(isolated).equals(Arrays.stream(notes).boxed().toList()),"Isolated bass fundamentals "+attacks(isolated));
            check(isolated.stream().map(Edge::signature).toList().equals(run(x,rate,137).stream().map(Edge::signature).toList()),"Chunk invariant events and age");
            x=new float[rate*2];add(x,rate,.2,1.2,28,.055);add(x,rate,.65,1.55,33,.075);
            var overlap=run(x,rate,1);paired(overlap,rate);
            check(attacks(overlap).equals(List.of(28,33)),"Staggered bass double stop "+attacks(overlap));
            check(overlap.size()==4&&overlap.get(1).command()==ShortMessage.NOTE_ON&&overlap.get(2).pitch()==28&&overlap.get(2).command()==ShortMessage.NOTE_OFF,"Overlap and independent partial release");
            check(overlap.get(1).placement(rate)<overlap.get(2).placement(rate),"Recorded overlap preserved");
            check(Math.abs(overlap.get(0).placement(rate)/1e9-.2)<.035,"First pluck placed at audio onset");
            check(Math.abs(overlap.get(1).placement(rate)/1e9-.65)<.035,"Late-confirmed low overlapping pitch placed near actual attack");
            // A new pitch can start within the previous attack's association
            // window; it must not inherit the first note's timestamp.
            x=new float[rate*2];add(x,rate,.2,1.2,43,.08);add(x,rate,.325,1.2,49,.05);
            var close=run(x,rate,1);paired(close,rate);
            check(attacks(close).equals(List.of(43,49)),"Closely spaced independent pitches "+attacks(close));
            check(Math.abs(close.get(0).placement(rate)/1e9-.2)<.035&&Math.abs(close.get(1).placement(rate)/1e9-.325)<.035,"Distinct attacks retain their own times");
            check(close.get(1).source().startsWith("bass-"),"Local pitch association selected");
            x=new float[rate*2];add(x,rate,.2,1.3,38,.025);add(x,rate,.65,1.3,38,.08);
            var repeat=run(x,rate,1);paired(repeat,rate);
            check(attacks(repeat).equals(List.of(38,38)),"Reattack without silence "+attacks(repeat));
            check(repeat.get(1).sample()==repeat.get(2).sample()&&repeat.get(1).age()==repeat.get(2).age(),"Shared retrigger placement");
            check(Math.abs(repeat.get(2).placement(rate)/1e9-.65)<.025,"Reattack timestamp near stimulus");
            check(run(new float[rate],rate,137).isEmpty(),"Silence");
        }
        System.out.println("StatefulBassRegression passed");
    }
}
