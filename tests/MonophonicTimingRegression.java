package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;

public final class MonophonicTimingRegression {
    record Edge(int command,int pitch,int velocity,int sample,long age,String source){}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static List<Edge> run(int rate,boolean bass,boolean timed,int release){
        var mode=bass?(timed?GuitarTranscriber.Mode.BASS_TIMED:GuitarTranscriber.Mode.BASS):
            (timed?GuitarTranscriber.Mode.VOCAL_TIMED:GuitarTranscriber.Mode.VOCAL);
        var events=new ArrayList<Edge>();int[] at={0};GuitarTranscriber[] detector=new GuitarTranscriber[1];
        detector[0]=new GuitarTranscriber(mode,rate,2,.008,new StatefulGuitarTracker.Options(0,.12,.5,3,6,release,2),(m,age)->{
            events.add(new Edge(m.getCommand(),m.getData1(),m.getData2(),at[0],age,detector[0].timingSource()));
        });
        float[] one=new float[1];double phase=0;
        for(int i=0;i<rate*2;i++){
            double seconds=i/(double)rate;int note=seconds<.7?(bass?28:48):(bass?33:53);
            phase+=2*Math.PI*440*Math.pow(2,(note-69)/12.0)/rate;
            one[0]=seconds<.2||seconds>=1.4?0:(float)(.09*(Math.sin(phase)+.4*Math.sin(2*phase)));
            at[0]=i+1;detector[0].accept(one,1);
        }
        detector[0].reset();return events;
    }
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000})for(boolean bass:new boolean[]{false,true})for(int release:new int[]{3,12}){
            var legacy=run(rate,bass,false,release);var timed=run(rate,bass,true,release);
            check(legacy.size()==4&&timed.size()==4,"Paired notes and legato transition "+timed);
            long previous=-1;boolean corrected=false;
            for(int i=0;i<legacy.size();i++){
                var a=legacy.get(i);var b=timed.get(i);
                check(a.command()==b.command()&&a.pitch()==b.pitch()&&a.velocity()==b.velocity()&&a.sample()==b.sample(),"Same decisions/delivery");
                check(a.age()==0&&b.age()>=0&&b.age()<=250_000_000L,"Bounded age");
                long placement=b.sample()*1_000_000_000L/rate-b.age();
                check(placement>=previous,"Monotonic estimated placement");
                previous=placement;corrected|=b.age()>0;
            }
            check(corrected,"Some confirmation delay removed");
            if(release==12||timed.get(1).sample()==timed.get(2).sample())check(timed.get(1).sample()==timed.get(2).sample()&&timed.get(1).age()==timed.get(2).age(),"Legato transition off/on share placement");
            check(timed.getFirst().source().startsWith(bass?"bass-":"mono-"),"Timing diagnostic");
            if(bass){
                var attack=timed.getFirst();
                double at=attack.sample()/(double)rate-attack.age()/1e9;
                check(Math.abs(at-.2)<.035,"Bass first attack close to known sample boundary");
                if(release==12){
                    var transition=timed.get(2);
                    double transitionAt=transition.sample()/(double)rate-transition.age()/1e9;
                    check(transition.source().startsWith("bass-")&&Math.abs(transitionAt-.7)<.035,
                        "Bass legato transition uses local evidence, not confirmation timestamp");
                }
                var silence=new MonophonicAttackTiming(rate,2560,256,.008,2,true,0);
                for(int i=0;i<rate/5;i++)silence.accept(0);
                check(silence.attack(3,true,-1,28).source().equals("mono-evidence"),"No pitch evidence in silence");
                silence.reset();
                check(silence.resetEdge().ageNanos()==0,"Bass evidence reset clears clock");
                var octave=new MonophonicAttackTiming(rate,2560,256,.008,2,true,0);
                for(int i=0;i<rate/5;i++)octave.accept(.1*Math.sin(2*Math.PI*82.4069*i/rate));
                check(octave.attack(3,false,28,40).source().equals("mono-transition"),
                    "Do not associate ambiguous octave transition from period multiples");
            }
            var placement=new MonophonicAttackTiming(rate,1536,256,.008,2);
            for(int i=0;i<rate/10;i++)placement.accept(0);
            var fallback=placement.attack(3,true);
            check(fallback.source().equals("mono-evidence")&&fallback.ageNanos()==512_000_000_000L/rate,"No transient: only confirmation delay");
            placement.reset();
            check(placement.resetEdge().ageNanos()==0,"Reset clears sample clock");
        }
        System.out.println("MonophonicTimingRegression passed");
    }
}
