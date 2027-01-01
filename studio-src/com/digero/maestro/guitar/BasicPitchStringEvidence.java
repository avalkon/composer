package com.digero.maestro.guitar;

import static com.digero.maestro.guitar.BasicPitchDecoder.RATE;
import com.digero.maestro.guitar.BasicPitchWaveform.Budget;

/** Bounded, read-only waveform checks for short guitar articulations. */
final class BasicPitchStringEvidence {
    private BasicPitchStringEvidence(){}
    private static double partial(double target,int pitch,int size){
        double root=BasicPitchOnsetRefiner.hz(pitch),found=0;
        for(int h=1;h<=8;h++){
            double f=h*root,d=Math.abs(f-target);
            if(d>1.5*RATE/size)continue;
            // Do not try to separate coincident partials or multiple interferers.
            if(found!=0||d<=.04*target||d*size/RATE<.40)return 0;
            found=f;
        }
        return found;
    }
    static boolean separable(double target,int pitch,int size){return partial(target,pitch,size)>0;}

    // Jointly fit sine and cosine at the candidate and interfering frequencies.
    // Subtract only the interfering component from a private analysis window.
    static float[] residual(float[] audio,int first,int length,double target,int pitch,int size,Budget budget){
        double other=partial(target,pitch,size);
        if(other==0||!budget.allow(6*length))return null;
        double[][] system=new double[4][5];
        double[] row=new double[4];
        for(int i=0;i<length;i++){
            double t=i*2*Math.PI/RATE;
            row[0]=Math.cos(other*t);row[1]=Math.sin(other*t);
            row[2]=Math.cos(target*t);row[3]=Math.sin(target*t);
            for(int j=0;j<4;j++){
                for(int k=0;k<4;k++)system[j][k]+=row[j]*row[k];
                system[j][4]+=row[j]*audio[first+i];
            }
        }
        // Positive definite Gram matrix. Reject poorly conditioned fits.
        for(int j=0;j<4;j++){
            double pivot=system[j][j];
            if(pivot<.05*length)return null;
            for(int k=j;k<=4;k++)system[j][k]/=pivot;
            for(int i=0;i<4;i++)if(i!=j){
                double factor=system[i][j];
                for(int k=j;k<=4;k++)system[i][k]-=factor*system[j][k];
            }
        }
        double nuisance=Math.hypot(system[0][4],system[1][4]);
        if(Math.hypot(system[2][4],system[3][4])<.25*nuisance)return null;
        float[] result=new float[length];
        for(int i=0;i<length;i++){
            double t=i*2*Math.PI*other/RATE;
            result[i]=(float)(audio[first+i]-system[0][4]*Math.cos(t)-system[1][4]*Math.sin(t));
        }
        return result;
    }

    static double attackRise(float[] audio,int start,int end,Budget budget){
        int width=Math.min(RATE/50,Math.min(start,end-start));
        if(width<RATE/100||!budget.allow(2*width))return 0;
        double pre=0,post=0;
        for(int i=0;i<width;i++){
            double a=audio[start-width+i],b=audio[start+i];
            pre+=a*a;post+=b*b;
        }
        return Math.sqrt(post/Math.max(1e-10,pre));
    }
}
