package com.digero.maestro.noteedit;

import java.lang.management.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.Locale;

/** Measurements separate retained Java objects, committed heap and process
 * resident memory. The latter is best-effort on Linux, never inferred from
 * virtual address space or from Java heap alone. */
final class StudioMemory {
    static final long MIB=1024L*1024;
    static final long IDLE_THRESHOLD=1024*MIB;
    static final long CHECK_INTERVAL=15_000_000_000L,IDLE_DELAY=60_000_000_000L,TRIM_INTERVAL=300_000_000_000L;
    record Snapshot(long used,long committed,long max,long direct,long mapped,long resident,int threads){
        String summary(){return "Java heap "+mib(used)+" used / "+mib(committed)+" committed"+(resident<0?"":" · RSS "+mib(resident));}
        String report(){return summary()+"\nHeap ceiling: "+(max<0?"unknown":mib(max))+"\nDirect buffers: "+mib(direct)+"; mapped buffers: "+mib(mapped)+"\nLive JVM threads: "+threads;}
    }
    private StudioMemory(){}
    static String mib(long bytes){return String.format(Locale.ROOT,"%.1f MiB",bytes/(double)MIB);}
    static long committed(){return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getCommitted();}
    static Snapshot snapshot(){
        MemoryUsage heap=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long direct=0,mapped=0;
        for(var pool:ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)){
            if(pool.getName().equals("direct"))direct+=Math.max(0,pool.getMemoryUsed());
            else if(pool.getName().startsWith("mapped"))mapped+=Math.max(0,pool.getMemoryUsed());
        }
        return new Snapshot(heap.getUsed(),heap.getCommitted(),heap.getMax(),direct,mapped,resident(),ManagementFactory.getThreadMXBean().getThreadCount());
    }
    static long resident(){
        try(var reader=Files.newBufferedReader(Path.of("/proc/self/status"))){
            for(String line;(line=reader.readLine())!=null;)if(line.startsWith("VmRSS:"))return Long.parseLong(line.substring(6).trim().split("\\s+")[0])*1024;
        }catch(IOException|RuntimeException ignored){}
        return -1;
    }
    static boolean shouldTrim(long committed,long idleNanos,long sinceLastTrim){return committed>=IDLE_THRESHOLD&&idleNanos>=IDLE_DELAY&&sinceLastTrim>=TRIM_INTERVAL;}
}
