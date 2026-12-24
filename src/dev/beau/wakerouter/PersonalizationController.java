package dev.beau.wakerouter;

import android.content.Context;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.OnlineStream;
import org.json.*;
import java.util.*;

/** Coordinates guided, opt-in enrollment and held-out baseline-vs-personalized evaluation in memory. */
final class PersonalizationController {
    private final Context ctx;
    private final Object lock=new Object();
    private boolean busy;
    private String message="";
    private volatile PersonalizationRecorder recorder;
    private JSONObject lastResult;
    private final EvalStats eval=new EvalStats();

    private static final class Counts {
        int tp,fp,tn,fn;
        void add(boolean actual,boolean predicted){
            if(actual&&predicted)tp++;
            else if(actual)fn++;
            else if(predicted)fp++;
            else tn++;
        }
        JSONObject json()throws JSONException{return new JSONObject().put("tp",tp).put("fp",fp).put("fn",fn).put("tn",tn);}
    }
    private static final class EvalStats {
        final Counts baseSelf=new Counts(),persSelf=new Counts(),tplSelf=new Counts();
        final Counts baseOther=new Counts(),persOther=new Counts(),tplOther=new Counts();
        int samplesSelf,samplesOther,verifyCount,templateCount;
        long verifyNanos,templateNanos;
        void reset(){
            baseSelf.tp=baseSelf.fp=baseSelf.tn=baseSelf.fn=0;persSelf.tp=persSelf.fp=persSelf.tn=persSelf.fn=0;tplSelf.tp=tplSelf.fp=tplSelf.tn=tplSelf.fn=0;
            baseOther.tp=baseOther.fp=baseOther.tn=baseOther.fn=0;persOther.tp=persOther.fp=persOther.tn=persOther.fn=0;tplOther.tp=tplOther.fp=tplOther.tn=tplOther.fn=0;
            samplesSelf=samplesOther=verifyCount=templateCount=0;verifyNanos=templateNanos=0;
        }
        void record(boolean actual,boolean baseline,boolean personalized,boolean templateOnly,String speaker,double verifyMs,double templateMs){
            boolean other="other".equalsIgnoreCase(speaker);
            if(other){baseOther.add(actual,baseline);persOther.add(actual,personalized);tplOther.add(actual,templateOnly);samplesOther++;}
            else{baseSelf.add(actual,baseline);persSelf.add(actual,personalized);tplSelf.add(actual,templateOnly);samplesSelf++;}
            if(verifyMs>=0){verifyNanos+=Math.round(verifyMs*1000000);verifyCount++;}
            if(templateMs>=0){templateNanos+=Math.round(templateMs*1000000);templateCount++;}
        }
        JSONObject json()throws JSONException{
            return new JSONObject()
                .put("samplesSelf",samplesSelf).put("samplesOther",samplesOther)
                .put("avgVerifyMs",verifyCount==0?0.0:(verifyNanos/1000000.0)/verifyCount)
                .put("avgTemplateMs",templateCount==0?0.0:(templateNanos/1000000.0)/templateCount)
                .put("self",new JSONObject().put("baseline",baseSelf.json()).put("personalized",persSelf.json()).put("templateOnly",tplSelf.json()))
                .put("other",new JSONObject().put("baseline",baseOther.json()).put("personalized",persOther.json()).put("templateOnly",tplOther.json()));
        }
    }
    private static final class Detection {
        final boolean triggered;final short[] audio;
        Detection(boolean triggered,short[] audio){this.triggered=triggered;this.audio=audio;}
    }

    PersonalizationController(Context context){this.ctx=context.getApplicationContext();}

    boolean isBusy(){synchronized(lock){return busy;}}

    String status(String phrase){
        PersonalizationStore.Profile profile=PersonalizationStore.load(ctx,phrase==null?"":phrase);
        try{
            PersonalizationRecorder activeRecorder=recorder;
            Object recording=JSONObject.NULL;
            if(activeRecorder!=null&&activeRecorder.active){
                recording=new JSONObject().put("active",true).put("elapsedMs",activeRecorder.elapsedMs)
                    .put("speech",activeRecorder.speech).put("level",(double)activeRecorder.level);
            }
            JSONObject out=new JSONObject();
            synchronized(lock){
                out.put("busy",busy).put("message",message)
                    .put("key",PersonalizationStore.key(phrase==null?"":phrase))
                    .put("positives",profile==null?0:profile.positives.size())
                    .put("negatives",profile==null?0:profile.negatives.size())
                    .put("threshold",profile==null?0.0:(double)profile.threshold)
                    .put("bytes",PersonalizationStore.bytes(profile))
                    .put("eligible",profile!=null&&profile.eligible())
                    .put("recording",recording)
                    .put("lastResult",lastResult==null?JSONObject.NULL:lastResult)
                    .put("eval",eval.json());
            }
            return out.toString();
        }catch(JSONException e){return "{}";}
    }

