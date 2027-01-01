package com.digero.maestro.guitar;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Second-pass attack evidence. Keeps pitch admission separate from timing.
 * Fixed-size centred spectral windows; memory scales with candidate notes, not PCM. */
final class OfflineAttackRefiner {
    private static final int WINDOW=1024, FFT=2048, HOP=128, LOOK=4, HISTORY=2*LOOK+1;
    @FunctionalInterface interface Samples {double next()throws IOException;}
    private record Event(long sample,double score){}
    private static final class Candidate {
        final OfflineTranscriber.Note note;
        Event onset;
        final List<Event> repeats=new ArrayList<>();
        double peak;final long earliest;
        Candidate(OfflineTranscriber.Note note,long earliest){this.note=note;this.earliest=earliest;}
    }
    private OfflineAttackRefiner(){}
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,Samples source,double gate,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return refine(input,source,gate,cancelled,progress,true,true);
    }
    /** Neural candidates already have note identities and repeats. Refine
     * only onsets, keeping the original releases, pitches and velocities. */
    static OfflineTranscriber.Result refineOnsets(OfflineTranscriber.Result input,Samples source,double gate,boolean polyphonic,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return refineOnsets(input,source,gate,polyphonic,cancelled,progress,null);
    }
    static OfflineTranscriber.Result refineOnsets(OfflineTranscriber.Result input,Samples source,double gate,boolean polyphonic,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag)throws IOException{
        return refine(input,source,gate,cancelled,progress,false,polyphonic,diag);
    }
    private static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,Samples source,double gate,BooleanSupplier cancelled,IntConsumer progress,boolean split,boolean polyphonic)throws IOException{
        return refine(input,source,gate,cancelled,progress,split,polyphonic,null);
    }
    private static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,Samples source,double gate,BooleanSupplier cancelled,IntConsumer progress,boolean split,boolean polyphonic,BasicPitchDiagnostics diag)throws IOException{
        if(input.notes().isEmpty()){if(!split)progress.accept(100);return input;}
        int rate=input.sampleRate();long radius=Math.round(rate*.075),minimum=Math.round(rate*.085);
        var pending=new ArrayList<Candidate>();long[] ends=new long[128];long previousEnd=0;
        for(var n:input.notes()){
            long earliest=polyphonic?ends[n.pitch()]:previousEnd;
            pending.add(new Candidate(n,Math.min(n.startSample(),earliest)));
            ends[n.pitch()]=n.endSample();previousEnd=Math.max(previousEnd,n.endSample());
        }
        var active=new ArrayList<Candidate>();var completed=new ArrayList<OfflineTranscriber.Note>();
        var spectrum=new double[HISTORY][FFT/2];double[] flux=new double[HISTORY],fast=new double[HISTORY];
        double[] ring=new double[WINDOW],re=new double[FFT],im=new double[FFT],hann=new double[WINDOW];
        for(int i=0;i<WINDOW;i++)hann[i]=.5-.5*Math.cos(2*Math.PI*i/(WINDOW-1));
        int cursor=WINDOW/2,next=0,percent=-1;long consumed=0;boolean eof=false;
        for(int i=0;i<WINDOW/2;i++){
            double x=source.next();if(Double.isNaN(x)){eof=true;break;}ring[cursor]=x;cursor=(cursor+1)%WINDOW;consumed++;
        }
        // Finish zero-padding short files while maintaining the centre coordinate.
        if(eof)cursor=0;
        long total=input.sampleCount();
        for(long frame=0;frame*HOP<=total+LOOK*HOP;frame++){
            if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new CancellationException();
            int slot=(int)(frame%HISTORY),prev=(slot+HISTORY-1)%HISTORY;
            Arrays.fill(re,0);Arrays.fill(im,0);
            for(int i=0;i<WINDOW;i++)re[i]=ring[(cursor+i)%WINDOW]*hann[i];
            double power=0;for(int i=WINDOW/2-HOP/2;i<WINDOW/2+HOP/2;i++){double x=ring[(cursor+i)%WINDOW];power+=x*x;}fast[slot]=Math.sqrt(power/HOP);
            fft(re,im);double sum=0;
            int lo=Math.max(1,(int)Math.ceil(70.0*FFT/rate)),hi=Math.min(FFT/2-1,(int)(8000.0*FFT/rate));
            for(int b=0;b<FFT/2;b++){
                double value=Math.hypot(re[b],im[b])*4/WINDOW;spectrum[slot][b]=value;
                if(frame>0&&b>=lo&&b<=hi)sum+=Math.max(0,Math.log1p(value*3000)-Math.log1p(spectrum[prev][b]*3000));
            }
            flux[slot]=sum/Math.max(1,hi-lo+1);
            if(frame>=2*LOOK){
                long index=frame-LOOK,at=Math.max(0,index*HOP-HOP/2);
                int centre=(int)(index%HISTORY);
                while(next<pending.size()&&pending.get(next).note.startSample()-radius<=at)active.add(pending.get(next++));
                for(var iter=active.iterator();iter.hasNext();){
                    var c=iter.next();var n=c.note;
                    if(at>n.endSample()+radius){finish(c,completed,minimum,diag);iter.remove();continue;}
                    double before=energy(spectrum[(centre+HISTORY-LOOK)%HISTORY],n.pitch(),rate);
                    double after=energy(spectrum[(centre+LOOK)%HISTORY],n.pitch(),rate);
                    double current=energy(spectrum[centre],n.pitch(),rate);
                    double oldPeak=c.peak;if(at>=n.startSample())c.peak=Math.max(c.peak,current);
                    double novelty=flux[centre];
                    boolean local=novelty>=.018&&novelty>=flux[(centre+HISTORY-1)%HISTORY]&&novelty>flux[(centre+1)%HISTORY];
                    if(!local||after<gate||after<before*1.45||after-before<gate*.45)continue;
                    // A broadband transient alone is not enough. Require an increase
                    // in energy near this candidate's fundamental and harmonics.
                    double score=novelty*Math.log((after+gate*.25)/(before+gate*.25));
                    long attack=at;double rise=0;
                    for(int k=-1;k<=LOOK;k++){int j=(centre+HISTORY+k)%HISTORY,prior=(j+HISTORY-1)%HISTORY;double change=fast[j]-fast[prior];
                        if(change>rise&&change>gate*.4){rise=change;attack=Math.max(0,(index+k)*HOP-HOP/2);}}
                    if(attack>=c.earliest&&Math.abs(attack-n.startSample())<=radius&&attack+minimum/2<n.endSample()){
                        double weighted=score/(1+Math.abs(attack-n.startSample())/(double)radius);
                        if(c.onset==null||weighted>c.onset.score())c.onset=new Event(attack,weighted);
                    }else if(split&&attack>n.startSample()+radius&&attack>n.startSample()+minimum&&attack+minimum<n.endSample()&&
                        before<oldPeak*.48&&after>before*2.1&&after>oldPeak*.55){
                        // Only clear dips followed by a new pitch-local attack split
                        // an already admitted note. No new pitch is invented.
                        if(c.repeats.isEmpty()||attack-c.repeats.getLast().sample()>=minimum){c.repeats.add(new Event(attack,score));c.peak=after;}
                    }
                }
            }
            int p=(int)Math.min(99,frame*HOP*100.0/Math.max(1,total));if(p!=percent){percent=p;progress.accept(p);}
            for(int i=0;i<HOP;i++){
                double x=eof?Double.NaN:source.next();if(Double.isNaN(x)){eof=true;x=0;}else consumed++;
                ring[cursor]=x;cursor=(cursor+1)%WINDOW;
            }
        }
        if(consumed!=total)throw new IOException("Audio length changed between transcription passes");
        for(var c:active)finish(c,completed,minimum,diag);
        while(next<pending.size()){
            var n=pending.get(next++).note;completed.add(n);
            if(diag!=null)diag.note("attack","not_analysed",n,-1,"");
        }
        var result=completed;
        result.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        progress.accept(100);return new OfflineTranscriber.Result(rate,total,result);
    }
    private static void finish(Candidate c,List<OfflineTranscriber.Note> result,long minimum,BasicPitchDiagnostics diag){
        var n=c.note;long start=c.onset==null?n.startSample():c.onset.sample();
        if(diag!=null)diag.note("attack",start==n.startSample()?"retained":"shifted",n,-1,"new_start_sample="+start+";delta_samples="+(start-n.startSample())+(c.onset==null?"":";score="+c.onset.score()));
        for(var e:c.repeats)if(e.sample()-start>=minimum&&n.endSample()-e.sample()>=minimum){
            result.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),start,e.sample()));start=e.sample();
        }
        result.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),start,n.endSample()));
    }
    private static double energy(double[] spectrum,int pitch,int rate){
        double hz=440*Math.pow(2,(pitch-69)/12.0),power=0;
        for(int h=1;h<=6;h++){
            int bin=(int)Math.round(h*hz*FFT/rate);if(bin<1||bin>=spectrum.length-1)break;
            double value=Math.max(spectrum[bin],Math.max(spectrum[bin-1],spectrum[bin+1]));
            power+=value*value/h;
        }
        return Math.sqrt(power);
    }
    private static void fft(double[] re,double[] im){
        int n=re.length;for(int i=1,j=0;i<n;i++){int b=n>>1;for(;(j&b)!=0;b>>=1)j^=b;j^=b;if(i<j){double v=re[i];re[i]=re[j];re[j]=v;}}
        for(int size=2;size<=n;size<<=1){double angle=-2*Math.PI/size,wr=Math.cos(angle),wi=Math.sin(angle);for(int start=0;start<n;start+=size){double r=1,q=0;for(int j=0;j<size/2;j++){int a=start+j,b=a+size/2;double tr=r*re[b]-q*im[b],ti=r*im[b]+q*re[b];re[b]=re[a]-tr;im[b]=im[a]-ti;re[a]+=tr;im[a]+=ti;double next=r*wr-q*wi;q=r*wi+q*wr;r=next;}}}
    }
}
