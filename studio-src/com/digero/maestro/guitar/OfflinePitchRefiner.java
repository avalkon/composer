package com.digero.maestro.guitar;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Conservative noncausal harmonic-tail verification. An upper candidate is
 * removed only when its apparent release has no corresponding loss of energy
 * relative to a longer, nearly simultaneous lower harmonic owner. The test
 * does not assume all octave-related notes are false. */
final class OfflinePitchRefiner {
    private static final int WINDOW=2048;
    private record Evidence(double lower,double upper){}
    private static final class Pair {
        final int upper;final double lowHz,highHz;
        Evidence during,after;
        Pair(int upper,int low,int harmonic){this.upper=upper;lowHz=440*Math.pow(2,(low-69)/12.0);highHz=lowHz*harmonic;}
    }
    private record Probe(long sample,Pair pair,boolean after){}
    private OfflinePitchRefiner(){}
    private static int harmonic(int difference){
        for(int h=2;h<=6;h++)if(Math.abs(difference-12*Math.log(h)/Math.log(2))<.45)return h;
        return 0;
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,OfflineAttackRefiner.Samples source,double gate,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        int rate=input.sampleRate();long total=input.sampleCount();var notes=input.notes();
        long close=Math.round(rate*.060),maxShort=Math.round(rate*.100),post=Math.round(rate*.050);
        var probes=new ArrayList<Probe>();var pairs=new ArrayList<Pair>();
        int left=0;
        for(int i=0;i<notes.size();i++){
            check(cancelled);var upper=notes.get(i);long length=upper.endSample()-upper.startSample();
            if(length>maxShort)continue;
            long after=upper.endSample()+post;
            // Do not use a later attack of the same pitch as evidence that
            // this candidate failed to release.
            boolean reattack=false;
            for(int j=i+1;j<notes.size()&&notes.get(j).startSample()<after+WINDOW/2;j++)
                if(notes.get(j).pitch()==upper.pitch()){reattack=true;break;}
            if(reattack)continue;
            while(left<i&&notes.get(left).startSample()<upper.startSample()-close)left++;
            for(int j=left;j<notes.size();j++){
                var lower=notes.get(j);if(lower.startSample()>upper.startSample()+close)break;
                int h=harmonic(upper.pitch()-lower.pitch());if(h==0)continue;
                if(lower.endSample()-lower.startSample()<=length*1.5||lower.endSample()<after+WINDOW/2||after+WINDOW/2>total)continue;
                long begin=Math.max(upper.startSample(),lower.startSample());
                if(begin>=upper.endSample())continue;
                long during=begin+(upper.endSample()-begin)/2;
                var pair=new Pair(i,lower.pitch(),h);pairs.add(pair);
                probes.add(new Probe(during,pair,false));probes.add(new Probe(after,pair,true));
            }
        }
        if(probes.isEmpty()){progress.accept(100);return input;}
        probes.sort(Comparator.comparingLong(Probe::sample));
        double[] ring=new double[WINDOW],hann=new double[WINDOW];
        for(int i=0;i<WINDOW;i++)hann[i]=.5-.5*Math.cos(2*Math.PI*i/(WINDOW-1));
        long consumed=0;int cursor=0,percent=-1;
        for(var probe:probes){
            long end=probe.sample()+WINDOW/2;
            while(consumed<end){
                if((consumed&2047)==0)check(cancelled);
                double x=source.next();if(Double.isNaN(x))throw new IOException("Audio shortened during pitch verification");
                ring[cursor]=x;cursor=(cursor+1)%WINDOW;consumed++;
            }
            var pair=probe.pair();var evidence=new Evidence(amplitude(ring,hann,cursor,pair.lowHz,rate),amplitude(ring,hann,cursor,pair.highHz,rate));
            if(probe.after())pair.after=evidence;else pair.during=evidence;
            int p=(int)Math.min(99,consumed*100.0/Math.max(1,total));if(p!=percent){percent=p;progress.accept(p);}
        }
        // Read the remainder to detect changed sample counts, without retaining PCM.
        while(consumed<total){if((consumed&2047)==0)check(cancelled);if(Double.isNaN(source.next()))throw new IOException("Audio shortened during pitch verification");consumed++;}
        if(!Double.isNaN(source.next()))throw new IOException("Audio length changed during pitch verification");
        var rejected=new BitSet(notes.size());
        for(var pair:pairs){
            var a=pair.during;var b=pair.after;
            if(a.lower()<gate*.5||b.lower()<gate*.5||a.upper()<gate*.5||b.upper()<gate*.5)continue;
            double upperRetention=b.upper()/a.upper(),lowerRetention=b.lower()/a.lower(),relative=upperRetention/lowerRetention;
            // A real short upper note normally loses upper-band energy at
            // release. Persisting harmonic energy is evidence against its
            // independent note boundary, not proof of an absent octave.
            if(upperRetention>=.65&&relative>=.65&&relative<=1.65)rejected.set(pair.upper);
        }
        var result=new ArrayList<OfflineTranscriber.Note>();for(int i=0;i<notes.size();i++)if(!rejected.get(i))result.add(notes.get(i));
        check(cancelled);progress.accept(100);return new OfflineTranscriber.Result(rate,total,result);
    }
    private static void check(BooleanSupplier cancelled){if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new CancellationException();}
    private static double amplitude(double[] ring,double[] hann,int cursor,double hz,int rate){
        double angle=2*Math.PI*hz/rate,wr=Math.cos(angle),wi=Math.sin(angle),r=1,q=0,re=0,im=0;
        for(int i=0;i<WINDOW;i++){
            double x=ring[(cursor+i)%WINDOW]*hann[i];re+=x*r;im+=x*q;
            double next=r*wr-q*wi;q=r*wi+q*wr;r=next;
        }
        return Math.hypot(re,im)*4/WINDOW;
    }
}
