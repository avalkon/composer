package com.digero.maestro.guitar;

import java.util.Arrays;

/** Direct regression for the bass-only spectral admission filter. */
public final class BassRecentEvidenceRegression {
    private static final int FFT=16384,LENGTH=3072;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static double hz(int n){return 440*Math.pow(2,(n-69)/12.0);}
    private static void tone(double[] frame,int rate,int pitch,double root,double second,double third){
        for(int i=0;i<frame.length;i++){
            double p=2*Math.PI*hz(pitch)*i/rate;
            frame[i]+=root*Math.sin(p)+second*Math.sin(2*p)+third*Math.sin(3*p);
        }
    }
    private static double[] candidates(int... pitches){double[] result=new double[128];for(int n:pitches)result[n]=.08;return result;}
    private static void only(double[] strength,int... pitches){
        for(int n=0;n<128;n++){
            boolean expected=false;for(int p:pitches)if(p==n)expected=true;
            check((strength[n]>0)==expected,"Unexpected pitch evidence at "+n+": "+Arrays.toString(pitches));
        }
    }
    // Independent FFT callback keeps the filter test device-free and standalone.
    private static void fft(double[] re,double[] im){int n=re.length;for(int i=1,j=0;i<n;i++){int b=n>>1;for(;(j&b)!=0;b>>=1)j^=b;j^=b;if(i<j){double v=re[i];re[i]=re[j];re[j]=v;}}
        for(int size=2;size<=n;size<<=1){double angle=-2*Math.PI/size,wr=Math.cos(angle),wi=Math.sin(angle);for(int start=0;start<n;start+=size){double r=1,q=0;for(int j=0;j<size/2;j++){int a=start+j,b=a+size/2;double tr=r*re[b]-q*im[b],ti=r*im[b]+q*re[b];re[b]=re[a]-tr;im[b]=im[a]-ti;re[a]+=tr;im[a]+=ti;double next=r*wr-q*wi;q=r*wi+q*wr;r=next;}}}}
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000}){
            var filter=new BassRecentEvidence(rate,.008,0,FFT,BassRecentEvidenceRegression::fft);
            var frame=new double[LENGTH];var held=new boolean[128];
            tone(frame,rate,28,.045,.11,.07);
            var strength=candidates(28,40,47,53);
            check(filter.filter(frame,hz(28),strength,held),"Harmonic candidates are not independent voices");only(strength,28);
            held[28]=true;strength=candidates(40,47);
            filter.filter(frame,hz(28),strength,held);only(strength,28);
            // A held root can still own its octave when the third partial fades.
            Arrays.fill(frame,0);tone(frame,rate,28,.075,.11,0);
            strength=candidates(28,40);filter.filter(frame,hz(28),strength,held);only(strength,28);
            // True low-register double-stop: the shorter window must not force mono.
            Arrays.fill(frame,0);Arrays.fill(held,false);
            tone(frame,rate,28,.055,.036,.017);tone(frame,rate,33,.075,.049,.023);
            strength=candidates(28,33);
            check(!filter.filter(frame,0,strength,held),"Low double-stop remains polyphonic");only(strength,28,33);
            // A fourth can create a virtual period at a much lower frequency.
            Arrays.fill(frame,0);tone(frame,rate,51,.065,.025,.012);tone(frame,rate,56,.075,.03,.013);
            strength=candidates(32,51,56);
            check(!filter.filter(frame,hz(32),strength,held),"Independent upper notes survive virtual period");only(strength,51,56);
            // A real upper note is valid when no supported lower family owns it.
            Arrays.fill(frame,0);tone(frame,rate,40,.075,.05,.03);
            strength=candidates(40);check(filter.filter(frame,hz(40),strength,held),"Real E2 allowed");only(strength,40);
            strength=candidates();filter.filter(frame,hz(40),strength,held);only(strength);
            held[40]=true;strength=candidates();filter.filter(frame,hz(40),strength,held);only(strength,40);
            Arrays.fill(frame,0);strength=candidates();filter.filter(frame,0,strength,held);only(strength);
        }
        System.out.println("BassRecentEvidenceRegression passed");
    }
}
