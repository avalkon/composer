package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.*;
import com.digero.maestro.guitar.OfflineTranscriber.*;
import com.digero.maestro.guitar.BasicPitchDecoder.Event;
import com.digero.maestro.guitar.BasicPitchOnsetRefiner.*;
import com.digero.maestro.guitar.BasicPitchWaveform.*;
import static com.digero.maestro.guitar.BasicPitchDecoder.*;

/** ACC6b. A short decoder pass proposes pitch steps. Only steps connected
 * to a retained note and independently supported by the PCM may enter. */
final class BasicPitchTransitionRefiner {
    private static final String STAGE="short_transition";
    private static final int MIN_FRAMES=2, MAX_FRAMES=12, GAP=RATE/20, OVERLAP=HOP;
    private BasicPitchTransitionRefiner(){}
    private record Step(Event event,Note note,int maxInterval,String info){}
    private record Link(int pitch,int direction,int depth){}
    private static void trace(BasicPitchDiagnostics d,String reason,Event e,int related,String info){
        if(d!=null)d.event(STAGE,reason,e,related,info);
    }
    static Result refine(Result input,float[] audio,Settings settings,Evidence e,double amplitude,double minimumMs,
                         BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return refine(input,audio,settings,e,amplitude,minimumMs,cancelled,progress,diag,proposals(input,settings,e,minimumMs,cancelled));
    }
    static int maxFrames(double minimumMs){
        return Math.min(MAX_FRAMES,(int)Math.round(minimumMs*RATE/(1000*HOP)));
    }
    static List<Event> proposals(Result input,Settings settings,Evidence e,double minimumMs,BooleanSupplier cancelled){
        check(cancelled);
        if(e==null||!BasicPitchOnsetRefiner.eligible(settings)||maxFrames(minimumMs)<MIN_FRAMES||input.notes().isEmpty())return List.of();
        // decode() rejects lengths <= its rounded frame minimum and clones
        // the working matrix. Neither the primary decode nor the cache changes.
        return decode(e.frames,e.onsets,(MIN_FRAMES-1)*1000.0*HOP/RATE,cancelled);
    }
    static Result refine(Result input,float[] audio,Settings settings,Evidence e,double amplitude,double minimumMs,
                         BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,List<Event> proposals){
        check(cancelled);
        if(proposals.isEmpty()){progress.accept(100);return input;}
        int maxFrames=maxFrames(minimumMs);
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Transition source mismatch");
        var index=new Index(input.notes());
        var budget=new Budget(cancelled);
        progress.accept(35);
        var steps=new ArrayList<Step>();
        int done=0;
        for(var event:proposals){
            check(cancelled);
            if(budget.exhausted())break;
            if((++done&63)==0)progress.accept(35+40*done/proposals.size());
            int length=event.end()-event.start();
            if(length<MIN_FRAMES||length>maxFrames)continue;
            Step step=verify(event,index,audio,settings,e,amplitude,budget,diag);
            if(step!=null)steps.add(step);
        }
        progress.accept(75);
        // Grow a monotone run from either end. An isolated group of short
        // detections cannot seed its own recovery. Never overwrite a sustain.
        var additions=new TreeMap<Long,Step>();
        for(int direction:new int[]{1,-1}){
            var links=new HashMap<Step,Link>();
            for(Step step:direction==1?steps:steps.reversed()){
                check(cancelled);
                if(budget.exhausted())break;
                Note n=step.note();
                var previous=additions.lowerEntry(n.endSample());
                if(previous!=null&&previous.getValue().note().endSample()>n.startSample())continue;
                Link link=anchor(n,step.maxInterval(),index,direction,budget);
                if(link==null){
                    var neighbor=direction==1?additions.lowerEntry(n.startSample()):additions.ceilingEntry(n.endSample());
                    if(neighbor!=null)link=extend(n,neighbor.getValue(),links,direction);
                }
                if(link==null||budget.exhausted())continue;
                additions.put(n.startSample(),step);links.put(step,link);
                trace(diag,"recovered",step.event(),link.pitch(),step.info()+";depth="+link.depth());
            }
        }
        var notes=new ArrayList<>(input.notes());
        for(Step step:steps){
            check(cancelled);
            if(additions.get(step.note().startSample())==step)notes.add(step.note());
            else if(!budget.exhausted())trace(diag,"unlinked_or_occupied",step.event(),-1,step.info());
        }
        budget.report(diag,STAGE,audio.length);
        notes.sort(BasicPitchOnsetRefiner.ORDER);
        check(cancelled);progress.accept(100);
        return new Result(RATE,audio.length,notes);
    }
    private static Link anchor(Note n,int limit,Index index,int direction,Budget budget){
        long edge=direction==1?n.startSample():n.endSample();
        int best=GAP+1;Link found=null;
        for(int i=index.first(edge-GAP-1);i<index.notes.size();i++){
            if(!budget.allow(0))return null;
            var other=index.notes.get(i);
            if(other.startSample()>edge+GAP)break;
            long gap=direction==1?edge-other.endSample():other.startSample()-edge;
            int delta=n.pitch()-other.pitch();
            if(gap< -OVERLAP||Math.abs(gap)>=best||delta==0||Math.abs(delta)>limit)continue;
            best=(int)Math.abs(gap);found=new Link(other.pitch(),Integer.signum(delta),1);
        }
        return found;
    }
    private static Link extend(Note n,Step neighbor,Map<Step,Link> links,int direction){
        Link link=links.get(neighbor);
        if(link==null||link.depth()>=8)return null;
        Note prev=neighbor.note();
        long gap=direction==1?n.startSample()-prev.endSample():prev.startSample()-n.endSample();
        int delta=n.pitch()-prev.pitch();
        if(gap<0||gap>2*HOP||Math.abs(delta)>2||Integer.signum(delta)!=link.direction())return null;
        return new Link(prev.pitch(),link.direction(),link.depth()+1);
    }
    private static Step verify(Event ev,Index index,float[] audio,Settings settings,Evidence e,double amplitude,Budget budget,BasicPitchDiagnostics diag){
        int pitch=ev.pitch(),p=pitch-FIRST;
        if(settings.profile()!=Profile.GENERAL&&(pitch<settings.profile().low||pitch>settings.profile().high)){
            trace(diag,"outside_profile",ev,-1,"");return null;
        }
        int start=(int)sample(ev.start()),end=(int)Math.min(audio.length,sample(ev.end()));
        double hz=BasicPitchOnsetRefiner.hz(pitch);
        int size=Math.min(1024,(end-start)*3/4);
        if(size<2.25*RATE/hz||sample(ev.end())>audio.length){
            trace(diag,"short_context",ev,-1,"");return null;
        }
        double raw=0,peak=0;int dominant=0;
        for(int i=ev.start();i<ev.end();i++){
            var row=e.frames[i];
            raw=Math.max(raw,e.onsets[i][p]);peak=Math.max(peak,row[p]);
            if(row[p]>=.40&&(p==0||row[p]>row[p-1])&&(p==PITCHES-1||row[p]>row[p+1]))dominant++;
        }
        String info="raw_onset="+raw+";peak="+peak+";dominant_frames="+dominant;
        if(ev.amplitude()<Math.max(.40,amplitude)||peak<.55||dominant<2){
            trace(diag,"weak_pitch",ev,-1,info);return null;
        }
        for(int i=index.first(start-HOP);i<index.notes.size();i++){
            if(!budget.allow(0))return null;
            var other=index.notes.get(i);
            if(other.startSample()>=end+HOP)break;
            long overlap=Math.min(end,other.endSample())-Math.max(start,other.startSample());
            if(other.pitch()==pitch&&overlap> -HOP){
                trace(diag,"already_present",ev,pitch,info);return null;
            }
            if(overlap>Math.min(HOP,(end-start)/4)&&BasicPitchWaveform.interferes(hz,other.pitch(),size)){
                trace(diag,"interference",ev,other.pitch(),info);return null;
            }
        }
        if(!budget.allow(2*size))return null;
        var probe=new Probe(pitch,size);
        int distance=Math.min(size/3,end-start-size);
        int first=start+(end-start-size-distance)/2;
        var left=probe.measure(audio,first);var right=probe.measure(audio,first+distance);
        double level=Math.min(left.level(),right.level()),frequency=probe.frequency(left,right,distance);
        info+=";level="+level+";frequency_hz="+frequency;
        if(level<Math.max(.003,settings.gate()*.5)||Math.abs(frequency-hz)>.026*hz){
            trace(diag,"waveform_veto",ev,-1,info);return null;
        }
        var n=new Note(pitch,Math.clamp((int)Math.round(ev.amplitude()*127),1,127),start,end);
        return new Step(ev,n,raw>=.55&&ev.amplitude()>=.60?5:2,info);
    }
}
