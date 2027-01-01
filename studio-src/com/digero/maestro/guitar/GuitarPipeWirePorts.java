package com.digero.maestro.guitar;

import javax.sound.sampled.LineUnavailableException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Discover individual capture outputs and link exactly one to our mono node.
 * Names are passed as argv, never interpreted by a shell. */
final class GuitarPipeWirePorts {
    private GuitarPipeWirePorts() {}
    static List<String> capturePorts(String listing) {
        return listing.lines().map(String::strip).filter(s -> {
            int colon=s.lastIndexOf(':');
            return colon>0 && s.substring(colon+1).startsWith("capture_");
        }).distinct().sorted(Comparator.comparing(GuitarPipeWirePorts::sortKey)).toList();
    }
    private static String sortKey(String s) {
        // AUX2 before AUX10; other port labels remain unchanged.
        int at=s.lastIndexOf(":capture_AUX");
        if(at>=0)try{return s.substring(0,at)+":capture_AUX"+String.format(Locale.ROOT,"%08d",Integer.parseInt(s.substring(at+12)));}
        catch(NumberFormatException ignored){}
        return s;
    }
    static List<String> discover() throws LineUnavailableException { return capturePorts(run("-o")); }
    static String inputPort(String listing,String node) {
        return listing.lines().map(String::strip).filter(s->s.startsWith(node+":")).findFirst().orElse(null);
    }
    static void connect(String output,String node) throws LineUnavailableException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        do {
            String input=inputPort(run("-i"),node);
            if(input!=null){run("-L",output,input);return;}
            try{Thread.sleep(75);}catch(InterruptedException ex){Thread.currentThread().interrupt();throw failure("Interrupted waiting for PipeWire capture port",ex);}
        }while(System.nanoTime()<deadline);
        throw failure("PipeWire capture port did not appear for "+node,null);
    }
    private static LineUnavailableException failure(String message,Throwable cause){
        var e=new LineUnavailableException(message);if(cause!=null)e.initCause(cause);return e;
    }
    private static String run(String... args)throws LineUnavailableException {
        List<String> command=new ArrayList<>();command.add("pw-link");command.addAll(List.of(args));
        Process p=null;
        try{
            p=new ProcessBuilder(command).redirectErrorStream(true).start();
            var stream=p.getInputStream();
            var bytes=new AtomicReference<byte[]>();var error=new AtomicReference<IOException>();
            Thread reader=Thread.ofPlatform().daemon().start(()->{
                try{bytes.set(stream.readNBytes(262145));}catch(IOException ex){error.set(ex);}
            });
            if(!p.waitFor(2,TimeUnit.SECONDS))throw new IOException("pw-link timed out");
            reader.join(500);
            if(reader.isAlive()||error.get()!=null||bytes.get()==null||bytes.get().length>262144)throw new IOException("Cannot read pw-link output");
            String result=new String(bytes.get(),StandardCharsets.UTF_8);
            if(p.exitValue()!=0)throw new IOException(result.strip());
            return result;
        }catch(IOException|InterruptedException ex){
            if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
            throw failure("PipeWire port operation failed: "+ex.getMessage(),ex);
        }finally{if(p!=null){if(p.isAlive())p.destroyForcibly();else try{p.getInputStream().close();}catch(IOException ignored){}}}
    }
}
