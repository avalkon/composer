package com.digero.maestro.guitar;

import java.util.Arrays;

/** Causal short-window pluck candidates, independent of pitch confirmation.
 * Sample positions are boundaries in the decoded analysis stream, not hardware timestamps.
 * A candidate is evidence of a transient, not proof of an individual pitch. */
final class FastGuitarOnsets {
    static final int HOP = 128;
    private final int rate;
    private final double gate, ratio;
    private final double[] levels = new double[4];
    private final long[] attacks = new long[32];
    private long position, last = Long.MIN_VALUE / 2;
    private int inBlock, history, count, next;
    private double energy, previousEnergy;
    FastGuitarOnsets(int rate, double gate, double ratio) {
        this.rate = rate; this.gate = gate; this.ratio = ratio;
    }
    long position() { return position; }
    void accept(double x) {
        position++;
        energy += x*x;
        if (++inBlock < HOP) return;
        // Two adjacent blocks smooth low-note cycle fluctuations while still
        // evaluating every ~5 ms. Use a recent local valley, not a lifetime floor.
        double level = Math.sqrt((energy + previousEnergy)/(2*HOP));
        double previous = history == 0 ? 0 : levels[(history-1)%levels.length];
        double low = level;
        for (int i=0; i<Math.min(history,levels.length); i++) low=Math.min(low,levels[i]);
        if (history>0 && level>=Math.max(gate*1.3,Math.max(low*ratio,low+.006))
                && level>previous*1.15 && position-last>=Math.round(rate*.035)) {
            long at=Math.max(0,position-HOP);
            // If the preceding half-window already carried energy, the
            // transient may have started there.
            if (Math.sqrt(previousEnergy/HOP)>Math.max(gate,low*1.2)) at=Math.max(0,at-HOP);
            attacks[next]=at; next=(next+1)%attacks.length;
            count=Math.min(count+1,attacks.length); last=position;
        }
        levels[history%levels.length]=level;
        // Keep history bounded even during hours of continuous audio.
        if (++history>=levels.length*2) history=levels.length;
        previousEnergy=energy; energy=0; inBlock=0;
    }
    /** Refuse to guess when more than one distinct pluck could explain the
     * first pitch evidence. One onset may explain several simultaneous pitches. */
    long uniqueBefore(long evidence, long earliest, long lookback) {
        long found=-1;
        long start=Math.max(earliest,evidence-lookback);
        for (int i=0;i<count;i++) {
            long at=attacks[i];
            if(at<start||at>evidence)continue;
            if(found>=0)return -1;
            found=at;
        }
        return found;
    }
    /** Find a transient corroborating a pitch-local rise; refuse nearly tied candidates. */
    long closestTo(long target,long earliest,long latest,long radius){
        long best=-1,distance=Long.MAX_VALUE,runnerUp=Long.MAX_VALUE;
        for(int i=0;i<count;i++){
            long at=attacks[i],d=Math.abs(at-target);
            if(at<earliest||at>latest||d>radius)continue;
            if(d<distance){runnerUp=distance;distance=d;best=at;}
            else runnerUp=Math.min(runnerUp,d);
        }
        return runnerUp!=Long.MAX_VALUE&&runnerUp-distance<HOP?-1:best;
    }
    void reset() {
        Arrays.fill(levels,0); Arrays.fill(attacks,0);
        position=0;last=Long.MIN_VALUE/2;
        inBlock=history=count=next=0;energy=previousEnergy=0;
    }
}
