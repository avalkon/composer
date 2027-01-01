package com.digero.maestro.guitar;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.concurrent.CancellationException;

/** File-based, noncausal (centred analysis windows) pitch transcription.
 * Original Java DSP; no models, native libraries or audio-device access. */
public final class OfflineTranscriber {
    private OfflineTranscriber(){}
    public enum Profile {
        GENERAL("General pitched instrument",23,96), BASS("Bass",23,64), GUITAR("Guitar",35,88), VOICE("Voice / melody",36,84);
        private final String label;final int low,high;
        Profile(String label,int low,int high){this.label=label;this.low=low;this.high=high;}
        @Override public String toString(){return label;}
    }
    public enum Quality {
        BASELINE("Baseline (original)"), ATTACK_REFINED("Refined attacks (experimental)"), PITCH_REFINED("Refined attacks + pitch cleanup (experimental)"), FUNDAMENTAL_REFINED("Fundamental recovery + refined attacks (experimental)");
        private final String label;Quality(String label){this.label=label;}
        @Override public String toString(){return label;}
    }
    public record Settings(Profile profile,boolean polyphonic,int channel,double gate){
        public Settings{Objects.requireNonNull(profile);if(channel<0||channel>=64||!Double.isFinite(gate)||gate<=0||gate>=1)throw new IllegalArgumentException("Invalid translation settings");}
    }
    public record Note(int pitch,int velocity,long startSample,long endSample){
        public Note{if(pitch<0||pitch>127||velocity<1||velocity>127||startSample<0||endSample<=startSample)throw new IllegalArgumentException("Invalid translated note");}
    }
    public record Result(int sampleRate,long sampleCount,List<Note> notes){
        public Result{notes=List.copyOf(notes);}
        public double seconds(long sample){return sample/(double)sampleRate;}
    }
    /** Reads the selected channel only. Java Sound's installed PCM converters
     * are used, not external executables. No source file is written. */
    public static Result translate(Path path,Settings settings,BooleanSupplier cancelled,IntConsumer progress)throws IOException,UnsupportedAudioFileException{
        return translate(path,settings,0,Long.MAX_VALUE,cancelled,progress);
    }
    /** Source-frame bounds are relative to the original native-rate file. */
    public static Result translate(Path path,Settings settings,long from,long to,BooleanSupplier cancelled,IntConsumer progress)throws IOException,UnsupportedAudioFileException{
        return translate(path,settings,from,to,Quality.BASELINE,cancelled,progress);
    }
    public static Result translate(Path path,Settings settings,long from,long to,Quality quality,BooleanSupplier cancelled,IntConsumer progress)throws IOException,UnsupportedAudioFileException{
        Objects.requireNonNull(quality);
        if(quality==Quality.BASELINE)return readRange(path,settings,from,to,cancelled,progress,null,false,false);
        var before=java.nio.file.Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class);
        boolean recover=quality==Quality.FUNDAMENTAL_REFINED;
        int first=(quality==Quality.PITCH_REFINED||recover)?70:80;
        var baseline=readRange(path,settings,from,to,cancelled,p->progress.accept(p*first/100),null,false,recover);
        checkSource(path,before);
        if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new CancellationException();
        if(baseline.notes().isEmpty()){progress.accept(100);return baseline;}
        var refined=readRange(path,settings,from,to,cancelled,p->progress.accept(first+p*20/100),baseline,false,false);
        checkSource(path,before);
        if((quality!=Quality.PITCH_REFINED&&!recover)||refined.notes().isEmpty()){progress.accept(100);return refined;}
        var cleaned=readRange(path,settings,from,to,cancelled,p->progress.accept(90+p/10),refined,true,false);
        checkSource(path,before);return cleaned;
    }
    private static void checkSource(Path path,java.nio.file.attribute.BasicFileAttributes before)throws IOException{
        var after=java.nio.file.Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class);
        if(before.size()!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())||!Objects.equals(before.fileKey(),after.fileKey()))throw new IOException("Source changed during transcription");
    }
    private static Result readRange(Path path,Settings settings,long from,long to,BooleanSupplier cancelled,IntConsumer progress,Result baseline,boolean pitchCleanup,boolean recover)throws IOException,UnsupportedAudioFileException{
        if(from<0||to<=from)throw new IllegalArgumentException("Invalid audio range");
        try(var original=AudioSystem.getAudioInputStream(path.toFile())){
            var f=original.getFormat();int channels=f.getChannels(),rate=Math.round(f.getSampleRate());
            if(settings.channel()>=channels||channels<1||channels>64)throw new IllegalArgumentException("Selected channel is not present in the audio file");
            int factor=switch(rate){case 22050,24000->1;case 44100,48000->2;case 88200,96000->4;default->throw new IllegalArgumentException("Use PCM audio at 22.05, 24, 44.1, 48, 88.2 or 96 kHz");};
            var pcm=new AudioFormat(rate,16,channels,true,false);
            if(!AudioSystem.isConversionSupported(pcm,f))throw new IllegalArgumentException("Unsupported audio encoding; convert to PCM WAV first");
            try(var decoded=AudioSystem.getAudioInputStream(pcm,original)){
                long length=original.getFrameLength();
                if(length>=0){to=Math.min(to,length);if(from>=to){if(from==0&&length==0)return new Result(rate/factor,0,List.of());throw new EOFException("Audio range is outside source");}}
                long remaining=Math.multiplyExact(from,(long)pcm.getFrameSize());
                while(remaining>0){if(cancelled.getAsBoolean())throw new CancellationException();long skipped=decoded.skip(remaining);if(skipped<=0)throw new EOFException("Cannot seek to audio range");remaining-=skipped;}
                long count=to==Long.MAX_VALUE?AudioSystem.NOT_SPECIFIED:to-from;
                try(var selected=new AudioInputStream(decoded,pcm,count)){
                    var samples=new Samples(selected,channels,settings.channel(),factor);
                    if(baseline!=null){
                        if(baseline.sampleRate()!=rate/factor)throw new IOException("Source sample rate changed during transcription");
                        return pitchCleanup?OfflinePitchRefiner.refine(baseline,samples::next,settings.gate(),cancelled,progress):OfflineAttackRefiner.refine(baseline,samples::next,settings.gate(),cancelled,progress);
                    }
                    return new Analyzer(rate/factor,settings,cancelled,progress,recover).run(samples,count<0?-1:Math.ceilDiv(count,factor));
                }
            }
        }
    }
    private static final class Samples {
        final AudioInputStream stream;final byte[] bytes;final int stride,offset,factor;
        int at,limit;long count;
        Samples(AudioInputStream stream,int channels,int channel,int factor){this.stream=stream;stride=channels*2;offset=channel*2;this.factor=factor;bytes=new byte[stride*2048];}
        double next()throws IOException{
            double sum=0;int n=0;
            while(n<factor){
                if(at==limit){limit=stream.read(bytes);at=0;if(limit<0){limit=0;break;}if(limit==0)continue;if(limit%stride!=0)throw new EOFException("Incomplete PCM frame");}
                int i=at+offset;sum+=(short)((bytes[i]&255)|(bytes[i+1]<<8))/32768.0;at+=stride;n++;
            }
            if(n==0)return Double.NaN;
            count++;return sum/n;
        }
    }
    private static final class Analyzer {
        static final int WINDOW=4096,SHORT=2048,HOP=256,FFT=16384,CONFIRM=5,RELEASE=4;
        final int rate;final Settings settings;final boolean recover;final BooleanSupplier cancelled;final IntConsumer progress;
        final double[] ring=new double[WINDOW],frame=new double[WINDOW],longWin=window(WINDOW),shortWin=window(SHORT),re=new double[FFT],im=new double[FFT],longMag=new double[FFT/2],shortMag=new double[FFT/2],strength=new double[128];
        final int[] seen=new int[128],missing=new int[128];final long[] first=new long[128],last=new long[128];final double[] peak=new double[128];final boolean[] active=new boolean[128];
        final double[] yin=new double[1000];
        final List<Note> notes=new ArrayList<>();int cursor,percent=-1;boolean eof;double previous,dc;
        record Peak(double hz,double amplitude,int pitch){}
        Analyzer(int rate,Settings s,BooleanSupplier c,IntConsumer p,boolean recover){this.rate=rate;settings=s;cancelled=c;progress=p;this.recover=recover;}
        static double[] window(int n){double[] w=new double[n];for(int i=0;i<n;i++)w[i]=.5-.5*Math.cos(2*Math.PI*i/(n-1));return w;}
        void push(Samples in)throws IOException{
            double x=eof?Double.NaN:in.next();if(Double.isNaN(x)){eof=true;x=0;}
            dc=x-previous+.995*dc;previous=x;ring[cursor]=dc;cursor=(cursor+1)%WINDOW;
        }
        Result run(Samples in,long total)throws IOException{
            // Zero pad before the source. The first decision is centred on sample zero;
            // future samples are already available, unlike the live detector.
            cursor=WINDOW/2;for(int i=0;i<WINDOW/2;i++)push(in);
            long centre=0;
            while(!eof||centre<in.count){
                if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new CancellationException();
                for(int i=0;i<WINDOW;i++)frame[i]=ring[(cursor+i)%WINDOW];
                analyse();update(centre);
                if(total>0){int p=(int)Math.min(99,centre*100.0/total);if(p!=percent){percent=p;progress.accept(p);}}
                centre+=HOP;for(int i=0;i<HOP;i++)push(in);
            }
            for(int n=settings.profile.low;n<=settings.profile.high;n++)if(active[n])finish(n,in.count);
            var result=new ArrayList<Note>();for(Note n:notes)if(n.startSample()<in.count){long end=Math.min(in.count,n.endSample());if(end>n.startSample())result.add(new Note(n.pitch(),n.velocity(),n.startSample(),end));}
            result.sort(Comparator.comparingLong(Note::startSample).thenComparingInt(Note::pitch));progress.accept(100);return new Result(rate,in.count,result);
        }
        double hz(int n){return 440*Math.pow(2,(n-69)/12.0);}
        int pitch(double hz){return (int)Math.round(69+12*Math.log(hz/440)/Math.log(2));}
        void spectrum(double[] w,double[] mag,int hi){
            Arrays.fill(re,0);Arrays.fill(im,0);int start=(WINDOW-w.length)/2;
            for(int i=0;i<w.length;i++)re[i]=frame[start+i]*w[i];fft(re,im);
            for(int i=0;i<=hi+1;i++)mag[i]=Math.hypot(re[i],im[i])*4/w.length;
        }
        double at(double[] mag,double f){double b=f*FFT/rate;int i=(int)b;return mag[i]*(1-b+i)+mag[i+1]*(b-i);}
        static boolean harmonic(double root,double other){int h=(int)Math.round(other/root);return h>=2&&h<=12&&Math.abs(other-h*root)<=Math.max(1.2,other*.018);}
        double periodic(){
            int min=Math.max(2,(int)(rate/hz(settings.profile.high+1))),max=Math.min(yin.length-2,(int)(rate/hz(settings.profile.low-1))),span=2048-max-1,start=(WINDOW-2048)/2;
            double cumulative=0;yin[0]=1;
            for(int lag=1;lag<=max+1;lag++){
                double d=0;for(int i=0;i<span;i++){double q=frame[start+i]-frame[start+i+lag];d+=q*q;}
                cumulative+=d;yin[lag]=cumulative>0?lag*d/cumulative:1;
            }
            for(int lag=min;lag<=max;lag++)if(yin[lag]<.13){while(lag<max&&yin[lag+1]<yin[lag])lag++;double a=yin[lag-1],b=yin[lag],c=yin[lag+1],d=a-2*b+c;return rate/(lag+(Math.abs(d)<1e-12?0:Math.max(-.5,Math.min(.5,.5*(a-c)/d))));}
            return 0;
        }
        void analyse(){
            Arrays.fill(strength,0);double energy=0;for(int i=WINDOW/2-HOP;i<WINDOW/2+HOP;i++)energy+=frame[i]*frame[i];
            if(Math.sqrt(energy/(2*HOP))<settings.gate())return;
            int lo=Math.max(2,(int)(hz(settings.profile.low-1)*FFT/rate)),hi=Math.min(FFT/2-3,(int)(hz(settings.profile.high)*5*FFT/rate));
            spectrum(longWin,longMag,hi);spectrum(shortWin,shortMag,hi);
            double max=0,shortMax=0;for(int i=lo;i<=hi;i++){max=Math.max(max,longMag[i]);shortMax=Math.max(shortMax,shortMag[i]);}
            List<Peak> peaks=new ArrayList<>();double floor=Math.max(settings.gate()*.55,max*.16);
            for(int i=lo;i<=hi;i++)if(longMag[i]>=floor&&longMag[i]>longMag[i-1]&&longMag[i]>=longMag[i+1]){
                double a=Math.log(Math.max(1e-12,longMag[i-1])),b=Math.log(longMag[i]),c=Math.log(Math.max(1e-12,longMag[i+1]));double d=a-2*b+c;
                double f=(i+(Math.abs(d)<1e-12?0:Math.max(-.5,Math.min(.5,.5*(a-c)/d))))*rate/FFT;
                peaks.add(new Peak(f,longMag[i],pitch(f)));
            }
            double period=periodic();int periodic=period>0?pitch(period):-1;
            if(periodic>=settings.profile.low&&periodic<=settings.profile.high){
                double total=0,explained=0;for(Peak p:peaks){double e=p.amplitude()*p.amplitude();total+=e;if(Math.abs(p.hz()-Math.round(p.hz()/period)*period)<=Math.max(1.5,p.hz()*.024))explained+=e;}
                if(total>0&&explained>=total*.96&&(at(shortMag,period)>=Math.max(settings.gate()*.7,shortMax*.12)||recover&&missingFundamental(period,peaks,total,explained,shortMax))){
                    strength[periodic]=Math.sqrt(total/2);return;
                }
            }
            List<Peak> roots=new ArrayList<>();int best=-1;double bestScore=0;
            for(Peak p:peaks){int n=p.pitch();if(n<settings.profile.low||n>settings.profile.high||Math.abs(12*Math.log(p.hz()/hz(n))/Math.log(2))>.42)continue;
                if(roots.stream().anyMatch(r->harmonic(r.hz(),p.hz())))continue;
                boolean owned=false;
                for(int low=settings.profile.low;low<n;low++)if(active[low]&&harmonic(hz(low),p.hz())&&at(shortMag,hz(low))>=Math.max(settings.gate(),shortMax*.15)&&at(shortMag,3*hz(low))>=shortMax*.12){owned=true;break;}
                if(owned&&!active[n])continue;
                double recent=at(shortMag,p.hz());if(recent<Math.max(settings.gate()*.55,shortMax*.18)||recent<p.amplitude()*.45)continue;
                int bin=(int)Math.round(p.hz()*FFT/rate);boolean independent=false;
                for(int i=Math.max(lo,bin-2);i<=Math.min(hi,bin+2);i++)if(shortMag[i]>shortMag[i-1]&&shortMag[i]>=shortMag[i+1]){
                    double a=Math.log(Math.max(1e-12,shortMag[i-1])),b=Math.log(shortMag[i]),c=Math.log(Math.max(1e-12,shortMag[i+1])),d=a-2*b+c;
                    double f=(i+(Math.abs(d)<1e-12?0:Math.max(-.5,Math.min(.5,.5*(a-c)/d))))*rate/FFT;
                    if(pitch(f)==n)independent=true;
                }
                if(!independent&&!active[n]&&!(n<35&&recent>=shortMax*.5&&at(shortMag,2*p.hz())>=shortMax*.3))continue;
                double power=p.amplitude()*p.amplitude();int partials=0;
                for(Peak q:peaks)if(harmonic(p.hz(),q.hz())&&roots.stream().noneMatch(r->harmonic(r.hz(),q.hz()))){power+=q.amplitude()*q.amplitude();partials++;}
                if(partials==0&&p.amplitude()<max*.50)continue;
                roots.add(p);double score=Math.sqrt(power/2);strength[n]=Math.max(strength[n],score);
                if(score>bestScore){best=n;bestScore=score;}
                if(roots.size()>=8)break;
            }
            if(!settings.polyphonic()){Arrays.fill(strength,0);if(best>=0)strength[best]=bestScore;}
        }
        /** Strong second, third and fourth partials support the YIN period even when the
         * fundamental bin is weak. Even-only partials do not justify a
         * suboctave; require strong agreement in both centred windows. */
        boolean missingFundamental(double period,List<Peak> peaks,double total,double explained,double shortMax){
            if(explained<total*.985||Math.sqrt(total/2)<settings.gate()*4)return false;
            int root=pitch(period);
            // A fading established upper note is not a new subharmonic attack.
            if(!active[root])for(int h=2;h<=6;h++){int upper=pitch(period*h);if(upper<128&&active[upper])return false;}
            int mask=0;double power=0;
            for(int h=2;h<=6;h++){
                double f=period*h;Peak match=null;
                for(var p:peaks)if(Math.abs(p.hz()-f)<=Math.max(1.0,f*.012)&&(match==null||p.amplitude()>match.amplitude()))match=p;
                if(match==null||match.amplitude()<Math.max(settings.gate(),Math.sqrt(total)*.18))continue;
                double shortAmp=at(shortMag,match.hz());
                if(shortAmp<Math.max(settings.gate(),shortMax*.12)||shortAmp<match.amplitude()*.55)continue;
                mask|=1<<h;power+=match.amplitude()*match.amplitude();
            }
            int required=(1<<2)|(1<<3)|(1<<4);
            return (mask&required)==required&&power>=total*.80;
        }
        void update(long centre){
            long boundary=Math.max(0,centre-HOP/2);
            for(int n=settings.profile.low;n<=settings.profile.high;n++){
                if(strength[n]>0){missing[n]=0;if(seen[n]==0&&!active[n]){first[n]=boundary;peak[n]=0;}seen[n]=Math.min(CONFIRM,seen[n]+1);peak[n]=Math.max(peak[n],strength[n]);last[n]=centre+HOP/2;if(seen[n]>=CONFIRM)active[n]=true;}
                else{seen[n]=0;if(active[n]&&++missing[n]>=RELEASE)finish(n,last[n]);else if(!active[n])peak[n]=0;}
            }
        }
        void finish(int n,long end){int v=(int)Math.round(127*Math.sqrt(Math.min(1,peak[n]/.12)));if(end>first[n])notes.add(new Note(n,Math.max(1,v),first[n],end));active[n]=false;seen[n]=missing[n]=0;peak[n]=0;}
        static void fft(double[] re,double[] im){int n=re.length;for(int i=1,j=0;i<n;i++){int b=n>>1;for(;(j&b)!=0;b>>=1)j^=b;j^=b;if(i<j){double v=re[i];re[i]=re[j];re[j]=v;}}
            for(int size=2;size<=n;size<<=1){double angle=-2*Math.PI/size,wr=Math.cos(angle),wi=Math.sin(angle);for(int start=0;start<n;start+=size){double r=1,q=0;for(int j=0;j<size/2;j++){int a=start+j,b=a+size/2;double tr=r*re[b]-q*im[b],ti=r*im[b]+q*re[b];re[b]=re[a]-tr;im[b]=im[a]-ti;re[a]+=tr;im[a]+=ti;double next=r*wr-q*wi;q=r*wi+q*wr;r=next;}}}}
    }
}
