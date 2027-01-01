package com.digero.maestro.guitar;

import java.util.*;
import com.digero.maestro.guitar.BasicPitchTranscriber.Mode;
import java.util.function.*;
import com.digero.maestro.guitar.OfflineTranscriber.*;
import com.digero.maestro.guitar.BasicPitchOnsetRefiner.*;
import com.digero.maestro.guitar.BasicPitchWaveform.*;
import static com.digero.maestro.guitar.BasicPitchDecoder.*;

/** ACC7b/c. Recover measured transitions between retained notes. The two
 * passes share acoustic checks but use different sources of pitch evidence. */
final class BasicPitchSlideRefiner {
    private static final String CONTEXT="context_transition", PATH="pitch_trajectory";
    private static final int GAP=RATE*280/1000, OVERLAP=RATE*90/1000, RANGE=8;
    private final float[] audio;
    private final Settings settings;
    private final Index index;
    private final BasicPitchDiagnostics diag;
    private final Budget budget;
    private final TreeMap<Long,Note> added=new TreeMap<>();
    private final Map<Note,Note> boundaries=new IdentityHashMap<>();
    private final String stage;
    private final Mode mode;

    private BasicPitchSlideRefiner(Mode mode,String stage,Result input,float[] audio,Settings settings,BooleanSupplier cancelled,BasicPitchDiagnostics diag){
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Slide source mismatch");
        this.mode=mode;this.stage=stage;this.audio=audio;this.settings=settings;this.diag=diag;
        index=new Index(input.notes());budget=new Budget(cancelled);
    }
    private Result finish(Result input,BooleanSupplier cancelled,IntConsumer progress){
        budget.report(diag,stage,audio.length);
        var notes=new ArrayList<Note>();
        for(var n:input.notes())notes.add(boundaries.getOrDefault(n,n));
        notes.addAll(added.values());
        notes.sort(BasicPitchOnsetRefiner.ORDER);
        check(cancelled);progress.accept(100);
        return new Result(RATE,audio.length,notes);
    }
    private void trace(String reason,Note n,int related,String evidence){
        if(diag!=null)diag.note(stage,reason,n,related,evidence);
    }
    private boolean inRange(int pitch){
        return pitch>=FIRST&&pitch<FIRST+PITCHES&&(settings.profile()==Profile.GENERAL
                ||pitch>=settings.profile().low&&pitch<=settings.profile().high);
    }
    private record Bridge(Note from,Note to){
        String info(){return "from_pitch="+from.pitch()+";to_pitch="+to.pitch();}
        boolean surrounds(int pitch){
            int a=pitch-from.pitch(),b=to.pitch()-pitch;
            if(a==0||b==0||Math.min(Math.abs(a),Math.abs(b))>2)return false;
            // A hammer-on or pull-off can return to its starting pitch.
            return from.pitch()==to.pitch()||Integer.signum(a)==Integer.signum(b);
        }
    }
    // Look for evidence on both sides. A sustained chord tone that spans
    // the entire region cannot anchor either side of a transition.
    private Bridge neighbors(long start,long end,int pitch){
        Note from=null,to=null;
        for(int i=index.first(start-GAP-1);i<index.notes.size();i++){
            if(!budget.allow(0))return null;
            var n=index.notes.get(i);
            if(n.startSample()>end+GAP)break;
            if(Math.abs(n.pitch()-pitch)>RANGE)continue;
            if(n.startSample()<start-HOP&&n.endSample()>=start-GAP&&n.endSample()<=end+2*HOP
                    &&(from==null||Math.abs(n.endSample()-start)<Math.abs(from.endSample()-start)))from=n;
            if(n.startSample()>=start&&n.endSample()>end&&n.startSample()>=end-OVERLAP
                    &&(to==null||Math.abs(n.startSample()-end)<Math.abs(to.startSample()-end)))to=n;
        }
        if(from==null||to==null||Math.abs(to.pitch()-from.pitch())>RANGE)return null;
        long gap=to.startSample()-from.endSample();
        return gap>=-OVERLAP&&gap<=GAP?new Bridge(from,to):null;
    }
    static Result context(Result input,float[] audio,Settings settings,Evidence e,List<Event> proposals,double amplitude,
                          double minimumMs,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return context(input,audio,settings,e,proposals,amplitude,minimumMs,cancelled,progress,diag,Mode.PITCH_TRAJECTORIES);
    }
    static Result context(Result input,float[] audio,Settings settings,Evidence e,List<Event> proposals,double amplitude,
                          double minimumMs,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,Mode mode){
        check(cancelled);
        if(e==null||!BasicPitchOnsetRefiner.eligible(settings)||proposals.isEmpty()){progress.accept(100);return input;}
        var pass=new BasicPitchSlideRefiner(mode,CONTEXT,input,audio,settings,cancelled,diag);
        int max=BasicPitchTransitionRefiner.maxFrames(minimumMs),done=0;
        for(var ev:proposals){
            check(cancelled);
            if(pass.budget.exhausted())break;
            if((++done&63)==0)progress.accept((int)(100L*done/proposals.size()));
            int length=ev.end()-ev.start();
            if(length<2||length>max||!pass.inRange(ev.pitch())||sample(ev.end())>audio.length)continue;
            pass.consider(ev,e,amplitude);
        }
        return pass.finish(input,cancelled,progress);
    }
    private void consider(Event ev,Evidence e,double amplitude){
        int pitch=ev.pitch(),p=pitch-FIRST;
        double raw=0,peak=0;int dominant=0;
        for(int i=ev.start();i<ev.end();i++){
            var row=e.frames[i];
            if(i<=ev.start()+2)raw=Math.max(raw,e.onsets[i][p]);
            peak=Math.max(peak,row[p]);
            if(row[p]>=.30&&(p==0||row[p]>row[p-1])&&(p==PITCHES-1||row[p]>row[p+1]))dominant++;
        }
        var n=new Note(pitch,Math.clamp((int)Math.round(ev.amplitude()*127),1,127),sample(ev.start()),sample(ev.end()));
        String info="raw_onset="+raw+";peak="+peak+";mean="+ev.amplitude()+";dominant_frames="+dominant;
        boolean weak=ev.amplitude()<Math.max(.4,amplitude)||peak<.55;
        if(raw<(weak?.65:.50)||ev.amplitude()<Math.max(.30,amplitude-.16)||peak<.35||dominant<2){
            trace("weak_evidence",n,-1,info);return;
        }
        var bridge=neighbors(n.startSample(),n.endSample(),pitch);
        if(bridge==null||!bridge.surrounds(pitch)){
            trace("no_pitch_context",n,-1,info);return;
        }
        // A return to the same pitch needs a clearly articulated excursion.
        if(bridge.from().pitch()==bridge.to().pitch()&&(raw<.70||dominant<3)){
            trace("ambiguous_return",n,bridge.from().pitch(),info);return;
        }
        if(mode.guardBends()&&bridge.from().pitch()==bridge.to().pitch()&&Math.abs(pitch-bridge.from().pitch())==1){
            // A bend can have a strong model onset despite a continuous envelope.
            // Require an independent attack before cutting the held note.
            double rise=BasicPitchStringEvidence.attackRise(audio,(int)n.startSample(),(int)n.endSample(),budget);
            info+=";attack_rise="+rise;
            if(rise<1.45){trace("continuous_semitone_return",n,pitch,info);return;}
        }
        admit(n,bridge,info);
    }

