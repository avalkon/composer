package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.RawAudioTake;

/** Map native sample coordinates onto a fixed transport tempo map. Read
 * completion timestamps are host observations, not hardware ADC timestamps.
 * No live detector age or MIDI input latency is applied. */
final class StudioCaptureWindow {
    record Bounds(StudioTempoMap tempo,long startTick,long stopTick,long transportTick,long transportNanos){
        Bounds{
            if(startTick<0||stopTick<startTick||stopTick>StudioProject.MAX_TICK||transportTick<0)
                throw new IllegalArgumentException("Invalid capture window");
        }
    }
    record Slice(long tick,long from,long to,double originSeconds,double readClockResidualMillis){}
    private StudioCaptureWindow(){}
    static Slice slice(Bounds bounds,RawAudioTake.Result result){return slice(bounds,result,0);}
    static Slice slice(Bounds bounds,RawAudioTake.Result result,int correctionMillis){
        if(correctionMillis<StudioAudioInstruments.RAW_LATENCY_MIN||correctionMillis>StudioAudioInstruments.RAW_LATENCY_MAX)throw new IllegalArgumentException("Invalid raw latency correction");
        if(bounds.stopTick()==bounds.startTick()||result.frames()<=0||result.rate()<=0||result.firstBlockFrames()<=0)return null;
        int rate=result.rate();
        double origin=bounds.tempo().secondsAt(bounds.transportTick())
            +(result.firstReadNanos()-bounds.transportNanos())/1e9-result.firstBlockFrames()/(double)rate-correctionMillis/1000.0;
        double lo=bounds.tempo().secondsAt(bounds.startTick()),hi=bounds.tempo().secondsAt(bounds.stopTick());
        long from=Math.clamp(Math.round((lo-origin)*rate),0,result.frames());
        long to=Math.clamp((long)Math.floor((hi-origin)*rate+1e-6),0,result.frames());
        if(to<=from)return null;
        double first=Math.max(lo,origin+from/(double)rate);
        long tick=Math.clamp(bounds.tempo().tickAtMicros(first*1e6),bounds.startTick(),bounds.stopTick());
        // Respect the exclusive stop even after rounding the arrangement anchor to a MIDI tick.
        to=Math.min(to,from+Math.max(0,(long)Math.floor((hi-bounds.tempo().secondsAt(tick))*rate+1e-6)));
        if(to<=from)return null;
        double residual=(result.lastReadNanos()-result.firstReadNanos())/1e6
            -(result.frames()-result.firstBlockFrames())*1000.0/rate;
        return new Slice(tick,from,to,origin,residual);
    }
}
