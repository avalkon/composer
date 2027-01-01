package com.digero.maestro.noteedit;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.Preferences;
import com.digero.maestro.abc.LotroDrumInfo;

/** Local live percussion kits, independent of endpoint and offline remapping. */
final class StudioDrumKits {
    static final int ANY=16, IGNORE=-1, MAX=512;
    record Hit(int channel,int pitch){
        Hit{if(channel<0||channel>ANY||pitch<0||pitch>127)throw new IllegalArgumentException("Invalid pad hit");}
        int key(){return channel*128+pitch;}
        static Hit fromKey(int key){return new Hit(key/128,key%128);}
    }
    static boolean playable(int pitch){
        var drum=LotroDrumInfo.getById(pitch);
        return pitch>=36&&pitch<=72&&drum!=null&&drum!=LotroDrumInfo.DISABLED&&!drum.category.equals("Unassigned");
    }
    record Kit(Map<Hit,Integer> mapping){
        Kit{
            mapping=Map.copyOf(mapping);
            if(mapping.size()>MAX||mapping.values().stream().anyMatch(p->p!=IGNORE&&!playable(p)))throw new IllegalArgumentException("Invalid live drum mapping");
        }
        int destination(int channel,int pitch){return mapping.getOrDefault(new Hit(channel,pitch),mapping.getOrDefault(new Hit(ANY,pitch),IGNORE));}
        StudioRecording.Edge map(StudioRecording.Edge edge){
            int pitch=destination(edge.channel(),edge.pitch());
            return pitch==IGNORE?null:edge.withPitch(pitch);
        }
        String encode(){
            var sorted=new TreeMap<Integer,Integer>();mapping.forEach((h,p)->sorted.put(h.key(),p));
            var out=new StringJoiner(",");sorted.forEach((h,p)->out.add(h+":"+p));return out.toString();
        }
        static Kit decode(String raw){
            var map=new LinkedHashMap<Hit,Integer>();
            if(!raw.isEmpty())for(String entry:raw.split(",")){
                var parts=entry.split(":",-1);if(parts.length!=2)throw new IllegalArgumentException("Invalid live drum kit");
                if(map.put(Hit.fromKey(Integer.parseInt(parts[0])),Integer.parseInt(parts[1]))!=null)throw new IllegalArgumentException("Duplicate pad hit");
            }
            return new Kit(map);
        }
        static Kit identity(){
            var map=new LinkedHashMap<Hit,Integer>();
            for(int p=36;p<=72;p++)if(playable(p))map.put(new Hit(ANY,p),p);
            return new Kit(map);
        }
    }
    private final Preferences devices,presets;
    private final Map<String,Kit> cache=new HashMap<>();
    StudioDrumKits(Preferences root){
        var prefs=root.node("liveDrumKits-v1");devices=prefs.node("devices");presets=prefs.node("presets");
    }
    private static String key(String route){return UUID.nameUUIDFromBytes(route.getBytes(StandardCharsets.UTF_8)).toString();}
    Kit get(String route){
        if(cache.containsKey(route))return cache.get(route);
        String raw=devices.get(key(route),null);
        if(raw==null)return null;
        try{var kit=Kit.decode(raw);cache.put(route,kit);return kit;}
        catch(IllegalArgumentException ex){var kit=new Kit(Map.of());cache.put(route,kit);return kit;} // fail closed
    }
    void set(String route,Kit kit){devices.put(key(route),kit.encode());cache.put(route,kit);}
    void forget(String route){devices.remove(key(route));cache.remove(route);}
    List<String> names(){try{return Arrays.stream(presets.keys()).sorted(String.CASE_INSENSITIVE_ORDER).toList();}catch(java.util.prefs.BackingStoreException ex){throw new IllegalStateException(ex);}}
    void save(String name,Kit kit){name=name.strip();if(name.isEmpty()||name.length()>Preferences.MAX_KEY_LENGTH)throw new IllegalArgumentException("Enter a kit name (1–80 characters).");presets.put(name,kit.encode());}
    Kit load(String name){String value=presets.get(name,null);if(value==null)throw new IllegalArgumentException("Unknown drum kit");return Kit.decode(value);}
    void delete(String name){presets.remove(name);}
}
