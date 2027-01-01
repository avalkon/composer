package com.digero.maestro.noteedit;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

/** Recover only the known Composer native mono WAV layout. Make a repaired
 * copy, never patch the interrupted original or guess the transport clock. */
final class StudioAudioRecovery {
    record Recovered(Path path,int rate,int bits,long frames){}
    private StudioAudioRecovery(){}
    private static void expect(RandomAccessFile f,String text)throws IOException{
        for(int i=0;i<text.length();i++)if(f.readUnsignedByte()!=text.charAt(i))throw new IOException("Not a Composer raw WAV");
    }
    private static long read(RandomAccessFile f,int count)throws IOException{
        long v=0;for(int i=0;i<count;i++)v|=(long)f.readUnsignedByte()<<(i*8);return v;
    }
    private static void write(RandomAccessFile f,long value,int count)throws IOException{
        for(int i=0;i<count;i++)f.write((int)(value>>>(i*8))&255);
    }
    static Recovered recover(Path original,Path target)throws IOException{
        if(!Files.isRegularFile(original,LinkOption.NOFOLLOW_LINKS))throw new IOException("Choose an original regular WAV");
        try(var src=new RandomAccessFile(original.toFile(),"rw");var lock=src.getChannel().tryLock()){
            if(lock==null)throw new IOException("Recording is still open");
            expect(src,"RIFF");long riff=read(src,4);expect(src,"WAVEfmt ");
            long fmt=read(src,4),encoding=read(src,2),channels=read(src,2),rate=read(src,4),byteRate=read(src,4),stride=read(src,2),bits=read(src,2);
            boolean floating=encoding==3;
            if(channels!=1||rate<8000||rate>192000||byteRate!=rate*stride||stride!=bits/8||
                !(encoding==1&&fmt==16&&bits==32||floating&&fmt==18&&(bits==32||bits==64)))
                throw new IOException("Unsupported Composer raw WAV header");
            long fact=-1;
            if(floating){if(read(src,2)!=0)throw new IOException("Invalid float header");expect(src,"fact");if(read(src,4)!=4)throw new IOException("Invalid fact chunk");fact=src.getFilePointer();read(src,4);}
            expect(src,"data");long declared=read(src,4),offset=src.getFilePointer(),length=src.length();
            if(riff!=0&&riff+8>length&&declared==0)throw new IOException("Inconsistent WAV header");
            long available=Math.min(length-offset,0xffff_ffffL-64);
            if(declared>0)available=Math.min(available,declared);
            long bytes=available-available%stride;
            if(bytes<=0)throw new IOException("No complete audio samples to recover");
            Files.createFile(target);
            boolean success=false;
            try{
                try(var out=new RandomAccessFile(target.toFile(),"rw")){
                    src.seek(0);byte[] buffer=new byte[65536];long remaining=offset+bytes;
                    while(remaining>0){
                        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Recovery cancelled");
                        int n=src.read(buffer,0,(int)Math.min(remaining,buffer.length));if(n<=0)throw new EOFException("Source changed during recovery");
                        out.write(buffer,0,n);remaining-=n;
                    }
                    if(src.length()!=length)throw new IOException("Source changed during recovery");
                    out.seek(4);write(out,offset+bytes-8,4);
                    if(fact>=0){out.seek(fact);write(out,bytes/stride,4);}
                    out.seek(offset-4);write(out,bytes,4);out.getFD().sync();
                }
                success=true;
                return new Recovered(target,(int)rate,(int)bits,bytes/stride);
            }finally{if(!success)Files.deleteIfExists(target);}
        }catch(OverlappingFileLockException ex){throw new IOException("Recording is still open",ex);}
    }
}
