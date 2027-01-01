package com.digero.maestro.guitar;

import java.util.*;
import java.util.concurrent.CancellationException;

public final class BasicPitchContourRegression {
    private static final int RATE=22050,BASE=3*(45-21);
    private static final OfflineTranscriber.Settings BASS=new OfflineTranscriber.Settings(OfflineTranscriber.Profile.BASS,true,0,.008);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static OfflineTranscriber.Note note(int pitch,int start,int end){return new OfflineTranscriber.Note(pitch,90,BasicPitchDecoder.sample(start),BasicPitchDecoder.sample(end));}
    private static byte[][] ridge(int direction,int bias){
        byte[][] data=new byte[100][264];
        for(int t=0;t<data.length;t++){
            int move=t<35?0:t<40?1:t<45?2:3;
            data[t][BASE+bias+direction*move]=(byte)230;
        }
        return data;
    }
    private static OfflineTranscriber.Result run(byte[][] data,OfflineTranscriber.Note... notes){
        var input=new OfflineTranscriber.Result(RATE,RATE*2,List.of(notes));var progress=new ArrayList<Integer>();
        var out=BasicPitchContourRefiner.refine(input,data,BASS,()->false,progress::add);
        check(progress.getLast()==100,"progress incomplete");for(int i=1;i<progress.size();i++)check(progress.get(i)>=progress.get(i-1),"progress backwards");
        check(out.equals(BasicPitchContourRefiner.refine(input,data,BASS,()->false,p->{})),"nondeterministic");return out;
    }
    public static void main(String[] args)throws Exception{
        var n=note(45,10,90);
        for(int direction:new int[]{-1,1})for(int bias:new int[]{0,1}){
            var data=ridge(direction,bias);var before=Arrays.stream(data).map(byte[]::clone).toArray(byte[][]::new);
            var out=run(data,n).notes();check(out.size()==2,"slide not separated: "+out);
            check(out.getFirst().pitch()==45&&out.getLast().pitch()==45+direction,"wrong slide target");
            check(out.getFirst().startSample()==n.startSample()&&out.getLast().endSample()==n.endSample()&&out.getFirst().endSample()==BasicPitchDecoder.sample(45)&&out.getLast().startSample()==out.getFirst().endSample(),"incorrect boundaries");
            check(out.stream().allMatch(k->k.velocity()==90),"velocity changed");check(Arrays.deepEquals(data,before),"posterior changed");
        }
        check(run(ridge(0,1),n).notes().equals(List.of(n)),"static detune split");
        var vibrato=ridge(0,0);for(int i=0;i<vibrato.length;i++){Arrays.fill(vibrato[i],(byte)0);vibrato[i][BASE+(i%6<3?1:0)]=(byte)230;}
        check(run(vibrato,n).notes().equals(List.of(n)),"vibrato split");
        var jump=ridge(1,0);for(int i=35;i<45;i++){Arrays.fill(jump[i],(byte)0);jump[i][BASE+3]=(byte)230;}
        check(run(jump,n).notes().equals(List.of(n)),"abrupt jump treated as slide");
        var gap=ridge(1,0);Arrays.fill(gap[41],(byte)0);check(run(gap,n).notes().equals(List.of(n)),"weak ridge split");
        var chord=ridge(1,0);chord[40][BASE-4]=(byte)220;check(run(chord,n).notes().equals(List.of(n)),"competing ridge split");
        var overlap=note(52,30,60);check(run(ridge(1,0),n,overlap).notes().equals(List.of(n,overlap)),"overlap changed");
        check(run(null,n).notes().equals(List.of(n)),"missing contour changed note");
        check(run(ridge(1,0),note(45,30,50)).notes().size()==1,"short note split");
        float[] row=new float[264];row[BASE]=.9f;check(Byte.toUnsignedInt(BasicPitchContourRefiner.pack(row)[BASE])==230,"packing wrong");
        row[0]=Float.NaN;try{BasicPitchContourRefiner.pack(row);throw new AssertionError("invalid posterior accepted");}catch(java.io.IOException expected){}
        try{BasicPitchContourRefiner.refine(new OfflineTranscriber.Result(RATE,RATE*2,List.of(n)),ridge(1,0),BASS,()->true,p->{});throw new AssertionError("cancellation ignored");}catch(CancellationException expected){}
        System.out.println("BasicPitchContourRegression passed");
    }
}
