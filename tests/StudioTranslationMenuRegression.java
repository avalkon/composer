package com.digero.maestro.noteedit;

import com.digero.maestro.guitar.BasicPitchTranscriber.Mode;
import com.digero.maestro.guitar.OfflineTranscriber.Quality;
import javax.swing.*;

public final class StudioTranslationMenuRegression {
    private static void check(String key,Object expected){
        var box=StudioOfflineTranslation.methodChooser(key);
        Object[] visible={Quality.BASELINE,Quality.FUNDAMENTAL_REFINED,Mode.NEURAL,Mode.LOCAL_STEPS};
        if(box.getItemCount()!=visible.length||box.getSelectedItem()!=expected)throw new AssertionError("Method preference "+key);
        for(int i=0;i<visible.length;i++)if(box.getItemAt(i)!=visible[i])throw new AssertionError("Unexpected method "+i);
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            check("",Mode.LOCAL_STEPS);
            check("native:BASELINE",Quality.BASELINE);
            check("native:ATTACK_REFINED",Quality.FUNDAMENTAL_REFINED);
            check("native:PITCH_REFINED",Quality.FUNDAMENTAL_REFINED);
            check("native:FUNDAMENTAL_REFINED",Quality.FUNDAMENTAL_REFINED);
            check("bp:NEURAL",Mode.NEURAL);
            check("bp:SHORT_TRANSITIONS",Mode.LOCAL_STEPS);
            check("bp:REPEAT_TIMING",Mode.LOCAL_STEPS);
            check("bp:LOCAL_STEPS",Mode.LOCAL_STEPS);
            check("bp:PITCH_TRAJECTORIES",Mode.LOCAL_STEPS);
        });
        System.out.println("StudioTranslationMenuRegression passed");
    }
}