    static Result trajectories(Result input,float[] audio,Settings settings,Evidence e,byte[][] contours,
                               BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return trajectories(input,audio,settings,e,contours,cancelled,progress,diag,Mode.PITCH_TRAJECTORIES);
    }
    static Result trajectories(Result input,float[] audio,Settings settings,Evidence e,byte[][] contours,
                               BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,Mode mode){
        check(cancelled);
        if(e==null||!BasicPitchOnsetRefiner.eligible(settings)||contours==null||contours.length!=e.frames.length){
            if(diag!=null)diag.clip(PATH,"unavailable",audio.length,"");
            progress.accept(100);return input;
        }
        var pass=new BasicPitchSlideRefiner(mode,PATH,input,audio,settings,cancelled,diag);
        var notes=pass.index.notes;
        for(int i=0;i<notes.size();i++){
            check(cancelled);
            if(pass.budget.exhausted())break;
            if((i&31)==0)progress.accept((int)(100L*i/notes.size()));
            var a=notes.get(i);
            for(int j=i+1;j<notes.size();j++){
                if(!pass.budget.allow(0))break;
                var b=notes.get(j);
                long gap=b.startSample()-a.endSample();
                if(gap>GAP)break;
                int steps=Math.abs(b.pitch()-a.pitch());
                if(gap< -OVERLAP||steps>RANGE||b.startSample()-a.startSample()<2*HOP)continue;
                // Stop at the first local note. Never jump over an existing step.
                if(steps>=2&&b.endSample()>a.endSample())pass.follow(new Bridge(a,b),e,contours);
                break;
            }
        }
        return pass.finish(input,cancelled,progress);
    }
    // Three contour bins per semitone. Reject close competing ridges instead
    // of selecting the one that happens to fit the expected direction.
    private static int peak(byte[] row,int low,int high){
        if(row==null||row.length!=BasicPitchContourRefiner.BINS)return -1;
        int best=low;
        for(int i=low+1;i<=high;i++)if((row[i]&255)>(row[best]&255))best=i;
        int strength=row[best]&255;
        if(strength<90)return -1;
        for(int i=low;i<=high;i++)if(Math.abs(i-best)>2&&(row[i]&255)>strength-18)return -1;
        return best;
    }
    private void follow(Bridge bridge,Evidence e,byte[][] contours){
        Note a=bridge.from(),b=bridge.to();
        if(!inRange(a.pitch())||!inRange(b.pitch()))return;
        int low=Math.max(0,3*(Math.min(a.pitch(),b.pitch())-FIRST)-2);
        int high=Math.min(BasicPitchContourRefiner.BINS-1,3*(Math.max(a.pitch(),b.pitch())-FIRST)+2);
        int dir=Integer.signum(b.pitch()-a.pitch()),distance=Math.abs(b.pitch()-a.pitch());
        int first=e.frameAt(Math.max(a.startSample(),Math.min(a.endSample(),b.startSample())-10L*HOP));
        int end=e.frameAt(Math.min(b.endSample(),b.startSample()+8L*HOP));
        int[] start=new int[distance+1],length=new int[distance+1],strength=new int[distance+1];
        int current=-1,lastBin=-1;
        for(int i=first;i<end;i++){
            if(!budget.allow(0))return;
            int bin=peak(contours[i],low,high);
            int step=bin<0?-1:dir*(FIRST+(bin+1)/3-a.pitch());
            if(step==0){
                if(current!=0){Arrays.fill(length,0);Arrays.fill(strength,0);}
                length[0]++;current=0;lastBin=bin;continue;
            }
            if(current<0)continue;
            if(step<current||step>current+1||step>distance||Math.abs(bin-lastBin)>4||length[0]<2){
                current=-1;continue;
            }
            if(step!=current)start[step]=i;
            current=step;lastBin=bin;
            length[step]++;strength[step]+=contours[i][bin]&255;
            if(step==distance&&length[step]>=2){
                // Both anchors must agree with the observed path in time.
                if(sample(start[1])>a.endSample()+3L*HOP||sample(start[distance])<b.startSample()-3L*HOP)break;
                for(int k=1;k<distance;k++){
                    // No invented intermediate notes, even for a well-defined slide.
                    if(length[k]<2||length[k]>10)continue;
                    int pitch=a.pitch()+dir*k;
                    long from=sample(start[k]),to=sample(start[k]+length[k]);
                    if(from<a.startSample()+HOP||to>b.endSample()||to>audio.length)continue;
                    int velocity=Math.clamp((int)Math.round(strength[k]*127.0/(255*length[k])),1,127);
                    admit(new Note(pitch,velocity,from,to),bridge,"ridge_frames="+length[k]+";mean_peak="+strength[k]/length[k]);
                }
                return;
            }
        }
        trace("no_continuous_path",a,b.pitch(),bridge.info());
        if(mode==Mode.LOCAL_STEPS)localSteps(bridge,contours,low,high,first,end);
    }

