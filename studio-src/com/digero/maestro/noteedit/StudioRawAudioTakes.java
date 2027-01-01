package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.GuitarMidiDevice;
import com.digero.maestro.guitar.RawAudioTake;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Local, durable take catalog. Track UUIDs remain stable across project saves.
 * The audio files are deliberately outside the serialized MIDI project. */
final class StudioRawAudioTakes {
    record Plan(String route,String name,GuitarMidiDevice device,List<UUID> targets,int latencyMillis){
        Plan{targets=List.copyOf(targets);}
    }
    record Take(Path path,String name,long tick,long frames,int rate,boolean complete,String failure,long createdMillis,long from,long to){
        Take(Path path,String name,long tick,long frames,int rate,boolean complete,String failure,long createdMillis){this(path,name,tick,frames,rate,complete,failure,createdMillis,0,frames);}
        Take{if(from<0||to<=from||to>frames)throw new IllegalArgumentException("Invalid recorded sample range");}
        @Override public String toString(){
            return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(createdMillis))+" — "+name+" — tick "+tick+" — "+String.format(Locale.ROOT,"%.2f s",(to-from)/(double)rate)+(complete?"":" — incomplete");
        }
    }
    private record Active(GuitarMidiDevice device,RawAudioTake handle,List<UUID> targets){}
    private final Path directory;
    private final List<Active> active=new ArrayList<>();
    private java.util.concurrent.CompletableFuture<StudioCaptureWindow.Bounds> window;
    private StudioTempoMap tempo;
    private StudioRecording.Range range;
    private StudioAudio.StartClock clock;
    StudioRawAudioTakes(Path directory){this.directory=directory;}
    static StudioRawAudioTakes local(){return new StudioRawAudioTakes(Path.of(System.getProperty("user.home"),".maestro-studio","audio-takes"));}
    static List<Plan> plan(Collection<StudioMidiPorts.Connection> connections,List<StudioProject.Track> armed,StudioAudioInstruments settings){
        var result=new ArrayList<Plan>();var used=new HashSet<String>();
        for(var connection:connections){
            var source=StudioMusicalRouting.source(connection);
            if(!(connection.inputDevice() instanceof GuitarMidiDevice device)||!StudioMidiPorts.open(connection)||!settings.recordAudio(source.routeId())||!used.add(source.routeId()))continue;
            var targets=armed.stream().filter(t->!t.drums&&t.musicalInput.matches(source,device.midiChannel())).map(t->t.id).toList();
            if(!targets.isEmpty())result.add(new Plan(source.routeId(),connection.input().name(),device,targets,settings.rawLatency(source.routeId())));
        }
        return List.copyOf(result);
    }
    private static String filePart(String value){
        String safe=value==null?"":value.replaceAll("[^\\p{L}\\p{N}._ -]","_").strip().replaceAll("[. ]+$","");
        // Bound UTF-8 bytes as well as characters for portable filesystem names.
        while(safe.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>48)safe=safe.substring(0,safe.offsetByCodePoints(safe.length(),-1));
        safe=safe.strip().replaceAll("[. ]+$","");
        return safe.isBlank()?"Untitled":safe;
    }
    static String fileStem(String project,String tracks,String instrument,long created,UUID id){
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(created));
        return filePart(project)+" - "+filePart(tracks)+" - "+filePart(instrument)+" - "+stamp+" - "+id.toString().substring(0,8);
    }
    private static void save(Path manifest,Properties properties)throws IOException{
        Path temp=Files.createTempFile(manifest.getParent(),".take-",".tmp");
        try{
            try(var out=Files.newOutputStream(temp)){properties.store(out,"Composer raw audio take");}
            try{Files.move(temp,manifest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException ex){Files.move(temp,manifest,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temp);}
    }
    /** Attach before starting the sequencer so each source can retain preroll.
     * Final placement waits for the common transport start and stop bounds. */
    void start(List<Plan> plans,StudioTempoMap tempo,StudioRecording.Range range,Consumer<String> notify,java.util.function.BiConsumer<Plan,Take> finalized,String projectName,java.util.function.Function<UUID,String> trackName)throws IOException{
        if(window!=null||!active.isEmpty())throw new IllegalStateException("A raw recording pass is active");
        if(plans.isEmpty())return;
        this.tempo=tempo;this.range=range;clock=null;
        var pass=new java.util.concurrent.CompletableFuture<StudioCaptureWindow.Bounds>();window=pass;
        try{
            Files.createDirectories(directory);
            for(var plan:plans){
                long created=System.currentTimeMillis();
                String tracks=String.join(" + ",plan.targets().stream().map(trackName).toList());
                String id=fileStem(projectName,tracks,plan.name(),created,UUID.randomUUID());
                Path wav=directory.resolve(id+".wav"),manifest=directory.resolve(id+".properties");
                if(Files.exists(wav)||Files.exists(manifest))throw new FileAlreadyExistsException(wav.toString());
                var p=new Properties();
                p.setProperty("source",plan.route());p.setProperty("name",plan.name());p.setProperty("rawLatencyMillis",Integer.toString(plan.latencyMillis()));
                p.setProperty("tracks",String.join(",",plan.targets().stream().map(UUID::toString).toList()));
                p.setProperty("startTick",Long.toString(range.start()));
                p.setProperty("attachNanos",Long.toString(System.nanoTime()));
                p.setProperty("createdMillis",Long.toString(created));
                p.setProperty("projectName",projectName);p.setProperty("trackNames",tracks);
                p.setProperty("state","recording");save(manifest,p);
                RawAudioTake handle;
                try{handle=plan.device().beginRawTake(wav);}
                catch(IOException|RuntimeException ex){p.setProperty("state","failed");p.setProperty("failure",ex.toString());save(manifest,p);throw ex;}
                active.add(new Active(plan.device(),handle,plan.targets()));
                p.setProperty("attachNanos",Long.toString(System.nanoTime()));
                handle.completion().thenCombineAsync(pass,(result,bounds)->{
                    var slice=bounds==null?null:StudioCaptureWindow.slice(bounds,result,plan.latencyMillis());
                    p.setProperty("state",slice==null?"unplaced":result.complete()?"ready":"incomplete");
                    p.setProperty("rate",Integer.toString(result.rate()));p.setProperty("bits",Integer.toString(result.bits()));p.setProperty("frames",Long.toString(result.frames()));
                    p.setProperty("firstReadNanos",Long.toString(result.firstReadNanos()));p.setProperty("lastReadNanos",Long.toString(result.lastReadNanos()));
                    p.setProperty("firstBlockFrames",Integer.toString(result.firstBlockFrames()));
                    if(result.failure()!=null)p.setProperty("failure",result.failure());
                    if(slice!=null){
                        p.setProperty("startTick",Long.toString(slice.tick()));
                        p.setProperty("from",Long.toString(slice.from()));p.setProperty("to",Long.toString(slice.to()));
                        p.setProperty("transportTick",Long.toString(bounds.transportTick()));p.setProperty("transportNanos",Long.toString(bounds.transportNanos()));
                        p.setProperty("rangeStart",Long.toString(bounds.startTick()));p.setProperty("rangeStop",Long.toString(bounds.stopTick()));
                        p.setProperty("sourceOriginSeconds",Double.toString(slice.originSeconds()));
                        p.setProperty("readClockResidualMillis",Double.toString(slice.readClockResidualMillis()));
                    }
                    try{save(manifest,p);}
                    catch(IOException ex){notify.accept("Audio catalog update failed; WAV retained at "+wav+": "+ex.getMessage());return null;}
                    if(slice==null){notify.accept("Audio outside recording range or transport not started; original WAV retained at "+wav);return null;}
                    finalized.accept(plan,new Take(wav,plan.name(),slice.tick(),result.frames(),result.rate(),result.complete(),result.failure(),created,slice.from(),slice.to()));
                    notify.accept(result.complete()?"Audio take saved: "+plan.name()+" — use Recording > Translate…":"Incomplete audio take: "+plan.name()+" — "+result.failure()+"; file retained at "+wav);
                    return null;
                },task->Thread.ofPlatform().name("Composer take catalog finalizer").start(task)).exceptionally(ex->{notify.accept("Audio placement failed; original WAV retained at "+wav+": "+ex);return null;});
            }
        }catch(IOException|RuntimeException ex){abort("Recording start failed: "+ex);throw ex;}
    }
    StudioPcm.Level inputLevel(UUID target){
        double peak=0,rms=0;boolean found=false;
        for(var a:active)if(a.targets().contains(target)){found=true;var level=a.handle().level();if(level!=null&&System.nanoTime()-level.nanos()<250_000_000L){peak=Math.max(peak,level.peak());rms=Math.max(rms,level.rms());}}
        if(!found)return null;
        double p=Math.max(-120,20*Math.log10(Math.max(peak,1e-6))),r=Math.max(-120,20*Math.log10(Math.max(rms,1e-6)));
        return new StudioPcm.Level(p,p,r,r);
    }
    void transportStarted(StudioAudio.StartClock started){
        if(window!=null)clock=Objects.requireNonNull(started);
    }
    void stop(long at){
        StudioCaptureWindow.Bounds bounds=window==null||clock==null?null:new StudioCaptureWindow.Bounds(tempo,range.start(),Math.clamp(at,range.start(),range.end()),clock.tick(),clock.nanos());
        finish(null,bounds);
    }
    void abort(String reason){finish(reason,null);}
    private void finish(String reason,StudioCaptureWindow.Bounds bounds){
        for(var take:active)take.device().endRawTake(take.handle(),reason);
        active.clear();
        var pass=window;window=null;clock=null;tempo=null;range=null;
        if(pass!=null)pass.complete(bounds);
    }
    record CatalogEntry(Path path,String state,String project,String tracks,boolean archived,long bytes,boolean referenced){
        @Override public String toString(){
            return (archived?"[Archived] ":"")+(referenced?"[In project] ":"")+state+" — "+path.getFileName();
        }
    }
    private Path sidecar(Path wav){
        String name=wav.getFileName().toString();
        return wav.resolveSibling(name.substring(0,name.length()-4)+".properties");
    }
    private Path checkedWav(Path wav)throws IOException{
        Path p=wav.toAbsolutePath().normalize();
        if(!directory.toAbsolutePath().normalize().equals(p.getParent())||!p.getFileName().toString().endsWith(".wav")||
            !Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IOException("Not an original catalog WAV");
        return p;
    }
    private Properties metadata(Path wav)throws IOException{
        var p=new Properties();Path manifest=sidecar(wav);
        if(Files.exists(manifest,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isRegularFile(manifest,LinkOption.NOFOLLOW_LINKS)||Files.size(manifest)>1024*1024)
                throw new IOException("Invalid take metadata");
            try(var in=Files.newInputStream(manifest)){p.load(in);}
        }
        return p;
    }
    List<CatalogEntry> inventory(Set<String> projectSources)throws IOException{
        if(!Files.isDirectory(directory))return List.of();
        var referenced=new HashSet<Path>();for(String raw:projectSources)referenced.add(Path.of(raw).toAbsolutePath().normalize());
        var entries=new ArrayList<CatalogEntry>();
        try(var files=Files.list(directory)){
            for(var wav:files.filter(p->p.getFileName().toString().endsWith(".wav")&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).sorted().toList()){
                try{
                    var p=metadata(wav);entries.add(new CatalogEntry(wav,p.getProperty("state","orphan"),p.getProperty("projectName","Unknown"),p.getProperty("trackNames","Unknown"),
                        Boolean.parseBoolean(p.getProperty("archived","false")),Files.size(wav),referenced.contains(wav.toAbsolutePath().normalize())));
                }catch(IOException|IllegalArgumentException ex){entries.add(new CatalogEntry(wav,"invalid metadata","Unknown","Unknown",false,Files.size(wav),referenced.contains(wav.toAbsolutePath().normalize())));}
            }
        }
        return List.copyOf(entries);
    }
    void archive(Path wav,boolean value)throws IOException{
        wav=checkedWav(wav);var p=metadata(wav);String state=p.getProperty("state","");
        if(!state.equals("ready")&&!state.equals("incomplete")&&!state.equals("unplaced"))
            throw new IOException("Recover interrupted recordings before archiving");
        // This is a catalog filter, not a move/delete. Other projects and undo
        // snapshots can continue opening the exact same WAV.
        p.setProperty("archived",Boolean.toString(value));save(sidecar(wav),p);
    }
    Take recover(Path wav,UUID track,long tick,String projectName,String trackName)throws IOException{
        wav=checkedWav(wav);
        if(tick<0||tick>=StudioProject.MAX_TICK)throw new IOException("Invalid recovery arrangement position");
        var old=metadata(wav);String state=old.getProperty("state","orphan");
        if(state.equals("ready")||state.equals("incomplete"))throw new IOException("Recording is already finalized; add it from the catalog");
        long created=System.currentTimeMillis();String name=old.getProperty("name","Recovered audio");
        Path output=directory.resolve(fileStem(projectName,trackName,"Recovered "+name,created,UUID.randomUUID())+".wav");
        var recovered=StudioAudioRecovery.recover(wav,output);
        var p=new Properties();p.setProperty("state","incomplete");p.setProperty("failure","Recovered recording; original timing is unknown. Align manually.");
        p.setProperty("name","Recovered "+name);p.setProperty("projectName",projectName);p.setProperty("trackNames",trackName);p.setProperty("tracks",track.toString());
        p.setProperty("startTick",Long.toString(tick));p.setProperty("rate",Integer.toString(recovered.rate()));p.setProperty("bits",Integer.toString(recovered.bits()));
        p.setProperty("frames",Long.toString(recovered.frames()));p.setProperty("from","0");p.setProperty("to",Long.toString(recovered.frames()));
        p.setProperty("createdMillis",Long.toString(created));p.setProperty("recoveredFrom",wav.toString());save(sidecar(output),p);
        return new Take(output,p.getProperty("name"),tick,recovered.frames(),recovered.rate(),false,p.getProperty("failure"),created);
    }
    Take catalogTake(Path wav,long tick)throws IOException{
        wav=checkedWav(wav);var p=metadata(wav);String state=p.getProperty("state","");
        if(!state.equals("ready")&&!state.equals("incomplete"))throw new IOException("Recover this recording first");
        try{
            long frames=Long.parseLong(p.getProperty("frames","0"));int rate=Integer.parseInt(p.getProperty("rate","0"));
            long from=Long.parseLong(p.getProperty("from","0")),to=Long.parseLong(p.getProperty("to",Long.toString(frames)));
            long created=Long.parseLong(p.getProperty("createdMillis",Long.toString(Files.getLastModifiedTime(wav).toMillis())));
            return new Take(wav,p.getProperty("name","Audio"),tick,frames,rate,state.equals("ready"),p.getProperty("failure"),created,from,to);
        }catch(IllegalArgumentException ex){throw new IOException("Invalid recorded take metadata",ex);}
    }
    List<Take> forTrack(UUID target)throws IOException{
        if(!Files.isDirectory(directory))return List.of();
        var result=new ArrayList<Take>();
        try(var paths=Files.list(directory)){
            for(Path manifest:paths.filter(p->p.getFileName().toString().endsWith(".properties")).sorted(Comparator.reverseOrder()).toList()){
                try{
                    var p=new Properties();try(var in=Files.newInputStream(manifest)){p.load(in);}
                    if(!Arrays.asList(p.getProperty("tracks","").split(",")).contains(target.toString()))continue;
                    String state=p.getProperty("state","");if(!state.equals("ready")&&!state.equals("incomplete"))continue;
                    if(Boolean.parseBoolean(p.getProperty("archived","false")))continue;
                    String name=manifest.getFileName().toString();
                    Path wav=manifest.resolveSibling(name.substring(0,name.length()-11)+".wav");
                    long frames=Long.parseLong(p.getProperty("frames","0")),tick=Long.parseLong(p.getProperty("startTick","-1"));int rate=Integer.parseInt(p.getProperty("rate","0"));
                    if(frames<=0||rate<=0||tick<0||!Files.isRegularFile(wav))continue;
                    long created=Long.parseLong(p.getProperty("createdMillis",Long.toString(Files.getLastModifiedTime(manifest).toMillis())));
                    long from=Long.parseLong(p.getProperty("from","0")),to=Long.parseLong(p.getProperty("to",Long.toString(frames)));
                    result.add(new Take(wav,p.getProperty("name","Audio"),tick,frames,rate,state.equals("ready"),p.getProperty("failure"),created,from,to));
                }catch(IOException|IllegalArgumentException ignored){/* Individual corrupt sidecars do not hide other takes. */}
            }
        }
        result.sort(Comparator.comparingLong(Take::createdMillis).thenComparing(Take::name));return List.copyOf(result);
    }
}
