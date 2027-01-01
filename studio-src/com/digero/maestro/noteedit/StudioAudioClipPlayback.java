package com.digero.maestro.noteedit;

import javax.sound.sampled.*;
import java.io.*;
import java.util.*;
import java.util.function.*;

/** Experimental audio arrangement playback using a separate bounded PCM
 * output. The sequencer is the clock master; large seek/loop discontinuities
 * flush and reopen the appropriate source ranges. No full-file buffering. */
final class StudioAudioClipPlayback implements AutoCloseable {
    private static final int RATE=44100,BLOCK=512;
    private static final AudioFormat MONO=new AudioFormat(RATE,16,1,true,false),STEREO=new AudioFormat(RATE,16,2,true,false);
    record Item(UUID track,StudioAudioClip clip,long first,long end){}
    record Gain(double left,double right){}
    private volatile Map<UUID,Gain> gains=Map.of();
    private volatile Job current;
    StudioPcm.Level trackLevel(UUID track){
        var job=current;
        return job==null||!job.alive||System.nanoTime()-job.levelNanos>300_000_000L?null:job.levels.get(track);
    }
    /** Compare independent outputs without claiming their peaks are time-aligned. */
    static StudioPcm.Level maxLevel(StudioPcm.Level a,StudioPcm.Level b){
        if(a==null)return b;if(b==null)return a;
        return new StudioPcm.Level(Math.max(a.leftPeak(),b.leftPeak()),Math.max(a.rightPeak(),b.rightPeak()),Math.max(a.leftRms(),b.leftRms()),Math.max(a.rightRms(),b.rightRms()));
    }
    private static double db(double v){return Math.max(-120,20*Math.log10(Math.max(v,1e-6)));}
    static StudioPcm.Level level(double[] left,double[] right){
        double lp=0,rp=0,ls=0,rs=0;
        for(int i=0;i<left.length;i++){
            double l=Math.clamp(left[i]/32768.0,-1,1),r=Math.clamp(right[i]/32768.0,-1,1);
            lp=Math.max(lp,Math.abs(l));rp=Math.max(rp,Math.abs(r));ls+=l*l;rs+=r*r;
        }
        return new StudioPcm.Level(db(lp),db(rp),db(Math.sqrt(ls/left.length)),db(Math.sqrt(rs/right.length)));
    }
    private static final class TrackBuffer{
        final double[] left=new double[BLOCK],right=new double[BLOCK];
        void clear(){Arrays.fill(left,0);Arrays.fill(right,0);}
    }
    static List<Item> items(StudioProject p){
        var result=new ArrayList<Item>();
        for(var t:p.tracks)for(var c:t.audioClips)if(!c.muted()){
            long first=Math.round(p.secondsAt(c.start())*RATE);
            result.add(new Item(t.id,c,first,first+Math.max(1,Math.round(c.duration()*RATE))));
        }
        return List.copyOf(result);
    }
    void mix(StudioProject p,long at){
        var next=new HashMap<UUID,Gain>();
        for(var t:p.tracks)if(p.audible(t)&&!t.audioClips.isEmpty()){
            double volume=StudioIO.effectiveLevel(p,t,at)/100.0,pan=t.controlAt(10,at)/127.0;
            next.put(t.id,new Gain(volume*Math.min(1,2*(1-pan)),volume*Math.min(1,2*pan)));
        }
        gains=Map.copyOf(next);
    }
    void start(StudioProject p,LongSupplier clock,BooleanSupplier playing,Consumer<String> failure){
        close();var list=items(p);if(list.isEmpty()||java.awt.GraphicsEnvironment.isHeadless())return;
        mix(p,clock.getAsLong());
        var tempo=new StudioTempoMap(p);
        Job job=new Job(list,()->Math.round(tempo.secondsAt(clock.getAsLong())*RATE),playing,failure);current=job;
        job.thread.start();
    }
    @Override public void close(){
        Job old=current;current=null;if(old!=null){old.alive=false;old.thread.interrupt();var line=old.line;if(line!=null)line.close();}
    }
    private static final class Reader implements AutoCloseable{
        AudioInputStream in;long next;
        Reader(Item item,long position)throws Exception{
            var c=item.clip();long source=c.from()+Math.round((position-item.first())*(double)c.rate()/RATE);
            source=Math.clamp(source,c.from(),c.to()-1);
            var nativeStream=StudioAudioFiles.mono(c.path(),source,c.to(),c.rate());
            try{in=AudioSystem.getAudioInputStream(MONO,nativeStream);}catch(RuntimeException ex){nativeStream.close();throw ex;}
            next=position;
        }
        int read(byte[] b,int length)throws IOException{
            int at=0;while(at<length){int n=in.read(b,at,length-at);if(n<0)break;if(n==0)throw new IOException("Audio read made no progress");at+=n;}next+=length/2;return at;
        }
        public void close(){try{in.close();}catch(IOException ignored){}}
    }
    private final class Job implements Runnable{
        final List<Item> items;final LongSupplier clock;final BooleanSupplier playing;final Consumer<String> failure;
        final Thread thread;volatile boolean alive=true;volatile SourceDataLine line;
        final Map<UUID,Reader> readers=new HashMap<>();final Set<UUID> failed=new HashSet<>();
        final Map<UUID,TrackBuffer> buffers=new HashMap<>();
        volatile Map<UUID,StudioPcm.Level> levels=Map.of();volatile long levelNanos;
        Job(List<Item> items,LongSupplier clock,BooleanSupplier playing,Consumer<String> failure){
            this.items=items;this.clock=clock;this.playing=playing;this.failure=failure;
            for(var item:items)buffers.computeIfAbsent(item.track(),id->new TrackBuffer());
            thread=Thread.ofPlatform().daemon().name("Composer audio clip playback").unstarted(this);
        }
        void clear(){for(var reader:readers.values())reader.close();readers.clear();}
        @Override public void run(){
            byte[] pcm=new byte[BLOCK*2],output=new byte[BLOCK*4];double[] left=new double[BLOCK],right=new double[BLOCK];
            try{
                var opened=AudioSystem.getSourceDataLine(STEREO);line=opened;opened.open(STEREO,BLOCK*4*4);
                if(!alive||!playing.getAsBoolean())return;opened.start();long position=clock.getAsLong();
                while(alive&&playing.getAsBoolean()){
                    long queued=(opened.getBufferSize()-opened.available())/4;
                    long expected=clock.getAsLong()+queued;
                    if(Math.abs(expected-position)>RATE/10){opened.flush();clear();position=clock.getAsLong();}
                    Arrays.fill(left,0);Arrays.fill(right,0);for(var b:buffers.values())b.clear();
                    for(var item:items){
                        long from=Math.max(position,item.first()),to=Math.min(position+BLOCK,item.end());UUID id=item.clip().id();
                        Gain gain=gains.get(item.track());
                        if(to<=from||gain==null||failed.contains(id)){var old=readers.remove(id);if(old!=null)old.close();continue;}
                        try{
                            var r=readers.get(id);
                            if(r==null||r.next!=from){if(r!=null)r.close();r=new Reader(item,from);readers.put(id,r);}
                            int length=r.read(pcm,Math.toIntExact((to-from)*2)),offset=(int)(from-position);
                            var track=buffers.get(item.track());
                            for(int i=0;i<length/2;i++){int v=(short)((pcm[2*i]&255)|(pcm[2*i+1]<<8));double l=v*gain.left(),rr=v*gain.right();left[offset+i]+=l;right[offset+i]+=rr;track.left[offset+i]+=l;track.right[offset+i]+=rr;}
                        }catch(Exception ex){failed.add(id);var old=readers.remove(id);if(old!=null)old.close();if(alive)failure.accept("Audio clip unavailable: "+item.clip().name()+" — "+ex.getMessage());}
                    }
                    for(int i=0;i<BLOCK;i++){int l=(int)Math.clamp(Math.round(left[i]),-32768,32767),r=(int)Math.clamp(Math.round(right[i]),-32768,32767);output[4*i]=(byte)l;output[4*i+1]=(byte)(l>>8);output[4*i+2]=(byte)r;output[4*i+3]=(byte)(r>>8);}
                    var nextLevels=new HashMap<UUID,StudioPcm.Level>();long now=System.nanoTime();double decay=Math.max(0,(now-levelNanos)/1e9)*52;
                    for(var e:buffers.entrySet()){
                        var b=e.getValue();var prior=levels.get(e.getKey());var value=level(b.left,b.right);
                        if(prior!=null)value=maxLevel(value,new StudioPcm.Level(Math.max(-120,prior.leftPeak()-decay),Math.max(-120,prior.rightPeak()-decay),Math.max(-120,prior.leftRms()-decay),Math.max(-120,prior.rightRms()-decay)));
                        nextLevels.put(e.getKey(),value);
                    }
                    levels=Map.copyOf(nextLevels);levelNanos=now;
                    if(!alive)break;int n=opened.write(output,0,output.length);if(n<=0)break;position+=n/4;
                }
            }catch(Exception ex){if(alive)failure.accept("Audio clip playback unavailable: "+ex.getMessage());}
            finally{alive=false;clear();var opened=line;if(opened!=null)opened.close();}
        }
    }
}
