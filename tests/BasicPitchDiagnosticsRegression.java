package com.digero.maestro.guitar;

import java.util.*;

public final class BasicPitchDiagnosticsRegression {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var small=new BasicPitchDiagnostics(1);
        small.clip("test","reason",100,"a=1");small.clip("test","reason",100,"a=2");
        check(small.rows().size()==1&&small.dropped()==1&&small.counts().get(new BasicPitchDiagnostics.Key("test","reason"))==2,"bounded details/counts");
        int rate=22050;float[] audio=new float[rate*2];
        var settings=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
        var strong=new BasicPitchDecoder.Event(10,90,45,.8);
        var weak=new BasicPitchDecoder.Event(10,90,57,.43);
        var low=new BasicPitchDecoder.Event(10,90,48,.2);
        for(int i=(int)BasicPitchDecoder.sample(10);i<BasicPitchDecoder.sample(90);i++)audio[i]=(float)(.12*Math.sin(2*Math.PI*110*i/rate));
        var diag=new BasicPitchDiagnostics();
        var events=List.of(strong,weak,low);
        var before=BasicPitchAdmission.select(events,audio,settings,.5,true,.001,()->false,p->{});
        var after=BasicPitchAdmission.select(events,audio,settings,.5,true,.001,()->false,p->{},diag);
        check(before.equals(after),"admission changed by diagnostics");
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("admission","rescue_blocked_by_parent")),"parent rejection missing");
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("admission","below_rescue_band")),"activation rejection missing");
        var n=new OfflineTranscriber.Note(45,90,BasicPitchDecoder.sample(10),BasicPitchDecoder.sample(90));
        var other=new OfflineTranscriber.Note(52,90,BasicPitchDecoder.sample(30),BasicPitchDecoder.sample(60));
        var overlap=new OfflineTranscriber.Result(rate,audio.length,List.of(n,other));
        byte[][] ridge=new byte[100][264];
        for(int i=0;i<100;i++)ridge[i][72+(i<35?0:i<40?1:i<45?2:3)]=(byte)230;
        var contour=BasicPitchContourRefiner.refine(overlap,ridge,settings,()->false,p->{},diag);
        check(contour.equals(BasicPitchContourRefiner.refine(overlap,ridge,settings,()->false,p->{})),"overlap output changed");
        check(diag.counts().get(new BasicPitchDiagnostics.Key("contour","overlap"))==2,"overlap reason missing");
        var isolated=new OfflineTranscriber.Result(rate,audio.length,List.of(n));
        check(BasicPitchContourRefiner.refine(isolated,ridge,settings,()->false,p->{},diag).equals(BasicPitchContourRefiner.refine(isolated,ridge,settings,()->false,p->{})),"contour output changed");
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("contour","split")),"split reason missing");
        Arrays.fill(ridge[40],(byte)0);
        BasicPitchContourRefiner.refine(isolated,ridge,settings,()->false,p->{},diag);
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("contour","weak_peak")),"weak peak reason missing");
        check(BasicPitchBoundaryRefiner.refine(isolated,audio,settings,()->false,p->{},diag).equals(BasicPitchBoundaryRefiner.refine(isolated,audio,settings,()->false,p->{})),"boundary output changed");
        check(diag.counts().containsKey(new BasicPitchDiagnostics.Key("repeat","retained")),"repeat outcome missing");
        var full=new BasicPitchDiagnostics();
        for(var mode:BasicPitchTranscriber.Mode.values()){
            var normal=BasicPitchTranscriber.postprocess(events,audio,settings,.5,mode,ridge,()->false,p->{});
            var traced=BasicPitchTranscriber.postprocess(events,audio,settings,.5,mode,ridge,()->false,p->{},full);
            check(normal.equals(traced),"diagnostics changed "+mode);
        }
        check(full.counts().keySet().stream().anyMatch(k->k.stage().equals("attack")),"attack diagnostics missing");
        check(full.counts().keySet().stream().anyMatch(k->k.stage().equals("calibration")),"calibration diagnostics missing");
        System.out.println("BasicPitchDiagnosticsRegression passed");
    }
}
