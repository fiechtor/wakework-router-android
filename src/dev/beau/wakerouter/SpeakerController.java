package dev.beau.wakerouter;

import android.content.Context;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import org.json.*;
import java.util.*;

/** Guided owner voice enrollment and held-out verification test controller. */
final class SpeakerController {
    static final int MIN_ENROLL_SPEECH_MS=800,TOTAL_PROMPTS=3;
    static final String[] PROMPTS={
        "Speak normally: “Wake Router, this is my voice.”",
        "Speak a little slower: “Wake Router, remember my voice.”",
        "Hold the phone farther away: “Wake Router, verify my voice.”"
    };
    private final Context ctx;
    private final Object lock=new Object();
    private boolean busy;
    private String message="";
    private volatile PersonalizationRecorder recorder;
    private SpeakerEmbeddingExtractor extractor;
    private JSONObject lastResult;
    private int ownerAccepted,ownerRejected,otherAccepted,otherRejected;

    SpeakerController(Context context){this.ctx=context.getApplicationContext();}

    boolean isBusy(){synchronized(lock){return busy;}}

    String status(){
        SpeakerProfile profile=SpeakerProfileStore.load(ctx);
        try{
            PersonalizationRecorder activeRecorder=recorder;
            Object recording=JSONObject.NULL;
            if(activeRecorder!=null&&activeRecorder.active){
                recording=new JSONObject().put("active",true).put("elapsedMs",activeRecorder.elapsedMs)
                    .put("speech",activeRecorder.speech).put("level",(double)activeRecorder.level);
            }
            int count=profile==null?0:profile.count();
            JSONObject out=new JSONObject();
            synchronized(lock){
                JSONObject profileJson=new JSONObject()
                    .put("samples",count)
                    .put("ready",profile!=null&&profile.ready())
                    .put("dim",profile==null?0:profile.dim)
                    .put("threshold",profile==null?0.0:(double)profile.threshold)
                    .put("model",SpeakerProfile.MODEL)
                    .put("updated",profile==null?0:profile.updated);
                out.put("busy",busy).put("message",message)
                    .put("recording",recording)
                    .put("profile",profileJson)
                    .put("totalPrompts",TOTAL_PROMPTS)
                    .put("nextPromptIndex",count<TOTAL_PROMPTS?count+1:TOTAL_PROMPTS)
                    .put("nextPrompt",count<TOTAL_PROMPTS?PROMPTS[count]:JSONObject.NULL)
                    .put("lastResult",lastResult==null?JSONObject.NULL:lastResult)
                    .put("test",new JSONObject().put("ownerAccepted",ownerAccepted).put("ownerRejected",ownerRejected)
                        .put("otherAccepted",otherAccepted).put("otherRejected",otherRejected));
            }
            return out.toString();
        }catch(JSONException e){return "{}";}
    }

    void recordEnrollSample(){
        synchronized(lock){
            if(busy)return;
            SpeakerProfile existing=SpeakerProfileStore.load(ctx);
            if(existing!=null&&existing.ready()){message="Voice profile already enrolled. Reset the profile to re-enroll.";return;}
            busy=true;recorder=new PersonalizationRecorder();lastResult=null;message="Listening — speak the prompt…";
        }
        new Thread(()->{
            String result;
            try{
                short[] pcm=recorder.record(ctx);
                if(!recorder.speech)result="No speech detected — tap Record and speak the prompt.";
                else{
                    int ms=AudioFeatures.activeDurationMs(pcm);
                    if(ms<MIN_ENROLL_SPEECH_MS)result="Speech too short ("+ms+" ms). Say the whole prompt and try again.";
                    else if(clipped(pcm))result="Too loud or clipped. Hold the phone slightly farther away and try again.";
                    else{
                        float[] embedding=embed(pcm);
                        if(embedding==null)result="Could not extract a voice embedding. Try again.";
                        else{
                            SpeakerProfile before=SpeakerProfileStore.load(ctx);
                            float similarity=before==null||before.count()==0?Float.NaN:before.similarityTo(embedding);
                            if(before!=null&&before.count()>0&&Float.isFinite(similarity)&&similarity<0.2f)
                                result="Voice sounds different from the earlier samples (similarity "+fmt(similarity)+"). Try again.";
                            else{
                                String error=SpeakerProfileStore.addSample(ctx,embedding);
                                if(error!=null)result=error;
                                else{
                                    SpeakerProfile after=SpeakerProfileStore.load(ctx);
                                    int count=after==null?0:after.count();
                                    result="Saved voice sample "+count+" of "+TOTAL_PROMPTS+" ("+ms+" ms)"
                                        +(Float.isFinite(similarity)?" · similarity to earlier: "+fmt(similarity):"")+"."
                                        +(after!=null&&after.ready()?" Voice profile ready.":"");
                                }
                            }
                        }
                    }
                }
                pcm=null;
            }catch(Throwable e){result=e.getMessage()==null?"Recording failed":e.getMessage();}
            finish(result);
        },"speaker-enroll").start();
    }