    void recordSample(final String phrase,final boolean positive){
        final PersonalizationRecorder activeRecorder=new PersonalizationRecorder();
        synchronized(lock){if(busy)return;busy=true;recorder=activeRecorder;message="Listening — speak now…";}
        new Thread(()->{
            String result;
            try{
                short[] pcm=activeRecorder.record(ctx);
                if(!activeRecorder.speech)result="No speech detected — tap record and speak clearly.";
                else{
                    String error=PersonalizationStore.add(ctx,phrase,positive,pcm);
                    if(error==null){
                        PersonalizationStore.Profile profile=PersonalizationStore.load(ctx,phrase);
                        int count=positive?(profile==null?0:profile.positives.size()):(profile==null?0:profile.negatives.size());
                        synchronized(lock){eval.reset();lastResult=null;}
                        result="Saved "+(positive?"positive":"negative")+" example ("+count+" recorded). Evaluation results reset.";
                    }else result=error;
                }
                pcm=null;
            }catch(Throwable e){result=e.getMessage()==null?"Recording failed":e.getMessage();}
            finish(result);
        },"personalization-record").start();
    }

    void clear(String phrase){
        PersonalizationStore.clear(ctx,phrase==null?"":phrase);
        synchronized(lock){eval.reset();lastResult=null;if(!busy)message="Cleared personalization examples.";}
    }

    void resetEval(){
        synchronized(lock){eval.reset();lastResult=null;message="Evaluation results cleared.";}
    }

    void recordEval(final String phrase,final boolean actualPositive,final String speaker){
        final PersonalizationRecorder activeRecorder=new PersonalizationRecorder();
        synchronized(lock){if(busy)return;busy=true;recorder=activeRecorder;lastResult=null;message="Listening — speak now…";}
        new Thread(()->{
            String result;
            try{
                short[] pcm=activeRecorder.record(ctx);
                if(!activeRecorder.speech)result="No speech detected — try again.";
                else result=evaluate(phrase,actualPositive,speaker,pcm);
                pcm=null;
            }catch(Throwable e){result=e.getMessage()==null?"Evaluation failed":e.getMessage();}
            finish(result);
        },"personalization-eval").start();
    }

    private void finish(String result){
        synchronized(lock){busy=false;recorder=null;message=result==null?"":result;}
    }

    private static String decisionText(WakeVerifier.Decision decision){
        String threshold=String.format(Locale.US,"%.2f",decision.threshold);
        if(Float.isNaN(decision.positiveDistance))return decision.accepted?"Accepted":"Rejected";
        String distances=String.format(Locale.US,"%.2f",decision.positiveDistance)
            +(Float.isNaN(decision.negativeDistance)?"":" / neg "+String.format(Locale.US,"%.2f",decision.negativeDistance));
        if(decision.accepted)return "Accepted · distance "+distances+" ≤ threshold "+threshold;
        if(!Float.isNaN(decision.negativeDistance)&&decision.positiveDistance>=decision.negativeDistance)
            return "Rejected · negative template closer ("+distances+")";
        return "Rejected · distance "+distances+" > threshold "+threshold;
    }

    private static Object numberOrNull(float value){return Float.isNaN(value)?JSONObject.NULL:Double.valueOf(value);}

