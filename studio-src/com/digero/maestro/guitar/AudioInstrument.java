package com.digero.maestro.guitar;

import java.util.Locale;

/** Shared identity for independently connected instrument translators.
 * Stable aliases and profile namespaces must not depend on capture node IDs. */
public enum AudioInstrument {
    GUITAR("Guitar",1,.012,3), VOCAL("Vocal",2,.008,4), BASS("Bass",3,.008,4);
    private final String label;
    final int defaultChannel,defaultRelease;
    final double defaultGate;
    AudioInstrument(String label,int channel,double gate,int release){
        this.label=label;defaultChannel=channel;defaultGate=gate;defaultRelease=release;
    }
    public String label(){return label;}
    public String key(){return name().toLowerCase(Locale.ROOT);}
    public String routeId(){return "@live-"+key();}
    public String liveLabel(){return "Live "+label+" MIDI";}
    public String nodeName(){return "composer-"+key()+"-midi";}
    public String nodeDescription(){return "Composer "+label+" MIDI";}
    public String bridgeTitle(){return label+" to MIDI";}
    String profileNamespace(){return key()+"-profiles-v1";}
    GuitarTranscriber.Mode[] modes(){return switch(this){
        case GUITAR->GuitarTranscriber.Mode.selectable();
        case VOCAL->new GuitarTranscriber.Mode[]{GuitarTranscriber.Mode.VOCAL,GuitarTranscriber.Mode.VOCAL_TIMED};
        case BASS->new GuitarTranscriber.Mode[]{GuitarTranscriber.Mode.BASS,GuitarTranscriber.Mode.BASS_TIMED,GuitarTranscriber.Mode.BASS_STATEFUL};
    };}
    static AudioInstrument forMode(GuitarTranscriber.Mode mode){return switch(mode){
        case VOCAL,VOCAL_TIMED->VOCAL;case BASS,BASS_TIMED,BASS_STATEFUL->BASS;default->GUITAR;
    };}
}
