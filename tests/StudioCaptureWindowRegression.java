package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.RawAudioTake;
import java.nio.file.Path;

/** Device-free clock and native-sample window regression. */
public final class StudioCaptureWindowRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static RawAudioTake.Result take(int rate,long frames,long origin,int block){
        return new RawAudioTake.Result(Path.of("capture-test.wav"),rate,32,frames,
            origin+Math.round(block*1e9/rate),origin+Math.round(frames*1e9/rate),block,null);
    }
    public static void main(String[] args)throws Exception{
        var project=new StudioProject();project.tempo(1920,60);var map=new StudioTempoMap(project);
        long clock=10_000_000_000L;
        var bounds=new StudioCaptureWindow.Bounds(map,960,2880,0,clock);
        var first=StudioCaptureWindow.slice(bounds,take(48000,144000,clock-200_000_000,480));
        check(first.tick()==960&&first.from()==33600&&first.to()==105600,"Preroll and stop trim across tempo change");
        check(Math.abs(first.originSeconds()+.2)<1e-9&&Math.abs(first.readClockResidualMillis())<1e-6,"Sample-clock diagnostic");
        var other=StudioCaptureWindow.slice(bounds,take(44100,132300,clock-100_000_000,441));
        check(other.tick()==960&&other.from()==26460&&other.to()==92610,"Different source rates and attachment times share punch bounds");
        var late=StudioCaptureWindow.slice(bounds,take(48000,96000,clock+750_000_000,480));
        check(late.tick()==1440&&late.from()==0&&late.to()==60000,"Late input is not padded with invented samples");
        var earlyStop=new StudioCaptureWindow.Bounds(map,960,1440,0,clock);
        var shortTake=StudioCaptureWindow.slice(earlyStop,take(48000,144000,clock-200_000_000,480));
        check(shortTake.tick()==960&&shortTake.from()==33600&&shortTake.to()==45600,"Early stop trims the retained interval");
        var after=StudioCaptureWindow.slice(bounds,take(48000,48000,clock+3_000_000_000L,480));
        check(after==null,"No take wholly outside the recording range");
        check(StudioCaptureWindow.slice(new StudioCaptureWindow.Bounds(map,960,960,0,clock),take(48000,48000,clock,480))==null,"Stop before punch produces no clip");
        var atZero=StudioCaptureWindow.slice(new StudioCaptureWindow.Bounds(map,0,960,0,clock),take(48000,48000,clock-100_000_000,480));
        check(atZero.tick()==0&&atZero.from()==4800&&atZero.to()==28800,"Unrestricted start also hides preroll before zero");
        var nonzero=new StudioCaptureWindow.Bounds(map,1920,2880,1920,clock);
        var atCursor=StudioCaptureWindow.slice(nonzero,take(48000,96000,clock-100_000_000,480));
        check(atCursor.tick()==1920&&atCursor.from()==4800&&atCursor.to()==52800,"Nonzero transport start");
        // A failed short capture still retains only the samples actually present.
        var partial=StudioCaptureWindow.slice(bounds,take(48000,48000,clock-200_000_000,480));
        check(partial.tick()==960&&partial.to()==48000&&partial.from()==33600,"Incomplete source is never extended");
        var advanced=StudioCaptureWindow.slice(bounds,take(48000,144000,clock-200_000_000,480),125);
        check(advanced.tick()==960&&advanced.from()==39600&&advanced.to()==111600,"Positive raw correction advances source by 125 ms without changing punch interval");
        var delayed=StudioCaptureWindow.slice(bounds,take(44100,132300,clock-100_000_000,441),-100);
        check(delayed.tick()==960&&delayed.from()==22050&&delayed.to()==88200,"Negative raw correction delays source by 100 ms");
        var shortAdvanced=StudioCaptureWindow.slice(bounds,take(48000,48000,clock-200_000_000,480),125);
        check(shortAdvanced.from()==39600&&shortAdvanced.to()==48000,"Correction does not fabricate missing tail samples");
        try{StudioCaptureWindow.slice(bounds,take(48000,48000,clock,480),501);throw new AssertionError("Invalid raw correction accepted");}catch(IllegalArgumentException expected){}
        var c=new StudioAudioClip(java.util.UUID.randomUUID(),"Take","capture-test.wav",48000,144000,first.from(),first.to(),first.tick(),false);
        check(c.end(project)==2880,"Visible audio ends at punch out");
        System.out.println("StudioCaptureWindowRegression passed");
    }
}
