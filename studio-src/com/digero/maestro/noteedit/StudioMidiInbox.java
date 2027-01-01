package com.digero.maestro.noteedit;

import java.util.*;

/** Bound the MIDI-to-EDT handoff even when a hardware surface floods a busy
 * editor. One scheduled drain, FIFO batches, no driver-thread blocking on Swing.
 * Overflow is explicit: discard the incomplete batch and let the UI safely
 * stop the take/transport and reset held input state rather than lose note-offs silently. */
final class StudioMidiInbox<T> {
    static final int LIMIT=8192,BATCH=128;
    record Batch<T>(List<T> events,boolean overflow){}
    private final ArrayDeque<T> pending=new ArrayDeque<>();
    private final int limit;
    private boolean scheduled,overflow;
    private long overruns;
    StudioMidiInbox(){this(LIMIT);}
    StudioMidiInbox(int limit){if(limit<1)throw new IllegalArgumentException("MIDI queue limit");this.limit=limit;}
    synchronized boolean offer(T value){
        if(overflow)return false;
        if(pending.size()>=limit){pending.clear();overflow=true;overruns++;return false;}
        pending.addLast(Objects.requireNonNull(value));
        if(scheduled)return false;scheduled=true;return true;
    }
    synchronized Batch<T> take(){
        if(overflow){overflow=false;return new Batch<>(List.of(),true);}
        var batch=new ArrayList<T>(Math.min(BATCH,pending.size()));
        while(batch.size()<BATCH&&!pending.isEmpty())batch.add(pending.removeFirst());
        return new Batch<>(batch,false);
    }
    synchronized boolean more(){
        if(!pending.isEmpty()||overflow)return true;scheduled=false;return false;
    }
    synchronized int size(){return pending.size();}
    synchronized long overruns(){return overruns;}
}
