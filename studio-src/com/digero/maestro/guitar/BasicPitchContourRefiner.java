package com.digero.maestro.guitar;

import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** BP9: conservative discrete approximation of a sustained pitch transition.
 * Contour bins are relative to the initial ridge, not absolute tuning. */
final class BasicPitchContourRefiner {
    static final int BINS=264;
    private static final int LEAD=2, PLATEAU=10, RADIUS=9, MIN_PEAK=115, MARGIN=26;
    private BasicPitchContourRefiner(){}
    static byte[] pack(float[] row)throws IOException{
        if(row.length!=BINS)throw new IOException("Unexpected contour width");
        byte[] result=new byte[BINS];
        for(int i=0;i<BINS;i++){
            float v=row[i];if(!Float.isFinite(v)||v<0||v>1.001f)throw new IOException("Invalid contour posterior");
            result[i]=(byte)Math.round(Math.min(1,v)*255);
        }
        return result;
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,byte[][] contour,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress){
        return refine(input,contour,settings,cancelled,progress,null);
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,byte[][] contour,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag){
        return refine(input,contour,settings,cancelled,progress,diag,false);
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,byte[][] contour,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,boolean local){
        return refine(input,contour,settings,cancelled,progress,diag,local,false);
    }
    static OfflineTranscriber.Result refine(OfflineTranscriber.Result input,byte[][] contour,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,IntConsumer progress,BasicPitchDiagnostics diag,boolean local,boolean smooth){
        BasicPitchDecoder.check(cancelled);
        if(input.sampleRate()!=BasicPitchDecoder.RATE)throw new IllegalArgumentException("Unexpected contour sample rate");
        if(contour==null||contour.length==0){if(diag!=null)diag.clip("contour","no_contours",input.sampleCount(),"");progress.accept(100);return input;}
        var notes=new ArrayList<>(input.notes());
        notes.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        int[] conflicts=local?localConflicts(notes,cancelled):null;
        var out=new ArrayList<OfflineTranscriber.Note>();long previousEnd=0;int previousPitch=-1;
        for(int i=0;i<notes.size();i++){
            BasicPitchDecoder.check(cancelled);var n=notes.get(i);
            boolean overlap=previousEnd>n.startSample()||i+1<notes.size()&&notes.get(i+1).startSample()<n.endSample();
            if(!local&&overlap&&diag!=null){
                boolean previous=previousEnd>n.startSample();
                var related=previous?null:notes.get(i+1);
                diag.note("contour","overlap",n,previous?previousPitch:related.pitch(),
                    previous?"overlap_with=previous;previous_end_sample="+previousEnd:"overlap_with=next;next_start_sample="+related.startSample());
            }
            if(n.endSample()>previousEnd)previousPitch=n.pitch();
            previousEnd=Math.max(previousEnd,n.endSample());
            boolean blocked=local?conflicts[i]>=0:overlap;
            if(local&&diag!=null&&overlap)diag.note("contour_overlap",blocked?"local_interference":"distant_overlap_allowed",n,blocked?conflicts[i]:-1,"");
            if(local&&blocked&&diag!=null)diag.note("contour","local_interference",n,conflicts[i],"");
            var transition=blocked?null:transition(n,contour,settings,cancelled,diag,smooth);
            if(transition==null)out.add(n);
            else{
                if(diag!=null)diag.note("contour","split",n,transition.pitch(),"split_sample="+transition.sample());
                out.add(new OfflineTranscriber.Note(n.pitch(),n.velocity(),n.startSample(),transition.sample()));
                out.add(new OfflineTranscriber.Note(transition.pitch(),n.velocity(),transition.sample(),n.endSample()));
            }
            if((i&15)==0)progress.accept((int)(100L*i/Math.max(1,notes.size())));
        }
        if(local)out.sort(Comparator.comparingLong(OfflineTranscriber.Note::startSample).thenComparingInt(OfflineTranscriber.Note::pitch));
        BasicPitchDecoder.check(cancelled);progress.accept(100);
        return new OfflineTranscriber.Result(input.sampleRate(),input.sampleCount(),out);
    }
    /** ACC3: inspect every overlapping input note in both directions.
     * The candidate search spans +/-3 semitones; reserve a further semitone
     * for tuning/peak uncertainty. Check lower partials through harmonic 5.
     * A higher note cannot explain a lower fundamental by ordinary harmonics. */
    static int[] localConflicts(List<OfflineTranscriber.Note> notes,BooleanSupplier cancelled){
        int[] result=new int[notes.size()];Arrays.fill(result,-1);
        var active=new ArrayList<Integer>();
        for(int i=0;i<notes.size();i++){
            BasicPitchDecoder.check(cancelled);
            var n=notes.get(i);
            active.removeIf(j->notes.get(j).endSample()<=n.startSample());
            for(int j:active){
                BasicPitchDecoder.check(cancelled);
                var other=notes.get(j);
                if(interferes(n.pitch(),other.pitch()))result[i]=other.pitch();
                if(interferes(other.pitch(),n.pitch()))result[j]=n.pitch();
            }
            active.add(i);
        }
        return result;
    }
    static boolean interferes(int candidate,int other){
        if(Math.abs(candidate-other)<=4)return true;
        if(other>=candidate)return false;
        for(int h=2;h<=5;h++)if(Math.abs(candidate-other-12*Math.log(h)/Math.log(2))<=4)return true;
        return false;
    }
    private record Transition(long sample,int pitch){}
    private static int frameAt(long sample,int count){
        int lo=0,hi=count;
        while(lo<hi){int m=(lo+hi)>>>1;if(BasicPitchDecoder.sample(m)<sample)lo=m+1;else hi=m;}
        return lo;
    }
    private static int peak(byte[] row,int nominal){return peak(row,nominal,MIN_PEAK);}
    private static int peak(byte[] row,int nominal,int minimum){
        // Negative codes distinguish existing failure conditions; all remain rejection.
        if(row==null||row.length!=BINS)return -1;
        int lo=nominal-RADIUS,hi=nominal+RADIUS,best=lo;
        for(int b=lo+1;b<=hi;b++)if(Byte.toUnsignedInt(row[b])>Byte.toUnsignedInt(row[best]))best=b;
        int value=Byte.toUnsignedInt(row[best]);if(value<minimum)return -2;if(best==lo||best==hi)return -3;
        // A distant competing peak within the local search band is ambiguity.
        for(int b=lo;b<=hi;b++)if(Math.abs(b-best)>2&&Byte.toUnsignedInt(row[b])>value-MARGIN)return -4;
        return best;
    }
    private static Transition transition(OfflineTranscriber.Note n,byte[][] contour,
            OfflineTranscriber.Settings settings,BooleanSupplier cancelled,BasicPitchDiagnostics diag,boolean smooth){
        int nominal=3*(n.pitch()-BasicPitchDecoder.FIRST);
        if(nominal<RADIUS||nominal+RADIUS>=BINS){if(diag!=null)diag.note("contour","range_edge",n,-1,"nominal_bin="+nominal);return null;}
        int start=frameAt(n.startSample(),contour.length)+LEAD,end=frameAt(n.endSample(),contour.length)-LEAD;
        if(end-start<2*PLATEAU+2){if(diag!=null)diag.note("contour","too_short",n,-1,"frames="+(end-start));return null;}
        int[] ridge=new int[end-start];
        boolean[] weak=smooth?new boolean[ridge.length]:null;
        for(int i=0;i<ridge.length;i++){
            if((i&127)==0)BasicPitchDecoder.check(cancelled);
            ridge[i]=peak(contour[start+i],nominal);
            if(smooth&&ridge[i]==-2){
                int candidate=peak(contour[start+i],nominal,90);
                ridge[i]=candidate;
                if(candidate>=0)weak[i]=true;
            }
            if(ridge[i]<0){
                if(diag!=null){
                    String reason=switch(ridge[i]){case -2->"weak_peak";case -3->"search_edge";case -4->"competing_peak";default->"invalid_row";};
                    byte[] row=contour[start+i];int best=-1,second=-1,bestBin=-1;
                    if(row!=null&&row.length==BINS){
                        for(int j=nominal-RADIUS;j<=nominal+RADIUS;j++){
                            int value=Byte.toUnsignedInt(row[j]);if(value>best){best=value;bestBin=j;}
                        }
                        for(int j=nominal-RADIUS;j<=nominal+RADIUS;j++)if(Math.abs(j-bestBin)>2)second=Math.max(second,Byte.toUnsignedInt(row[j]));
                    }
                    diag.note("contour",reason,n,-1,"failed_frame="+(start+i)+";frames="+ridge.length+";nominal_bin="+nominal+
                        ";best_bin="+bestBin+";peak_255="+best+";competing_peak_255="+second);
                }
                return null;
            }
        }
        int[] observed=smooth?ridge.clone():ridge;
        if(smooth){
            int bridged=0;
            // Never bridge an endpoint, competing peak, or a run longer than two.
            for(int i=0;i<ridge.length;i++){
                if((i&127)==0)BasicPitchDecoder.check(cancelled);
                if(!weak[i])continue;
                int a=i;while(i+1<ridge.length&&weak[i+1])i++;
                int length=i-a+1;
                boolean valid=a>=PLATEAU&&i<ridge.length-PLATEAU&&length<=2
                    &&Math.abs(ridge[a-1]-ridge[i+1])<=2;
                if(valid)for(int j=a;j<=i;j++){
                    double expected=ridge[a-1]+(ridge[i+1]-ridge[a-1])*(j-a+1.0)/(length+1);
                    if(Math.abs(ridge[j]-expected)>1){valid=false;break;}
                }
                if(!valid){if(diag!=null)diag.note("contour","unbridgeable_confidence_gap",n,-1,"first_frame="+(start+a)+";gap_frames="+length);return null;}
                bridged+=length;
                // Keep measured weak bins, rather than inventing intermediate pitches.
            }
            if(bridged*10>ridge.length){if(diag!=null)diag.note("contour","too_many_weak_frames",n,-1,"weak_frames="+bridged);return null;}
            int changed=0;
            // Median-of-three suppresses isolated one-bin jitter only; no
            // smoothing across larger jumps, endpoints or low-confidence bins.
            for(int i=1;i+1<ridge.length;i++){
                if(weak[i]||weak[i-1]||weak[i+1])continue;
                int x=observed[i-1],y=observed[i],z=observed[i+1];
                if(Math.abs(x-y)<=1&&Math.abs(y-z)<=1&&x==z&&x!=y){ridge[i]=x;changed++;}
            }
            if(diag!=null)diag.note("contour_smoothing","processed",n,-1,"weak_frames="+bridged+";jitter_frames="+changed+";frames="+ridge.length);
        }
        int first=ridge[0],last=ridge[ridge.length-1];
        if(Math.abs(first-nominal)>1){if(diag!=null)diag.note("contour","initial_offset",n,-1,"first_bin="+first+";nominal_bin="+nominal);return null;}
        for(int i=0;i<PLATEAU;i++)if(ridge[i]!=first||ridge[ridge.length-1-i]!=last){
            if(diag!=null)diag.note("contour","unstable_endpoint",n,-1,"first_bin="+first+";last_bin="+last+";plateau_index="+i);return null;
        }
        int delta=last-first;
        if(Math.abs(delta)!=3&&Math.abs(delta)!=6){if(diag!=null)diag.note("contour","unsupported_displacement",n,-1,"delta_bins="+delta);return null;}
        int target=n.pitch()+delta/3;
        if(target<BasicPitchDecoder.FIRST||target>=BasicPitchDecoder.FIRST+BasicPitchDecoder.PITCHES||
                settings.profile()!=OfflineTranscriber.Profile.GENERAL&&(target<settings.profile().low||target>settings.profile().high)){
            if(diag!=null)diag.note("contour","target_outside_profile",n,target,"delta_bins="+delta);return null;
        }
        int direction=Integer.signum(delta),high=0;boolean intermediate=false;
        for(int i=1;i<ridge.length;i++){
            if((i&127)==0)BasicPitchDecoder.check(cancelled);
            int move=(ridge[i]-first)*direction;
            if(move<0||move>Math.abs(delta)||move<high||Math.abs(ridge[i]-ridge[i-1])>2){
                if(diag!=null)diag.note("contour","nonmonotonic_or_jump",n,target,"failed_frame="+(start+i)+";move="+move+";previous_max="+high+";step="+(ridge[i]-ridge[i-1]));return null;
            }
            if(move>0&&move<Math.abs(delta)&&(!smooth||!weak[i]&&observed[i]==ridge[i]))intermediate=true;
            high=Math.max(high,move);
        }
        if(!intermediate){if(diag!=null)diag.note("contour","no_intermediate",n,target,"delta_bins="+delta);return null;}
        int crossing=PLATEAU;while(crossing<ridge.length&&ridge[crossing]!=last)crossing++;
        long split=BasicPitchDecoder.sample(start+crossing),minimum=Math.round(BasicPitchDecoder.RATE*.10);
        if(split-n.startSample()<minimum||n.endSample()-split<minimum){if(diag!=null)diag.note("contour","short_segment",n,target,"split_sample="+split);return null;}
        return new Transition(split,target);
    }
}
