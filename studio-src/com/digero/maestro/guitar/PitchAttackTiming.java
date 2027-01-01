package com.digero.maestro.guitar;

import java.util.Arrays;

/** Timing evidence only: causal note-centred energy envelopes and bounded delay
 * learning. This does not decide which pitches are present or emit MIDI. */
final class PitchAttackTiming {
    static final int HOP=128, WINDOW=768, MIN=35, MAX=88;
    private static final int HISTORY=4, CANDIDATES=16, LEARNING=16;
    private final int rate;
    private final double gate;
    private final double[] pcm=new double[WINDOW], frame=new double[WINDOW], window=new double[WINDOW];
    private final double[][] coeff=new double[128][3], roots=new double[128][HISTORY], levels=new double[128][HISTORY];
    private final long[][] attacks=new long[128][CANDIDATES];
    private final int[] count=new int[128], next=new int[128];
    private final long[] last=new long[128];
    private final long[][] learned=new long[3][LEARNING];
    private final int[] learnedCount=new int[3], learnedNext=new int[3];
    private long position;
    private int cursor,filled,block,history;
    PitchAttackTiming(int rate,double gate,double tuningCents){
        this.rate=rate;this.gate=gate;
        for(int i=0;i<WINDOW;i++)window[i]=.5-.5*Math.cos(2*Math.PI*i/(WINDOW-1));
        for(int n=MIN;n<=MAX;n++)for(int h=0;h<3;h++){
            double hz=440*Math.pow(2,(n-69+tuningCents/100)/12)*(h+1);
            coeff[n][h]=2*Math.cos(2*Math.PI*hz/rate);
        }
        reset();
    }
    void accept(double x){
        pcm[cursor]=x;cursor=(cursor+1)%WINDOW;position++;filled=Math.min(WINDOW,filled+1);
        if(++block!=HOP)return;block=0;
        if(filled<WINDOW)return;
        for(int i=0;i<WINDOW;i++)frame[i]=pcm[(cursor+i)%WINDOW]*window[i];
        for(int n=MIN;n<=MAX;n++){
            double root=power(coeff[n][0]), level=Math.sqrt(root+.5*power(coeff[n][1])+.25*power(coeff[n][2]));
            root=Math.sqrt(root);
            double low=level,rootLow=root;
            for(int j=0;j<Math.min(history,HISTORY);j++){low=Math.min(low,levels[n][j]);rootLow=Math.min(rootLow,roots[n][j]);}
            double prev=history==0?level:levels[n][(history-1)%HISTORY];
            // Require evidence at the root as well as its harmonic family.
            // A loud harmonic alone should not timestamp a weak unrelated pitch.
            if(history>0&&root>=Math.max(gate*.30,rootLow*1.6)&&root-rootLow>=gate*.16
                &&level>=Math.max(gate*.5,low*1.8)&&level-low>=gate*.25&&level>prev*1.10
                &&position-last[n]>=Math.round(rate*.045)){
                long at=Math.max(0,position-WINDOW/2);
                attacks[n][next[n]]=at;next[n]=(next[n]+1)%CANDIDATES;
                count[n]=Math.min(CANDIDATES,count[n]+1);last[n]=position;
            }
            roots[n][history%HISTORY]=root;levels[n][history%HISTORY]=level;
        }
        if(++history>=2*HISTORY)history=HISTORY;
    }
    private double power(double c){
        double a=0,b=0;
        for(double x:frame){double v=x+c*a-b;b=a;a=v;}
        return Math.max(0,a*a+b*b-c*a*b)*16.0/(WINDOW*(double)WINDOW);
    }
    /** Only accept a unique recent rise for this pitch. No fabricated attack
     * if two plausible plucks overlap the candidate window. */
    long uniqueBefore(int n,long evidence,long earliest,long lookback){
        long result=-1,start=Math.max(earliest,evidence-lookback);
        for(int i=0;i<count[n];i++){
            long at=attacks[n][i];if(at<start||at>evidence)continue;
            if(result>=0)return -1;result=at;
        }
        return result;
    }
    /** Learn only the onset-to-first-evidence component from unambiguous
     * associated attacks, separately for solo, chord and retrigger paths. */
    void observe(int kind,long evidence,long onset){
        long delta=evidence-onset;
        if(delta<0||delta>Math.round(rate*.110))return;
        learned[kind][learnedNext[kind]]=delta;
        learnedNext[kind]=(learnedNext[kind]+1)%LEARNING;
        learnedCount[kind]=Math.min(LEARNING,learnedCount[kind]+1);
    }
    long fallback(int kind,long now,long evidence,long earliest){
        long lag=Math.round(rate*.025);
        int n=learnedCount[kind];
        if(n>=3){long[] values=Arrays.copyOf(learned[kind],n);Arrays.sort(values);lag=(values[(n-1)/2]+values[n/2])/2;}
        long total=Math.max(0,now-evidence)+lag;
        total=Math.min(Math.round(rate*.200),total);
        return Math.min(now,Math.max(Math.max(0,earliest),now-total));
    }
    void reset(){
        Arrays.fill(pcm,0);Arrays.fill(count,0);Arrays.fill(next,0);Arrays.fill(last,Long.MIN_VALUE/2);
        Arrays.fill(learnedCount,0);Arrays.fill(learnedNext,0);
        for(int n=MIN;n<=MAX;n++){Arrays.fill(roots[n],0);Arrays.fill(levels[n],0);}
        position=0;cursor=filled=block=history=0;
    }
}
