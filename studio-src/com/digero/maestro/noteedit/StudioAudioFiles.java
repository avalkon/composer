package com.digero.maestro.noteedit;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.Path;

/** Streaming PCM access for waveforms and audition. Source remains read-only. */
final class StudioAudioFiles {
    private StudioAudioFiles(){}
    static AudioInputStream mono(Path path,long from,long to,int expectedRate)throws IOException,UnsupportedAudioFileException{
        var original=AudioSystem.getAudioInputStream(path.toFile());
        try{
            var f=original.getFormat();int rate=Math.round(f.getSampleRate());
            if(f.getChannels()!=1||rate!=expectedRate||from<0||to<=from||original.getFrameLength()>=0&&to>original.getFrameLength())
                throw new IOException("Audio source format or length changed: "+path);
            var pcm=new AudioFormat(rate,16,1,true,false);
            var decoded=AudioSystem.getAudioInputStream(pcm,original);
            long bytes=Math.multiplyExact(from,2);
            while(bytes>0){if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();long n=decoded.skip(bytes);if(n<=0)throw new EOFException("Cannot seek audio source");bytes-=n;}
            return new AudioInputStream(decoded,pcm,to-from);
        }catch(IOException|RuntimeException ex){original.close();throw ex;}
    }
    record Wave(long frames,long step,short[] min,short[] max){}
    static Wave waveform(StudioAudioClip clip)throws Exception{
        long step=Math.max(Math.max(1,clip.rate()/100),Math.ceilDiv(clip.frames(),120000));
        int count=Math.toIntExact(Math.ceilDiv(clip.frames(),step));short[] min=new short[count],max=new short[count];
        try(var in=mono(clip.path(),0,clip.frames(),clip.rate())){
            byte[] bytes=new byte[8192];long at=0;int n;
            while((n=in.read(bytes))>=0){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(n==0)throw new IOException("Audio read made no progress");
                for(int i=0;i<n;i+=2,at++){
                    int bin=(int)(at/step);if(bin>=count)throw new IOException("Audio length changed");
                    short value=(short)((bytes[i]&255)|(bytes[i+1]<<8));min[bin]=(short)Math.min(min[bin],value);max[bin]=(short)Math.max(max[bin],value);
                }
            }
            if(at!=clip.frames())throw new EOFException("Audio source is truncated");
        }
        return new Wave(clip.frames(),step,min,max);
    }
}
