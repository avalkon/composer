package com.digero.maestro.noteedit;

import java.util.*;

/** Automation arm is session-local, independent of the note recording arm.
 * A follower's A lamp mirrors its leader; only the leader's controls initiate writes. */
final class StudioAutomationRouting {
    final Set<UUID> armed=new HashSet<>();
    boolean masterArmed;
    void reset(){armed.clear();masterArmed=false;}
    void prune(StudioProject p){
        armed.removeIf(id->p.tracks.stream().noneMatch(t->t.id.equals(id)&&t.automationLeader==null));
    }
    boolean armed(StudioProject p,StudioProject.Track t){
        var root=p.automationRoot(t);return root!=null&&armed.contains(root.id);
    }
    void toggle(StudioProject p,StudioProject.Track t){
        var root=p.automationRoot(t);if(root!=null&&!armed.add(root.id))armed.remove(root.id);
    }
    boolean master(StudioAutomationWrite.Mode mode){return mode==StudioAutomationWrite.Mode.MASTER&&masterArmed;}
    boolean any(StudioProject p,StudioAutomationWrite.Mode mode){
        return mode!=StudioAutomationWrite.Mode.READ&&(master(mode)||p.tracks.stream().anyMatch(t->armed(p,t)));
    }
    List<StudioProject.Track> targets(StudioProject p,StudioAutomationWrite.Mode mode,StudioProject.Track source){
        if(mode==StudioAutomationWrite.Mode.READ)return List.of();
        if(source==null)return master(mode)?List.copyOf(p.tracks):List.of();
        // An explicitly armed Master is exclusive, so independent faders
        // cannot fight a broadcast on the same controller lane.
        if(master(mode)||source.automationLeader!=null||!armed(p,source))return List.of();
        return p.automationTargets(source);
    }
}
