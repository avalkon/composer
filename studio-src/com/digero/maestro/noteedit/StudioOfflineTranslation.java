package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.OfflineTranscriber;
import com.digero.maestro.guitar.BasicPitchTranscriber;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutionException;

/** Offline file translation is a separate, non-destructive operation. */
final class StudioOfflineTranslation {
    record Take(Path source,OfflineTranscriber.Result result){}
    private static boolean neural(Object method){return method instanceof BasicPitchTranscriber.Mode;}
    private static final String BUNDLED="Bundled Basic Pitch 0.4.0";
    private static double preference(java.util.prefs.Preferences prefs,String key,double fallback,double min,double max){
        double value=prefs.getDouble(key,fallback);return Double.isFinite(value)&&value>=min&&value<=max?value:fallback;
    }
    private static String methodKey(Object method){
        return method instanceof BasicPitchTranscriber.Mode mode?"bp:"+mode.name():"native:"+((OfflineTranscriber.Quality)method).name();
    }
    // The comparison runner still enumerates every algorithm. This picker is
    // deliberately independent of enum order and of historical mode labels.
    private static final BasicPitchTranscriber.Mode LATEST=BasicPitchTranscriber.Mode.LOCAL_STEPS;
    static JComboBox<Object> methodChooser(String saved){
        var box=new JComboBox<>(new Object[]{OfflineTranscriber.Quality.BASELINE,
                OfflineTranscriber.Quality.FUNDAMENTAL_REFINED,BasicPitchTranscriber.Mode.NEURAL,LATEST});
        box.setRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus){
                String label=value==OfflineTranscriber.Quality.BASELINE?"Baseline"
                        :value==OfflineTranscriber.Quality.FUNDAMENTAL_REFINED?"Fundamental Recovery + Refined Attacks"
                        :value==BasicPitchTranscriber.Mode.NEURAL?"Basic Pitch (ONNX, original)"
                        :"Basic Pitch (ONNX, latest)";
                return super.getListCellRendererComponent(list,label,index,selected,focus);
            }
        });
        // Migrate a retired preference within its engine family. Only write
        // the new key when the user actually starts a translation.
        box.setSelectedItem(saved.startsWith("native:")?OfflineTranscriber.Quality.FUNDAMENTAL_REFINED:LATEST);
        for(int i=0;i<box.getItemCount();i++)if(methodKey(box.getItemAt(i)).equals(saved))box.setSelectedIndex(i);
        return box;
    }
    private StudioOfflineTranslation(){}
    static Take choose(Component owner,String destination){return choose(owner,destination,null);}
    static Take choose(Component owner,String destination,Path initial){return choose(owner,destination,initial,0,Long.MAX_VALUE);}
    static Take choose(Component owner,String destination,Path initial,long from,long to){
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),"Translate audio",Dialog.ModalityType.APPLICATION_MODAL);
        var source=new JTextField(32);source.setEditable(false);
        var browse=new JButton("Browse…");
        var prefs=java.util.prefs.Preferences.userNodeForPackage(StudioOfflineTranslation.class);
        var comparison=new BasicPitchTranscriber.Comparison();
        var profile=new JComboBox<>(OfflineTranscriber.Profile.values());
        try{profile.setSelectedItem(OfflineTranscriber.Profile.valueOf(prefs.get("translateProfile","GENERAL")));}catch(IllegalArgumentException ignored){}
        var quality=methodChooser(prefs.get("translateMethod",""));
        var poly=new JCheckBox("Allow overlapping pitches",prefs.getBoolean("translatePoly",true));
        var channel=new JSpinner(new SpinnerNumberModel(initial!=null?1:(int)preference(prefs,"translateChannel",1,1,64),1,64,1));
        var gate=new JSpinner(new SpinnerNumberModel(preference(prefs,"translateGate",.008,.001,.2),.001,.2,.001));
        gate.setToolTipText("Waveform gate; in recording-adaptive mode this is the reference, with effective gate limited to half to twice this value. Other methods use it unchanged.");
        var amplitude=new JSpinner(new SpinnerNumberModel(preference(prefs,"translateAmplitude",.50,0,1),0.0,1.0,.05));
        amplitude.setToolTipText("Minimum mean neural note activation (reference threshold in adaptive/spectral modes), not calibrated confidence; 0 disables admission filtering.");
        var minimum=new JSpinner(new SpinnerNumberModel(preference(prefs,"translateMinimum",127.7,0,2000),0.0,2000.0,10.0));
        String custom=prefs.get("basicPitchExplicitModel","");
        if(!custom.isEmpty())try{if(!java.nio.file.Files.isRegularFile(Path.of(custom)))custom="";}catch(IllegalArgumentException ex){custom="";}
        var model=new JTextField(custom.isEmpty()?BUNDLED:custom,32);
        model.setEditable(false);var selectModel=new JButton("Browse…");var bundled=new JButton("Use bundled");
        var modelRow=new JPanel(new BorderLayout(4,0));modelRow.add(model);
        var modelButtons=new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));modelButtons.add(selectModel);modelButtons.add(bundled);modelRow.add(modelButtons,BorderLayout.EAST);
        var neuralControls=new JComponent[]{model,selectModel,bundled,amplitude,minimum};
        Runnable enableMethod=()->{
            Object selected=quality.getSelectedItem();
            boolean neural=neural(selected);
            boolean latest=selected==LATEST;
            quality.setToolTipText(latest?"Refines attacks and recovers short pitch changes in polyphonic Guitar and General."
                    :neural?"Transcribes directly with the original Basic Pitch model."
                    :selected==OfflineTranscriber.Quality.BASELINE?"Uses the original waveform detector."
                    :"Refines note attacks and checks for weak fundamental pitches.");
            minimum.setToolTipText(latest?"Primary minimum. Guitar and General can recover shorter pitch transitions when overlap is enabled."
                    :"Minimum duration for the Basic Pitch decoder.");
            for(var c:neuralControls)c.setEnabled(neural);
            gate.setEnabled(quality.getSelectedItem()!=BasicPitchTranscriber.Mode.NEURAL);
        };
        enableMethod.run();
        var status=new JLabel("Choose a dry PCM WAV file. Original audio remains unchanged.");
        var progress=new JProgressBar(0,100);progress.setStringPainted(true);
        var translate=new JButton("Translate");translate.setEnabled(false);
        var apply=new JButton("Insert MIDI clip");apply.setEnabled(false);
        var close=new JButton("Cancel");
        var path=new Path[]{initial};var result=new Take[1];var accepted=new Take[1];
        if(initial!=null){source.setText(initial.toString());browse.setEnabled(false);translate.setEnabled(true);status.setText("Recorded mono audio — ready to translate.");channel.setEnabled(false);}
        @SuppressWarnings("unchecked")
        SwingWorker<OfflineTranscriber.Result,Integer>[] worker=new SwingWorker[1];
        Runnable invalidate=()->{result[0]=null;apply.setEnabled(false);progress.setValue(0);};
        browse.addActionListener(e->{
            var chooser=new JFileChooser();chooser.setFileFilter(new FileNameExtensionFilter("PCM WAV / AIFF audio","wav","wave","aif","aiff"));
            if(chooser.showOpenDialog(dialog)==JFileChooser.APPROVE_OPTION){comparison.clear();path[0]=chooser.getSelectedFile().toPath();source.setText(path[0].toString());invalidate.run();translate.setEnabled(true);status.setText("Ready to translate.");}
        });
        profile.addActionListener(e->invalidate.run());quality.addActionListener(e->{invalidate.run();enableMethod.run();});poly.addActionListener(e->invalidate.run());
        amplitude.addChangeListener(e->invalidate.run());minimum.addChangeListener(e->invalidate.run());
        selectModel.addActionListener(e->{
            var chooser=new JFileChooser();chooser.setFileFilter(new FileNameExtensionFilter("Basic Pitch ONNX model","onnx"));
            if(chooser.showOpenDialog(dialog)==JFileChooser.APPROVE_OPTION){
                model.setText(chooser.getSelectedFile().getAbsolutePath());prefs.put("basicPitchExplicitModel",model.getText());invalidate.run();
            }
        });
        bundled.addActionListener(e->{model.setText(BUNDLED);prefs.remove("basicPitchExplicitModel");invalidate.run();});
        channel.addChangeListener(e->{comparison.clear();invalidate.run();});gate.addChangeListener(e->invalidate.run());
        Runnable cancel=()->{if(worker[0]!=null){worker[0].cancel(true);worker[0]=null;}dialog.dispose();};
        close.addActionListener(e->cancel.run());
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){cancel.run();}});
        translate.addActionListener(e->{
            if(path[0]==null||worker[0]!=null)return;
            try{channel.commitEdit();gate.commitEdit();amplitude.commitEdit();minimum.commitEdit();}catch(java.text.ParseException ex){status.setText("Invalid translation settings.");return;}
            final Path file=path[0];
            final var settings=new OfflineTranscriber.Settings((OfflineTranscriber.Profile)profile.getSelectedItem(),poly.isSelected(),(Integer)channel.getValue()-1,((Number)gate.getValue()).doubleValue());
            final var method=quality.getSelectedItem();
            final boolean neural=neural(method);
            final Path modelPath;
            try{modelPath=neural&&!BUNDLED.equals(model.getText())?Path.of(model.getText()):null;}catch(IllegalArgumentException ex){status.setText("Invalid model path.");return;}
            final double minAmplitude=((Number)amplitude.getValue()).doubleValue(),minMs=((Number)minimum.getValue()).doubleValue();
            prefs.put("translateMethod",methodKey(method));prefs.put("translateProfile",settings.profile().name());
            prefs.putBoolean("translatePoly",settings.polyphonic());if(initial==null)prefs.putInt("translateChannel",settings.channel()+1);
            prefs.putDouble("translateGate",settings.gate());prefs.putDouble("translateAmplitude",minAmplitude);prefs.putDouble("translateMinimum",minMs);
            invalidate.run();status.setText("Analysing audio…");
            for(var c:new JComponent[]{browse,profile,quality,poly,channel,gate,translate,model,selectModel,bundled,amplitude,minimum})c.setEnabled(false);
            worker[0]=new SwingWorker<>(){
                protected OfflineTranscriber.Result doInBackground()throws Exception{
                    if(neural)return comparison.translate(file,settings,from,to,modelPath,minAmplitude,minMs,(BasicPitchTranscriber.Mode)method,this::isCancelled,p->publish(p));
                    return OfflineTranscriber.translate(file,settings,from,to,(OfflineTranscriber.Quality)method,this::isCancelled,p->publish(p));
                }
                protected void process(List<Integer> values){if(worker[0]==this&&!values.isEmpty())progress.setValue(values.getLast());}
                protected void done(){
                    if(worker[0]!=this)return;
                    try{var translated=get();result[0]=new Take(file,translated);progress.setValue(100);
                        status.setText(translated.notes().size()+" notes detected — "+String.format(Locale.ROOT,"%.2f",translated.seconds(translated.sampleCount()))+" seconds."+(neural&&comparison.reusedInference()?" (reused neural analysis)":""));
                        apply.setEnabled(!translated.notes().isEmpty());
                    }catch(Exception ex){Throwable cause=ex instanceof ExecutionException&&ex.getCause()!=null?ex.getCause():ex;status.setText("Translation failed: "+cause.getMessage());}
                    finally{worker[0]=null;for(var c:new JComponent[]{browse,profile,quality,poly,channel,gate,translate})c.setEnabled(true);enableMethod.run();if(initial!=null){browse.setEnabled(false);channel.setEnabled(false);}dialog.pack();}
                }
            };
            worker[0].execute();
        });
        apply.addActionListener(e->{if(result[0]!=null){accepted[0]=result[0];dialog.dispose();}});
        var fields=new JPanel(new GridLayout(0,2,8,6));
        var fileRow=new JPanel(new BorderLayout(4,0));fileRow.add(source);fileRow.add(browse,BorderLayout.EAST);
        fields.add(new JLabel("Source audio file"));fields.add(fileRow);
        fields.add(new JLabel("Analysis profile"));fields.add(profile);
        fields.add(new JLabel("Transcription method"));fields.add(quality);
        fields.add(new JLabel("Pitch tracking"));fields.add(poly);
        fields.add(new JLabel("Input channel (1-based)"));fields.add(channel);
        fields.add(new JLabel("Noise gate (DSP / attack refinement)"));fields.add(gate);
        fields.add(new JLabel("Basic Pitch model (.onnx)"));fields.add(modelRow);
        fields.add(new JLabel("Basic Pitch minimum amplitude"));fields.add(amplitude);
        fields.add(new JLabel("Basic Pitch minimum note (ms)"));fields.add(minimum);
        fields.add(new JLabel(initial==null?"Destination (at current playhead)":"Destination (recorded position)"));fields.add(new JLabel(destination));
        var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(translate);buttons.add(apply);buttons.add(close);
        var bottom=new JPanel(new BorderLayout(4,4));bottom.add(status,BorderLayout.NORTH);bottom.add(progress,BorderLayout.CENTER);bottom.add(buttons,BorderLayout.SOUTH);
        var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));panel.add(fields);panel.add(bottom,BorderLayout.SOUTH);
        dialog.setContentPane(panel);dialog.pack();dialog.setLocationRelativeTo(owner);try{dialog.setVisible(true);return accepted[0];}finally{comparison.close();}
    }
    /** Convert source sample time through the existing project tempo map.
     * No snap, quantize, global input latency or live detector age. Validate
     * the entire take before creating a clip. */
    static StudioProject.Clip insert(StudioProject project,StudioProject.Track track,long start,Take take){
        if(!project.tracks.contains(track)||track.drums||start<0||start>=StudioProject.MAX_TICK)throw new IllegalArgumentException("Choose a melodic destination and valid playhead.");
        var result=take.result();
        if(result.notes().isEmpty())throw new IllegalArgumentException("No translated notes.");
        double anchor=project.secondsAt(start);var notes=new ArrayList<EditableNote>();long end=start;
        for(var n:result.notes()){
            long a=Math.max(start,StudioStats.tickAtSeconds(project,anchor+result.seconds(n.startSample())));
            long b=Math.max(a+1,StudioStats.tickAtSeconds(project,anchor+result.seconds(n.endSample())));
            if(a>=StudioProject.MAX_TICK||b>StudioProject.MAX_TICK)throw new IllegalArgumentException("Translated audio extends beyond the project limit.");
            notes.add(EditableNote.create(n.pitch(),n.velocity(),project.channel(track),a,b));end=Math.max(end,b);
        }
        var clip=project.addClip(track,"Translated — "+take.source().getFileName(),start,end);
        clip.notes.addAll(notes);
        String original=take.source().toAbsolutePath().normalize().toString();
        if(!project.sourcePaths.contains(original))project.sourcePaths.add(original);
        return clip;
    }
}
