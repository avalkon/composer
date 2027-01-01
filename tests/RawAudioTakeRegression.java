package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Device-free native PCM capture regression. */
public final class RawAudioTakeRegression {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void store(byte[] b,int offset,int width,boolean big,long value){
        for(int i=0;i<width;i++)b[offset+(big?width-1-i:i)]=(byte)(value>>>(8*i));
    }
    private static long read(byte[] b,int at,int width){
        long v=0;for(int i=0;i<width;i++)v|=(b[at+i]&255L)<<(8*i);return v;
    }
    private static void format(Path dir,AudioFormat.Encoding encoding,int rate,int bits,int width,boolean big)throws Exception{
        var format=new AudioFormat(encoding,rate,bits,3,width*3,rate,big);
        boolean floating=encoding.equals(AudioFormat.Encoding.PCM_FLOAT);
        long[] values=floating?(bits==32?new long[]{Float.floatToRawIntBits(-.125f),Float.floatToRawIntBits(.5f),Float.floatToRawIntBits(.000001f)}:
            new long[]{Double.doubleToRawLongBits(-.125),Double.doubleToRawLongBits(.5),Double.doubleToRawLongBits(.000001)}):
            new long[]{-(1L<<(bits-1)),3,(1L<<(bits-1))-1};
        var source=new byte[width*3*values.length];
        for(int i=0;i<values.length;i++){
            long raw=values[i];
            if(encoding.equals(AudioFormat.Encoding.PCM_UNSIGNED))raw+=1L<<(bits-1);
            store(source,i*width*3+width,width,big,raw);
            store(source,i*width*3,width,big,127);
            store(source,i*width*3+2*width,width,big,99);
        }
        Path file=dir.resolve("take.wav");
        var take=new RawAudioTake(file,format,1);
        take.offer(source,source.length,100);
        var level=take.level();double peak=0,energy=0;
        for(long raw:values){
            double value=floating?(bits==32?Float.intBitsToFloat((int)raw):Double.longBitsToDouble(raw)):raw/(double)(1L<<(bits-1));
            peak=Math.max(peak,Math.abs(value));energy+=value*value;
        }
        check(level!=null&&level.nanos()==100&&Math.abs(level.peak()-peak)<1e-9&&Math.abs(level.rms()-Math.sqrt(energy/values.length))<1e-9,"Dry input peak/RMS from selected channel");
        Arrays.fill(source,(byte)0x55); // the capture buffer is reused
        take.stop();
        var r=take.completion().get(5,TimeUnit.SECONDS);
        check(r.complete()&&r.frames()==values.length&&r.rate()==rate&&r.firstReadNanos()==100&&r.firstBlockFrames()==values.length,"Recorded frames and clock");
        try(var input=AudioSystem.getAudioInputStream(file.toFile())){
            var f=input.getFormat();
            check(f.getChannels()==1&&f.getSampleRate()==rate&&f.getSampleSizeInBits()==(floating?bits:32),"Native rate and precision");
            byte[] output=input.readAllBytes();
            int bytes=f.getFrameSize();
            check(output.length==values.length*bytes,"Exact frame count");
            for(int i=0;i<values.length;i++){
                long expected=floating?values[i]:values[i]<<(32-bits);
                if(bytes==4)expected&=0xffff_ffffL;
                check(read(output,i*bytes,bytes)==expected,"Selected PCM sample preserved: "+format);
            }
        }
        var translated=OfflineTranscriber.translate(file,new OfflineTranscriber.Settings(OfflineTranscriber.Profile.GENERAL,true,0,.008),()->false,p->{});
        int factor=rate>=88200?4:2;
        check(translated.sampleRate()==rate/factor&&translated.sampleCount()==(values.length+factor-1)/factor,"Recorded WAV accepted by offline engine");
        try{new RawAudioTake(file,format,1);throw new AssertionError("Existing file overwritten");}
        catch(FileAlreadyExistsException expected){}
        Files.delete(file);
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("composer-raw-take-");
        try{
            for(boolean big:new boolean[]{false,true}){
                format(dir,AudioFormat.Encoding.PCM_SIGNED,44100,16,2,big);
                format(dir,AudioFormat.Encoding.PCM_SIGNED,48000,24,3,big);
                format(dir,AudioFormat.Encoding.PCM_SIGNED,96000,24,4,big);
                format(dir,AudioFormat.Encoding.PCM_SIGNED,48000,32,4,big);
                format(dir,AudioFormat.Encoding.PCM_UNSIGNED,48000,16,2,big);
                format(dir,AudioFormat.Encoding.PCM_FLOAT,48000,32,4,big);
                format(dir,AudioFormat.Encoding.PCM_FLOAT,88200,64,8,big);
            }
            var format=new AudioFormat(48000,16,1,true,false);
            var partial=new RawAudioTake(dir.resolve("partial.wav"),format,0);
            partial.offer(new byte[200],200,120);partial.stop("Disconnected");
            var r=partial.completion().get(5,TimeUnit.SECONDS);
            check(!r.complete()&&r.frames()==100&&r.failure().equals("Disconnected"),"Recoverable partial take");
            try(var input=AudioSystem.getAudioInputStream(r.path().toFile())){check(input.getFrameLength()==100,"Partial WAV finalized");}
            var empty=new RawAudioTake(dir.resolve("empty.wav"),format,0);empty.stop();
            check(!empty.completion().get(5,TimeUnit.SECONDS).complete(),"Empty capture is not a successful take");
        }finally{
            try(var paths=Files.list(dir)){for(var path:paths.toList())Files.deleteIfExists(path);}
            Files.deleteIfExists(dir);
        }
        System.out.println("RawAudioTakeRegression passed");
    }
}
