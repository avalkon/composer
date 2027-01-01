package com.digero.maestro.noteedit;

import java.util.*;

/** Replacement is an arrangement edit, never a destructive audio operation. */
public final class StudioAudioReplacementRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static StudioAudioClip clip(String name,int rate,long frames,long start,boolean muted){
        return new StudioAudioClip(UUID.randomUUID(),name,name+".wav",rate,frames,0,frames,start,muted);
    }
    public static void main(String[] args)throws Exception{
        var p=new StudioProject();p.tempo(1920,60);
        var old=clip("Old",48000,144000,0,false);
        var take=clip("New",44100,66150,960,true);
        var alternate=clip("Alternate",48000,144000,0,true);
        var untouched=clip("Later",48000,48000,3840,false);
        var original=List.of(old,take,alternate,untouched);
        check(take.end(p)==2880&&StudioAudioReplacement.hasOverlap(p,original,take),"Replacement crosses tempo change");
        var edited=StudioAudioReplacement.apply(p,original,take);
        check(edited.size()==6&&original.getFirst().equals(old)&&take.muted(),"Plan does not mutate original references");
        var left=edited.get(0);var right=edited.get(1);
        check(left.id().equals(old.id())&&left.from()==0&&left.to()==24000&&left.end(p)==960,"Left tail preserved");
        check(!right.id().equals(old.id())&&right.from()==96000&&right.to()==144000&&right.start()==2880&&right.end(p)==3840,"Right tail preserved at original time");
        check(left.source().equals(old.source())&&right.source().equals(old.source()),"Both tails reference original source");
        var superseded=edited.get(2);
        check(superseded.muted()&&superseded.from()==left.to()&&superseded.to()==right.from()&&superseded.start()==960&&superseded.end(p)==2880,"Superseded region retained as contiguous muted alternative");
        check(edited.get(3).id().equals(take.id())&&!edited.get(3).muted(),"Accepted take audible");
        var full=clip("Full",48000,144000,0,true);
        var fullReplacement=StudioAudioReplacement.apply(p,List.of(old,full),full);
        check(fullReplacement.getFirst().equals(old.mute(true))&&!fullReplacement.getLast().muted(),"Full replacement retains old take muted without changing its identity");
        check(edited.contains(alternate)&&edited.contains(untouched),"Muted alternatives and non-overlapping material retained");
        check(StudioAudioReplacement.outside(p,old,0,3840).isEmpty(),"Full overlap removes only arrangement reference");
        check(StudioAudioReplacement.outside(p,old,3840,4800).equals(List.of(old)),"Touching edge not overlap");
        var onlyRight=StudioAudioReplacement.outside(p,old,0,960).getFirst();
        check(onlyRight.id().equals(old.id())&&onlyRight.from()==24000&&onlyRight.start()==960,"Right-only survivor preserves identity");
        var onlyLeft=StudioAudioReplacement.outside(p,old,2880,4800).getFirst();
        check(onlyLeft.id().equals(old.id())&&onlyLeft.to()==96000,"Early stop leaves left tail");
        check(!StudioAudioReplacement.hasOverlap(p,List.of(take,alternate,untouched),take),"Muted alternatives do not block a new take");
        try{StudioAudioReplacement.apply(p,List.of(old),take);throw new AssertionError("Absent replacement accepted");}catch(IllegalArgumentException expected){}
        System.out.println("StudioAudioReplacementRegression passed");
    }
}
