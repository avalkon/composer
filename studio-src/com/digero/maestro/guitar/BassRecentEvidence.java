package com.digero.maestro.guitar;

import java.util.Arrays;
import java.util.function.BiConsumer;

/** Bass-only recent spectral evidence, independent of note timestamps.
 * The long analysis nominates pitches; the shorter causal window rejects
 * stale/unsupported new roots and bridges brief losses of a held root. */
final class BassRecentEvidence {
    static final int WINDOW=2048;
    private static final int MIN=23,MAX=64;
    private static final int[] HARMONIC_INTERVALS={12,19,24};
    private final int rate,fftSize,lo,hi;
    private final double gate,tuning;
    private final BiConsumer<double[],double[]> fft;
    private final double[] window=new double[WINDOW],re,im,peakHz,peakAmp;
    private final double[] frequency=new double[128],root=new double[128],second=new double[128],third=new double[128],level=new double[128];
    BassRecentEvidence(int rate,double gate,double tuning,int fftSize,BiConsumer<double[],double[]> fft){
        this.rate=rate;this.gate=gate;this.tuning=tuning;this.fftSize=fftSize;this.fft=fft;
        for(int n=MIN-1;n<=MAX;n++)frequency[n]=440*Math.pow(2,(n-69+tuning/100)/12);
        lo=Math.max(2,(int)(frequency[MIN-1]*fftSize/rate));hi=Math.min(fftSize/2-2,(int)(frequency[MAX]*6*fftSize/rate));
        re=new double[fftSize];im=new double[fftSize];peakHz=new double[hi+2];peakAmp=new double[hi+2];
        for(int i=0;i<WINDOW;i++)window[i]=.5-.5*Math.cos(2*Math.PI*i/(WINDOW-1));
    }
    double attackLevel(int n){
        double f=frequency[n];
        double fundamental=level[n],h2=re[(int)Math.round(2*f*fftSize/rate)],h3=re[(int)Math.round(3*f*fftSize/rate)];
        return Math.sqrt(fundamental*fundamental+.5*h2*h2+.25*h3*h3);
    }
    private static double parabola(double a,double b,double c){double d=a-2*b+c;return Math.abs(d)<1e-12?0:Math.clamp(.5*(a-c)/d,-.5,.5);}
    boolean filter(double[] frame,double estimate,double[] strength,boolean[] held){
        Arrays.fill(re,0);Arrays.fill(im,0);
        for(int i=0;i<WINDOW;i++)re[i]=frame[frame.length-WINDOW+i]*window[i];
        fft.accept(re,im);
        double max=0;
        for(int i=lo-1;i<=hi+1;i++){re[i]=Math.hypot(re[i],im[i])*4/WINDOW;if(i>=lo&&i<=hi)max=Math.max(max,re[i]);}
        double threshold=Math.max(gate*.4,max*.08);int count=0;
        for(int i=lo;i<=hi;i++)if(re[i]>=threshold&&re[i]>re[i-1]&&re[i]>re[i+1]){
            double d=parabola(Math.log(Math.max(1e-12,re[i-1])),Math.log(re[i]),Math.log(Math.max(1e-12,re[i+1])));
            peakHz[count]=(i+d)*rate/fftSize;peakAmp[count++]=re[i];
        }
        for(int n=MIN;n<=MAX;n++){
            double f=frequency[n];root[n]=second[n]=third[n]=0;
            level[n]=re[(int)Math.round(f*fftSize/rate)];
            for(int j=0;j<count;j++){
                if(Math.abs(peakHz[j]-f)<=f*.029)root[n]=Math.max(root[n],peakAmp[j]);
                if(Math.abs(peakHz[j]-2*f)<=Math.max(1,2*f*.022))second[n]=Math.max(second[n],peakAmp[j]);
                if(Math.abs(peakHz[j]-3*f)<=Math.max(1,3*f*.022))third[n]=Math.max(third[n],peakAmp[j]);
            }
        }
        int periodic=estimate>0?(int)Math.round(69+12*Math.log(estimate/440)/Math.log(2)-tuning/100):-1;
        for(int n=MIN;n<=MAX;n++){
            if(strength[n]<=0&&!held[n])continue;
            // Two very low roots can share one broad fundamental lobe. A
            // strong separately located second harmonic can corroborate it.
            boolean lowRoot=n<35&&(level[n]>=Math.max(gate,max*.25)&&second[n]>=max*.12&&third[n]>=max*.12
                    ||level[n]>=Math.max(gate,max*.50)&&second[n]>=max*.30);
            boolean recent=root[n]>=Math.max(gate*.5,max*.16)||lowRoot;
            boolean corroborated=periodic==n&&level[n]>=Math.max(gate*.5,max*.12);
            if(!held[n]&&!recent&&!corroborated)strength[n]=0;
            // A virtual periodicity at a neighbouring pitch is not enough
            // to open a second note while the old root is still strong.
            if(!held[n]&&!recent&&n>=35){
                if(n>MIN&&held[n-1]&&root[n-1]>=Math.max(gate,max*.20)
                    ||n<MAX&&held[n+1]&&root[n+1]>=Math.max(gate,max*.20))strength[n]=0;
            }
            // A strong independent recent peak can bridge a brief long-window
            // loss of an already held note; it must never initiate a note.
            if(held[n]&&strength[n]<=0&&recent&&root[n]>=Math.max(gate*.5,max*.25)){
                boolean explained=false;
                for(int d:HARMONIC_INTERVALS)if(n-d>=MIN&&strength[n-d]>0)explained=true;
                if(!explained)strength[n]=root[n]*.7;
            }
            // A newly appearing upper partial is not an independent root if
            // the supported lower pitch still owns its harmonic family.
            // Existing upper notes are not retroactively suppressed.
            if(strength[n]>0&&!held[n])for(int d:HARMONIC_INTERVALS){
                int lower=n-d;
                if(lower>=MIN&&(held[lower]||strength[lower]>0)&&level[lower]>=Math.max(gate*.5,max*.12)&&(third[lower]>=Math.max(gate*.4,max*.12)
                        ||d==12&&root[lower]>=Math.max(gate*.7,max*.12)&&second[lower]>=max*.12&&(periodic==lower||held[lower]))){
                    strength[n]=0;break;
                }
            }
        }
        int present=0;for(int n=MIN;n<=MAX;n++)if(strength[n]>0)present++;
        return present==1;
    }
}