    void recordTestSample(final boolean ownerLabel){
        synchronized(lock){
            if(busy)return;
            SpeakerProfile profile=SpeakerProfileStore.load(ctx);
            if(profile==null||!profile.ready()){message="Enroll 3 voice samples first.";return;}
            busy=true;recorder=new PersonalizationRecorder();lastResult=null;message="Listening — speak now…";
        }
        new Thread(()->{
            String result;
            try{
                short[] pcm=recorder.record(ctx);
                if(!recorder.speech)result="No speech detected — tap Record and speak.";
                else{
                    SpeakerProfile profile=SpeakerProfileStore.load(ctx);
                    if(profile==null||!profile.ready())result="Voice profile unavailable.";
                    else{
                        int ms=AudioFeatures.activeDurationMs(pcm);
                        boolean accepted=false;float similarity=Float.NaN;String reason;
                        if(ms<SpeakerVerifier.MIN_SPEECH_MS){
                            reason="insufficient speech ("+ms+" ms < "+SpeakerVerifier.MIN_SPEECH_MS+" ms)";
                        }else{
                            float[] embedding=embed(pcm);
                            if(embedding==null||embedding.length!=profile.dim){reason="embedding unavailable";}
                            else{
                                similarity=profile.similarityTo(embedding);
                                if(!Float.isFinite(similarity))reason="similarity unavailable";
                                else{accepted=similarity>=profile.threshold;reason=accepted?"matched":"similarity below threshold";}
                            }
                        }
                        JSONObject outcome=new JSONObject()
                            .put("ownerLabel",ownerLabel).put("speechMs",ms).put("accepted",accepted)
                            .put("similarity",Float.isNaN(similarity)?JSONObject.NULL:(double)similarity)
                            .put("threshold",(double)profile.threshold).put("reason",reason)
                            .put("message",(accepted?"Accepted":"Rejected")+" · "+(Float.isNaN(similarity)?"similarity —":"similarity "+fmt(similarity)+" / threshold "+fmt(profile.threshold))+" · speech "+ms+" ms");
                        synchronized(lock){
                            if(ownerLabel){if(accepted)ownerAccepted++;else ownerRejected++;}
                            else{if(accepted)otherAccepted++;else otherRejected++;}
                            lastResult=outcome;
                        }
                        result=outcome.getString("message");
                    }
                }
                pcm=null;
            }catch(Throwable e){result=e.getMessage()==null?"Verification failed":e.getMessage();}
            finish(result);
        },"speaker-test").start();
    }

    void resetProfile(){
        synchronized(lock){
            if(busy){message="Wait for the current recording to finish.";return;}
            SpeakerProfileStore.clear(ctx);
            ownerAccepted=ownerRejected=otherAccepted=otherRejected=0;
            lastResult=null;message="Voice profile deleted.";
        }
    }

    void close(){
        synchronized(lock){
            if(extractor!=null){try{extractor.release();}catch(Throwable ignored){}extractor=null;}
        }
    }

    private float[] embed(short[] pcm)throws Exception{
        if(extractor==null)extractor=SpeakerModel.create(ctx);
        return SpeakerModel.embed(extractor,pcm);
    }
    private static boolean clipped(short[] pcm){
        int count=0;for(short sample:pcm)if(sample>=32000||sample<=-32000)count++;
        return count>Math.max(20,pcm.length/100);
    }
    private static String fmt(float value){return String.format(Locale.US,"%.2f",value);}
    private void finish(String result){synchronized(lock){busy=false;recorder=null;message=result==null?"":result;}}
}
