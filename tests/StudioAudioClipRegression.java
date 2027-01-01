package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.OfflineTranscriber;
import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** File/tempo/persistence regression, requiring no audio output device. */
public final class StudioAudioClipRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempFile("composer-audio-range-",".wav");
        try{
            int rate=48000;byte[] pcm=new byte[rate*2*3];
            for(int i=0;i<rate*3;i++){
                double t=i/(double)rate,f=t>=.3&&t<.8?110:t>=1.3&&t<1.8?220:t>=2.2&&t<2.7?330:0;
                int v=f==0?0:(int)(10000*Math.sin(2*Math.PI*f*t));pcm[2*i]=(byte)v;pcm[2*i+1]=(byte)(v>>8);
            }
            try(var in=new AudioInputStream(new ByteArrayInputStream(pcm),new AudioFormat(rate,16,1,true,false),rate*3L)){
                AudioSystem.write(in,AudioFileFormat.Type.WAVE,path.toFile());
            }
            byte[] original=Files.readAllBytes(path);
            var project=new StudioProject();project.tempo(1920,60);var track=project.addTrack("Audio track",false);
            var clip=new StudioAudioClip(UUID.randomUUID(),"Recorded audio",path.toString(),rate,rate*3L,rate,rate*2L,960,false);
            track.audioClips.add(clip);
            check(clip.end(project)==2400&&project.songEnd()==2400,"Audio duration crosses tempo change and extends transport");
            byte[] expandedBytes=StudioIO.bytes(project);
            check(StudioInputLatencyRegression.magic(expandedBytes).equals("COMPOSER/11"),"Default fold state keeps the existing audio format");
            var copy=StudioIO.decode(expandedBytes);
            check(copy.tracks.getFirst().audioClips.equals(List.of(clip)),"Audio references persist including native sample bounds");
            check(!copy.tracks.getFirst().midiCollapsed&&!copy.tracks.getFirst().audioCollapsed,"Older audio format opens with both areas expanded");
            var midiOnly=project.addTrack("Other MIDI",false);
            track.audioCollapsed=true;midiOnly.midiCollapsed=true;
            byte[] foldedBytes=StudioIO.bytes(project);
            check(StudioInputLatencyRegression.magic(foldedBytes).equals("COMPOSER/12"),"Nondefault fold states require version 12");
            var folded=StudioIO.decode(foldedBytes);
            check(folded.tracks.getFirst().audioCollapsed&&!folded.tracks.getFirst().midiCollapsed,"Audio fold round trip independent of MIDI");
            check(folded.tracks.get(1).midiCollapsed&&!folded.tracks.get(1).audioCollapsed,"MIDI fold round trip independent of audio");
            check(folded.tracks.getFirst().audioClips.equals(List.of(clip))&&Arrays.equals(foldedBytes,StudioIO.bytes(folded)),"Fold flags preserve audio references and serialize deterministically");
            Path saved=Files.createTempFile("composer-fold-state-",".cmpsr");
            try{
                StudioIO.save(project,saved);
                var reopened=StudioIO.open(saved);
                check(reopened.tracks.getFirst().audioCollapsed&&reopened.tracks.get(1).midiCollapsed,"Fold flags survive an actual file save and reopen");
            }finally{Files.deleteIfExists(saved);}
            project.tracks.remove(midiOnly);track.audioCollapsed=false;
            check(Arrays.equals(expandedBytes,StudioIO.bytes(project)),"Expanding both areas restores prior format and content");
            var moved=clip.move(1920);check(moved.end(project)==2880&&moved.from()==clip.from(),"Movement preserves source trim");
            var atZero=clip.move(0).align(project,-.125);
            check(atZero.start()==0&&atZero.from()==clip.from()+6000&&atZero.to()==clip.to(),"Left alignment at time zero hides only preceding samples");
            check(atZero.id().equals(clip.id())&&atZero.source().equals(clip.source()),"Zero-boundary alignment retains original source");
            var restored=atZero.trim(clip.from(),atZero.to(),0);check(restored.from()==clip.from(),"Hidden beginning can be restored");
            try{clip.align(project,-1.1);throw new AssertionError("Alignment removed entire clip");}catch(IllegalArgumentException expected){}
            var halves=clip.split(project,1920);
            var first=halves.getFirst();var second=halves.getLast();
            check(first.from()==clip.from()&&first.to()==second.from()&&second.to()==clip.to(),"Split preserves every retained sample exactly once");
            check(first.to()==72000&&first.end(project)==1920&&second.start()==1920&&second.end(project)==clip.end(project),"Split at tempo boundary");
            check(!first.id().equals(second.id())&&first.source().equals(second.source()),"Split references share the source but not identity");
            check(second.move(2400).from()==second.from(),"Split half can be aligned independently");
            track.audioClips.clear();track.audioClips.addAll(halves);
            check(StudioIO.decode(StudioIO.bytes(project)).tracks.getFirst().audioClips.equals(halves),"Split audio persists");
            track.audioClips.clear();track.audioClips.add(clip);
            var level=StudioAudioClipPlayback.level(new double[]{16384,-16384},new double[]{0,0});
            check(Math.abs(level.leftPeak()+6.020599913)<1e-6&&Math.abs(level.leftRms()-level.leftPeak())<1e-9&&level.rightPeak()==-120,"Playback meter measures actual channel PCM");
            var combined=StudioAudioClipPlayback.maxLevel(level,new StudioPcm.Level(-30,-3,-40,-9));
            check(combined.leftPeak()==level.leftPeak()&&combined.rightPeak()==-3,"Combine independent meters without assuming synchronous signals");
            var trimmed=clip.trim(rate+12000,rate*2L-12000,1440);
            check(trimmed.id().equals(clip.id())&&trimmed.duration()==.5,"Non-destructive trim");
            var items=StudioAudioClipPlayback.items(project);check(items.size()==1&&items.getFirst().first()==22050&&items.getFirst().end()==66150,"Playback source interval uses seconds");
            track.audioClips.set(0,clip.mute(true));check(StudioAudioClipPlayback.items(project).isEmpty(),"Muted source excluded from playback");
            track.audioClips.set(0,clip);
            check(StudioIO.playbackSequence(project,false,false,0,0).getTickLength()>=clip.end(project),"Sequencer includes audio-only duration");
            var wave=StudioAudioFiles.waveform(clip);
            check(wave.min().length==300&&wave.min()[40]<-9000&&wave.max()[40]>9000&&wave.max()[100]==0,"Bounded waveform peaks and silence");
            try(var in=StudioAudioFiles.mono(path,rate,rate*2L,rate)){
                check(Arrays.equals(in.readAllBytes(),Arrays.copyOfRange(pcm,rate*2,rate*4)),"Read exact source sample bounds");
            }
            try(var in=StudioAudioFiles.mono(path,rate,rate*2L,rate);var resampled=AudioSystem.getAudioInputStream(new AudioFormat(44100,16,1,true,false),in)){
                check(Math.abs(resampled.readAllBytes().length-88200)<50,"Bounded sample-rate conversion");
            }
            var result=OfflineTranscriber.translate(path,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,false,0,.008),clip.from(),clip.to(),()->false,p->{});
            check(result.sampleCount()==24000&&result.notes().size()==1&&result.notes().getFirst().pitch()==57,"Translate selected range only");
            check(Math.abs(result.seconds(result.notes().getFirst().startSample())-.3)<.04,"Trimmed onset relative to new source zero");
            var notes=StudioOfflineTranslation.insert(project,track,clip.start(),new StudioOfflineTranslation.Take(path,result));
            check(notes.start==clip.start()&&Math.abs(project.secondsAt(notes.notes.getFirst().start())-.8)<.04,"Translated MIDI follows aligned audio");
            check(Arrays.equals(original,Files.readAllBytes(path)),"Source WAV never modified");
            try{StudioIO.protect(project,path);throw new AssertionError("Source overwrite allowed");}catch(IOException expected){}
            try{clip.trim(rate,rate,0);throw new AssertionError("Empty trim accepted");}catch(IllegalArgumentException expected){}
        }finally{Files.deleteIfExists(path);}
        System.out.println("StudioAudioClipRegression passed");
    }
}
