package com.digero.maestro.noteedit;

import java.util.Arrays;

/** Immutable read-pass tempo index. Prefix sums use exactly the same
 * arithmetic order as StudioProject.secondsAt; lookup is logarithmic. */
final class StudioTempoMap {
    private final long[] ticks;
    private final int[] mpq;
    private final double[] micros;
    StudioTempoMap(StudioProject project){
        int count=project.tempos.size();ticks=new long[count];mpq=new int[count];micros=new double[count];
        long last=0;int previous=500_000;double total=0;
        for(int i=0;i<count;i++){
            var t=project.tempos.get(i);total+=(t.tick()-last)*(double)previous/StudioProject.PPQ;
            ticks[i]=t.tick();mpq[i]=t.mpq();micros[i]=total;last=t.tick();previous=t.mpq();
        }
    }
    double microsAt(long tick){
        int i=Arrays.binarySearch(ticks,tick);if(i<0)i=-i-2;
        return i<0?tick*500_000.0/StudioProject.PPQ
            :micros[i]+(tick-ticks[i])*(double)mpq[i]/StudioProject.PPQ;
    }
    double secondsAt(long tick){return microsAt(tick)/1_000_000;}
    /** Inverse of the same tempo map; nearest representable MIDI tick. */
    long tickAtMicros(double value){
        if(value<=0)return 0;
        int i=Arrays.binarySearch(micros,value);if(i<0)i=-i-2;
        return i<0?Math.round(value*StudioProject.PPQ/500_000.0)
            :ticks[i]+Math.round((value-micros[i])*StudioProject.PPQ/mpq[i]);
    }
}
