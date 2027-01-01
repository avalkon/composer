package com.digero.maestro.noteedit;

import java.awt.*;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.swing.*;

/** Preview counts only. The caller applies the confirmed plan as one note edit. */
final class StudioAttackAlignmentPanel extends JPanel {
    final JSpinner window;
    final JCheckBox together=new JCheckBox("Align across selected tracks");
    private final JLabel counts=new JLabel();
    private StudioAttackAlignment alignment;
    private StudioAttackAlignment.Plan preview;

    StudioAttackAlignmentPanel(StudioTempoMap tempo,Map<StudioProject.Clip,StudioProject.Track> clips,
                               Set<UUID> selection,int initialMs){
        super(new GridLayout(0,1,0,4));
        int max=StudioAttackAlignment.MAX_MS;
        window=new JSpinner(new SpinnerNumberModel(Math.clamp(initialMs,1,max),1,max,1));
        var field=((JSpinner.DefaultEditor)window.getEditor()).getTextField();
        field.setColumns(3);
        field.setFocusLostBehavior(JFormattedTextField.PERSIST);
        if(field.getFormatter() instanceof javax.swing.text.NumberFormatter formatter)
            formatter.setCommitsOnValidEdit(true);
        var row=new JPanel(new FlowLayout(FlowLayout.LEFT,0,0));
        var label=new JLabel("Maximum spread from first to last attack  ");
        label.setLabelFor(window);
        row.add(label);row.add(window);row.add(new JLabel("  ms (1–"+max+")"));
        String scope=!selection.isEmpty()?"Selected notes":clips.size()>1?"Displayed clips":"Current clip";
        add(new JLabel(scope+" • Move each group to its average start time."));
        add(row);
        if(clips.values().stream().distinct().count()>1)add(together);
        add(new JLabel("Note lengths stay fixed. Repeated pitches start a new group."));
        add(counts);
        Runnable index=()->{
            alignment=new StudioAttackAlignment(tempo,clips,selection,together.isSelected());
            refresh();
        };
        window.addChangeListener(e->refresh());
        together.addActionListener(e->index.run());
        index.run();
    }
    int windowMs(){return (Integer)window.getValue();}
    StudioAttackAlignment.Plan preview(){return preview;}
    String summary(){return counts.getText();}
    private void refresh(){
        preview=alignment.plan(windowMs());
        int groups=preview.groups(),notes=preview.moves().size();
        String result=groups==0?"No groups to align":groups+(groups==1?" group":" groups")
            +" • "+notes+(notes==1?" note to move":" notes to move");
        if(preview.blocked()>0)result+=" • "+preview.blocked()+" skipped";
        counts.setText(result);
    }
}
