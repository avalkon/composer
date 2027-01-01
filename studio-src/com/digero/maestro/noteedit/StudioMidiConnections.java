package com.digero.maestro.noteedit;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/** Remember explicitly selected endpoints, never guess an output for a motor. */
final class StudioMidiConnections {
    record Saved(String inputId,String inputName,String outputId,String outputName,boolean keyboard,String routeId,boolean enabled){
        Saved(String inputId,String inputName,String outputId,String outputName,boolean keyboard){this(inputId,inputName,outputId,outputName,keyboard,inputId,true);}
    }
    record Result(int restored,int unavailable){}
    private final Preferences prefs;
    private final LinkedHashMap<String,Saved> saved=new LinkedHashMap<>();
    StudioMidiConnections(Preferences prefs){
        this.prefs=prefs.node("midiConnections");
        try{for(String k:this.prefs.keys())if(k.startsWith("port."))try{
            String[] a=this.prefs.get(k,"").split("\\|",-1);
            var x=new Saved(decode(a[0]),decode(a[1]),decode(a[2]),decode(a[3]),Boolean.parseBoolean(a[4]),a.length>=6?decode(a[5]):decode(a[0]),a.length<7||Boolean.parseBoolean(a[6]));
            saved.put(x.inputId,x);
        }catch(Exception ignored){}}catch(Exception ignored){}
    }
    private static String encode(String s){return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    private static String decode(String s){return new String(Base64.getUrlDecoder().decode(s),StandardCharsets.UTF_8);}
    boolean auto(){return prefs.getBoolean("startup",true);}
    void auto(boolean enable){prefs.putBoolean("startup",enable);}
    boolean empty(){return saved.isEmpty();}
    List<Saved> entries(){return List.copyOf(saved.values());}
    Saved get(String port){return saved.get(port);}
    void remember(StudioMidiPorts.Port input,StudioMidiPorts.Port output,boolean keyboard){
        save(new Saved(input.id(),input.name(),output==null?"":output.id(),output==null?"":output.name(),keyboard,keyboard?StudioMusicalRouting.routeId(input):input.id(),true));
    }
    private void save(Saved x){
        prefs.put("port."+x.inputId,String.join("|",encode(x.inputId),encode(x.inputName),encode(x.outputId),encode(x.outputName),""+x.keyboard,encode(x.routeId),""+x.enabled));
        saved.put(x.inputId,x);
    }
    void suspend(String port){
        var x=saved.get(port);if(x!=null&&x.keyboard)save(new Saved(x.inputId,x.inputName,x.outputId,x.outputName,true,x.routeId,false));
    }
    /** Retain the logical route when a physical endpoint changes. */
    void reassignMusical(String old,StudioMidiPorts.Port replacement){
        var x=saved.get(old);if(x==null||!x.keyboard)throw new IllegalArgumentException("No saved musical instrument");
        if(!old.equals(replacement.id())&&saved.containsKey(replacement.id()))throw new IllegalArgumentException("Endpoint is reserved by a saved device");
        remember(replacement.withRoute(x.routeId),null,true);
        if(!old.equals(replacement.id()))forget(old);
    }
    void forget(String port){saved.remove(port);prefs.remove("port."+port);}
    void forgetAll(){for(String port:List.copyOf(saved.keySet()))forget(port);}
    private static StudioMidiPorts.Port exact(List<StudioMidiPorts.Port> ports,String id,String name){
        return ports.stream().filter(p->p.id().equals(id)&&p.name().equals(name)).findFirst().orElse(null);
    }
    Result restore(StudioMidiPorts ports,List<StudioMidiPorts.Port> inputs,List<StudioMidiPorts.Port> outputs,Consumer<StudioMidiPorts.Event> listen){
        int restored=0,unavailable=0;
        for(var x:List.copyOf(saved.values())){
            if(!x.enabled||ports.get(x.inputId)!=null)continue;
            var in=exact(inputs,x.inputId,x.inputName);
            var out=x.outputId.isEmpty()?null:exact(outputs,x.outputId,x.outputName);
            if(in==null||!x.outputId.isEmpty()&&out==null){unavailable++;continue;}
            try{ports.connect(x.keyboard?in.withRoute(x.routeId):in,out,x.keyboard,listen);restored++;}catch(Exception ex){unavailable++;}
        }
        return new Result(restored,unavailable);
    }
}
