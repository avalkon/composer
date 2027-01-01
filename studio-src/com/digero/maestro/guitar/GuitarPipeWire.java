package com.digero.maestro.guitar;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Linux PipeWire capture without opening an exclusive ALSA hardware PCM.
 * pw-record registers an unconnected mono stream; the user links the desired
 * physical capture port in a graph manager. Stdout is raw PCM, not a WAV file.
 */
final class GuitarPipeWire implements GuitarCapture.Source {
    static final String NODE_NAME = "Composer Guitar MIDI";
    private static final AudioFormat FORMAT = new AudioFormat(48000, 16, 1, true,
            ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN);
    private static final int ERROR_LIMIT = 4096;
    private final Process process;
    private String route;
    private String nodeDescription=NODE_NAME;
    private final InputStream pcm;
    private final Thread diagnostics, shutdown;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final StringBuilder stderr = new StringBuilder();

    static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux");
    }

    static List<String> command(boolean rawFlag) { return command(rawFlag, "composer-guitar-midi"); }

    static List<String> command(boolean rawFlag, String nodeName) {return command(rawFlag,nodeName,NODE_NAME);}
    private static String jsonString(String s){return s.replace("\\","\\\\").replace("\"","\\\"");}
    static List<String> command(boolean rawFlag,String nodeName,String description) {
        nodeName=jsonString(nodeName);description=jsonString(description);
        var args = new ArrayList<String>();
        // Avoid libc's stdout buffering adding tens of ms when available.
        if (Files.isExecutable(Path.of("/usr/bin/stdbuf"))) args.addAll(List.of("/usr/bin/stdbuf", "-o0"));
        args.add("pw-record");
        if (rawFlag) args.add("--raw");
        args.addAll(List.of("--target=0", "--rate=48000", "--channels=1",
                "--channel-map=mono", "--format=s16", "--latency=10ms",
                "--properties={\"node.name\":\"" + nodeName + "\",\"node.description\":\"" + description
                        + "\",\"application.name\":\"" + description + "\",\"media.name\":\"" + description
                        + "\",\"node.autoconnect\":false,\"stream.dont-remix\":true}",
                "-"));
        return List.copyOf(args);
    }

    static GuitarPipeWire open() throws LineUnavailableException {
        if (!isLinux()) throw new LineUnavailableException("PipeWire capture is available on Linux only.");
        return open((String)null);
    }

    static GuitarPipeWire open(String port) throws LineUnavailableException {
        return open(port,AudioInstrument.GUITAR);
    }
    static GuitarPipeWire open(String port,AudioInstrument instrument) throws LineUnavailableException {
        if (!isLinux()) throw new LineUnavailableException("PipeWire capture is available on Linux only.");
        String prefix=instrument.nodeName();
        String description=instrument.nodeDescription();
        String node=port==null?prefix:prefix+"-"+java.util.UUID.randomUUID();
        return open(port,node,description);
    }
    static GuitarPipeWire open(String port,String node,String description)throws LineUnavailableException{
        if(!isLinux())throw new LineUnavailableException("PipeWire capture is available on Linux only.");
        var source=open(command(hasRawFlag(),node,description));
        source.nodeDescription=description;
        if(port==null)return source;
        try {
            GuitarPipeWirePorts.connect(port, node);
            source.route = port;
            return source;
        } catch (LineUnavailableException ex) { source.close(); throw ex; }
    }

    /** Before 1.6, stdout was raw automatically and --raw did not exist.
     * Newer versions default stdout to an AU container unless --raw is set.
     * Probe the installed tool rather than guessing from the distro version. */
    static boolean helpHasRawFlag(String help) {
        return help.lines().anyMatch(line -> line.strip().matches(".*--raw(?:[=\\s,|].*|$)"));
    }

    private static boolean hasRawFlag() throws LineUnavailableException {
        Process probe = null;
        try {
            probe = new ProcessBuilder("pw-record", "--help").redirectErrorStream(true).start();
            var stream = probe.getInputStream();
            var result = new AtomicReference<String>();
            var error = new AtomicReference<IOException>();
            Thread reader = Thread.ofPlatform().daemon().name("pw-record capability probe").start(() -> {
                try { result.set(new String(stream.readNBytes(65536), StandardCharsets.UTF_8)); }
                catch (IOException ex) { error.set(ex); }
            });
            if (!probe.waitFor(2, TimeUnit.SECONDS))
                throw new IOException("pw-record --help timed out");
            reader.join(500);
            if (reader.isAlive()) throw new IOException("Could not read pw-record --help");
            if (error.get() != null) throw error.get();
            String help = result.get();
            if (probe.exitValue() != 0) throw new IOException("pw-record --help failed: " + help.strip());
            return helpHasRawFlag(help);
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            var failure = new LineUnavailableException("Cannot query pw-record. On Ubuntu install pipewire-bin. " + ex.getMessage());
            failure.initCause(ex); throw failure;
        } finally {
            if (probe != null) {
                if (probe.isAlive()) probe.toHandle().destroyForcibly();
                if (!probe.isAlive()) {
                    try { probe.getInputStream().close(); } catch (IOException ignored) {}
                    try { probe.getOutputStream().close(); } catch (IOException ignored) {}
                    try { probe.getErrorStream().close(); } catch (IOException ignored) {}
                }
            }
        }
    }

    /** Command parameter is package-local for device-free process tests. */
    static GuitarPipeWire open(List<String> command) throws LineUnavailableException {
        Process process;
        try {
            // No shell, no audio file and no stderr mixed into PCM.
            process = new ProcessBuilder(command).start();
        } catch (IOException ex) {
            var failure = new LineUnavailableException("Cannot launch pw-record. On Ubuntu install pipewire-bin and make sure PipeWire is running. " + ex.getMessage());
            failure.initCause(ex); throw failure;
        }
        var source = new GuitarPipeWire(process);
        try {
            // Catch immediate CLI/server errors; don't wait for audio, because
            // an unconnected manual capture may not produce any samples.
            if (process.waitFor(150, TimeUnit.MILLISECONDS))
                throw new LineUnavailableException(source.endMessage());
            return source;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            source.close();
            var failure = new LineUnavailableException("Interrupted starting PipeWire capture.");
            failure.initCause(ex); throw failure;
        } catch (LineUnavailableException ex) {
            source.close(); throw ex;
        }
    }

    private GuitarPipeWire(Process process) {
        this.process = process;
        pcm = process.getInputStream();
        diagnostics = new Thread(this::drainDiagnostics, "Guitar PipeWire stderr");
        diagnostics.setDaemon(true);
        diagnostics.start();
        shutdown = new Thread(this::close, "Close guitar PipeWire process");
        Runtime.getRuntime().addShutdownHook(shutdown);
    }

    private void drainDiagnostics() {
        try (var in = process.getErrorStream()) {
            byte[] bytes = new byte[512];
            for (int n; (n = in.read(bytes)) != -1;) {
                synchronized (stderr) {
                    stderr.append(new String(bytes, 0, n, StandardCharsets.UTF_8));
                    if (stderr.length() > ERROR_LIMIT) stderr.delete(0, stderr.length() - ERROR_LIMIT);
                }
            }
        } catch (IOException ignored) { /* Closing the child also closes stderr. */ }
    }

    private String endMessage() {
        try {
            if (process.waitFor(200, TimeUnit.MILLISECONDS)) diagnostics.join(200);
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        String details;
        synchronized (stderr) { details = stderr.toString().strip(); }
        return "PipeWire capture ended" + (process.isAlive() ? "" : " (exit " + process.exitValue() + ")")
                + (details.isEmpty() ? "." : ": " + details);
    }

    @Override public AudioFormat format() { return FORMAT; }
    @Override public void start() { /* Process is already waiting for the user's graph link. */ }
    @Override public boolean isOpen() { return !closed.get() && process.isAlive(); }

    @Override public int read(byte[] buffer) throws IOException {
        // A pipe can split sample bytes across reads. Fill complete analysis
        // chunks so that a fragment cannot be misinterpreted as a PCM frame.
        int n = pcm.readNBytes(buffer, 0, buffer.length);
        if (n == 0) throw new IOException(endMessage());
        if (n % FORMAT.getFrameSize() != 0) throw new IOException("Incomplete PipeWire PCM frame. " + endMessage());
        return n;
    }

    @Override public String description() { return route == null ? " · PipeWire: patch to " + nodeDescription : " · PipeWire: " + route; }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            // Signal the child before closing its streams; a pending read may
            // otherwise wait indefinitely for a route to be connected.
            if (process.isAlive()) {
                process.toHandle().destroy();
                if (!process.waitFor(400, TimeUnit.MILLISECONDS)) {
                    process.toHandle().destroyForcibly();
                    process.waitFor(400, TimeUnit.MILLISECONDS);
                }
            }
        } catch (InterruptedException ex) {
            process.toHandle().destroyForcibly();
            Thread.currentThread().interrupt();
        } finally {
            if (!process.isAlive()) {
                try { pcm.close(); } catch (IOException ignored) {}
                try { process.getOutputStream().close(); } catch (IOException ignored) {}
                try { process.getErrorStream().close(); } catch (IOException ignored) {}
            }
            try { Runtime.getRuntime().removeShutdownHook(shutdown); }
            catch (IllegalStateException ignored) { /* Already shutting down. */ }
        }
    }
}
