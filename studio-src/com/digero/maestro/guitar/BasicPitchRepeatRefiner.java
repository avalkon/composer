package com.digero.maestro.guitar;

import java.util.*;
import java.util.function.*;
import com.digero.maestro.guitar.OfflineTranscriber.*;
import com.digero.maestro.guitar.BasicPitchOnsetRefiner.*;
import com.digero.maestro.guitar.BasicPitchWaveform.*;
import static com.digero.maestro.guitar.BasicPitchDecoder.*;

/** ACC6c. Measure pitch-local attack edges independently of decoder timing.
 * Existing repeats can move both ways. A new split requires a stronger rise. */
final class BasicPitchRepeatRefiner {
    private static final int SEARCH=RATE*70/1000, GAP=RATE/10;
    private static final int RAPID_INTERVAL=RATE*300/1000;
    private static final String TIMING="repeat_timing", SPLIT="repeat_split";
    private record Edge(long at,double strength,double before,double after,double late,double frequency){}
    private BasicPitchRepeatRefiner(){}
    private static Note span(Note n,long a,long b){return new Note(n.pitch(),n.velocity(),a,b);}
    private static void trace(BasicPitchDiagnostics diag,String stage,String why,Note note,Edge edge){
        if(diag==null)return;
        String info=edge==null?"":"attack_sample="+edge.at()+";before="+edge.before()+";after="+edge.after()
                +";late="+edge.late()+";frequency_hz="+edge.frequency()+";delta_ms="+(edge.at()-note.startSample())*1000.0/RATE;
        diag.note(stage,why,note,-1,info);
    }
    static Result refine(Result input,float[] audio,Settings settings,Evidence e,double minimumMs,
                         BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return refine(input,audio,settings,e,minimumMs,cancelled,progress,diag,false);
    }
    static Result refine(Result input,float[] audio,Settings settings,Evidence e,double minimumMs,
                         BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,boolean rapidOnly){
        check(cancelled);
        if(e==null||!BasicPitchOnsetRefiner.eligible(settings)){progress.accept(100);return input;}
        if(input.sampleRate()!=RATE||input.sampleCount()!=audio.length)throw new IllegalArgumentException("Repeat source mismatch");
        long min=Math.max(Math.round(.09*RATE),Math.round(minimumMs*RATE/1000));
        var index=new Index(input.notes());
        var groups=new TreeMap<Integer,List<Note>>();
        for(var n:index.notes)groups.computeIfAbsent(n.pitch(),p->new ArrayList<>()).add(n);
        var out=new ArrayList<Note>();var budget=new Budget(cancelled);
        int done=0;
        for(var group:groups.values()){
            int pitch=group.getFirst().pitch();
            int size=Math.clamp((int)Math.ceil(3.5*RATE/BasicPitchOnsetRefiner.hz(pitch)),440,1100);
            var probe=new Probe(pitch,size);
            // Finish moving shared boundaries before looking for missed strikes.
            var timed=new ArrayList<>(group);
            for(int i=1;i<group.size();i++){
                check(cancelled);
                if(budget.exhausted())break;
                Note prior=timed.get(i-1),n=group.get(i);
                long old=n.startSample(),gap=old-prior.endSample();
                if(gap< -RATE/50||gap>GAP||prior.endSample()-prior.startSample()<min||n.endSample()-old<min)continue;
                // Use the original starts so one correction cannot change eligibility downstream.
                if(rapidOnly&&old-group.get(i-1).startSample()>RAPID_INTERVAL){
                    trace(diag,TIMING,"outside_rapid_run",n,null);continue;
                }
                long first=Math.max(old-SEARCH,prior.startSample()+min),last=Math.min(old+SEARCH,n.endSample()-min);
                var edges=edges(audio,probe,first,last,settings.gate(),budget,cancelled,false);
                Edge best=null,runnerUp=null;
                for(var edge:edges){
                    if(!supported(edge,n,group.get(i-1),index,e,probe,budget,diag))continue;
                    if(best==null||edge.strength()>best.strength()){runnerUp=best;best=edge;}
                    else if(runnerUp==null||edge.strength()>runnerUp.strength())runnerUp=edge;
                }
                if(best==null){trace(diag,TIMING,"no_confirmed_attack",n,null);continue;}
                if(rapidOnly&&runnerUp!=null&&runnerUp.strength()>=.85*best.strength()){
                    trace(diag,TIMING,"ambiguous_attack",n,best);continue;
                }
                long at=best.at();
                if(Math.abs(at-old)<RATE/200){trace(diag,TIMING,"already_aligned",n,best);continue;}
                if(gap<=0||at<prior.endSample())timed.set(i-1,span(prior,prior.startSample(),at));
                timed.set(i,span(n,at,n.endSample()));
                trace(diag,TIMING,at<old?"moved_earlier":"moved_later",n,best);
            }
            for(int i=0;i<timed.size();i++){
                check(cancelled);
                var n=timed.get(i);long start=n.startSample();
                // A missed fast repeat can span two short intervals. Do not cut
                // a long ringing string on the strength of a single waveform rise.
                if(rapidOnly&&n.endSample()-start>2L*RAPID_INTERVAL){
                    trace(diag,SPLIT,"long_sustain",n,null);
                }else if(!budget.exhausted()&&n.endSample()-start>=2*min){
                    var edges=edges(audio,probe,start+min,n.endSample()-min,settings.gate(),budget,cancelled,true);
                    if(edges.isEmpty()&&!budget.exhausted())trace(diag,SPLIT,"no_waveform_attack",n,null);
                    for(var edge:edges){
                        if(edge.at()-start<min||!supported(edge,group.get(i),null,index,e,probe,budget,diag))continue;
                        out.add(span(n,start,edge.at()));start=edge.at();
                        trace(diag,SPLIT,"split",n,edge);
                    }
                }
                out.add(start==n.startSample()?n:span(n,start,n.endSample()));
                if((++done&15)==0)progress.accept((int)(100L*done/index.notes.size()));
            }
        }
        budget.report(diag,TIMING,audio.length);
        out.sort(BasicPitchOnsetRefiner.ORDER);
        check(cancelled);progress.accept(100);
        return new Result(RATE,audio.length,out);
    }
    // Nine overlapping windows, centred from -4 to +4 hops around a
    // prospective edge. The rolling buffer measures each centre just once.
    private static List<Edge> edges(float[] audio,Probe probe,long first,long last,double gate,
                                    Budget budget,BooleanSupplier cancelled,boolean split){
        int hop=Math.max(88,probe.size/6),radius=4*hop+(probe.size+1)/2;
        int lo=(int)Math.max(first,radius),hi=(int)Math.min(last,audio.length-radius);
        var result=new ArrayList<Edge>();
        if(lo>hi)return result;
        var ring=new Measurement[9];
        int count=0;
        for(int center=lo-4*hop;center<=hi+4*hop;center+=hop){
            if((count&127)==0)check(cancelled);
            if(!budget.allow(probe.size))break;
            ring[count++%9]=probe.measure(audio,center-probe.size/2);
            if(count<9)continue;
            double before=ring[(count+2)%9].level(),after=ring[(count+6)%9].level();
            double delta=after-before,late=ring[(count+8)%9].level();
            if(after<Math.max(.004,gate*.65)||delta<Math.max(.002,gate*(split?.65:.4))
                    ||after<(split?1.8:1.4)*before||late<.68*after)continue;
            // Reject gradual crescendos and transient clicks. Phase progression
            // on the persistent side must still support the target pitch.
            double central=ring[(count+5)%9].level()-ring[(count+3)%9].level();
            if(central<.55*delta||split&&after<1.4*ring[count%9].level())continue;
            double hz=probe.frequency(ring[(count+6)%9],ring[(count+8)%9],2*hop);
            if(Math.abs(hz-probe.hz)>.04*probe.hz)continue;
            var edge=new Edge(center-4L*hop,central,before,after,late,hz);
            if(!result.isEmpty()&&edge.at()-result.getLast().at()<probe.size){
                if(edge.strength()>result.getLast().strength())result.set(result.size()-1,edge);
            }else result.add(edge);
        }
        return result;
    }
    private static boolean supported(Edge edge,Note note,Note prior,Index index,Evidence e,Probe probe,Budget budget,BasicPitchDiagnostics diag){
        long at=edge.at();String stage=prior==null?SPLIT:TIMING;
        int p=note.pitch()-FIRST;
        if(p<0||p>=PITCHES)return false;
        float before=0,after=0;
        int end=e.frameAt(at+SEARCH);
        for(int i=e.frameAt(at-SEARCH);i<end;i++){
            if(sample(i)<at)before=Math.max(before,e.frames[i][p]);else after=Math.max(after,e.frames[i][p]);
        }
        if(after<.35||prior==null&&before<.35){
            trace(diag,stage,"weak_activation",note,edge);return false;
        }
        long radius=4L*Math.max(88,probe.size/6)+(probe.size+1)/2;
        for(int i=index.first(at-radius);i<index.notes.size();i++){
            if(!budget.allow(0))return false;
            var other=index.notes.get(i);
            if(other.startSample()>=at+radius)break;
            if(other==note||other==prior||other.endSample()<=at-radius)continue;
            if(BasicPitchWaveform.interferes(probe.hz,other.pitch(),probe.size)){
                trace(diag,stage,"interference",note,edge);return false;
            }
        }
        return !budget.exhausted();
    }
}