    // ACC8c. A dropout elsewhere on the slide need not invalidate a measured
    // step. Only accept a stable run with observed movement on both sides.
    private void localSteps(Bridge bridge,byte[][] contours,int low,int high,int first,int end){
        var a=bridge.from();var b=bridge.to();
        int direction=Integer.signum(b.pitch()-a.pitch()),span=Math.abs(b.pitch()-a.pitch());
        int[] step=new int[end-first],strength=new int[end-first];
        Arrays.fill(step,-1);
        int weak=0,ambiguous=0,candidates=0;
        for(int i=0;i<step.length;i++){
            if(!budget.allow(0))return;
            byte[] row=contours[first+i];
            if(row==null||row.length!=BasicPitchContourRefiner.BINS){weak++;continue;}
            int best=low;
            for(int k=low+1;k<=high;k++)if((row[k]&255)>(row[best]&255))best=k;
            int value=row[best]&255,second=0;
            for(int k=low;k<=high;k++)if(Math.abs(k-best)>2)second=Math.max(second,row[k]&255);
            if(value<72){weak++;continue;}
            if(value-second<18){ambiguous++;continue;}
            strength[i]=value;
            step[i]=direction*(FIRST+(best+1)/3-a.pitch());
        }
        int last=0;
        for(int i=1;i<step.length-1;){
            int k=step[i],j=i+1,sum=strength[i];
            while(j<step.length&&step[j]==k)sum+=strength[j++];
            int left=i-1,right=j,n=j-i;
            while(left>=0&&step[left]==-1&&i-left<=2)left--;
            while(right<step.length&&step[right]==-1&&right-j<2)right++;
            int start=i;i=j;
            if(k<=last||k>=span||n<2||n>8||sum<90*n||left<0||right>=step.length)continue;
            if(step[left]<0||step[left]>=k||k-step[left]>2||step[right]<=k||step[right]>span||step[right]-k>2)continue;
            long from=sample(first+start),to=sample(first+j);
            if(from<a.endSample()-6L*HOP||to>b.startSample()+6L*HOP||to>b.endSample()||to>audio.length)continue;
            int velocity=Math.clamp((int)Math.round(sum*127.0/(255*n)),1,127);
            candidates++;last=k;
            admit(new Note(a.pitch()+direction*k,velocity,from,to),bridge,"local_frames="+n+";mean_peak="+sum/n);
        }
        trace("local_scan",a,b.pitch(),"frames="+step.length+";weak="+weak+";competing="+ambiguous+";candidates="+candidates);
    }
    private void admit(Note n,Bridge bridge,String evidence){
        String info=bridge.info()+";"+evidence;
        long start=n.startSample(),end=n.endSample();
        var earlier=added.lowerEntry(end);
        if(earlier!=null&&earlier.getValue().endSample()>start){trace("occupied",n,earlier.getValue().pitch(),info);return;}
        double hz=BasicPitchOnsetRefiner.hz(n.pitch());
        int size=(int)Math.min(1024,(end-start)*3/4);
        if(size<2.25*RATE/hz){trace("short_context",n,-1,info);return;}
        int ringing=-1;
        for(int i=index.first(start-HOP);i<index.notes.size();i++){
            if(!budget.allow(0))return;
            var other=index.notes.get(i);
            if(other.startSample()>=end+HOP)break;
            if(other.pitch()==n.pitch()){trace("already_present",n,other.pitch(),info);return;}
            if(other.endSample()<=start||other.startSample()>=end)continue;
            // Only the two identified neighbors can overlap the moving pitch.
            // All unrelated fundamentals and their harmonics retain their veto.
            if(other==bridge.from()||other==bridge.to())continue;
            if(BasicPitchWaveform.interferes(hz,other.pitch(),size)){
                if(mode.isolateStrings()&&ringing<0&&other.pitch()<n.pitch()-5
                        &&other.startSample()<=start-2*HOP&&other.endSample()>=end+2*HOP
                        &&BasicPitchStringEvidence.separable(hz,other.pitch(),size)){
                    ringing=other.pitch();continue;
                }
                trace("interference",n,other.pitch(),info);return;
            }
        }
        if(!budget.allow(2*size))return;
        var probe=new Probe(n.pitch(),size);
        int distance=Math.min(size/3,(int)(end-start)-size),first=(int)(start+(end-start-size-distance)/2);
        float[] signal=audio;
        if(ringing>=0){
            signal=BasicPitchStringEvidence.residual(audio,first,size+distance,hz,ringing,size,budget);
            if(signal==null){trace("unresolved_partial",n,ringing,info);return;}
            info+=";removed_partial_of="+ringing;
            first=0;
        }
        var left=probe.measure(signal,first);var right=probe.measure(signal,first+distance);
        double level=Math.min(left.level(),right.level()),observed=probe.frequency(left,right,distance);
        info+=";level="+level+";frequency_hz="+observed;
        if(level<Math.max(.003,settings.gate()*.5)||Math.abs(observed-hz)>.026*hz){
            trace("waveform_veto",n,-1,info);return;
        }
        // Earlier attack refinement can extend an anchor into the observed
        // step. Clip only the two anchors, preserving their outer edges and
        // velocity. Never let an inserted step consume another short note.
        var a=boundaries.getOrDefault(bridge.from(),bridge.from());
        var b=boundaries.getOrDefault(bridge.to(),bridge.to());
        if(start<a.endSample()&&start-a.startSample()<2*HOP||end>b.startSample()&&b.endSample()-end<2*HOP){
            trace("short_anchor",n,a.pitch(),info);return;
        }
        if(start<a.endSample()){
            boundaries.put(bridge.from(),new Note(a.pitch(),a.velocity(),a.startSample(),start));
            info+=";previous_end="+a.endSample();
        }
        if(end>b.startSample()){
            boundaries.put(bridge.to(),new Note(b.pitch(),b.velocity(),end,b.endSample()));
            info+=";next_start="+b.startSample();
        }
        added.put(start,n);trace("recovered",n,bridge.from().pitch(),info);
    }
}
