package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.*;

/** ACC5a: conservative lower-note continuity across an unrelated upper attack.
 * No pitch creation, release extension beyond a detected fragment or raw tensor edits. */
final class BasicPitchFragmentRefiner {
    private static final int RATE=22050, ATTACK=1103, GAP=992, OVERLAP=441, MIN=1985;
    private static final long MAX_WORK=80_000_000L, MAX_LOOKUPS=2_000_000L;
    private BasicPitchFragmentRefiner(){}
    private static final Comparator<OfflineTranscriber.Note> ORDER=Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch);
    private record Measure(double level,double phase,long first){}
    private static final class Budget{long work,lookups;boolean exhausted;}
    private static final class Index {
        final List<OfflineTranscriber.Note> notes;final long[] ends;
        Index(List<OfflineTranscriber.Note> notes){this.notes=notes;ends=new long[notes.size()];long end=0;for(int i=0;i<ends.length;i++){end=Math.max(end,notes.get(i).endSample());ends[i]=end;}}
        int first(long start){int lo=0,hi=ends.length;while(lo<hi){int m=(lo+hi)>>>1;if(ends[m]<=start)lo=m+1;else hi=m;}return lo;}
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Fragment candidate/source coordinate mismatch");
        if(!settings.polyphonic()||(settings.profile()!=OfflineTranscriber.Profile.GUITAR&&settings.profile()!=OfflineTranscriber.Profile.GENERAL)){progress.accept(100);return input;}
        var notes=new ArrayList<>(input.notes());notes.sort(ORDER);
        var index=new Index(notes);var byPitch=new TreeMap<Integer,List<OfflineTranscriber.Note>>();
        for(var n:notes){BasicPitchDecoder.check(cancelled);if(n.endSample()>audio.length)throw new IllegalArgumentException("Fragment outside audio");byPitch.computeIfAbsent(n.pitch(),k->new ArrayList<>()).add(n);}
        var out=new ArrayList<OfflineTranscriber.Note>();var budget=new Budget();int done=0;
        for(var group:byPitch.values()){
            OfflineTranscriber.Note prior=null;
            for(var n:group){
                BasicPitchDecoder.check(cancelled);
                if(prior!=null){
                    long gap=n.startSample()-prior.endSample();
                    if(!budget.exhausted&&gap>=-OVERLAP&&gap<=GAP&&n.endSample()>prior.endSample()&&prior.endSample()-prior.startSample()>=MIN&&n.endSample()-n.startSample()>=MIN&&merge(prior,n,index,audio,settings,budget,cancelled,diag)){
                        prior=new OfflineTranscriber.Note(prior.pitch(),prior.velocity(),prior.startSample(),n.endSample());
                    }else{out.add(prior);prior=n;}
                }else prior=n;
                if((++done&15)==0)progress.accept((int)(100L*done/Math.max(1,notes.size())));
            }
            if(prior!=null)out.add(prior);
        }
        if(budget.exhausted&&diag!=null)diag.clip("fragment","work_budget",audio.length,"window_samples="+budget.work+";lookup_checks="+budget.lookups);
        out.sort(ORDER);BasicPitchDecoder.check(cancelled);progress.accept(100);
        return new OfflineTranscriber.Result(RATE,audio.length,out);
    }
    private static double hz(int pitch){return 440*Math.pow(2,(pitch-69)/12.0);}
    private static boolean checkBudget(Budget b,BooleanSupplier cancelled){
        if((++b.lookups&255)==0)BasicPitchDecoder.check(cancelled);
        if(b.lookups>MAX_LOOKUPS){b.exhausted=true;return false;}return true;
    }
    private static boolean merge(OfflineTranscriber.Note a,OfflineTranscriber.Note b,Index index,float[] audio,OfflineTranscriber.Settings settings,Budget budget,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        long at=b.startSample();int p=a.pitch();double f=hz(p);int size=Math.clamp((int)Math.ceil(3*RATE/f),768,2048);
        if(3*RATE/f>size)return false;
        // Search for a fresh, sufficiently separated higher attack. A nearby
        // earlier upper note ending here may instead be a slide or re-attack.
        OfflineTranscriber.Note upper=null;
        for(int i=index.first(at-ATTACK);i<index.notes.size();i++){
            if(!checkBudget(budget,cancelled))return false;
            var n=index.notes.get(i);if(n.startSample()>at+ATTACK)break;
            if(n.pitch()<p+5||Math.abs(n.startSample()-at)>ATTACK)continue;
            boolean fresh=true;
            for(int j=index.first(n.startSample()-2L*ATTACK);j<index.notes.size();j++){
                if(!checkBudget(budget,cancelled))return false;
                var q=index.notes.get(j);if(q.startSample()>=n.startSample())break;
                if(Math.abs(q.pitch()-n.pitch())<=2){fresh=false;break;}
            }
            if(fresh&&(upper==null||Math.abs(n.startSample()-at)<Math.abs(upper.startSample()-at)))upper=n;
        }
        if(upper==null){if(diag!=null)diag.note("fragment","no_fresh_upper_attack",b,-1,"");return false;}
        long[] centers={a.endSample()-Math.round(.75*size),a.endSample()-Math.round(.25*size),(a.endSample()+at)/2,at+Math.round(.25*size),at+Math.round(.75*size)};
        long first=centers[0]-size/2,last=centers[4]-size/2+size;
        if(first<a.startSample()||last>b.endSample()||centers[2]<=centers[1]||centers[3]<=centers[2]){if(diag!=null)diag.note("fragment","short_context",b,upper.pitch(),"");return false;}
        // Do not mistake another note's fundamental or low harmonics for
        // continuity at the lower pitch. Test every overlapping input note.
        for(int i=index.first(first);i<index.notes.size();i++){
            if(!checkBudget(budget,cancelled))return false;
            var n=index.notes.get(i);if(n.startSample()>=last)break;
            if(n.endSample()<=first||n.pitch()==p)continue;
            double other=hz(n.pitch());
            for(int h=1;h<=(other<f?5:1);h++)if(Math.abs(f-h*other)<=1.5*RATE/size){
                if(diag!=null)diag.note("fragment","spectral_interference",b,n.pitch(),"upper_pitch="+upper.pitch());return false;
            }
        }
        if(budget.work+5L*size>MAX_WORK){budget.exhausted=true;return false;}budget.work+=5L*size;
        Measure[] v=new Measure[5];double min=Double.POSITIVE_INFINITY,max=0,rise=0;
        for(int i=0;i<5;i++){
            BasicPitchDecoder.check(cancelled);v[i]=measure(audio,centers[i]-size/2,size,f);
            min=Math.min(min,v[i].level());max=Math.max(max,v[i].level());
            if(i>0)rise=Math.max(rise,v[i].level()/Math.max(1e-9,v[i-1].level()));
        }
        double pre=(v[0].level()+v[1].level())/2,post=(v[3].level()+v[4].level())/2;
        double floor=Math.max(.003,settings.gate()*.35);
        double slope1=wrap(v[1].phase()-v[0].phase())/(v[1].first()-v[0].first());
        double slope2=wrap(v[4].phase()-v[3].phase())/(v[4].first()-v[3].first());
        double slope=(slope1+slope2)/2;
        double phaseError=Math.max(Math.abs(wrap(v[3].phase()-v[1].phase()-slope*(v[3].first()-v[1].first()))),Math.abs(wrap(v[2].phase()-v[1].phase()-slope*(v[2].first()-v[1].first()))));
        boolean continuous=min>=floor&&min>=.72*max&&post<=1.15*pre&&rise<=1.20;
        boolean coherent=phaseError<=.35&&Math.abs(slope1-slope2)*RATE/(2*Math.PI)<=3.5&&Math.abs(slope)*RATE/(2*Math.PI)<=.03*f;
        int reattack=continuous&&coherent?upperPartialAttack(index,a,first,last,centers,size,f,audio,budget,cancelled):0;
        String reason=!continuous?"energy_discontinuity":!coherent?"phase_discontinuity":reattack<0?"work_budget":reattack>0?"partial_reattack":"merged";
        if(diag!=null)diag.note("fragment",reason,b,upper.pitch(),"prior_start_sample="+a.startSample()+";prior_end_sample="+a.endSample()+";gap_samples="+(at-a.endSample())+";pre="+pre+";post="+post+";min="+min+";max="+max+";max_rise="+rise+";phase_error_rad="+phaseError+";slope_difference_hz="+(Math.abs(slope1-slope2)*RATE/(2*Math.PI))+";window_samples="+size+";reattack_partial="+reattack);
        return continuous&&coherent&&reattack==0;
    }
    // A soft new pluck may preserve fundamental amplitude and phase while
    // refreshing a separately resolvable partial. Treat this as a veto only.
    private static int upperPartialAttack(Index index,OfflineTranscriber.Note a,long first,long last,long[] centers,int size,double f,float[] audio,Budget budget,BooleanSupplier cancelled){
        for(int h=2;h<=4;h++){
            double frequency=f*h;if(frequency>=RATE*.45)break;
            boolean clear=true;
            for(int i=index.first(first);i<index.notes.size();i++){
                if(!checkBudget(budget,cancelled))return -1;
                var n=index.notes.get(i);if(n.startSample()>=last)break;
                if(n.endSample()<=first||n.pitch()==a.pitch())continue;
                double other=hz(n.pitch());
                for(int k=1;k<=8;k++)if(Math.abs(frequency-k*other)<=RATE/size){clear=false;break;}
                if(!clear)break;
            }
            if(!clear)continue;
            if(budget.work+5L*size>MAX_WORK){budget.exhausted=true;return -1;}budget.work+=5L*size;
            double[] e=new double[5];
            for(int i=0;i<5;i++){BasicPitchDecoder.check(cancelled);e[i]=measure(audio,centers[i]-size/2,size,frequency).level();}
            double pre=(e[0]+e[1])/2,post=(e[3]+e[4])/2;
            if(pre>=.0015&&post>=1.10*pre){for(int i=1;i<5;i++)if(e[i]>=.003&&e[i]>=1.35*Math.max(e[i-1],.0015))return h;}
        }
        return 0;
    }
    private static double wrap(double x){return Math.IEEEremainder(x,2*Math.PI);}
    private static Measure measure(float[] audio,long first,int size,double f){
        double omega=2*Math.PI*f/RATE,re=0,im=0;
        for(int i=0;i<size;i++){
            double x=audio[(int)first+i]*(.5-.5*Math.cos(2*Math.PI*i/(size-1)));
            re+=x*Math.cos(omega*i);im-=x*Math.sin(omega*i);
        }
        return new Measure(4*Math.hypot(re,im)/(size-1),wrap(Math.atan2(im,re)-omega*first),first);
    }
}
