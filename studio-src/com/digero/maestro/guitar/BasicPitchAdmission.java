package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Experimental candidate admission, before monophonic selection and attack
 * refinement. A spectral veto is deliberately restricted to near-threshold
 * harmonic candidates in bass/voice profiles; ambiguous chords are retained. */
final class BasicPitchAdmission {
    private static final int RATE = BasicPitchDecoder.RATE;
    private static final int MAX_WINDOW = 4096, MIN_WINDOW = 768;
    private static final double[] HANN = new double[MAX_WINDOW];
    static { for (int i=0;i<MAX_WINDOW;i++) HANN[i]=.5-.5*Math.cos(2*Math.PI*i/(MAX_WINDOW-1)); }
    private BasicPitchAdmission() {}

    static List<BasicPitchDecoder.Event> select(List<BasicPitchDecoder.Event> input,
            float[] audio, OfflineTranscriber.Settings settings, double threshold,
            BooleanSupplier cancelled, IntConsumer progress) {
        return select(input,audio,settings,threshold,false,cancelled,progress);
    }

    static List<BasicPitchDecoder.Event> select(List<BasicPitchDecoder.Event> input,
            float[] audio, OfflineTranscriber.Settings settings, double threshold, boolean spectral,
            BooleanSupplier cancelled, IntConsumer progress) {
        return select(input,audio,settings,threshold,spectral,.001,cancelled,progress);
    }

