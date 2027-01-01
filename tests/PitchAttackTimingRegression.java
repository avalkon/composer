package com.digero.maestro.guitar;

public final class PitchAttackTimingRegression {
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    public static void main(String[] args){
        for(int rate:new int[]{22050,24000}){
            var p=new PitchAttackTiming(rate,.012,0);
            int start=rate/5, second=start+rate*7/100, end=second+rate/20;
            long a=-1;
            for(int i=0;i<end;i++){
                if(i==second)a=p.uniqueBefore(45,i,0,rate);
                double v=0;
                if(i>=start){double t=(i-start)/(double)rate;v+=.10*Math.sin(2*Math.PI*110*t)+.04*Math.sin(2*Math.PI*220*t);}
                if(i>=second){double t=(i-second)/(double)rate;v+=.12*Math.sin(2*Math.PI*146.832*t)+.05*Math.sin(2*Math.PI*293.664*t);}
                p.accept(v);
            }
            long b=p.uniqueBefore(50,end,second-rate/25,rate);
            System.out.println(rate+" onset A2="+a+" D3="+b+" expected="+start+","+second);
            check(a>=0&&Math.abs(a-start)<rate*.035,"A2 estimate");
            check(b>=0&&Math.abs(b-second)<rate*.035&&b-a>rate*.03,"Staggered D3 estimate");
            long now=rate,evidence=now-rate/20;
            long cold=p.fallback(1,now,evidence,0);
            check(Math.abs(cold-(evidence-rate*.025))<2,"Cold fallback uses confirmation duration");
            for(int i=0;i<5;i++)p.observe(1,evidence,evidence-rate/100);
            p.observe(1,evidence,evidence-rate/10);
            long learned=p.fallback(1,now,evidence,0);
            check(Math.abs(learned-(evidence-rate/100))<2,"Robust learned lag");
            check(p.fallback(1,now,evidence,now-10)==now-10,"Prior edge bound");
            check(p.fallback(1,now,0,0)>=now-rate*.200-1,"Age bound");
            p.reset();check(p.uniqueBefore(45,end,0,rate)==-1,"Reset candidates");
            check(p.fallback(1,now,evidence,0)==cold,"Reset learning");
        }
        System.out.println("PitchAttackTimingRegression passed");
    }
}
