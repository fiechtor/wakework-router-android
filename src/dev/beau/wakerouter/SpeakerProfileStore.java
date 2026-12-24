package dev.beau.wakerouter;

import android.content.Context;
import org.json.*;
import java.util.*;

/** Local-only speaker profile storage: normalized embeddings only, never raw audio. */
final class SpeakerProfileStore {
    private static final String PREFS_KEY="speaker_profile";
    private SpeakerProfileStore(){}
    static SpeakerProfile load(Context c){
        String raw=Routes.prefs(c).getString(PREFS_KEY,null);
        if(raw==null)return null;
        try{
            JSONObject profile=new JSONObject(raw);
            if(profile.optInt("version",0)!=1||!SpeakerProfile.MODEL.equals(profile.optString("model","")))return null;
            int dim=profile.optInt("dim",0);
            float threshold=(float)profile.optDouble("threshold",SpeakerProfile.DEFAULT_THRESHOLD);
            JSONArray array=profile.optJSONArray("samples");
            if(dim<=0||array==null||array.length()==0||array.length()>SpeakerProfile.MAX_SAMPLES)return null;
            List<float[]> samples=new ArrayList<>();
            for(int i=0;i<array.length();i++){
                float[] embedding=SpeakerProfile.decode(array.getString(i));
                if(embedding.length!=dim)return null;
                samples.add(embedding);
            }
            return new SpeakerProfile(dim,threshold,samples,profile.optLong("updated",0));
        }catch(Exception e){return null;}
    }
    static String addSample(Context c,float[] embedding){
        if(embedding==null||embedding.length==0)return "No speaker embedding to save.";
        SpeakerProfile existing=load(c);
        List<float[]> samples=new ArrayList<>();
        int dim=embedding.length;
        float threshold=SpeakerProfile.DEFAULT_THRESHOLD;
        if(existing!=null){
            if(existing.dim!=dim)return "Stored voice profile uses a different embedding size. Reset the profile first.";
            samples.addAll(existing.samples);
            threshold=existing.threshold;
        }
        if(samples.size()>=SpeakerProfile.MAX_SAMPLES)return "Already have "+SpeakerProfile.MAX_SAMPLES+" voice samples. Reset the profile to re-enroll.";
        samples.add(SpeakerProfile.normalize(embedding));
        try{
            JSONArray array=new JSONArray();
            for(float[] sample:samples)array.put(SpeakerProfile.encode(sample));
            JSONObject profile=new JSONObject().put("version",1).put("model",SpeakerProfile.MODEL).put("dim",dim)
                .put("threshold",(double)threshold).put("samples",array).put("updated",System.currentTimeMillis());
            Routes.prefs(c).edit().putString(PREFS_KEY,profile.toString()).apply();
            return null;
        }catch(JSONException e){return "Could not save voice profile.";}
    }
    static void clear(Context c){Routes.prefs(c).edit().remove(PREFS_KEY).apply();}
}
