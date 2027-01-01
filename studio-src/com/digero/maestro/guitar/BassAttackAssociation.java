package com.digero.maestro.guitar;

import java.util.Arrays;

/** A bounded history of pitch-local amplitude changes. Only confirmed pitches
 * ask for a placement; the evidence never creates MIDI events by itself. */
final class BassAttackAssociation {
    private static final int HISTORY=32, MIN=23, MAX=64;
    private final int rate,hop,window;
    private final double gate;
    private final double[][] levels=new double[HISTORY][128];
    private final long[] times=new long[HISTORY];
    private int next,count;
    record Attack(long at,String source){}
    BassAttackAssociation(int rate,int hop,int window,double gate){
        this.rate=rate;this.hop=hop;this.window=window;this.gate=gate;
    }
    void observe(long now,BassRecentEvidence recent,boolean voiced){
        for(int n=MIN;n<=MAX;n++)levels[next][n]=voiced?recent.attackLevel(n):0;
        times[next]=now;next=(next+1)%HISTORY;count=Math.min(count+1,HISTORY);
    }
    /** Locate a positive pitch-envelope slope in the neighbourhood of first
     * pitch evidence, then use a nearby distinct broadband transient if found.
     * The envelope timestamp is the centre of the analysis support, not a
     * uniform correction to the MIDI confirmation time. */
    Attack associate(int note,long now,long first,long earliest,FastGuitarOnsets onsets){
        long lower=Math.max(Math.max(0,earliest),now-Math.round(rate*.250));
        long latest=Math.min(now,first+Math.round(rate*.025));
        long best=-1;double bestRise=0;
        for(int k=1;k<count;k++){
            int a=(next-1-k+HISTORY)%HISTORY,b=(a+1)%HISTORY;
            if(times[b]-times[a]!=hop)continue;
            long at=times[b]-window/2-hop/2;
            if(at<lower||at>latest||first-at>Math.round(rate*.210))continue;
            double before=levels[a][note],after=levels[b][note],rise=after-before;
            if(after<gate||rise<gate*.30||rise<before*.20)continue;
            // Prefer a steep local rise, mildly favouring the recent one.
            double score=rise/(1+Math.max(0,first-at)/(rate*.16));
            if(score>bestRise){bestRise=score;best=at;}
        }
        if(best>=0){
            long broad=onsets.closestTo(best,lower,latest,Math.round(rate*.035));
            if(broad>=0)return new Attack(broad,"bass-attack-corroborated");
            return new Attack(best,"bass-pitch-rise");
        }
        return null;
    }
    void reset(){for(double[] row:levels)Arrays.fill(row,0);Arrays.fill(times,0);next=count=0;}
}
