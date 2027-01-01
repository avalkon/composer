package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;

/** Timing metadata must not change pitch/velocity decisions or note pairing. */
public final class GuitarAttackTimingRegression {
    record Edge(int command,int pitch,int velocity,long sample,long age) {}
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static List<Edge> run(int rate,boolean timed,int chunk){return run(rate,timed?GuitarTranscriber.Mode.TIMED:GuitarTranscriber.Mode.STATEFUL,chunk);}
    static List<Edge> run(int rate,GuitarTranscriber.Mode mode,int chunk){
        float[] x=new float[rate*2];
        int[] starts={rate/5,rate*4/5,rate*6/5};
        for(int j=0;j<starts.length;j++){
            int n= j==2?45:50;double f=440*Math.pow(2,(n-69)/12.);
            for(int i=0;i<rate/4;i++){
                double p=2*Math.PI*f*i/rate;
                x[starts[j]+i]=(float)(.09*Math.exp(-i/(rate*.28))*(.42*Math.sin(p)+Math.sin(2*p)+.95*Math.sin(3*p)));
            }
        }
        var events=new ArrayList<Edge>();long[] sample={0};
        var t=new GuitarTranscriber(mode,rate,0,.012,
                StatefulGuitarTracker.Options.DEFAULT,(m,age)->events.add(new Edge(m.getCommand(),m.getData1(),m.getData2(),sample[0],age)));
        for(int i=0;i<x.length;){
            int n=Math.min(chunk,x.length-i);float[] part=Arrays.copyOfRange(x,i,i+n);sample[0]+=n;
            t.accept(part,n);i+=n;
        }
        t.reset();return events;
    }
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000}){
            var detector=new FastGuitarOnsets(rate,.012,2);
            for(int i=0;i<rate/5;i++)detector.accept(0);
            long start=detector.position();
            for(int i=0;i<rate/10;i++)detector.accept(.08*Math.sin(2*Math.PI*220*i/rate));
            long at=detector.uniqueBefore(detector.position(),0,rate/5);
            check(at>=0&&Math.abs(at-start)<=2*FastGuitarOnsets.HOP,"Fast attack timestamp "+at+" vs "+start);
            for(int i=0;i<rate/10;i++)detector.accept(0);
            for(int i=0;i<rate/10;i++)detector.accept(.08*Math.sin(2*Math.PI*220*i/rate));
            check(detector.uniqueBefore(detector.position(),0,rate)==-1,"Ambiguous onset candidates must not be guessed");
            detector.reset();check(detector.position()==0&&detector.uniqueBefore(0,0,rate)==-1,"Reset clears onset history");
            var legacy=run(rate,false,1);var timed=run(rate,true,1);var chunks=run(rate,true,137);
            check(!timed.isEmpty()&&timed.size()==legacy.size()&&timed.size()==chunks.size(),"Unchanged edge count");
            boolean backdated=false;Map<Integer,Long> on=new HashMap<>();
            for(int i=0;i<timed.size();i++){
                var a=legacy.get(i);var b=timed.get(i);var c=chunks.get(i);
                check(a.command==b.command&&a.pitch==b.pitch&&a.velocity==b.velocity&&a.sample==b.sample&&a.age==0,"Pitch and emission baseline unchanged");
                check(c.command==b.command&&c.pitch==b.pitch&&c.velocity==b.velocity&&c.age==b.age,"Chunk invariant metadata");
                check(b.age>=0&&b.age<=250_000_000,"Bounded timing");
                long placed=b.sample*1_000_000_000L/rate-b.age;
                if(b.command==ShortMessage.NOTE_ON){backdated|=b.age>0;check(on.put(b.pitch,placed)==null,"Paired note on");}
                else{Long began=on.remove(b.pitch);check(began!=null&&placed>=began,"Nonnegative duration");}
            }
            check(backdated&&on.isEmpty(),"At least one estimated onset and all notes released");
            var adaptive=run(rate,GuitarTranscriber.Mode.ADAPTIVE,1);var adaptiveChunks=run(rate,GuitarTranscriber.Mode.ADAPTIVE,137);
            check(adaptive.size()==legacy.size()&&adaptive.size()==adaptiveChunks.size(),"Adaptive edge count");
            for(int i=0;i<adaptive.size();i++){
                var a=legacy.get(i);var b=adaptive.get(i);var c=adaptiveChunks.get(i);
                check(a.command==b.command&&a.pitch==b.pitch&&a.velocity==b.velocity&&a.sample==b.sample,"Adaptive preserves emission");
                check(b.age==c.age&&b.age>=0&&b.age<=250_000_000,"Adaptive timing is bounded and chunk invariant");
            }
        }
        System.out.println("GuitarAttackTimingRegression passed");
    }
}
