package com.digero.maestro.guitar;

import java.util.function.BooleanSupplier;
import static com.digero.maestro.guitar.BasicPitchDecoder.RATE;

/** Per-pass limits and a Hann-windowed projection onto a single fundamental. */
final class BasicPitchWaveform {
    private BasicPitchWaveform(){}
    static final class Budget {
        private final BooleanSupplier cancelled;
        private long samples,scans;
        private boolean exhausted;
        Budget(BooleanSupplier cancelled){this.cancelled=cancelled;}
        boolean allow(int count){
            if(exhausted)return false;
            if((++scans&255)==0)BasicPitchDecoder.check(cancelled);
            samples+=count;
            exhausted=scans>2_000_000L||samples>96_000_000L;
            return !exhausted;
        }
        boolean exhausted(){return exhausted;}
        void report(BasicPitchDiagnostics diag,String stage,long length){
            if(exhausted&&diag!=null)diag.clip(stage,"work_budget",length,"window_samples="+samples+";scans="+scans);
        }
    }
    record Measurement(double level,double phase){}
    static final class Probe {
        final int size;
        final double hz,omega;
        private final double[] re,im;
        Probe(int pitch,int size){
            this.size=size;
            hz=BasicPitchOnsetRefiner.hz(pitch);
            omega=2*Math.PI*hz/RATE;
            re=new double[size];im=new double[size];
            for(int i=0;i<size;i++){
                double weight=2*(1-Math.cos(2*Math.PI*i/(size-1)))/(size-1);
                re[i]=weight*Math.cos(omega*i);im[i]=-weight*Math.sin(omega*i);
            }
        }
        Measurement measure(float[] audio,int first){
            double x=0,y=0;
            for(int i=0;i<size;i++){x+=audio[first+i]*re[i];y+=audio[first+i]*im[i];}
            return new Measurement(Math.hypot(x,y),Math.atan2(y,x));
        }
        double frequency(Measurement a,Measurement b,int distance){
            double residual=Math.IEEEremainder(b.phase()-a.phase()-omega*distance,2*Math.PI);
            return hz+residual*RATE/(2*Math.PI*distance);
        }
    }
    static boolean interferes(double target,int otherPitch,int size){
        double other=BasicPitchOnsetRefiner.hz(otherPitch);
        for(int h=1;h<=8;h++)if(Math.abs(target-h*other)<=1.5*RATE/size)return true;
        return false;
    }
}
