package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.GuitarMidiDevice;
import com.digero.maestro.guitar.AudioInstrument;
import java.util.*;
import java.util.prefs.Preferences;
import javax.sound.midi.ShortMessage;

public final class StudioInstrumentIdentityRegression {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var root=Preferences.userRoot().node("composer-tests/instruments-"+UUID.randomUUID());
        try{
            var saved=new StudioMidiConnections(root);
            var old=new StudioMusicalRoutingRegression.Device("Old keyboard");
            var replacement=new StudioMusicalRoutingRegression.Device("Replacement");
            var a=new StudioMidiPorts.Port("old","Old keyboard",old.info);
            var b=new StudioMidiPorts.Port("new","Replacement",replacement.info);
            saved.remember(a,null,true);
            var latency=new StudioInputLatency(root);latency.set(a.id(),25);
            saved.reassignMusical(a.id(),b);
            check(saved.get(a.id())==null&&saved.get(b.id()).routeId().equals(a.id()),"Physical binding changed; route ID retained");
            var reloaded=new StudioMidiConnections(root);
            check(reloaded.get(b.id()).routeId().equals(a.id()),"Reassigned identity survives restart");
            var events=new ArrayList<StudioMidiPorts.Event>();
            try(var ports=new StudioMidiPorts(p->replacement)){
                check(reloaded.restore(ports,List.of(b),List.of(),events::add).restored()==1,"Restore replacement");
                replacement.send(new ShortMessage(ShortMessage.NOTE_ON,0,60,90));
                var source=StudioMusicalRouting.source(events.getFirst());
                check(source.id().equals(b.id())&&source.routeId().equals(a.id()),"Event physical and logical identities separate");
                check(latency.override(source.routeId())==25,"Prior calibration retained");
                check(new StudioMusicalRouting.Filter(a.id(),0).matches(source,0),"Existing route still matches");
                reloaded.suspend(b.id());ports.disconnect(b.id());
                check(new StudioMidiConnections(root).restore(ports,List.of(b),List.of(),events::add).restored()==0,"Explicit disconnect does not auto-restore");
            }
            // The encoded default manual PipeWire configuration needs no audio device.
            String profile=Base64.getUrlEncoder().withoutPadding().encodeToString("TIMED,0.012,0.0,0.12,0.5,3,6,3,2.0".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String config=String.join("|","1","true","0","0",profile,"-","false","","","","");
            var info=GuitarMidiDevice.Info.fromSettings(config,s->{});
            check(info.instrument()==AudioInstrument.GUITAR&&info.encodedSettings().equals(config),"Audio settings round trip");
            var instruments=new StudioAudioInstruments(root);
            String first=instruments.newId(AudioInstrument.GUITAR);
            check(first.equals("@live-guitar"),"Legacy primary route");
            instruments.save(first,"Guitar one",info);
            String second=instruments.newId(AudioInstrument.GUITAR);
            check(!first.equals(second),"Independent same-type instance");
            instruments.save(second,"Guitar two",info);
            var reopened=new StudioAudioInstruments(root);
            check(reopened.entries().size()==2&&reopened.get(second).settings().equals(config),"Saved disconnected instruments");
            var p1=new StudioMidiPorts.Port("capture-1","Guitar one",info.forInstance("Guitar one"),first);
            var p2=new StudioMidiPorts.Port("capture-2","Guitar two",info.forInstance("Guitar two"),second);
            check(!StudioMusicalRouting.routeId(p1).equals(StudioMusicalRouting.routeId(p2)),"Same type routes distinct");
            reopened.forget(first);
            check(!reopened.newId(AudioInstrument.GUITAR).equals(first),"Forgotten primary identity not silently reused");
            var project=StudioProject.blank();var track=project.tracks.getFirst();
            track.musicalInput=new StudioMusicalRouting.Filter(second,0);
            check(StudioIO.decode(StudioIO.bytes(project)).tracks.getFirst().musicalInput.equals(track.musicalInput),"No project format change");
        }finally{root.removeNode();root.flush();}
        System.out.println("StudioInstrumentIdentityRegression passed");
    }
}