    static List<BasicPitchDecoder.Event> select(List<BasicPitchDecoder.Event> input,
            float[] audio, OfflineTranscriber.Settings settings, double threshold, boolean spectral,
            double rescueFloor, BooleanSupplier cancelled, IntConsumer progress) {
        return select(input,audio,settings,threshold,spectral,rescueFloor,cancelled,progress,null);
    }
    static List<BasicPitchDecoder.Event> select(List<BasicPitchDecoder.Event> input,
            float[] audio,OfflineTranscriber.Settings settings,double threshold,boolean spectral,
            double rescueFloor,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return select(input,audio,settings,threshold,spectral,rescueFloor,cancelled,progress,diag,false);
    }
    static List<BasicPitchDecoder.Event> select(List<BasicPitchDecoder.Event> input,
            float[] audio,OfflineTranscriber.Settings settings,double threshold,boolean spectral,
            double rescueFloor,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,boolean independence){
        if(!Double.isFinite(rescueFloor)||rescueFloor<=0)throw new IllegalArgumentException("Invalid spectral rescue floor");
        if (!Double.isFinite(threshold)||threshold<0||threshold>1)
            throw new IllegalArgumentException("Invalid minimum note amplitude");
        BasicPitchDecoder.check(cancelled);
        if (threshold==0) { if(diag!=null)diag.clip("admission","bypassed",audio.length,"threshold=0");progress.accept(100); return input; }
        double floor=Math.max(.30,threshold-.12);
        var candidates=new ArrayList<BasicPitchDecoder.Event>();
        for(var e:input) {
            BasicPitchDecoder.check(cancelled);
            if(e.amplitude()>=Math.min(floor,threshold) && inProfile(e,settings)) candidates.add(e);
            else if(diag!=null)diag.event("admission",!inProfile(e,settings)?"outside_profile":"below_rescue_band",e,-1,"threshold="+threshold+";band_floor="+Math.min(floor,threshold));
        }
        candidates.sort(Comparator.comparingInt(BasicPitchDecoder.Event::start)
                .thenComparingInt(BasicPitchDecoder.Event::pitch));
        var byPitch=new HashMap<Integer,List<BasicPitchDecoder.Event>>();
        for(var e:candidates) byPitch.computeIfAbsent(e.pitch(),p->new ArrayList<>()).add(e);
        var selected=new ArrayList<BasicPitchDecoder.Event>();
        boolean veto=settings.profile()==OfflineTranscriber.Profile.BASS || settings.profile()==OfflineTranscriber.Profile.VOICE;
        for(int i=0;i<candidates.size();i++) {
            BasicPitchDecoder.check(cancelled);
            var e=candidates.get(i);
            boolean baseline=e.amplitude()>=threshold;
            // Above this band, the experimental filter does not change admission.
            if(baseline && (!veto || e.amplitude()>threshold+.06)) { selected.add(e);
                if(diag!=null)diag.event("admission","baseline_retained",e,-1,"threshold="+threshold);
            }
            else {
                var parent=parent(e,byPitch,threshold);
                // Do not rescue a low-confidence, co-onset overtone on the basis
                // of its spectral peak alone: the lower note can explain it.
                String reason;
                if(baseline) {
                    boolean keep=parent==null || !coupled(audio,e,parent,cancelled,diag);
                    if(keep)selected.add(e);
                    reason=keep?"baseline_retained":"harmonic_veto";
                }else if(parent!=null){
                    boolean recover=independence&&settings.polyphonic()
                        &&(settings.profile()==OfflineTranscriber.Profile.GUITAR||settings.profile()==OfflineTranscriber.Profile.GENERAL)
                        && independentAttack(audio,e,parent,rescueFloor,cancelled,diag);
                    if(recover)selected.add(e);
                    reason=recover?"rescued_independent_harmonic":"rescue_blocked_by_parent";
                }
                else{
                    boolean keep=spectral
                        ?profileSupported(audio,e,settings,byPitch,threshold,rescueFloor,cancelled,diag)
                        :supported(audio,e,cancelled,diag);
                    if(keep)selected.add(e);
                    reason=keep?"rescued":"spectral_evidence_failed";
                }
                if(diag!=null)diag.event("admission",reason,e,parent==null?-1:parent.pitch(),
                    "threshold="+threshold+";rescue_floor="+rescueFloor+(parent==null?"":";parent_activation="+parent.amplitude()
                    +";parent_onset_delta_frames="+(e.start()-parent.start())+";overlap_frames="+(Math.min(e.end(),parent.end())-Math.max(e.start(),parent.start()))));
            }
            if((i&15)==0) progress.accept((int)(100L*i/Math.max(1,candidates.size())));
        }
        BasicPitchDecoder.check(cancelled);
        progress.accept(100);
        return List.copyOf(selected);
    }
    private static boolean inProfile(BasicPitchDecoder.Event e,OfflineTranscriber.Settings s) {
        return s.profile()==OfflineTranscriber.Profile.GENERAL || e.pitch()>=s.profile().low && e.pitch()<=s.profile().high;
    }
    private static BasicPitchDecoder.Event parent(BasicPitchDecoder.Event child,
            Map<Integer,List<BasicPitchDecoder.Event>> byPitch,double threshold) {
        // Within 45 ms at Basic Pitch's 256-sample hop. Later independent
        // attacks and partial overlaps are not eligible for the veto.
        int radius=(int)Math.ceil(.045*RATE/BasicPitchDecoder.HOP);
        BasicPitchDecoder.Event best=null;
        for(int h=2;h<=5;h++) {
            int pitch=child.pitch()-(int)Math.round(12*Math.log(h)/Math.log(2));
            var group=byPitch.get(pitch); if(group==null) continue;
            int lo=0,hi=group.size();
            while(lo<hi) { int m=(lo+hi)>>>1; if(group.get(m).start()<child.start()-radius) lo=m+1; else hi=m; }
            for(int j=lo;j<group.size();j++) {
                var p=group.get(j); if(p.start()>child.start()+radius) break;
                int overlap=Math.min(p.end(),child.end())-Math.max(p.start(),child.start());
                if(overlap<.85*(child.end()-child.start()) || p.amplitude()<Math.max(.55,threshold)
                        || p.amplitude()-child.amplitude()<.12) continue;
                if(best==null||p.amplitude()>best.amplitude()) best=p;
            }
        }
        return best;
    }
    private record Window(double[] samples,int length,double rms) {
        double amplitude(double hz) {
            if(hz<=0||hz>=RATE/2.0) return 0;
            double angle=2*Math.PI*hz/RATE,coefficient=2*Math.cos(angle),a=0,b=0;
            for(double x:samples) { double next=x+coefficient*a-b; b=a; a=next; }
            return 4*Math.sqrt(Math.max(0,a*a+b*b-coefficient*a*b))/(length-1);
        }
        double peak(double hz) {
            return Math.max(amplitude(hz),Math.max(amplitude(hz*Math.pow(2,-.20/12)),amplitude(hz*Math.pow(2,.20/12))));
        }
        boolean tonal(double hz,double peak) { return tonal(hz,peak,.001); }
        boolean tonal(double hz,double peak,double floor) {
            double offset=2.5*RATE/length;
            if(hz<=offset || hz+offset>=RATE/2.0) return false;
            double side=Math.max(amplitude(hz-offset),amplitude(hz+offset));
            return peak>=floor && peak>=3*Math.max(.00015,side) && peak>=.18*rms;
        }
    }
    private static double hz(int p) { return 440*Math.pow(2,(p-69)/12.0); }
    private static Window window(float[] audio,long start,long end,double position) {
        int n=(int)Math.min(MAX_WINDOW,end-start);
        if(n<MIN_WINDOW) return null;
        long first=start+Math.round((end-start-n)*position);
        var values=new double[n]; double power=0;
        for(int i=0;i<n;i++) {
            double x=audio[(int)first+i]; power+=x*x;
            double at=i*(MAX_WINDOW-1.0)/(n-1);int a=(int)at,b=Math.min(MAX_WINDOW-1,a+1);
            values[i]=x*(HANN[a]+(at-a)*(HANN[b]-HANN[a]));
        }
        return new Window(values,n,Math.sqrt(power/n));
    }
    private static long end(BasicPitchDecoder.Event e,float[] audio) { return Math.min(audio.length,BasicPitchDecoder.sample(e.end())); }
    private static boolean supported(float[] audio,BasicPitchDecoder.Event e,BooleanSupplier cancelled,BasicPitchDiagnostics diag) {
        long start=BasicPitchDecoder.sample(e.start()),end=end(e,audio);
        // Use two genuinely distinct in-note regions; short uncertain notes
        // stay at the baseline rather than inventing confidence.
        if(end-start<2*MIN_WINDOW) return false;
        long mid=start+(end-start)/2;
        for(int i=0;i<2;i++) {
            BasicPitchDecoder.check(cancelled);
            var w=window(audio,i==0?start:mid,i==0?mid:end,.5); if(w==null) return false;
            double f=hz(e.pitch()),fundamental=w.peak(f);
            // Prefer a clear fundamental; don't recover on an isolated upper partial.
            boolean tonal=w.tonal(f,fundamental);
            if(diag!=null)diag.event("spectral_window",tonal?"fundamental_pass":"fundamental_fail",e,-1,"window="+i+";peak="+fundamental+";rms="+w.rms()+";samples="+w.length());
            if(!tonal) return false;
        }
        return true;
    }
    /** Only compare neighboring semitones if their separation is resolvable.
     * A broad low-frequency lobe is uncertainty, not negative evidence. */
    private static boolean centered(Window w,double f,double peak){
        double step=Math.pow(2,1.0/12);
        if(f-f/step<2.5*RATE/w.length())return true;
        return peak>=1.25*Math.max(w.peak(f/step),w.peak(f*step));
    }
    /** An admitted upper note could independently explain the partials of a
     * proposed missing root. In polyphonic material preserve that ambiguity. */
    private static boolean upperCompetitor(BasicPitchDecoder.Event e,
            Map<Integer,List<BasicPitchDecoder.Event>> byPitch,double threshold){
        for(int h=2;h<=3;h++){
            var group=byPitch.get(e.pitch()+(int)Math.round(12*Math.log(h)/Math.log(2)));
            if(group==null)continue;
            // Groups are start-sorted; begin near the candidate, including
            // earlier sustained events. Do not assume end times are sorted.
            for(var p:group){
                if(p.start()>=e.end())break;
                int overlap=Math.min(p.end(),e.end())-Math.max(p.start(),e.start());
                if(p.amplitude()>=threshold&&overlap>=.5*(e.end()-e.start()))return true;
            }
        }
        return false;
    }
    private static boolean profileSupported(float[] audio,BasicPitchDecoder.Event e,
            OfflineTranscriber.Settings settings,Map<Integer,List<BasicPitchDecoder.Event>> byPitch,
            double threshold,double rescueFloor,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        long start=BasicPitchDecoder.sample(e.start()),end=end(e,audio);
        if(end-start<2*MIN_WINDOW)return false;
        long mid=start+(end-start)/2;
        double f=hz(e.pitch());
        var profile=settings.profile();
        boolean missingRoot=(profile==OfflineTranscriber.Profile.BASS||profile==OfflineTranscriber.Profile.VOICE)
                && (!settings.polyphonic()||!upperCompetitor(e,byPitch,threshold));
        for(int i=0;i<2;i++){
            BasicPitchDecoder.check(cancelled);
            var w=window(audio,i==0?start:mid,i==0?mid:end,.5);
            if(w==null)return false;
            double root=w.peak(f);
            boolean rootPass=w.tonal(f,root,rescueFloor)&&centered(w,f,root);
            if(diag!=null)diag.event("spectral_window",rootPass?"root_pass":"root_fail",e,-1,"window="+i+";peak="+root+";rms="+w.rms()+";samples="+w.length()+";missing_root_allowed="+missingRoot+";floor="+rescueFloor);
            if(rootPass)continue;
            // Bass and voice often carry a weak fundamental. Two persistent
            // adjacent harmonics (2f and 3f), not just an octave, must agree.
            // Voice additionally needs a fourth partial or weak root evidence.
            if(!missingRoot||f<2.5*RATE/w.length()||4*f>=RATE/2.0)return false;
            double second=w.peak(2*f),third=w.peak(3*f);
            boolean harmonicPass=!(!w.tonal(2*f,second,rescueFloor)||!w.tonal(3*f,third,rescueFloor)
                    ||!centered(w,2*f,second)||!centered(w,3*f,third)
                    ||Math.min(second,third)<.15*Math.max(second,third));
            if(diag!=null)diag.event("spectral_window",harmonicPass?"harmonics_pass":"harmonics_fail",e,-1,"window="+i+";second="+second+";third="+third+";root="+root);
            if(!harmonicPass)return false;
            if(profile==OfflineTranscriber.Profile.VOICE){
                double fourth=w.peak(4*f);
                boolean fail=root<.12*Math.max(second,third)&&(!w.tonal(4*f,fourth,rescueFloor)||!centered(w,4*f,fourth));
                if(diag!=null)diag.event("spectral_window",fail?"voice_fourth_fail":"voice_fourth_pass",e,-1,"window="+i+";fourth="+fourth);
                if(fail)return false;
            }
        }
        return true;
    }
    /** ACC2: positive evidence for a distinct upper articulation. Co-onset
     * octave chords remain ambiguous; a changed ratio alone is insufficient.
     * Three nonoverlapping windows, limited to simultaneous candidate bounds. */
    private static boolean independentAttack(float[] audio,BasicPitchDecoder.Event e,
            BasicPitchDecoder.Event parent,double floor,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        long at=BasicPitchDecoder.sample(e.start()),begin=BasicPitchDecoder.sample(parent.start());
        long finish=Math.min(end(e,audio),end(parent,audio));
        int length=MIN_WINDOW;
        if(at-begin<length||finish-at<2L*length||at<length){
            if(diag!=null)diag.event("independence","insufficient_separate_attack",e,parent.pitch(),"pre_samples="+(at-begin)+";post_samples="+(finish-at));
            return false;
        }
        double lowerHz=hz(parent.pitch()),upperHz=hz(e.pitch());
        // Reject unresolved parent/upper measurements rather than interpreting
        // leakage or an unmeasurable denominator as independent energy.
        double[] lower=new double[3],upper=new double[3];
        boolean upperTonal=true,lowerTonal=true;
        for(int i=0;i<3;i++){
            BasicPitchDecoder.check(cancelled);
            long start=at+(i-1L)*length;
            var w=window(audio,start,start+length,.5);
            if(w==null)return false;
            lower[i]=w.peak(lowerHz);upper[i]=w.peak(upperHz);
            lowerTonal&=w.tonal(lowerHz,lower[i],floor);
            if(i>0)upperTonal&=w.tonal(upperHz,upper[i],floor)&&centered(w,upperHz,upper[i]);
        }
        double ratioBefore=upper[0]/Math.max(lower[0],floor);
        double ratioAfter=upper[1]/Math.max(lower[1],floor);
        boolean stableLower=lower[1]>=.75*lower[0]&&lower[1]<=1.25*lower[0]
                &&lower[2]>=.65*lower[0]&&lower[2]<=1.35*lower[0];
        boolean pass=lowerTonal&&upperTonal&&stableLower
                &&upper[1]>=2.5*Math.max(upper[0],floor)
                &&ratioAfter>=2.5*ratioBefore
                &&upper[2]>=.65*upper[1];
        if(diag!=null)diag.event("independence",pass?"independent_attack":"ambiguous_attack",e,parent.pitch(),
                "lower_before="+lower[0]+";lower_after="+lower[1]+";lower_late="+lower[2]
                +";upper_before="+upper[0]+";upper_after="+upper[1]+";upper_late="+upper[2]
                +";ratio_before="+ratioBefore+";ratio_after="+ratioAfter+";lower_tonal="+lowerTonal+";upper_tonal="+upperTonal+";stable_lower="+stableLower);
        return pass;
    }
    private static boolean coupled(float[] audio,BasicPitchDecoder.Event e,
            BasicPitchDecoder.Event p,BooleanSupplier cancelled,BasicPitchDiagnostics diag) {
        long start=Math.max(BasicPitchDecoder.sample(e.start()),BasicPitchDecoder.sample(p.start()));
        long end=Math.min(end(e,audio),end(p,audio));
        if(end-start<3*MIN_WINDOW) return false;
        double min=Double.POSITIVE_INFINITY,max=0;
        for(int i=0;i<3;i++) {
            BasicPitchDecoder.check(cancelled);
            long a=start+(end-start)*i/3,b=start+(end-start)*(i+1)/3;
            var w=window(audio,a,b,.5); if(w==null) return false;
            double f=hz(p.pitch()),lower=w.peak(f),upper=w.peak(hz(e.pitch()));
            // Insufficient frequency resolution, weak fundamentals, or an
            // independently strong upper note mean retain the baseline note.
            boolean fail=!w.tonal(f,lower)||upper<.001||upper>lower*.75;
            if(diag!=null)diag.event("harmonic_window",fail?"coupling_window_fail":"coupling_window_pass",e,p.pitch(),"window="+i+";lower="+lower+";upper="+upper+";rms="+w.rms());
            if(fail)return false;
            double ratio=upper/lower; min=Math.min(min,ratio);max=Math.max(max,ratio);
        }
        boolean coupled=max<=1.6*min;
        if(diag!=null)diag.event("harmonic_window",coupled?"ratio_stable":"ratio_variable",e,p.pitch(),"min_ratio="+min+";max_ratio="+max);
        return coupled;
    }
}
