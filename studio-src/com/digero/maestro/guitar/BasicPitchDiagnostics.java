package com.digero.maestro.guitar;

import java.util.*;

/** ACC1: one translation's optional, bounded diagnostics. No audio, model
 * tensors, global state or decisions are retained. Counts include dropped rows. */
final class BasicPitchDiagnostics {
    static final int LIMIT=50_000;
    record Row(String stage,String reason,int pitch,long start,long end,
               double activation,int relatedPitch,String evidence){}
    record Key(String stage,String reason){}
    private final int limit;
    private final List<Row> rows=new ArrayList<>();
    private final Map<Key,Long> counts=new LinkedHashMap<>();
    private long dropped;
    BasicPitchDiagnostics(){this(LIMIT);}
    BasicPitchDiagnostics(int limit){if(limit<0||limit>LIMIT)throw new IllegalArgumentException("Diagnostic limit");this.limit=limit;}
    List<Row> rows(){return List.copyOf(rows);}
    Map<Key,Long> counts(){return Collections.unmodifiableMap(counts);}
    long dropped(){return dropped;}
    void add(String stage,String reason,int pitch,long start,long end,double activation,int relatedPitch,String evidence){
        counts.merge(new Key(stage,reason),1L,Long::sum);
        if(rows.size()<limit)rows.add(new Row(stage,reason,pitch,start,end,activation,relatedPitch,evidence));
        else dropped++;
    }
    void event(String stage,String reason,BasicPitchDecoder.Event e,int relatedPitch,String evidence){
        add(stage,reason,e.pitch(),BasicPitchDecoder.sample(e.start()),BasicPitchDecoder.sample(e.end()),e.amplitude(),relatedPitch,evidence);
    }
    void note(String stage,String reason,OfflineTranscriber.Note n,int relatedPitch,String evidence){
        add(stage,reason,n.pitch(),n.startSample(),n.endSample(),Double.NaN,relatedPitch,evidence);
    }
    void clip(String stage,String reason,long samples,String evidence){
        add(stage,reason,-1,0,samples,Double.NaN,-1,evidence);
    }
}
