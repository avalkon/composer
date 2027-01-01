package com.digero.maestro.guitar;

/** Recording placement for confirmed monophonic edges. The detector's
 * decisions and delivery times are unchanged. Sample time is not a hardware
 * timestamp; ambiguous transients fall back to first stable pitch evidence. */
final class MonophonicAttackTiming {
    record Placement(long ageNanos,String source){}
    private final FastGuitarOnsets onsets;
    private final int rate,window,hop;
    private long last=-1;
    private final double[] history;
    private final double gate,tuning;
    MonophonicAttackTiming(int rate,int window,int hop,double gate,double ratio){
        this(rate,window,hop,gate,ratio,false,0);
    }
    MonophonicAttackTiming(int rate,int window,int hop,double gate,double ratio,boolean bass,double tuning){
        this.rate=rate;this.window=window;this.hop=hop;
        onsets=new FastGuitarOnsets(rate,gate,ratio);
        this.gate=gate;this.tuning=tuning;history=bass?new double[rate/2]:null;
    }
    void accept(double sample){
        if(history!=null)history[(int)(onsets.position()%history.length)]=sample;
        onsets.accept(sample);
    }
    Placement attack(int confirmations,boolean newPhrase){return attack(confirmations,newPhrase,-1,-1);}
    private double period(double pitch){return rate/(440*Math.pow(2,(pitch-69+tuning/100)/12));}
    private double sample(long i){return history[(int)(i%history.length)];}
    /** Compare two short waveform spans one candidate period apart. Unlike
     * the main pitch window, the span here locates evidence in sample time. */
    private double error(long at,double period,int span){
        int lag=(int)period;double frac=period-lag;
        if(at<Math.max(0,onsets.position()-history.length)||at+span+lag+1>onsets.position())return 1;
        double energy=0,diff=0;
        for(int i=0;i<span;i++){
            double a=sample(at+i),b=sample(at+i+lag)*(1-frac)+sample(at+i+lag+1)*frac;
            energy+=a*a+b*b;diff+=(a-b)*(a-b);
        }
        return energy<2*span*gate*gate?1:diff/energy;
    }
    private long bassEvidence(long first,int old,double pitch){
        if(history==null||pitch<0)return -1;
        // Period multiples cannot distinguish an octave transition reliably.
        if(old>=0&&Math.abs(Math.round(pitch)-old)%12==0)return -1;
        double p=period(pitch),q=old<0?0:period(old);
        int span=Math.max(FastGuitarOnsets.HOP,(int)Math.ceil(Math.max(p,q)));
        long start=Math.max(Math.max(0,last+1),first-window-hop);
        long end=Math.min(first,onsets.position()-span-(long)Math.ceil(Math.max(p,q))-1);
        long earliest=-1;int consecutive=0,miss=0;
        for(long at=end;at>=start;at-=FastGuitarOnsets.HOP){
            double e=error(at,p,span);
            boolean good=e<.22&&(old<0||error(at,q,span)>e+.12);
            if(good){consecutive++;earliest=at;miss=0;}
            else if(++miss>1)break;
        }
        return consecutive>=3&&end-earliest>=2*FastGuitarOnsets.HOP?earliest:-1;
    }
    Placement attack(int confirmations,boolean newPhrase,int old,double pitch){
        long now=onsets.position(),first=Math.max(0,now-(long)(confirmations-1)*hop);
        long evidence=bassEvidence(first,old,pitch);
        if(evidence>=0){
            long transientAt=onsets.uniqueBefore(Math.min(first,evidence+Math.round(rate*.030)),Math.max(Math.max(0,last+1),evidence-Math.round(rate*.030)),Math.round(rate*.060));
            if(transientAt>=0&&now-transientAt<=rate/4L)return place(transientAt,"bass-corroborated");
            return place(evidence,"bass-pitch-evidence");
        }
        if(newPhrase){
            long transientAt=onsets.uniqueBefore(first,Math.max(0,last+1),window+hop);
            if(transientAt>=0&&now-transientAt<=rate/4L)return place(transientAt,"mono-transient");
        }
        return place(first,newPhrase?"mono-evidence":"mono-transition");
    }
    Placement release(int confirmations){
        return place(onsets.position()-(long)(confirmations-1)*hop,"mono-unvoiced");
    }
    Placement resetEdge(){return place(onsets.position(),"reset");}
    private Placement place(long at,String reason){
        long now=onsets.position();
        at=Math.clamp(at,Math.max(0,Math.max(last,now-rate/4L)),now);
        last=at;return new Placement((now-at)*1_000_000_000L/rate,reason);
    }
    void reset(){onsets.reset();last=-1;}
}
