package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;

public final class BassPitchRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static List<String> run(int rate,int chunk){
        var events=new ArrayList<String>();
        var detector=new GuitarTranscriber(GuitarTranscriber.Mode.BASS,rate,2,.008,StatefulGuitarTracker.Options.DEFAULT,
            m->events.add(m.getCommand()+":"+m.getChannel()+":"+m.getData1()+":"+m.getData2()));
        var pcm=new float[rate*5];var notes=new int[]{23,28,33,38,43,64};
        int length=rate*3/5,gap=rate/5;
        for(int j=0;j<notes.length;j++){
            double f=440*Math.pow(2,(notes[j]-69)/12.0);
            for(int i=0;i<length;i++){
                double time=i/(double)rate,phase=2*Math.PI*f*time;
                pcm[j*(length+gap)+i]=(float)(.09*Math.exp(-time*2)*(Math.sin(phase)+.65*Math.sin(2*phase)+.3*Math.sin(3*phase)));
            }
        }
        for(int i=0;i<pcm.length;i+=chunk){
            var x=Arrays.copyOfRange(pcm,i,Math.min(i+chunk,pcm.length));detector.accept(x,x.length);
        }
        detector.reset();
        check(events.size()==2*notes.length,"Expected paired bass events, got "+events);
        for(int i=0;i<notes.length;i++){
            check(events.get(2*i).startsWith("144:2:"+notes[i]+":"),"Correct bass pitch "+notes[i]+" "+events);
            check(events.get(2*i+1).equals("128:2:"+notes[i]+":0"),"Correct release");
        }
        return events;
    }
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000})check(run(rate,137).equals(run(rate,256)),"Chunk invariance");
        check(AudioInstrument.forMode(GuitarTranscriber.Mode.BASS)==AudioInstrument.BASS,"Bass mode identity");
        check(AudioInstrument.forMode(GuitarTranscriber.Mode.BASS_STATEFUL)==AudioInstrument.BASS&&Arrays.asList(AudioInstrument.BASS.modes()).contains(GuitarTranscriber.Mode.BASS_STATEFUL),"Bass chord mode identity and selector");
        var profile=new GuitarProfiles.Profile(GuitarTranscriber.Mode.BASS_STATEFUL,.008,StatefulGuitarTracker.Options.DEFAULT);
        check(GuitarProfiles.Profile.decode(profile.encode()).equals(profile),"Bass chord profile round trip");
        check(AudioInstrument.BASS.routeId().equals("@live-bass")&&AudioInstrument.VOCAL.routeId().equals("@live-vocal"),"Stable route identity");
        check(AudioInstrument.BASS.nodeDescription().equals("Composer Bass MIDI"),"Separate capture node");
        System.out.println("BassPitchRegression passed");
    }
}
