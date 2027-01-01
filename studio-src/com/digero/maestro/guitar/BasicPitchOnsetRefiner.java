package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.*;

/** ACC5c: explicit neural onset evidence plus pitch-local waveform checks.
 * Matrices belong to the inference cache and are read only. */
final class BasicPitchOnsetRefiner {
    private static final int RATE=22050, RADIUS=1654, CROSS=1323, GAP=992, OVERLAP=441;
    private static final long MAX_WORK=40_000_000L, MAX_SCANS=2_000_000L;
    static final Comparator<OfflineTranscriber.Note> ORDER=Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch);
    private BasicPitchOnsetRefiner(){}
    record Signal(double raw,double inferred,double minActivation){}
    static final class Evidence {
        final float[][] frames,onsets;final double scale;
        Evidence(float[][] frames,float[][] onsets,BooleanSupplier cancelled){
            if(frames.length!=onsets.length)throw new IllegalArgumentException("Onset matrix length");
            this.frames=frames;this.onsets=onsets;
            double max=0,rise=0;
            for(int i=0;i<frames.length;i++){
                BasicPitchDecoder.check(cancelled);
                for(int p=0;p<BasicPitchDecoder.PITCHES;p++){max=Math.max(max,onsets[i][p]);rise=Math.max(rise,rise(i,p));}
            }
            scale=rise>0?max/rise:0;
        }
        private double rise(int i,int p){return i<2?0:Math.max(0,Math.min(frames[i][p]-frames[i-1][p],frames[i][p]-frames[i-2][p]));}
        int frameAt(long sample){int lo=0,hi=frames.length;while(lo<hi){int m=(lo+hi)>>>1;if(BasicPitchDecoder.sample(m)<sample)lo=m+1;else hi=m;}return lo;}
        Signal signal(int pitch,long start,long end){
            int p=pitch-BasicPitchDecoder.FIRST;
            if(p<0||p>=BasicPitchDecoder.PITCHES)return new Signal(0,0,0);
            int a=frameAt(start),b=frameAt(end+1);double raw=0,inferred=0,min=1;
            for(int i=a;i<b;i++){raw=Math.max(raw,onsets[i][p]);inferred=Math.max(inferred,scale*rise(i,p));min=Math.min(min,frames[i][p]);}
            return a==b?new Signal(0,0,0):new Signal(raw,inferred,min);
        }
    }
    private static final class Budget {long work,scans;boolean exhausted;}
    private static boolean scan(Budget b,BooleanSupplier cancelled){if((++b.scans&255)==0)BasicPitchDecoder.check(cancelled);if(b.scans>MAX_SCANS)b.exhausted=true;return !b.exhausted;}
    static final class Index {
        final List<OfflineTranscriber.Note> notes;final long[] ends;
        Index(List<OfflineTranscriber.Note> input){notes=new ArrayList<>(input);notes.sort(ORDER);ends=new long[notes.size()];long end=0;for(int i=0;i<ends.length;i++){end=Math.max(end,notes.get(i).endSample());ends[i]=end;}}
        int first(long start){int lo=0,hi=ends.length;while(lo<hi){int m=(lo+hi)>>>1;if(ends[m]<=start)lo=m+1;else hi=m;}return lo;}
    }
    private record Measure(double level,double phase){}
    private record Window(long[] centers,int size,double frequency){long first(){return centers[0]-size/2;}long last(){return centers[4]-size/2+size;}}
    static double hz(int pitch){return 440*Math.pow(2,(pitch-69)/12.0);}
    private static double wrap(double phase){return Math.IEEEremainder(phase,2*Math.PI);}
    static boolean eligible(OfflineTranscriber.Settings s){return s.polyphonic()&&(s.profile()==OfflineTranscriber.Profile.GUITAR||s.profile()==OfflineTranscriber.Profile.GENERAL);}
    private static Window window(int pitch,long before,long after,long start,long end){
        double f=hz(pitch);int size=Math.clamp((int)Math.ceil(4*RATE/f),1024,2048);
        if(4*RATE/f>size)return null;
        long[] centers={before-3L*size/4,before-size/4,(before+after)/2,after+size/4,after+3L*size/4};
        var w=new Window(centers,size,f);
        return w.first()>=start&&w.last()<=end&&centers[1]<centers[2]&&centers[2]<centers[3]?w:null;
    }
    private static boolean clear(Index index,OfflineTranscriber.Note a,OfflineTranscriber.Note b,Window w,double f,Budget budget,BooleanSupplier cancelled){
        for(int i=index.first(w.first());i<index.notes.size();i++){
            if(!scan(budget,cancelled))return false;var n=index.notes.get(i);if(n.startSample()>=w.last())break;
            if(n.endSample()<=w.first()||n==a||n==b)continue;
            // A chained merge may have consumed earlier same-pitch fragments.
            if(b!=null&&n.pitch()==a.pitch()&&n.startSample()>=a.startSample()&&n.endSample()<=a.endSample())continue;
            double other=hz(n.pitch());for(int h=1;h<=8;h++)if(Math.abs(f-h*other)<=1.5*RATE/w.size())return false;
        }
        return true;
    }
    private static Measure[] measures(float[] audio,Window w,double f,Budget budget,BooleanSupplier cancelled){
        if(budget.work+5L*w.size()>MAX_WORK){budget.exhausted=true;return null;}budget.work+=5L*w.size();
        Measure[] v=new Measure[5];double omega=2*Math.PI*f/RATE;
        for(int k=0;k<5;k++){
            BasicPitchDecoder.check(cancelled);long first=w.centers()[k]-w.size()/2;double re=0,im=0;
            for(int i=0;i<w.size();i++){double x=audio[(int)first+i]*(.5-.5*Math.cos(2*Math.PI*i/(w.size()-1)));re+=x*Math.cos(omega*i);im-=x*Math.sin(omega*i);}
            v[k]=new Measure(4*Math.hypot(re,im)/(w.size()-1),wrap(Math.atan2(im,re)-omega*first));
        }
        return v;
    }
    private static String evidence(Signal s){return "raw_onset="+s.raw()+";inferred_onset="+s.inferred()+";min_activation="+s.minActivation();}
    private static void trace(BasicPitchDiagnostics d,String stage,String why,OfflineTranscriber.Note n,int related,String evidence){if(d!=null)d.note(stage,why,n,related,evidence);}
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,Evidence evidence,double minimumMs,boolean split,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return run(input,audio,settings,evidence,minimumMs,split?Pass.SPLIT:Pass.MERGE,cancelled,progress,diag);
    }
    static OfflineTranscriber.Result continuity(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,Evidence evidence,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return run(input,audio,settings,evidence,0,Pass.CONTINUITY,cancelled,progress,diag);
    }
    private enum Pass {
        MERGE("neural_merge"), SPLIT("neural_split"), CONTINUITY("continuity_merge");
        final String stage;
        Pass(String stage){this.stage=stage;}
    }
    private static OfflineTranscriber.Result run(OfflineTranscriber.Result input,float[] audio,OfflineTranscriber.Settings settings,Evidence evidence,double minimumMs,Pass pass,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Onset candidate/source coordinate mismatch");
        if(evidence==null||!eligible(settings)){progress.accept(100);return input;}
        var index=new Index(input.notes());for(var n:index.notes){BasicPitchDecoder.check(cancelled);if(n.endSample()>audio.length)throw new IllegalArgumentException("Note outside audio");}
        var budget=new Budget();var out=new ArrayList<OfflineTranscriber.Note>();int done=0;
        long minimum=Math.max(1985,Math.round(RATE*minimumMs/1000));
        if(pass==Pass.SPLIT){
            for(var n:index.notes){BasicPitchDecoder.check(cancelled);split(n,index,audio,settings,evidence,minimum,budget,cancelled,diag,out);if((++done&15)==0)progress.accept((int)(100L*done/Math.max(1,index.notes.size())));}
        }else{
            var groups=new TreeMap<Integer,List<OfflineTranscriber.Note>>();for(var n:index.notes)groups.computeIfAbsent(n.pitch(),p->new ArrayList<>()).add(n);
            for(var group:groups.values()){
                OfflineTranscriber.Note prior=null;
                for(var n:group){
                    BasicPitchDecoder.check(cancelled);
                    if(pass==Pass.MERGE&&diag!=null)trace(diag,"onset_evidence","candidate",n,-1,evidence(evidence.signal(n.pitch(),n.startSample()-RADIUS,n.startSample()+RADIUS)));
                    if(prior==null)prior=n;
                    else if(!budget.exhausted&&merge(prior,n,index,audio,settings,evidence,budget,cancelled,diag,pass))prior=new OfflineTranscriber.Note(prior.pitch(),prior.velocity(),prior.startSample(),n.endSample());
                    else{out.add(prior);prior=n;}
                    if((++done&15)==0)progress.accept((int)(100L*done/Math.max(1,index.notes.size())));
                }
                if(prior!=null)out.add(prior);
            }
        }
        if(budget.exhausted&&diag!=null)diag.clip(pass.stage,"work_budget",audio.length,"window_samples="+budget.work+";scans="+budget.scans);
        out.sort(ORDER);BasicPitchDecoder.check(cancelled);progress.accept(100);return new OfflineTranscriber.Result(RATE,audio.length,out);
    }
    private static boolean merge(OfflineTranscriber.Note a,OfflineTranscriber.Note b,Index index,float[] audio,OfflineTranscriber.Settings settings,Evidence e,Budget budget,BooleanSupplier cancelled,BasicPitchDiagnostics diag,Pass pass){
        long at=b.startSample(),gap=at-a.endSample();if(gap< -OVERLAP||gap>GAP||b.endSample()<=a.endSample())return false;
        var s=e.signal(b.pitch(),at-RADIUS,at+RADIUS);String info=evidence(s);
        int related=-1;
        if(pass==Pass.CONTINUITY){
            // Without a corroborating second attack only accept nearly contiguous,
            // strongly sustained candidates. Keep all phase and partial vetoes below.
            if(Math.abs(gap)>RATE/100||s.raw()>.22||s.minActivation()<.55){
                trace(diag,pass.stage,"gap_or_neural_veto",b,-1,info+";gap_samples="+gap);return false;
            }
        }else{
            if(s.raw()>.25||s.minActivation()<.25){trace(diag,pass.stage,"onset_or_activation_veto",b,-1,info);return false;}
            double cross=0;
            for(int i=index.first(at-CROSS);i<index.notes.size();i++){
                if(!scan(budget,cancelled))return false;var n=index.notes.get(i);if(n.startSample()>at+CROSS)break;
                if(Math.abs(n.pitch()-b.pitch())<5||Math.abs(n.startSample()-at)>CROSS)continue;
                double raw=e.signal(n.pitch(),n.startSample()-CROSS,n.startSample()+CROSS).raw();if(raw>=.45&&raw>cross){cross=raw;related=n.pitch();}
            }
            if(related<0){trace(diag,pass.stage,"no_corroborated_other_attack",b,-1,info);return false;}
            info+=";other_raw_onset="+cross;
        }
        info+=";prior_start_sample="+a.startSample()+";prior_end_sample="+a.endSample();
        var w=window(b.pitch(),a.endSample(),at,a.startSample(),b.endSample());
        if(w==null){trace(diag,pass.stage,"short_context",b,related,info);return false;}
        if(!clear(index,a,b,w,w.frequency(),budget,cancelled)){trace(diag,pass.stage,"interference",b,related,info);return false;}
        var v=measures(audio,w,w.frequency(),budget,cancelled);if(v==null)return false;
        double min=Double.POSITIVE_INFINITY,max=0,rise=0;for(int i=0;i<5;i++){min=Math.min(min,v[i].level());max=Math.max(max,v[i].level());if(i>0)rise=Math.max(rise,v[i].level()/Math.max(1e-9,v[i-1].level()));}
        double pre=(v[0].level()+v[1].level())/2,post=(v[3].level()+v[4].level())/2;
        long[] c=w.centers();double slope1=wrap(v[1].phase()-v[0].phase())/(c[1]-c[0]),slope2=wrap(v[4].phase()-v[3].phase())/(c[4]-c[3]),slope=(slope1+slope2)/2;
        double phase=Math.max(Math.abs(wrap(v[2].phase()-v[1].phase()-slope*(c[2]-c[1]))),Math.abs(wrap(v[3].phase()-v[1].phase()-slope*(c[3]-c[1]))));
        info+=";pre="+pre+";post="+post+";min="+min+";max="+max+";rise="+rise+";phase_error="+phase;
        if(min<Math.max(.003,settings.gate()*.35)||min<.72*max||post>1.15*pre||rise>1.20||phase>.35||Math.abs(slope1-slope2)*RATE/(2*Math.PI)>3.5||Math.abs(slope)*RATE/(2*Math.PI)>.03*w.frequency()){
            trace(diag,pass.stage,"continuity_failed",b,related,info);return false;
        }
        for(int h=2;h<=4;h++){
            double f=w.frequency()*h;if(f>=RATE*.45)break;
            if(!clear(index,a,b,w,f,budget,cancelled)){if(budget.exhausted)return false;continue;}
            var p=measures(audio,w,f,budget,cancelled);if(p==null)return false;
            double before=(p[0].level()+p[1].level())/2,after=(p[3].level()+p[4].level())/2;
            if(after>=.004&&after>=1.35*Math.max(.002,before)){trace(diag,pass.stage,"partial_reattack",b,related,info+";partial="+h);return false;}
        }
        trace(diag,pass.stage,"merged",b,related,info);return true;
    }
    private static void split(OfflineTranscriber.Note n,Index index,float[] audio,OfflineTranscriber.Settings settings,Evidence e,long minimum,Budget budget,BooleanSupplier cancelled,BasicPitchDiagnostics diag,List<OfflineTranscriber.Note> out){
        long start=n.startSample();int pitch=n.pitch()-BasicPitchDecoder.FIRST;
        if(pitch>=0&&pitch<BasicPitchDecoder.PITCHES&&!budget.exhausted){
            int first=Math.max(1,e.frameAt(start+minimum)),end=Math.min(e.frames.length-1,e.frameAt(n.endSample()-minimum+1));
            for(int i=first;i<end;i++){
                if(!scan(budget,cancelled))break;float raw=e.onsets[i][pitch];
                if(raw<.65f||raw<=e.onsets[i-1][pitch]||raw<e.onsets[i+1][pitch])continue;
                long at=BasicPitchDecoder.sample(i);if(at-start<minimum||n.endSample()-at<minimum)continue;
                var w=window(n.pitch(),at,at,start,n.endSample());var signal=e.signal(n.pitch(),at-CROSS,at+CROSS);String info=evidence(signal)+";onset_sample="+at+";peak_raw="+raw;
                if(w==null||e.signal(n.pitch(),at+256,at+768).minActivation()<.35){trace(diag,"neural_split","short_or_weak_context",n,-1,info);continue;}
                if(!clear(index,n,null,w,w.frequency(),budget,cancelled)){trace(diag,"neural_split","interference",n,-1,info);if(budget.exhausted)break;continue;}
                var v=measures(audio,w,w.frequency(),budget,cancelled);if(v==null)break;
                double pre=Math.max(v[0].level(),v[1].level()),post=v[3].level(),late=v[4].level(),floor=Math.max(.003,settings.gate()*.35);
                info+=";pre="+pre+";post="+post+";late="+late;
                if(pre<floor||post<1.7*pre||post-pre<settings.gate()*.5||late<.65*post){trace(diag,"neural_split","waveform_reattack_failed",n,-1,info);continue;}
                out.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),start,at));start=at;trace(diag,"neural_split","split",n,-1,info);
            }
        }
        out.add(start==n.startSample()?n:new OfflineTranscriber.Note(n.pitch(),n.velocity(),start,n.endSample()));
    }
}
