package com.digero.maestro.guitar;

import javax.sound.midi.ShortMessage;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Experimental streaming guitar tracker. All state belongs to one audio thread. */
final class StatefulGuitarTracker {
    static final int HOP=256, LENGTH=2048, FFT=8192, MIN=35, MAX=88;
    record Options(double tuningCents, double fullVelocityRms, double velocityCurve,
                   int singleAttack, int chordAttack, int release, double retriggerRatio) {
        static final Options DEFAULT=new Options(0,.12,.5,3,6,3,2);
        Options {
            if (!Double.isFinite(tuningCents)||Math.abs(tuningCents)>100||!Double.isFinite(fullVelocityRms)||fullVelocityRms<=0||fullVelocityRms>1
                ||!Double.isFinite(velocityCurve)||velocityCurve<.25||velocityCurve>4||singleAttack<1||singleAttack>12||chordAttack<1||chordAttack>12
                ||release<1||release>20||!Double.isFinite(retriggerRatio)||retriggerRatio<1.2||retriggerRatio>10)
                throw new IllegalArgumentException("Invalid stateful tracking settings");
        }
    }
    private record Peak(double hz,double amp) {}
    private final int rate,channel,length,fftSize,minNote,maxNote,periodicLength;
    private final boolean bass;
    private final double gate;
    private final Options o;
    private final BiConsumer<ShortMessage,Long> sink;
    private final FastGuitarOnsets onsets;
    private final PitchAttackTiming pitchTiming;
    private final BassRecentEvidence bassRecent;
    private final BassAttackAssociation bassAttacks;
    private final long[] evidence=new long[128];
    private long pendingEvidence;
    private String timingSource="legacy";
    String timingSource(){return timingSource;}
    private record Placement(long at,String source){}
    private final long[] candidateOnset=new long[128], placement=new long[128], heldDelay=new long[128];
    private long pendingOnset=-1;
    private final double[] ring,frame,window,re,im,yin;
    private final double[] strength=new double[128], recent=new double[3];
    private final int[] seen=new int[128], missing=new int[128], started=new int[128];
    private final boolean[] held=new boolean[128], atAttack=new boolean[128];
    private int cursor,filled,since,hop,history,lastAttack=-1000,pending=-1;
    private double previous,dc;
    StatefulGuitarTracker(int rate,int channel,double gate,Options options,Consumer<ShortMessage> sink) {
        this(rate,channel,gate,options,false,(m,age)->sink.accept(m));
    }
    StatefulGuitarTracker(int rate,int channel,double gate,Options options,boolean timed,BiConsumer<ShortMessage,Long> sink) {
        this(rate,channel,gate,options,timed,false,sink);
    }
    StatefulGuitarTracker(int rate,int channel,double gate,Options options,boolean timed,boolean adaptive,BiConsumer<ShortMessage,Long> sink) {
        this(rate,channel,gate,options,timed,adaptive,false,sink);
    }
    StatefulGuitarTracker(int rate,int channel,double gate,Options options,boolean timed,boolean adaptive,boolean bass,BiConsumer<ShortMessage,Long> sink) {
        if ((rate!=22050&&rate!=24000)||channel<0||channel>15||!Double.isFinite(gate)||gate<=0||gate>=1)throw new IllegalArgumentException("Invalid guitar stream");
        this.rate=rate;this.channel=channel;this.gate=gate;this.o=Objects.requireNonNull(options);this.sink=Objects.requireNonNull(sink);
        this.bass=bass;length=bass?3072:LENGTH;fftSize=bass?16384:FFT;
        minNote=bass?23:MIN;maxNote=bass?64:MAX;periodicLength=bass?2560:1024;
        ring=new double[length];frame=new double[length];window=new double[length];re=new double[fftSize];im=new double[fftSize];
        onsets=timed?new FastGuitarOnsets(rate,gate,options.retriggerRatio):null;
        pitchTiming=adaptive?new PitchAttackTiming(rate,gate,options.tuningCents):null;
        bassRecent=bass?new BassRecentEvidence(rate,gate,options.tuningCents,fftSize,StatefulGuitarTracker::fft):null;
        bassAttacks=bass?new BassAttackAssociation(rate,HOP,BassRecentEvidence.WINDOW,gate):null;
        Arrays.fill(candidateOnset,-1);Arrays.fill(placement,-1);
        yin=new double[(int)(rate/frequency(minNote))+3];
        for(int i=0;i<length;i++)window[i]=.5-.5*Math.cos(2*Math.PI*i/(length-1));
    }
    void accept(float[] samples,int count){
        Objects.checkFromIndexSize(0,count,samples.length);
        for(int i=0;i<count;i++){
            double x=Float.isFinite(samples[i])?samples[i]:0;dc=x-previous+.995*dc;previous=x;
            if(onsets!=null)onsets.accept(dc);
            if(pitchTiming!=null)pitchTiming.accept(dc);
            ring[cursor]=dc;cursor=(cursor+1)%length;filled=Math.min(length,filled+1);
            if(++since==HOP){since=0;if(filled==length)analyze();}
        }
    }
    private double frequency(int n){return 440*Math.pow(2,(n-69+o.tuningCents/100)/12);}
    private int note(double hz){return (int)Math.round(69+12*Math.log(hz/440)/Math.log(2)-o.tuningCents/100);}
    private static double parabola(double a,double b,double c){double d=a-2*b+c;return Math.abs(d)<1e-12?0:Math.max(-.5,Math.min(.5,.5*(a-c)/d));}
    private double periodic(){
        int min=Math.max(2,(int)(rate/frequency(maxNote+1))),max=yin.length-2,offset=length-periodicLength,span=periodicLength-max-1;
        double cumulative=0;yin[0]=1;
        for(int lag=1;lag<=max+1;lag++){
            double d=0;for(int i=0;i<span;i++){double q=frame[offset+i]-frame[offset+i+lag];d+=q*q;}
            cumulative+=d;yin[lag]=cumulative>0?lag*d/cumulative:1;
        }
        for(int lag=min;lag<=max;lag++)if(yin[lag]<.15){while(lag<max&&yin[lag+1]<yin[lag])lag++;return rate/(lag+parabola(yin[lag-1],yin[lag],yin[lag+1]));}
        return 0;
    }
    private static boolean family(double base,double hz){int h=(int)Math.round(hz/base);return h>=1&&h<=16&&Math.abs(hz-h*base)<=Math.max(3.5,.017*h*base);}
    private boolean pitches(double rms){
        double estimate=periodic();Arrays.fill(re,0);Arrays.fill(im,0);
        for(int i=0;i<length;i++)re[i]=frame[i]*window[i];fft(re,im);
        int lo=Math.max(2,(int)(frequency(minNote-1)*fftSize/rate)),hi=Math.min(fftSize/2-2,(int)(frequency(maxNote)*6*fftSize/rate));double max=0;
        for(int i=lo-1;i<=hi+1;i++){re[i]=Math.hypot(re[i],im[i])*4/length;if(i>=lo&&i<=hi)max=Math.max(max,re[i]);}
        List<Peak> peaks=new ArrayList<>();double threshold=Math.max(gate*.4,max*.08);
        for(int i=lo;i<=hi;i++)if(re[i]>=threshold&&re[i]>re[i-1]&&re[i]>re[i+1]){
            double d=parabola(Math.log(Math.max(1e-12,re[i-1])),Math.log(re[i]),Math.log(Math.max(1e-12,re[i+1])));peaks.add(new Peak((i+d)*rate/fftSize,re[i]));
        }
        if(bass){
            bassPitches(peaks,rms,max,estimate);
            return bassRecent.filter(frame,estimate,strength,held);
        }
        boolean single=false;
        if(estimate>0){int n=note(estimate),bin=(int)Math.round(estimate*fftSize/rate);boolean root=false;double explained=0,total=0;
            for(int i=Math.max(lo,bin-1);i<=Math.min(hi,bin+1);i++)if(re[i]>=max*.04&&re[i]>re[i-1]&&re[i]>=re[i+1])root=true;
            for(Peak p:peaks){double e=p.amp*p.amp;total+=e;if(family(estimate,p.hz))explained+=e;}
            if(n>=minNote&&n<=maxNote&&root&&total>0&&explained>=total*.90){strength[n]=rms;single=true;}
        }
        if(!single){List<Peak> roots=new ArrayList<>();
            for(Peak p:peaks){int n=note(p.hz);if(n<minNote||n>maxNote||Math.abs(12*Math.log(p.hz/frequency(n))/Math.log(2))>.40||p.amp<max*.12)continue;
                if(roots.stream().anyMatch(r->family(r.hz,p.hz)))continue;
                double energy=p.amp*p.amp;int partials=0;
                for(Peak q:peaks)if(q.hz>p.hz&&family(p.hz,q.hz)&&roots.stream().noneMatch(r->family(r.hz,q.hz))){energy+=q.amp*q.amp;partials++;}
                if(partials==0&&p.amp<max*.35)continue;roots.add(p);strength[n]=Math.sqrt(energy/2);if(roots.size()==7)break;
            }
        }
        // Retain a held root if spectral evidence at its own frequency remains.
        // Do not suppress an already established upper note.
        for(int n=minNote;n<=maxNote;n++)if(held[n]&&strength[n]==0){
            double f=frequency(n),fund=0;int bin=(int)Math.round(f*fftSize/rate);
            for(int i=Math.max(lo,bin-2);i<=Math.min(hi,bin+2);i++)if(re[i]>re[i-1]&&re[i]>=re[i+1])fund=Math.max(fund,re[i]);
            if(fund<Math.max(gate*.22,max*.04))continue;
            boolean rescued=false;
            for(int d:new int[]{12,19,24})if(n+d<=maxNote&&!held[n+d]&&strength[n+d]>0){strength[n+d]=0;rescued=true;}
            if(rescued)strength[n]=fund;
        }
        return single;
    }
    /** Low roots can merge in the FFT main lobe. Require independent partials
     * to infer a missing root, and retain a held root only with its own evidence. */
    private boolean bassPitches(List<Peak> peaks,double rms,double max,double estimate){
        // Periodicity is a useful single-note fast path only when it explains
        // almost all spectral energy and there is actual energy at the root.
        if(estimate>0){
            int n=note(estimate),bin=(int)Math.round(estimate*fftSize/rate);
            double total=0,explained=0;
            if(n>=minNote&&n<=maxNote&&re[bin]>=Math.max(gate*.5,max*.10)){
                for(Peak p:peaks){double energy=p.amp*p.amp;total+=energy;if(Math.abs(p.hz-Math.round(p.hz/estimate)*estimate)<=Math.max(2,.024*p.hz))explained+=energy;}
                if(total>0&&explained>=total*.96){strength[n]=rms;return true;}
            }
        }
        boolean[] used=new boolean[peaks.size()];int count=0;int[] matches=new int[6];
        for(int n=minNote;n<=maxNote;n++){
            double f=frequency(n);Arrays.fill(matches,-1);
            for(int h=1;h<=6;h++){
                double target=h*f,closest=Math.max(.9,target*.020);
                for(int i=0;i<peaks.size();i++){
                    double d=Math.abs(peaks.get(i).hz-target);
                    if(d<closest){closest=d;matches[h-1]=i;}
                }
            }
            int bin=(int)Math.round(f*fftSize/rate);double rootLevel=re[bin];
            int upper=0,uniqueUpper=0;boolean odd=false;double energy=0;
            for(int h=2;h<=6;h++)if(matches[h-1]>=0){upper++;odd|=(h%2==1);if(!used[matches[h-1]]){uniqueUpper++;double a=peaks.get(matches[h-1]).amp;energy+=a*a;}}
            boolean root=matches[0]>=0&&!used[matches[0]];
            boolean periodic=estimate>0&&note(estimate)==n;
            // Reject lower virtual roots supported by even partials only.
            boolean direct=root&&(uniqueUpper>0||periodic||peaks.get(matches[0]).amp>=max*.40);
            boolean inferred=upper>=2&&odd&&uniqueUpper>0&&rootLevel>=Math.max(gate*.6,max*.16);
            // Early low-note roots may be smeared by the window, but the second partial is much more precise.
            boolean lowRoot=f<65&&matches[1]>=0&&!used[matches[1]]&&rootLevel>=Math.max(gate,max*.50);
            boolean retained=held[n]&&uniqueUpper>0&&rootLevel>=Math.max(gate*.6,max*.18);
            if(!direct&&!inferred&&!retained&&!lowRoot)continue;
            strength[n]=Math.sqrt((rootLevel*rootLevel+energy)/2);count++;
            for(int i:matches)if(i>=0)used[i]=true;
            if(count==5)break;
        }
        // If a held low fundamental is still supported, reject a transient
        // new octave/fifth harmonic rather than changing its pitch identity.
        for(int n=minNote;n<=maxNote;n++)if(held[n]&&strength[n]==0){
            double f=frequency(n),rootLevel=re[(int)Math.round(f*fftSize/rate)];
            if(rootLevel<Math.max(gate*.6,max*.12))continue;
            for(int d:new int[]{12,19,24})if(n+d<=maxNote&&!held[n+d]&&strength[n+d]>0){
                strength[n]=Math.max(strength[n],rootLevel);strength[n+d]=0;
            }
        }
        count=0;for(int n=minNote;n<=maxNote;n++)if(strength[n]>0)count++;
        return count==1;
    }
    private int hops(double seconds){return Math.max(1,(int)Math.ceil(seconds*rate/HOP));}
    private void analyze(){
        hop++;double tail=0,shortEnergy=0,bassEnergy=0;for(int i=0;i<length;i++){double v=ring[(cursor+i)%length];frame[i]=v;if(i>=length-2*HOP)tail+=v*v;if(i>=length-HOP)shortEnergy+=v*v;if(bass&&i>=length-3*HOP)bassEnergy+=v*v;}
        double rms=Math.sqrt(tail/(2*HOP)),level=bass?Math.sqrt(bassEnergy/(3*HOP)):Math.sqrt(shortEnergy/HOP);Arrays.fill(strength,0);
        boolean single=rms>=gate&&pitches(rms);
        if(bass)bassAttacks.observe(now(),bassRecent,rms>=gate);
        // Detect a fresh pluck candidate independently of pitch; snapshot held notes.
        double low=level,prev=history>0?recent[(history-1)%recent.length]:level;
        for(int j=0;j<Math.min(history,recent.length);j++)low=Math.min(low,recent[j]);
        if(history>=recent.length&&level>=Math.max(gate*1.4,Math.max(low*o.retriggerRatio,low+.008))&&level>prev*1.12&&hop-lastAttack>=hops(bass?.080:.12)){
            lastAttack=hop;pending=hop;System.arraycopy(held,0,atAttack,0,held.length);
            pendingOnset=onsets==null?-1:onsets.uniqueBefore(onsets.position(),0,Math.round(rate*.032));
            pendingEvidence=now();
            if(bass&&(pendingOnset<0||!oneHeldAtAttack())){pending=-1;pendingOnset=-1;}
        }
        recent[history++%recent.length]=level;
        if(bass&&history>=recent.length*2)history=recent.length; // bounded counter on long sessions
        if(bass&&pending>=0){
            for(int n=minNote;n<=maxNote;n++)if(strength[n]>0&&!atAttack[n]&&(held[n]||seen[n]>=2)){pending=-1;pendingOnset=-1;break;}
        }
        for(int n=minNote;n<=maxNote;n++)if(strength[n]<=0){seen[n]=0;candidateOnset[n]=-1;if(held[n]&&++missing[n]>=o.release)off(n);}else missing[n]=0;
        for(int n=minNote;n<=maxNote;n++)if(strength[n]>0&&!held[n]){
            if(seen[n]==0&&onsets!=null){evidence[n]=now();candidateOnset[n]=onsets.uniqueBefore(now(),placement[n]+1,Math.round(rate*(bass?.150:.110)));}
            if(++seen[n]>=(single?o.singleAttack:o.chordAttack))on(n,strength[n],choose(n,candidateOnset[n],evidence[n],single?0:1));
        }
        if(pending>=0&&hop-pending>=hops(bass?.060:.046)){
            for(int n=minNote;n<=maxNote;n++)if(atAttack[n]&&held[n]&&strength[n]>0&&started[n]<pending-hops(bass?.045:.075)&&(!bass||pendingOnset>placement[n])){
                // A retrigger pair shares one timestamp; otherwise the old
                // note-off could land after the new note-on.
                Placement at=choose(n,pendingOnset,pendingEvidence,2);
                off(n,now()-at.at(),"retrigger-off");on(n,strength[n],at);
            }
            pending=-1;pendingOnset=-1;
        }
    }
    private boolean oneHeldAtAttack(){int count=0;for(int n=minNote;n<=maxNote;n++)if(atAttack[n])count++;return count==1;}
    private int velocity(double amplitude){return Math.max(1,Math.min(127,(int)Math.round(127*Math.pow(Math.min(1,amplitude/o.fullVelocityRms),o.velocityCurve))));}
    private long now(){return onsets==null?0:onsets.position();}
    private boolean validOnset(int n,long at){
        return onsets!=null&&at>=0&&at>=placement[n]&&at<=now()&&now()-at<=Math.round(rate*.250);
    }
    private Placement choose(int n,long onset,long first,int kind){
        if(onsets==null)return new Placement(now(),"legacy");
        if(pitchTiming!=null){
            // A pitch-specific rise is independent timing evidence, not proof
            // that a particular physical string was plucked. Check it against
            // the broad-band transient when both are available.
            long limit=Math.min(now(),first+Math.round(rate*.020));
            long pitch=pitchTiming.uniqueBefore(n,limit,placement[n]+1,Math.round(rate*.110));
            boolean broad=validOnset(n,onset), narrow=validOnset(n,pitch);
            if(broad&&narrow&&Math.abs(pitch-onset)<=Math.round(rate*.025)){
                pitchTiming.observe(kind,first,onset);
                return new Placement(onset,"corroborated");
            }
            if(narrow)return new Placement(pitch,"pitch-rise");
            if(broad)return new Placement(onset,"global-unique");
            return new Placement(pitchTiming.fallback(kind,now(),first,placement[n]),"adaptive-fallback");
        }
        if(bass&&kind!=2){
            var associated=bassAttacks.associate(n,now(),first,placement[n]+1,onsets);
            if(associated!=null&&validOnset(n,associated.at()))return new Placement(associated.at(),associated.source());
        }
        if(validOnset(n,onset))return new Placement(onset,"global-unique");
        if(bass)return new Placement(Math.clamp(first,Math.max(0,Math.max(placement[n],now()-Math.round(rate*.250))),now()),"bass-first-evidence");
        return new Placement(Math.max(Math.max(0,placement[n]),now()-Math.round(rate*.080)),"fixed-fallback");
    }
    private void on(int n,double a,Placement at){
        long delay=now()-at.at();
        held[n]=true;started[n]=hop;missing[n]=0;
        heldDelay[n]=delay;placement[n]=now()-delay;
        timingSource=at.source();emit(ShortMessage.NOTE_ON,n,velocity(a),delay);
    }
    private void off(int n){off(n,heldDelay[n],"release-shift");}
    private void off(int n,long delay,String source){
        delay=Math.max(0,Math.min(delay,now()-placement[n]));
        held[n]=false;seen[n]=missing[n]=0;candidateOnset[n]=-1;heldDelay[n]=0;
        placement[n]=now()-delay;timingSource=onsets==null?"legacy":source;emit(ShortMessage.NOTE_OFF,n,0,delay);
    }
    private void emit(int c,int n,int v,long delay){
        try{sink.accept(new ShortMessage(c,channel,n,v),delay*1_000_000_000L/rate);}
        catch(javax.sound.midi.InvalidMidiDataException e){throw new AssertionError(e);}
    }
    void reset(){
        for(int n=minNote;n<=maxNote;n++)if(held[n])off(n,0,"reset");
        Arrays.fill(seen,0);Arrays.fill(missing,0);Arrays.fill(ring,0);Arrays.fill(recent,0);Arrays.fill(atAttack,false);
        Arrays.fill(candidateOnset,-1);Arrays.fill(placement,-1);Arrays.fill(heldDelay,0);
        if(onsets!=null)onsets.reset();
        if(pitchTiming!=null)pitchTiming.reset();
        if(bassAttacks!=null)bassAttacks.reset();
        Arrays.fill(evidence,0);pendingEvidence=0;timingSource="legacy";
        cursor=filled=since=hop=history=0;lastAttack=-1000;pending=-1;pendingOnset=-1;previous=dc=0;
    }
    private static void fft(double[] re,double[] im){int n=re.length;for(int i=1,j=0;i<n;i++){int b=n>>1;for(;(j&b)!=0;b>>=1)j^=b;j^=b;if(i<j){double v=re[i];re[i]=re[j];re[j]=v;}}
        for(int size=2;size<=n;size<<=1){double angle=-2*Math.PI/size,wr=Math.cos(angle),wi=Math.sin(angle);for(int start=0;start<n;start+=size){double r=1,q=0;for(int j=0;j<size/2;j++){int a=start+j,b=a+size/2;double tr=r*re[b]-q*im[b],ti=r*im[b]+q*re[b];re[b]=re[a]-tr;im[b]=im[a]-ti;re[a]+=tr;im[a]+=ti;double next=r*wr-q*wi;q=r*wi+q*wr;r=next;}}}}
}
