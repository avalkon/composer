package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.AudioInstrument;
import com.digero.maestro.guitar.GuitarMidiDevice;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.Preferences;

/** Saved named audio instruments are local configuration, not live capture
 * handles. A project stores stable route IDs, never a microphone binding. */
final class StudioAudioInstruments {
    record Entry(String id,String name,String settings){
        GuitarMidiDevice.Info info(java.util.function.Consumer<String> failed){return GuitarMidiDevice.Info.fromSettings(settings,failed);}
    }
    private final Preferences prefs;
    private final Map<String,Entry> entries=new LinkedHashMap<>();
    private final Set<String> rawModes=new HashSet<>();
    static final int RAW_LATENCY_MIN=-500,RAW_LATENCY_MAX=500;
    StudioAudioInstruments(Preferences root){
        prefs=root.node("audioInstruments-v1");
        try{for(String key:prefs.keys())if(key.startsWith("recordAudio.")&&prefs.getBoolean(key,false))rawModes.add(key.substring(12));}catch(java.util.prefs.BackingStoreException ignored){}
        try{for(String key:prefs.keys())if(key.startsWith("entry."))try{
            var parts=prefs.get(key,"").split("\\|",2);
            String id=key.substring(6),name=new String(Base64.getUrlDecoder().decode(parts[0]),StandardCharsets.UTF_8);
            validateName(name);entries.put(id,new Entry(id,name,parts[1]));
        }catch(RuntimeException ignored){}}catch(java.util.prefs.BackingStoreException ignored){}
    }
    List<Entry> entries(){return List.copyOf(entries.values());}
    Entry get(String id){return entries.get(id);}
    static void validateName(String name){if(name.isBlank()||name.length()>80||name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Use a name of 1–80 printable characters.");}
    String newId(AudioInstrument instrument){
        // Preserve projects and calibration made before named instruments.
        if(!prefs.getBoolean("used."+instrument.key(),false)&&!entries.containsKey(instrument.routeId()))return instrument.routeId();
        return "@audio-"+UUID.randomUUID();
    }
    void save(String id,String name,GuitarMidiDevice.Info info){
        validateName(name);String config=info.encodedSettings();
        String value=Base64.getUrlEncoder().withoutPadding().encodeToString(name.getBytes(StandardCharsets.UTF_8))+"|"+config;
        if(value.length()>Preferences.MAX_VALUE_LENGTH)throw new IllegalArgumentException("Audio settings are too long to save");
        prefs.put("entry."+id,value);prefs.putBoolean("used."+info.instrument().key(),true);
        entries.put(id,new Entry(id,name,config));
    }
    boolean recordAudio(String id){return rawModes.contains(id);}
    void recordAudio(String id,boolean enabled){if(enabled){prefs.putBoolean("recordAudio."+id,true);rawModes.add(id);}else{prefs.remove("recordAudio."+id);rawModes.remove(id);}}
    int rawLatency(String id){return Math.clamp(prefs.getInt("rawLatency."+id,0),RAW_LATENCY_MIN,RAW_LATENCY_MAX);}
    void rawLatency(String id,int millis){
        if(millis<RAW_LATENCY_MIN||millis>RAW_LATENCY_MAX)throw new IllegalArgumentException("Raw latency must be between -500 and 500 ms");
        if(millis==0)prefs.remove("rawLatency."+id);else prefs.putInt("rawLatency."+id,millis);
    }
    void forget(String id){prefs.remove("entry."+id);recordAudio(id,false);rawLatency(id,0);entries.remove(id);}
}
