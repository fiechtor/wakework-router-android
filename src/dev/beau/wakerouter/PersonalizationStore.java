package dev.beau.wakerouter;

import android.content.Context;
import org.json.*;
import java.util.*;

/** App-private, local-only storage for quantized wake-phrase templates. Raw audio is never written. */
final class PersonalizationStore {
    private static final String PREFS_KEY="personalization_profiles";
    static final int MAX_POSITIVES=5,MAX_NEGATIVES=5,MIN_POSITIVES=2;
    static final class Profile {
        final List<WakeTemplate> positives,negatives;
        final float threshold;
        Profile(List<WakeTemplate> positives,List<WakeTemplate> negatives,float threshold){
            this.positives=positives;this.negatives=negatives;this.threshold=threshold;
        }
        boolean eligible(){return positives.size()>=MIN_POSITIVES;}
    }
    private PersonalizationStore(){}
    static String key(String phrase){return KeywordPhrases.normalize(phrase);}
    private static JSONObject all(Context c){
        try{return new JSONObject(Routes.prefs(c).getString(PREFS_KEY,"{}"));}
        catch(JSONException e){return new JSONObject();}
    }
    private static void saveAll(Context c,JSONObject profiles){Routes.prefs(c).edit().putString(PREFS_KEY,profiles.toString()).apply();}
    private static List<WakeTemplate> decodeList(JSONArray array){
        List<WakeTemplate> list=new ArrayList<>();
        if(array==null)return list;
        for(int i=0;i<array.length();i++)try{list.add(WakeTemplate.decode(array.getString(i)));}catch(Exception ignored){}
        return list;
    }
    static Profile load(Context c,String phrase){
        String key=key(phrase);if(key.isEmpty())return null;
        JSONObject profile=all(c).optJSONObject(key);if(profile==null)return null;
        List<WakeTemplate> positives=decodeList(profile.optJSONArray("positives"));
        if(positives.isEmpty())return null;
        List<WakeTemplate> negatives=decodeList(profile.optJSONArray("negatives"));
        float threshold=(float)profile.optDouble("threshold",WakeVerifier.calibrateThreshold(positives));
        if(!Float.isFinite(threshold)||threshold<=0f)threshold=WakeVerifier.calibrateThreshold(positives);
        return new Profile(positives,negatives,threshold);
    }
    static boolean eligible(Context c,String phrase){Profile profile=load(c,phrase);return profile!=null&&profile.eligible();}
    static Profile[] profiles(Context c,List<Routes.Route> routes){
        Profile[] out=new Profile[routes.size()];
        for(int i=0;i<routes.size();i++){
            Routes.Route route=routes.get(i);
            if(!route.personal)continue;
            Profile profile=load(c,route.phrase);
            if(profile!=null&&profile.eligible())out[i]=profile;
        }
        return out;
    }
    static String add(Context c,String phrase,boolean positive,short[] pcm){
        String key=key(phrase);if(key.isEmpty())return "Enter a wake phrase first.";
        WakeTemplate template;
        try{template=WakeTemplate.fromPcm(pcm);}
        catch(IllegalArgumentException e){return e.getMessage();}
        JSONObject profiles=all(c);
        JSONObject profile=profiles.optJSONObject(key);
        if(profile==null)profile=new JSONObject();
        String field=positive?"positives":"negatives";
        JSONArray samples=profile.optJSONArray(field);
        if(samples==null)samples=new JSONArray();
        int max=positive?MAX_POSITIVES:MAX_NEGATIVES;
        if(samples.length()>=max)return "Already have "+max+(positive?" positive":" negative")+" examples. Clear examples to start over.";
        samples.put(template.encode());
        try{
            profile.put(field,samples);
            profile.put("threshold",WakeVerifier.calibrateThreshold(decodeList(profile.optJSONArray("positives"))));
            profiles.put(key,profile);
        }catch(JSONException e){return "Could not save personalization data.";}
        saveAll(c,profiles);
        return null;
    }
    static void clear(Context c,String phrase){
        String key=key(phrase);if(key.isEmpty())return;
        JSONObject profiles=all(c);
        if(profiles.has(key)){profiles.remove(key);saveAll(c,profiles);}
    }
    static void prune(Context c,List<Routes.Route> routes){
        Set<String> keep=new HashSet<>();
        for(Routes.Route route:routes)keep.add(key(route.phrase));
        JSONObject profiles=all(c),out=new JSONObject();
        Iterator<String> keys=profiles.keys();
        while(keys.hasNext()){
            String key=keys.next();
            if(keep.contains(key))try{out.put(key,profiles.get(key));}catch(JSONException ignored){}
        }
        saveAll(c,out);
    }
    static int bytes(Profile profile){
        if(profile==null)return 0;
        int bytes=0;
        for(WakeTemplate template:profile.positives)bytes+=template.encode().length();
        for(WakeTemplate template:profile.negatives)bytes+=template.encode().length();
        return bytes;
    }
}