    private String evaluate(String phrase,boolean actual,String speaker,short[] pcm)throws Exception{
        int[] bounds=AudioFeatures.activeBounds(pcm);
        if(bounds==null)return "No speech detected — try again.";
        int speechMs=Math.round((bounds[1]-bounds[0])*1000f/AudioFeatures.SAMPLE_RATE);
        List<Routes.Route> routes=Routes.load(ctx);
        String key=PersonalizationStore.key(phrase);
        int index=-1;
        for(int i=0;i<routes.size();i++)if(PersonalizationStore.key(routes.get(i).phrase).equals(key)){index=i;break;}
        if(index<0)return "Save the route before evaluating.";
        PersonalizationStore.Profile profile=PersonalizationStore.load(ctx,phrase);
        if(profile==null||!profile.eligible())return "Record at least 2 positive examples first.";
        int sensitivity=Routes.prefs(ctx).getInt("sensitivity",0);
        float baselineThreshold=KwsFactory.threshold(sensitivity);
        boolean baselineHit=detect(Routes.keywords(ctx,routes,false),sensitivity,pcm,index).triggered;
        List<Routes.Route> evalRoutes=Routes.load(ctx);
        evalRoutes.get(index).personal=true;
        Detection candidate=detect(Routes.keywords(ctx,evalRoutes,true),sensitivity,pcm,index);
        boolean candidateHit=candidate.triggered,verifierRan=false,verifierAccepted=false;
        WakeVerifier.Decision verifierDecision=null;
        double verifyMs=-1;
        String verifierDetail="Not run — no keyword candidate";
        if(candidateHit){
            verifierRan=true;
            long start=SystemClock.elapsedRealtimeNanos();
            try{
                WakeTemplate template=WakeTemplate.fromPcm(candidate.audio);
                verifierDecision=WakeVerifier.verify(template,profile.positives,profile.negatives,profile.threshold);
                verifierAccepted=verifierDecision.accepted;
                verifierDetail=decisionText(verifierDecision);
            }catch(IllegalArgumentException e){verifierDetail="Rejected — "+e.getMessage();}
            verifyMs=(SystemClock.elapsedRealtimeNanos()-start)/1000000.0;
        }
        boolean templateOnlyHit=false;
        WakeVerifier.Decision templateDecision=null;
        double templateMs=-1;
        String templateDetail;
        try{
            long start=SystemClock.elapsedRealtimeNanos();
            WakeTemplate full=WakeTemplate.fromPcm(pcm);
            templateDecision=WakeVerifier.verify(full,profile.positives,profile.negatives,profile.threshold);
            templateOnlyHit=templateDecision.accepted;
            templateMs=(SystemClock.elapsedRealtimeNanos()-start)/1000000.0;
            templateDetail=decisionText(templateDecision);
        }catch(IllegalArgumentException e){templateDetail="No usable speech — "+e.getMessage();}
        boolean personalizedHit=verifierAccepted||templateOnlyHit;
        String baselineDetail=baselineHit?"Keyword match":"No keyword match (threshold "+String.format(Locale.US,"%.2f",baselineThreshold)+", sensitivity "+sensitivity+")";
        String candidateDetail=candidateHit?"Keyword candidate triggered (permissive threshold 0.12)":"No keyword candidate (even at permissive threshold 0.12)";
        String path=personalizedHit?(verifierAccepted&&templateOnlyHit?"verifier + template":verifierAccepted?"keyword verifier":"template fallback"):"";
        String summary=(actual?(personalizedHit?"TP · hit via "+path:"FN · missed"):(personalizedHit?"FP · false accept via "+path:"TN · correctly rejected"))+" · baseline "+(baselineHit?"matched":"missed");
        JSONObject result=new JSONObject();
        result.put("positive",actual).put("speaker",speaker).put("speechMs",speechMs)
            .put("baselineHit",baselineHit).put("baselineDetail",baselineDetail)
            .put("candidateHit",candidateHit).put("candidateDetail",candidateDetail)
            .put("verifierRan",verifierRan).put("verifierAccepted",verifierAccepted).put("verifierDetail",verifierDetail)
            .put("templateOnlyHit",templateOnlyHit).put("templateDetail",templateDetail)
            .put("personalizedHit",personalizedHit).put("message",summary)
            .put("verifyMs",verifyMs).put("templateMs",templateMs)
            .put("threshold",(double)profile.threshold)
            .put("positiveDistance",verifierDecision==null?JSONObject.NULL:numberOrNull(verifierDecision.positiveDistance))
            .put("negativeDistance",verifierDecision==null?JSONObject.NULL:numberOrNull(verifierDecision.negativeDistance))
            .put("templateDistance",templateDecision==null?JSONObject.NULL:numberOrNull(templateDecision.positiveDistance))
            .put("templateNegativeDistance",templateDecision==null?JSONObject.NULL:numberOrNull(templateDecision.negativeDistance));
        synchronized(lock){
            eval.record(actual,baselineHit,personalizedHit,templateOnlyHit,speaker,verifyMs,templateMs);
            lastResult=result;
        }
        return summary;
    }

    private Detection detect(String keywords,int sensitivity,short[] pcm,int targetRoute)throws Exception{
        KeywordSpotter kws=null;
        OnlineStream stream=null;
        try{
            kws=KwsFactory.create(ctx,keywords,sensitivity);
            stream=kws.createStream("");
            int frame=SpeechGate.FRAME;
            float[] samples=new float[frame];
            int total=pcm.length,padded=total+16*frame;
            for(int off=0;off<padded;off+=frame){
                Arrays.fill(samples,0f);
                int n=Math.min(frame,Math.max(0,total-off));
                if(n>0)for(int i=0;i<n;i++)samples[i]=pcm[off+i]/32768f;
                stream.acceptWaveform(samples,16000);
                while(kws.isReady(stream)){
                    kws.decode(stream);
                    String key=kws.getResult(stream).getKeyword();
                    if(key!=null&&!key.isEmpty()){
                        if(Routes.routeIndex(key)==targetRoute){
                            int end=Math.min(total,off+frame);
                            int start=Math.max(0,end-40000);
                            return new Detection(true,Arrays.copyOfRange(pcm,start,Math.max(start+1,end)));
                        }
                        kws.reset(stream);
                        break;
                    }
                }
            }
            return new Detection(false,null);
        }finally{
            if(stream!=null)stream.release();
            if(kws!=null)kws.release();
        }
    }
}
