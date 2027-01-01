package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** BP7: conservative, pitch-local envelope boundaries on admitted notes.
 * No new pitch or velocity, no release extension; ambiguous overlap is preserved. */
final class BasicPitchBoundaryRefiner {
    private static final int RATE=22050,HOP=220,MIN=9,VALLEY=3,TAIL=6,MAX_TRIM=25;
    private static final long MAX_WORK=120_000_000L; // bounded window-sample work per clip
    private BasicPitchBoundaryRefiner(){}
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress){
        return refine(input,audio,settings,cancelled,progress,null);
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,float[] audio,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Boundary candidate/source coordinate mismatch");
        var notes=new ArrayList<>(input.notes());
        notes.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        boolean[] ambiguous=new boolean[notes.size()];
        int[] conflictPitch=diag==null?null:new int[notes.size()];
        var active=new ArrayList<Integer>();
        for(int i=0;i<notes.size();i++){
            BasicPitchDecoder.check(cancelled);
            var n=notes.get(i);
            if(n.endSample()>audio.length)throw new IllegalArgumentException("Boundary candidate outside audio");
            active.removeIf(j->notes.get(j).endSample()<=n.startSample());
            for(int j:active)if(conflicts(n.pitch(),notes.get(j).pitch())){ambiguous[i]=true;ambiguous[j]=true;if(diag!=null){conflictPitch[i]=notes.get(j).pitch();conflictPitch[j]=n.pitch();}}
            active.add(i);
        }
        var output=new ArrayList<OfflineTranscriber.Note>();long work=0;
        for(int i=0;i<notes.size();i++){
            BasicPitchDecoder.check(cancelled);
            var n=notes.get(i);int size=windowSize(n.pitch());
            int frames=(int)((n.endSample()-n.startSample())/HOP)+1;
            long cost=(long)frames*size;
            if(ambiguous[i]||frames<2*MIN+VALLEY||cost>MAX_WORK-work){
                output.add(n);
                if(diag!=null)diag.note("boundary",ambiguous[i]?"harmonic_overlap":frames<2*MIN+VALLEY?"too_short":"work_budget",n,ambiguous[i]?conflictPitch[i]:-1,"frames="+frames+";cost="+cost);
            }else{work+=cost;analyse(n,audio,settings,output,size,frames,cancelled,diag);}
            if((i&15)==0)progress.accept((int)(100L*i/Math.max(1,notes.size())));
        }
        output.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        BasicPitchDecoder.check(cancelled);progress.accept(100);
        return new OfflineTranscriber.Result(RATE,audio.length,output);
    }
    private static double hz(int pitch){return 440*Math.pow(2,(pitch-69)/12.0);}
    private static int windowSize(int pitch){return Math.clamp((int)Math.ceil(2.5*RATE/hz(pitch)),1024,2048);}
    private static boolean conflicts(int a,int b){
        double low=hz(Math.min(a,b)),high=hz(Math.max(a,b));
        double width=2.0*RATE/Math.min(windowSize(a),windowSize(b));
        for(int h=1;h<=4;h++)if(Math.abs(high-h*low)<=width)return true;
        return false;
    }
    private static void analyse(OfflineTranscriber.Note n,float[] audio,OfflineTranscriber.Settings settings,
            List<OfflineTranscriber.Note> out,int size,int frames,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        double[] hann=new double[size],env=new double[frames];
        for(int i=0;i<size;i++)hann[i]=.5-.5*Math.cos(2*Math.PI*i/(size-1));
        double f=hz(n.pitch()),step=Math.pow(2,.35/12);
        double c0=2*Math.cos(2*Math.PI*f/RATE),c1=2*Math.cos(2*Math.PI*f/step/RATE),c2=2*Math.cos(2*Math.PI*f*step/RATE);
        for(int i=0;i<frames;i++){
            if((i&15)==0)BasicPitchDecoder.check(cancelled);
            long first=n.startSample()+(long)i*HOP-size/2;
            double a=0,b=0,c=0,d=0,e=0,g=0;
            for(int j=0;j<size;j++){
                long at=first+j;double x=at>=n.startSample()&&at<n.endSample()?audio[(int)at]*hann[j]:0;
                double v=x+c0*a-b;b=a;a=v;
                v=x+c1*c-d;d=c;c=v;
                v=x+c2*e-g;g=e;e=v;
            }
            env[i]=4*Math.sqrt(Math.max(0,Math.max(a*a+b*b-c0*a*b,Math.max(c*c+d*d-c1*c*d,e*e+g*g-c2*e*g))))/(size-1);
        }
        double audible=Math.max(.003,settings.gate()*.5);
        long segment=n.startSample();int segmentFrame=0;
        int valleys=0,shortValleys=0,weakReentries=0,shortSegments=0,splits=0;
        // Require a pitch-local valley followed by sustained re-entry. Use
        // local rather than global peaks so softer subsequent plucks survive.
        for(int i=MIN;i+VALLEY+MIN<frames;i++){
            if((i&63)==0)BasicPitchDecoder.check(cancelled);
            if(i-segmentFrame<MIN)continue;
            double before=0;for(int j=Math.max(segmentFrame,i-15);j<i;j++)before=Math.max(before,env[j]);
            if(before<audible||env[i]>before*.22)continue;
            valleys++;
            int end=i;while(end<frames&&env[end]<=before*.22)end++;
            if(end-i<VALLEY||end+MIN>=frames){shortValleys++;i=end-1;continue;}
            int rise=end;while(rise<Math.min(frames,end+5)&&env[rise]<Math.max(audible,before*.5))rise++;
            if(rise+3>=frames||rise>=end+5){weakReentries++;i=end-1;continue;}
            double after=env[rise];for(int j=rise+1;j<rise+4;j++)after=Math.min(after,env[j]);
            if(after<Math.max(audible,before*.5)){weakReentries++;i=end-1;continue;}
            // Approximate the half-amplitude crossing of the centred envelope.
            int attack=rise;while(attack>end&&env[attack-1]>=after*.5)attack--;
            int release=i;while(release>segmentFrame+MIN&&env[release-1]<before*.5)release--;
            long next=sample(n,attack),stop=sample(n,release);
            if(stop-segment>=MIN*HOP&&n.endSample()-next>=MIN*HOP&&next>stop){
                splits++;
                if(diag!=null)diag.note("repeat","split",n,-1,"release_sample="+stop+";next_attack_sample="+next+";before="+before+";after="+after+";valley_frames="+(end-i));
                out.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),segment,stop));
                segment=next;segmentFrame=attack;i=rise+3;
            }else{shortSegments++;i=end-1;}
        }
        // Only trim a sustained low-energy tail, within the last ~250 ms.
        // An entirely weak/unsupported pitch is not evidence for truncation.
        long stop=n.endSample();int last=frames-1;
        double peak=0;for(int i=segmentFrame;i<frames;i++)peak=Math.max(peak,env[i]);
        int tailFrames=0;long proposed=-1;
        if(peak>=audible){
            double quiet=Math.max(.0008,peak*.12);int tail=last;
            while(tail>=segmentFrame&&env[tail]<=quiet)tail--;
            tailFrames=last-tail;
            if(last-tail>=TAIL&&tail>=segmentFrame+MIN){
                int crossing=tail+1;while(crossing>segmentFrame+MIN&&env[crossing-1]<peak*.35)crossing--;
                long at=sample(n,crossing);proposed=at;
                if(at-segment>=MIN*HOP&&n.endSample()-at<=MAX_TRIM*HOP)stop=at;
            }
        }
        if(diag!=null){
            diag.note("repeat",splits>0?"split_completed":"retained",n,-1,"splits="+splits+";valleys="+valleys+";short_or_late_valleys="+shortValleys+";weak_reentries="+weakReentries+";invalid_segments="+shortSegments+";audible="+audible);
            diag.note("release",stop<n.endSample()?"shortened":peak<audible?"weak_signal":proposed>=0?"trim_outside_limits":"no_eligible_tail",n,-1,"peak="+peak+";audible="+audible+";tail_frames="+tailFrames+";proposed_end_sample="+proposed+";final_end_sample="+stop);
        }
        out.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),segment,stop));
    }
    private static long sample(OfflineTranscriber.Note n,int frame){return Math.min(n.endSample(),n.startSample()+(long)frame*HOP);}
}
