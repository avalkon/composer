package com.digero.maestro.guitar;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.prefs.Preferences;
import java.util.prefs.BackingStoreException;

/** Instrument/pickup detector settings. Never stores a live audio or MIDI route. */
final class GuitarProfiles {
    record Profile(GuitarTranscriber.Mode mode,double gate,StatefulGuitarTracker.Options tracking) {
        Profile {
            Objects.requireNonNull(mode);Objects.requireNonNull(tracking);
            if(!Double.isFinite(gate)||gate<.001||gate>.2)throw new IllegalArgumentException("Invalid profile gate");
        }
        String encode(){
            var o=tracking;
            return String.join(",",mode.name(),Double.toString(gate),Double.toString(o.tuningCents()),Double.toString(o.fullVelocityRms()),
                Double.toString(o.velocityCurve()),Integer.toString(o.singleAttack()),Integer.toString(o.chordAttack()),Integer.toString(o.release()),Double.toString(o.retriggerRatio()));
        }
        static Profile decode(String value){
            var s=value.split(",",-1);if(s.length!=9)throw new IllegalArgumentException("Invalid guitar profile");
            return new Profile(GuitarTranscriber.Mode.valueOf(s[0]),Double.parseDouble(s[1]),new StatefulGuitarTracker.Options(
                Double.parseDouble(s[2]),Double.parseDouble(s[3]),Double.parseDouble(s[4]),Integer.parseInt(s[5]),
                Integer.parseInt(s[6]),Integer.parseInt(s[7]),Double.parseDouble(s[8])));
        }
    }
    private final Preferences prefs;
    GuitarProfiles(Preferences prefs){this.prefs=prefs;}
    static GuitarProfiles user(){return user(AudioInstrument.GUITAR);}
    static GuitarProfiles user(AudioInstrument instrument){return new GuitarProfiles(Preferences.userNodeForPackage(GuitarProfiles.class).node(instrument.profileNamespace()));}
    List<String> names()throws BackingStoreException{return Arrays.stream(prefs.keys()).sorted(String.CASE_INSENSITIVE_ORDER).toList();}
    static String name(String value){
        String n=value.strip();
        if(n.isEmpty()||n.length()>60||n.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Use a profile name of 1–60 printable characters");
        return n;
    }
    Profile load(String n){
        String value=prefs.get(name(n),null);if(value==null)throw new IllegalArgumentException("Profile not found: "+n);
        return Profile.decode(value);
    }
    void save(String n,Profile p)throws BackingStoreException{prefs.put(name(n),p.encode());prefs.flush();}
    void delete(String n)throws BackingStoreException{prefs.remove(name(n));prefs.flush();}
}
