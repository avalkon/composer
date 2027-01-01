package com.digero.maestro.guitar;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Mixer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Local capture settings; unresolved mixer identities are never silently
 * substituted with the default microphone. */
final class AudioInputSettings {
    static final class MissingMixer extends Mixer.Info {
        MissingMixer(String name,String vendor,String description,String version){super(name,vendor,description,version);}
    }
    private static String enc(String s){return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    private static String dec(String s){return new String(Base64.getUrlDecoder().decode(s),StandardCharsets.UTF_8);}
    static String encode(GuitarCapture.Settings s){
        var m=s.mixer();
        return String.join("|","1",Boolean.toString(s.pipeWire()),Integer.toString(s.inputChannel()),Integer.toString(s.midiChannel()),
            enc(new GuitarProfiles.Profile(s.mode(),s.gate(),s.tracking()).encode()),s.pipeWirePort()==null?"-":enc(s.pipeWirePort()),
            Boolean.toString(m!=null),m==null?"":enc(m.getName()),m==null?"":enc(m.getVendor()),m==null?"":enc(m.getDescription()),m==null?"":enc(m.getVersion()));
    }
    static GuitarCapture.Settings decode(String encoded){
        String[] a=encoded.split("\\|",-1);
        if(a.length!=11||!a[0].equals("1"))throw new IllegalArgumentException("Invalid saved audio input");
        var p=GuitarProfiles.Profile.decode(dec(a[4]));
        Mixer.Info mixer=null;
        if(Boolean.parseBoolean(a[6])){
            String name=dec(a[7]),vendor=dec(a[8]),description=dec(a[9]),version=dec(a[10]);
            var matches=Arrays.stream(AudioSystem.getMixerInfo()).filter(m->m.getName().equals(name)&&m.getVendor().equals(vendor)&&m.getDescription().equals(description)&&m.getVersion().equals(version)).toList();
            mixer=matches.size()==1?matches.getFirst():new MissingMixer(name,vendor,description,version);
        }
        return new GuitarCapture.Settings(mixer,Boolean.parseBoolean(a[1]),Integer.parseInt(a[2]),p.mode(),p.gate(),Integer.parseInt(a[3]),p.tracking(),a[5].equals("-")?null:dec(a[5]));
    }
}
