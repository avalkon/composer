package com.digero.maestro.noteedit;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.Preferences;

/** Machine-local calibration, separate from project routing and capture
 * connections. A missing override inherits the global recording default. */
final class StudioInputLatency {
    static final int MIN=-250,MAX=500;
    private static final int INHERIT=Integer.MIN_VALUE;
    private final Preferences prefs;
    StudioInputLatency(Preferences root){prefs=root.node("musicalInputLatency");}
    private static String key(String source){
        if(source==null||source.isBlank())throw new IllegalArgumentException("A device identity is required");
        // Bound the preference-key length regardless of device ID format.
        return "ms."+UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }
    Integer override(String source){
        int value=prefs.getInt(key(source),INHERIT);
        return value>=MIN&&value<=MAX?value:null;
    }
    void set(String source,Integer millis){
        String key=key(source);
        if(millis==null)prefs.remove(key);
        else{if(millis<MIN||millis>MAX)throw new IllegalArgumentException("Input latency out of range");prefs.putInt(key,millis);}
    }
    Map<String,Integer> snapshot(Collection<String> sources){
        var result=new LinkedHashMap<String,Integer>();
        for(String source:sources){Integer value=override(source);if(value!=null)result.put(source,value);}
        return Map.copyOf(result);
    }
}
