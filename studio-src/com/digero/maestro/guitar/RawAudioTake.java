package com.digero.maestro.guitar;

import javax.sound.sampled.AudioFormat;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;

/** Single-channel, native-rate WAV capture. The producer never performs disk I/O.
 * PCM integer samples are losslessly widened to signed 32-bit; float samples
 * retain their source width. A bounded queue fails closed rather than dropping
 * blocks and silently changing the timeline. */
public final class RawAudioTake {
    private static final long MAX_DATA=0xffff_ffffL-64;
    private static final int QUEUE_BLOCKS=128;
    public record Result(Path path,int rate,int bits,long frames,long firstReadNanos,long lastReadNanos,int firstBlockFrames,String failure){
        public boolean complete(){return failure==null;}
    }
    private record Block(byte[] pcm,long readNanos){}
    private final Path path;
    private final int rate,bits,stride,inputBytes,offset,outputBytes,sourceBits;
    private final boolean floating,signed,big;
    private final ArrayBlockingQueue<Block> queue=new ArrayBlockingQueue<>(QUEUE_BLOCKS);
    private final CompletableFuture<Result> done=new CompletableFuture<>();
    private boolean accepting=true;
    private volatile String failure;
    public record Level(double peak,double rms,long nanos){}
    private volatile Level level;
    public Level level(){return level;}
    private final RandomAccessFile file;
    private final long dataOffset;
    RawAudioTake(Path path,AudioFormat format,int channel)throws IOException{
        if(!GuitarPcm.supported(format,channel))throw new IllegalArgumentException("Unsupported raw audio format");
        this.path=path.toAbsolutePath().normalize();rate=(int)format.getSampleRate();stride=format.getFrameSize();inputBytes=stride/format.getChannels();offset=channel*inputBytes;sourceBits=format.getSampleSizeInBits();
        floating=format.getEncoding().equals(AudioFormat.Encoding.PCM_FLOAT);
        signed=format.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED);big=format.isBigEndian();
        bits=floating?sourceBits:32;outputBytes=bits/8;
        Files.createFile(this.path); // never overwrite a take
        RandomAccessFile opened=null;long start;
        try{
            opened=new RandomAccessFile(this.path.toFile(),"rw");
            // Held until the writer closes; recovery must not copy a live take.
            if(opened.getChannel().tryLock()==null)throw new IOException("Recording file is in use");
            opened.writeBytes("RIFF");le(opened,0,4);opened.writeBytes("WAVEfmt ");le(opened,floating?18:16,4);
            le(opened,floating?3:1,2);le(opened,1,2);le(opened,rate,4);le(opened,(long)rate*outputBytes,4);
            le(opened,outputBytes,2);le(opened,bits,2);
            if(floating){le(opened,0,2);opened.writeBytes("fact");le(opened,4,4);le(opened,0,4);}
            opened.writeBytes("data");le(opened,0,4);start=opened.getFilePointer();
        }catch(IOException ex){
            if(opened!=null)try{opened.close();}catch(IOException close){ex.addSuppressed(close);}
            try{Files.deleteIfExists(this.path);}catch(IOException cleanup){ex.addSuppressed(cleanup);}throw ex;
        }
        file=opened;dataOffset=start;
        Thread.ofPlatform().name("Composer raw audio writer").start(this::write);
    }
    private static void le(RandomAccessFile f,long value,int width)throws IOException{
        for(int j=0;j<width;j++)f.write((int)(value>>>(8*j))&255);
    }
    /** A whole source block with its host read-completion timestamp, not a
     * hardware sample timestamp. Never retain the reusable capture buffer. */
    synchronized void offer(byte[] bytes,int length,long readNanos){
        if(!accepting)return;
        if(length<0||length>bytes.length||length%stride!=0){stop("Incomplete PCM frame");return;}
        if(length==0)return;
        byte[] pcm=new byte[length/stride*outputBytes];
        int dest=0;double peak=0,sum=0;
        for(int i=offset;i<length;i+=stride){
            long raw=0;
            for(int j=0;j<inputBytes;j++)raw=(raw<<8)|(bytes[i+(big?j:inputBytes-1-j)]&255L);
            if(!floating){
                long half=1L<<(sourceBits-1),mask=(half<<1)-1;raw&=mask;
                if(signed){if((raw&half)!=0)raw-=half<<1;}else raw-=half;
                raw<<=32-sourceBits;
            }
            double value=floating?(sourceBits==32?Float.intBitsToFloat((int)raw):Double.longBitsToDouble(raw)):(int)raw/2147483648.0;
            if(Double.isFinite(value)){peak=Math.max(peak,Math.abs(value));sum+=value*value;}
            for(int j=0;j<outputBytes;j++)pcm[dest++]=(byte)(raw>>>(8*j));
        }
        level=new Level(peak,Math.sqrt(sum/(length/stride)),readNanos);
        if(!queue.offer(new Block(pcm,readNanos)))stop("Audio writer queue overrun; take is incomplete");
    }
    public synchronized void stop(String reason){
        if(reason!=null&&failure==null)failure=reason;
        accepting=false;level=null;
    }
    public void stop(){stop(null);}
    public CompletableFuture<Result> completion(){return done.copy();}
    private synchronized boolean finished(){return !accepting&&queue.isEmpty();}
    private void write(){
        long bytes=0,first=0,last=0;int firstBlockFrames=0;
        try{
            while(!finished()){
                Block b=queue.poll(50,TimeUnit.MILLISECONDS);if(b==null)continue;
                if(bytes+b.pcm.length>MAX_DATA){stop("WAV size limit reached; take is incomplete");break;}
                file.write(b.pcm);bytes+=b.pcm.length;
                if(firstBlockFrames==0){first=b.readNanos;firstBlockFrames=b.pcm.length/outputBytes;}last=b.readNanos;
            }
        }catch(IOException|InterruptedException|RuntimeException ex){stop("Audio write failed: "+ex);}
        finally{
            // Retain the successfully written whole frames even on failure.
            try{
                file.setLength(dataOffset+bytes);
                file.seek(4);le(file,dataOffset+bytes-8,4);
                if(floating){file.seek(dataOffset-12);le(file,bytes/outputBytes,4);}
                file.seek(dataOffset-4);le(file,bytes,4);
                file.getFD().sync();
            }catch(IOException ex){stop("Could not finalize WAV: "+ex);}
            try{file.close();}catch(IOException ex){stop("Could not close WAV: "+ex);}
            if(bytes==0)stop("No audio samples captured");
            synchronized(this){accepting=false;queue.clear();}
            done.complete(new Result(path,rate,bits,bytes/outputBytes,first,last,firstBlockFrames,failure));
        }
    }
}
