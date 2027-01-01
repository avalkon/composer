package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.*;

/** ACC5b: restore a prematurely ended pitch in polyphonic context.
 * Full forward windows corroborate sustain; never bridge a later same-pitch attack. */
final class BasicPitchSustainRefiner {
    private static final int RATE=22050,HOP=220,CONTEXT=1544,MIN=3308,MAX=44100,MIN_EXTENSION=1323;
    private static final long MAX_WORK=80_000_000L,MAX_LOOKUPS=2_000_000L;
    private static final Comparator<OfflineTranscriber.Note> ORDER=Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch);
    private record Measure(double level,double phase){}
    private static final class Budget{long work,lookups;boolean exhausted;}
    private BasicPitchSustainRefiner(){}
    private static double hz(int pitch){return 440*Math.pow(2,(pitch-69)/12.0);}
    private static double wrap(double phase){return Math.IEEEremainder(phase,2*Math.PI);}
    private static boolean lookup(Budget b,BooleanSupplier cancelled){
        if((++b.lookups&255)==0)BasicPitchDecoder.check(cancelled);
        if(b.lookups>MAX_LOOKUPS){b.exhausted=true;return false;}return true;
    }
    private static final class Index{
        final List<OfflineTranscriber.Note> notes;final long[] ends;
        Index(List<OfflineTranscriber.Note> notes){this.notes=notes;ends=new long[notes.size()];long end=0;for(int i=0;i<ends.length;i++){end=Math.max(end,notes.get(i).endSample());ends[i]=end;}}
        int first(long sample){int lo=0,hi=ends.length;while(lo<hi){int m=(lo+hi)>>>1;if(ends[m]<=sample)lo=m+1;else hi=m;}return lo;}
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Sustain candidate/source coordinate mismatch");
        if(!settings.polyphonic()||(settings.profile()!=OfflineTranscriber.Profile.GUITAR&&settings.profile()!=OfflineTranscriber.Profile.GENERAL)){progress.accept(100);return input;}
        var notes=new ArrayList<>(input.notes());notes.sort(ORDER);
        for(var n:notes){BasicPitchDecoder.check(cancelled);if(n.endSample()>audio.length)throw new IllegalArgumentException("Sustain outside audio");}
        long[] next=new long[notes.size()],starts=new long[128];Arrays.fill(starts,audio.length);
        for(int i=notes.size()-1;i>=0;i--){var n=notes.get(i);next[i]=starts[n.pitch()];starts[n.pitch()]=n.startSample();}
        var index=new Index(notes);var out=new ArrayList<OfflineTranscriber.Note>();var restored=new ArrayList<OfflineTranscriber.Note>();var budget=new Budget();
        // Lower pitches first: later checks include already restored lower notes.
        var order=new ArrayList<Integer>();for(int i=0;i<notes.size();i++)order.add(i);
        order.sort(Comparator.<Integer>comparingInt(i->notes.get(i).pitch()).thenComparingInt(i->i));
        int done=0;
        for(int i:order){
            BasicPitchDecoder.check(cancelled);var n=notes.get(i);
            long end=budget.exhausted?n.endSample():extend(n,next[i],index,restored,audio,settings,budget,cancelled,diag);
            var result=end>n.endSample()?new OfflineTranscriber.Note(n.pitch(),n.velocity(),n.startSample(),end):n;
            out.add(result);if(result!=n)restored.add(result);
            if((++done&15)==0)progress.accept((int)(100L*done/Math.max(1,notes.size())));
        }
        if(budget.exhausted&&diag!=null)diag.clip("sustain","work_budget",audio.length,"window_samples="+budget.work+";lookup_checks="+budget.lookups);
        out.sort(ORDER);BasicPitchDecoder.check(cancelled);progress.accept(100);
        return new OfflineTranscriber.Result(RATE,audio.length,out);
    }
    private static int upperAttack(OfflineTranscriber.Note n,Index index,Budget budget,BooleanSupplier cancelled){
        long end=n.endSample();int best=-1;long distance=CONTEXT+1;
        for(int i=index.first(end-CONTEXT);i<index.notes.size();i++){
            if(!lookup(budget,cancelled))return -1;
            var upper=index.notes.get(i);if(upper.startSample()>end+CONTEXT)break;
            if(upper.pitch()<n.pitch()+5||Math.abs(upper.startSample()-end)>CONTEXT||upper.endSample()-upper.startSample()<MIN_EXTENSION)continue;
            boolean fresh=true;
            for(int j=index.first(upper.startSample()-2205);j<index.notes.size();j++){
                if(!lookup(budget,cancelled))return -1;
                var q=index.notes.get(j);if(q.startSample()>=upper.startSample())break;
                if(Math.abs(q.pitch()-upper.pitch())<=2){fresh=false;break;}
            }
            long delta=Math.abs(upper.startSample()-end);
            if(fresh&&delta<distance){best=upper.pitch();distance=delta;}
        }
        return best;
    }
    private static int sustainedContext(OfflineTranscriber.Note n,Index index,Budget budget,BooleanSupplier cancelled){
        long end=n.endSample();
        for(int i=index.first(end);i<index.notes.size();i++){
            if(!lookup(budget,cancelled))return -1;
            var q=index.notes.get(i);if(q.startSample()>end-CONTEXT)break;
            if(Math.abs(q.pitch()-n.pitch())>=5&&q.endSample()>=end+MIN_EXTENSION)return q.pitch();
        }
        return -1;
    }
    private static boolean conflicts(OfflineTranscriber.Note n,OfflineTranscriber.Note q,double frequency,int size,long start,long end){
        if(q==n||q.pitch()==n.pitch()||q.endSample()<=start||q.startSample()>=end)return false;
        double other=hz(q.pitch());
        for(int h=1;h<=8;h++)if(Math.abs(frequency-h*other)<=1.5*RATE/size)return true;
        return false;
    }
    private static boolean clear(OfflineTranscriber.Note n,Index index,List<OfflineTranscriber.Note> restored,double frequency,int size,long start,long end,Budget budget,BooleanSupplier cancelled){
        for(int i=index.first(start);i<index.notes.size();i++){
            if(!lookup(budget,cancelled))return false;
            var q=index.notes.get(i);if(q.startSample()>=end)break;
            if(conflicts(n,q,frequency,size,start,end))return false;
        }
        for(var q:restored){if(!lookup(budget,cancelled)||conflicts(n,q,frequency,size,start,end))return false;}
        return true;
    }
    private static Measure measure(float[] audio,long first,int size,double f,Budget budget){
        if(budget.work+size>MAX_WORK){budget.exhausted=true;return null;}budget.work+=size;
        double omega=2*Math.PI*f/RATE,re=0,im=0;
        for(int i=0;i<size;i++){
            double x=audio[(int)first+i]*(.5-.5*Math.cos(2*Math.PI*i/(size-1)));
            re+=x*Math.cos(omega*i);im-=x*Math.sin(omega*i);
        }
        return new Measure(4*Math.hypot(re,im)/(size-1),wrap(Math.atan2(im,re)-omega*first));
    }
    private static long extend(OfflineTranscriber.Note n,long next,Index index,List<OfflineTranscriber.Note> restored,float[] audio,OfflineTranscriber.Settings settings,Budget budget,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        long end=n.endSample();double f=hz(n.pitch());int size=Math.clamp((int)Math.ceil(4*RATE/f),1024,2048);
        long limit=Math.min(Math.min(next,audio.length),end+MAX);
        if(n.pitch()>88||4*RATE/f>size||end-n.startSample()<MIN||limit-end<MIN_EXTENSION+size/2||end-size-2L*HOP<n.startSample())return end;
        int upper=upperAttack(n,index,budget,cancelled);
        boolean fresh=upper>=0;
        if(!fresh)upper=sustainedContext(n,index,budget,cancelled);
        if(upper<0){if(diag!=null&&!budget.exhausted)diag.note("sustain","no_polyphonic_context",n,-1,"");return end;}
        double floor=Math.max(.004,settings.gate()*.5);
        long first=end-size-2L*HOP;Measure[] anchor=new Measure[3];
        for(int i=0;i<3;i++){
            long at=first+i*HOP;
            if(!clear(n,index,restored,f,size,at,at+size,budget,cancelled)){if(diag!=null)diag.note("sustain","anchor_interference",n,upper,"");return end;}
            anchor[i]=measure(audio,at,size,f,budget);if(anchor[i]==null)return end;
        }
        double pre=(anchor[0].level()+anchor[1].level()+anchor[2].level())/3;
        double min=Math.min(anchor[0].level(),Math.min(anchor[1].level(),anchor[2].level()));
        double max=Math.max(anchor[0].level(),Math.max(anchor[1].level(),anchor[2].level()));
        double d1=wrap(anchor[1].phase()-anchor[0].phase()),d2=wrap(anchor[2].phase()-anchor[1].phase());
        double slope=(d1+d2)/2;
        if(min<floor||min<(fresh?.75:.85)*max||Math.abs(wrap(d2-d1))>.22||Math.abs(slope)*RATE/(2*Math.PI*HOP)>.03*f){
            if(diag!=null)diag.note("sustain","weak_or_unstable_anchor",n,upper,"anchor_level="+pre+";min="+min+";max="+max+";phase_step="+slope);return end;
        }
        // Causal anchor; require complete future windows and accept only their
        // centres. The last half-window at a hard boundary is not extrapolated.
        Measure prev=anchor[2];long best=end;double low=prev.level();String stop="limit";
        // Track independently resolvable partials as re-articulation vetoes.
        double[] partial=new double[5];Arrays.fill(partial,Double.NaN);
        for(int h=2;h<=4;h++)if(f*h<RATE*.45&&clear(n,index,restored,f*h,size,end-size,end,budget,cancelled)){
            var p=measure(audio,end-size,size,f*h,budget);if(p==null)return end;partial[h]=p.level();
        }
        for(long at=end-size+HOP;at+size<=limit;at+=HOP){
            BasicPitchDecoder.check(cancelled);
            if(!clear(n,index,restored,f,size,at,at+size,budget,cancelled)){stop="interference";break;}
            var v=measure(audio,at,size,f,budget);if(v==null)break;
            if(v.level()<Math.max(floor,(fresh?.30:.55)*pre)){stop="energy_floor";break;}
            if(v.level()>1.20*prev.level()||v.level()>1.35*low){stop="energy_reattack";break;}
            double delta=wrap(v.phase()-prev.phase());
            if(Math.abs(wrap(delta-slope))>.32||Math.abs(delta)*RATE/(2*Math.PI*HOP)>.03*f){stop="phase_or_pitch_change";break;}
            boolean reattack=false;
            for(int h=2;h<=4;h++)if(!Double.isNaN(partial[h])){
                if(!clear(n,index,restored,f*h,size,at,at+size,budget,cancelled)){partial[h]=Double.NaN;continue;}
                var p=measure(audio,at,size,f*h,budget);if(p==null)break;
                if(p.level()>=.008&&p.level()>1.45*Math.max(.002,partial[h])){reattack=true;break;}
                partial[h]=p.level();
            }
            if(budget.exhausted)break;
            if(reattack){stop="partial_reattack";break;}
            slope=.8*slope+.2*delta;prev=v;low=Math.min(low,v.level());best=Math.max(best,at+size/2);
        }
        if(budget.exhausted)return end;
        long added=best-end;
        if(diag!=null)diag.note("sustain",added>=MIN_EXTENSION?"extended":"retained",n,upper,"context="+(fresh?"fresh_upper_attack":"sustained_overlap")+";stop="+stop+";proposed_end_sample="+best+";added_samples="+added+";anchor_level="+pre+";last_level="+prev.level()+";limit_sample="+limit);
        return added>=MIN_EXTENSION?best:end;
    }
}
