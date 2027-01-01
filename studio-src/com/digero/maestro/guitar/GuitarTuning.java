package com.digero.maestro.guitar;

import java.util.Arrays;

/** Optional, read-only tuning measurement from the capture worker's PCM. */
final class GuitarTuning {
    record Reading(int note,double cents,double offset,int observations) {}
    private static final int LENGTH=2048,HOP=1024;
    private final int rate;
    private final double[] ring=new double[LENGTH], frame=new double[LENGTH], yin, history=new double[32];
    private int cursor,filled,since,used,next,lastNote=-1;
    private double lastCents;
    private volatile Reading reading=new Reading(-1,Double.NaN,Double.NaN,0);
    GuitarTuning(int rate){this.rate=rate;yin=new double[(int)(rate/58.)+3];}
    Reading reading(){return reading;}
    void accept(float[] samples,int count){
        for(int i=0;i<count;i++){
            ring[cursor]=Float.isFinite(samples[i])?samples[i]:0;
            cursor=(cursor+1)%LENGTH;filled=Math.min(LENGTH,filled+1);
            if(++since>=HOP){since=0;if(filled==LENGTH)measure();}
        }
    }
    private double median(){
        if(used==0)return Double.NaN;
        double[] sorted=Arrays.copyOf(history,used);Arrays.sort(sorted);
        return (sorted[(used-1)/2]+sorted[used/2])/2;
    }
    private void unavailable(){lastNote=-1;reading=new Reading(-1,Double.NaN,median(),used);}
    private void measure(){
        double mean=0,energy=0;
        for(int i=0;i<LENGTH;i++){frame[i]=ring[(cursor+i)%LENGTH];mean+=frame[i];energy+=frame[i]*frame[i];}
        mean/=LENGTH;
        if(energy/LENGTH-mean*mean<.004*.004){unavailable();return;}
        int min=Math.max(2,(int)(rate/1400.)),max=yin.length-2,span=LENGTH-max-1;
        double cumulative=0;yin[0]=1;
        for(int lag=1;lag<=max+1;lag++){
            double d=0;for(int i=0;i<span;i++){double delta=frame[i]-frame[i+lag];d+=delta*delta;}
            cumulative+=d;yin[lag]=cumulative>0?lag*d/cumulative:1;
        }
        for(int lag=min;lag<=max;lag++)if(yin[lag]<.12){
            while(lag<max&&yin[lag+1]<yin[lag])lag++;
            double a=yin[lag-1],b=yin[lag],c=yin[lag+1],d=a-2*b+c;
            double refined=lag+(Math.abs(d)<1e-12?0:Math.max(-.5,Math.min(.5,.5*(a-c)/d)));
            double midi=69+12*Math.log(rate/refined/440)/Math.log(2);
            int note=(int)Math.round(midi);double cents=100*(midi-note);
            if(note<35||note>88){unavailable();return;}
            if(note==lastNote&&Math.abs(cents-lastCents)<12){
                history[next]=cents;next=(next+1)%history.length;used=Math.min(history.length,used+1);
            }
            lastNote=note;lastCents=cents;reading=new Reading(note,cents,median(),used);return;
        }
        unavailable();
    }
}
