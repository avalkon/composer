package com.digero.maestro.noteedit;

import javax.sound.midi.*;
import java.util.*;
import java.util.prefs.Preferences;

public final class StudioMusicalRoutingRegression {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static ShortMessage msg(int cmd,int ch,int a,int b)throws Exception{return new ShortMessage(cmd,ch,a,b);}
    static final class Device implements MidiDevice {
        final Info info;boolean open;int opens,closes;Receiver target;
        Device(String name){info=new Info(name,"test","fake input","1"){};}
        public Info getDeviceInfo(){return info;}
        public void open(){open=true;opens++;}
        public void close(){open=false;closes++;}
        public boolean isOpen(){return open;}
        public long getMicrosecondPosition(){return -1;}
        public int getMaxReceivers(){return 0;}
        public int getMaxTransmitters(){return 1;}
        public Receiver getReceiver()throws MidiUnavailableException{throw new MidiUnavailableException();}
        public List<Receiver> getReceivers(){return List.of();}
        final Transmitter tx=new Transmitter(){
            public void setReceiver(Receiver receiver){target=receiver;}
            public Receiver getReceiver(){return target;}
            public void close(){target=null;}
        };
        public Transmitter getTransmitter(){return tx;}
        public List<Transmitter> getTransmitters(){return target==null?List.of():List.of(tx);}
        void send(ShortMessage m){target.send(m,-1);}
    }
    public static void main(String[] args)throws Exception{
        var keys=new Device("Keys");var drums=new Device("Drums");var surface=new Device("Surface");
        var a=new StudioMidiPorts.Port("keys","Keys",keys.info);var b=new StudioMidiPorts.Port("drums","Drums",drums.info);var c=new StudioMidiPorts.Port("surface","Surface",surface.info);
        var devices=Map.of("keys",keys,"drums",drums,"surface",surface);
        var events=new ArrayList<StudioMidiPorts.Event>();
        try(var ports=new StudioMidiPorts(port->{var device=devices.get(port.id());if(device==null)throw new MidiUnavailableException("Missing");return device;})){
            ports.connect(a,null,true,events::add);ports.connect(b,null,true,events::add);ports.connect(c,null,false,events::add);
            check(ports.musicalInputs().size()==2&&ports.hasKeyboard()&&ports.hasSurfaces(),"Additive musical devices and independent surface");
            keys.send(msg(ShortMessage.NOTE_ON,0,60,80));drums.send(msg(ShortMessage.NOTE_ON,0,60,90));
            check(events.size()==2&&ports.active(events.get(0))&&ports.active(events.get(1)),"Both devices deliver");
            var old=events.getFirst();ports.disconnect(a.id());
            check(!ports.active(old)&&ports.hasKeyboard()&&drums.isOpen()&&surface.isOpen(),"Disconnect only selected");
            ports.connect(a,null,true,events::add);keys.send(msg(ShortMessage.NOTE_ON,0,60,80));
            check(!ports.active(old)&&ports.active(events.getLast()),"Connection generation invalidates stale events");
            try{ports.connect(new StudioMidiPorts.Port("bad","Bad",keys.info),null,true,events::add);throw new AssertionError("Missing input opened");}
            catch(MidiUnavailableException expected){}
            check(ports.musicalInputs().size()==2,"Failed add preserves healthy inputs");
        }
        var prefs=Preferences.userRoot().node("composer-tests/musical-"+UUID.randomUUID());
        try{
            var saved=new StudioMidiConnections(prefs);saved.remember(a,null,true);saved.remember(b,null,true);saved.remember(c,null,false);
            check(new StudioMidiConnections(prefs).entries().size()==3,"Save multiple musical inputs");
            try(var ports=new StudioMidiPorts(p->devices.get(p.id()))){
                var restored=new StudioMidiConnections(prefs).restore(ports,List.of(a,b,c),List.of(),events::add);
                check(restored.restored()==3&&ports.musicalInputs().size()==2,"Restore all saved inputs");
            }
        }finally{prefs.removeNode();prefs.flush();}
        var sa=new StudioMusicalRouting.Source("keys",1,"keys");var sb=new StudioMusicalRouting.Source("drums",2,"drums");
        var state=new StudioMusicalRouting.InputState();var trackId=UUID.randomUUID();
        var onA=state.accept(sa,msg(ShortMessage.NOTE_ON,0,60,80)).getFirst();
        var onB=state.accept(sb,msg(ShortMessage.NOTE_ON,0,60,90)).getFirst();
        check(state.monitor(sa,trackId,onA)&&!state.monitor(sb,trackId,onB),"Shared monitor first-on only");
        state.accept(sa,msg(ShortMessage.CONTROL_CHANGE,0,64,127));
        check(state.accept(sa,msg(ShortMessage.NOTE_OFF,0,60,0)).isEmpty(),"Only keys sustain");
        var offB=state.accept(sb,msg(ShortMessage.NOTE_OFF,0,60,0)).getFirst();
        check(!state.monitor(sb,trackId,offB),"Drum release does not cut held key");
        var offA=state.accept(sa,msg(ShortMessage.CONTROL_CHANGE,0,64,0)).getFirst();
        check(state.monitor(sa,trackId,offA),"Last release stops monitor");
        check(!state.monitor(sa,trackId,offA),"Unmatched release ignored");
        var p=StudioProject.blank();var lute=p.tracks.getFirst();var layer=p.addTrack("Layer",false);var drum=p.addTrack("Drums",true);
        var routes=new LinkedHashMap<UUID,StudioMusicalRouting.Filter>();
        routes.put(lute.id,StudioMusicalRouting.Filter.ANY);routes.put(layer.id,new StudioMusicalRouting.Filter("keys",0));routes.put(drum.id,new StudioMusicalRouting.Filter("drums",9));
        var range=StudioRecording.captureRange(0,null);
        var pass=new StudioRecordingPass(p,List.of(lute,layer,drum),range,false,StudioRecording.Mode.OVERDUB,0,routes);
        routes.clear(); // snapshot remains fixed
        check(pass.destinations(sa,0).size()==2&&pass.destinations(sb,0).size()==1&&pass.destinations(sb,9).size()==2,"Device/channel fanout and Omni");
        for(var take:pass.destinations(sa,0))take.accept(sa,onA,100,0);
        for(var take:pass.destinations(sb,0))take.accept(sb,onB,200,0);
        for(var take:pass.destinations(sb,0))take.accept(sb,offB,300,0);
        for(var take:pass.destinations(sa,0))take.accept(sa,offA,400,0);
        var dOn=new StudioRecording.Edge(9,36,95,true);var dOff=new StudioRecording.Edge(9,36,0,false);
        long later=p.bar()*32;check(pass.grow(later),"All open takes grow");
        for(var take:pass.destinations(sb,9))take.accept(sb,dOn,later,0);
        for(var take:pass.destinations(sb,9))take.accept(sb,dOff,later+120,0);
        pass.finish(later+480);
        var notes=pass.takes.getFirst().take.notes;
        check(notes.size()==3&&notes.stream().anyMatch(n->n.pitch()==60&&n.start()==100&&n.end()==400)
            &&notes.stream().anyMatch(n->n.pitch()==60&&n.start()==200&&n.end()==300),"Physical source identity pairs overlapping notes correctly");
        check(pass.takes.get(1).take.notes.size()==1&&pass.takes.get(2).take.notes.size()==1,"Separate destination takes");
        p.validate();
        System.out.println("StudioMusicalRoutingRegression passed");
    }
}
