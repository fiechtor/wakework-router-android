package dev.beau.wakerouter;
import android.content.*;
import org.json.*;
import java.util.*;
final class Diagnostics {
    static final int LIMIT=100;
    static synchronized JSONArray events(Context c){try{return new JSONArray(Routes.prefs(c).getString("diagnostics","[]"));}catch(JSONException e){return new JSONArray();}}
    private static synchronized void append(Context c,JSONObject e)throws JSONException{if(!e.has("id"))e.put("id",UUID.randomUUID().toString());JSONArray old=events(c),out=new JSONArray();out.put(e);for(int i=0;i<Math.min(old.length(),LIMIT-1);i++)out.put(old.get(i));Routes.prefs(c).edit().putString("diagnostics",out.toString()).apply();}
    static void add(Context c,String kind,String detail,String route,String alias,Double inferenceMs){add(c,kind,detail,route,alias,inferenceMs,false);}
    static void add(Context c,String kind,String detail,String route,String alias,Double inferenceMs,boolean testMatch){try{JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind",kind).put("detail",detail);if(route!=null)e.put("route",route);if(alias!=null)e.put("alias",alias);if(inferenceMs!=null)e.put("inferenceMs",inferenceMs);if(testMatch)e.put("testMatch",true);append(c,e);}catch(JSONException ignored){}}
    static void performance(Context c,String id,long duration,long frames,long keywordFrames,long threadCpu,long processCpu,int startBattery,int battery,boolean vadRequested,boolean vadActive,boolean testMode,boolean finished){
        try{int pct=frames==0?0:(int)(100*keywordFrames/frames);String detail=(finished?"Capture ended":"Capture checkpoint")+" · "+pct+"% frames to KWS · "+(duration/1000)+" s · "+(vadRequested?(vadActive?"VAD on":"VAD fallback"):"VAD off");
            JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind","performance").put("detail",detail).put("captureId",id).put("durationMs",duration).put("audioFrames",frames).put("keywordFrames",keywordFrames).put("frameMs",32).put("threadCpuMs",threadCpu).put("processCpuMs",processCpu).put("vadRequested",vadRequested).put("vadActive",vadActive).put("testMode",testMode).put("final",finished);
            if(startBattery>=0&&startBattery<=100)e.put("batteryStartPercent",startBattery);if(battery>=0&&battery<=100)e.put("batteryPercent",battery);append(c,e);
        }catch(JSONException ignored){}
    }
    static synchronized String observe(Context c,String id,String result){
        if(id==null||id.isEmpty())return TestObservations.ERROR_MISSING;
        String normalized=TestObservations.normalizeResult(result);
        if(normalized==null)return TestObservations.ERROR_INVALID;
        try{
            JSONArray old=events(c),out=new JSONArray();boolean found=false;
            for(int i=0;i<old.length();i++){
                JSONObject e=old.optJSONObject(i);if(e==null)continue;
                if(id.equals(e.optString("id",""))){
                    TestObservations.Event event=new TestObservations.Event(e.optString("id",""),e.optString("kind",""),e.optBoolean("testMatch",false),e.optString("observation",""));
                    String error=TestObservations.markError(event,result);if(error!=null)return error;
                    e.put("observation",normalized);found=true;
                }
                if(out.length()<LIMIT)out.put(e);
            }
            if(!found)return TestObservations.ERROR_MISSING;
            Routes.prefs(c).edit().putString("diagnostics",out.toString()).apply();
            return "";
        }catch(JSONException e){return TestObservations.ERROR_INVALID;}
    }
    static void missed(Context c,String route){
        try{JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind",TestObservations.KIND_MISSED).put("detail",TestObservations.MISSED_DETAIL);if(route!=null)e.put("route",route);append(c,e);}catch(JSONException ignored){}
    }
    static synchronized JSONObject observations(Context c){
        try{
            JSONArray a=events(c);List<TestObservations.Event> list=new ArrayList<>();
            for(int i=0;i<a.length();i++){JSONObject e=a.optJSONObject(i);if(e!=null)list.add(new TestObservations.Event(e.optString("id",""),e.optString("kind",""),e.optBoolean("testMatch",false),e.optString("observation","")));}
            TestObservations.Summary s=TestObservations.summarize(list);
            return new JSONObject().put("correct",s.correct).put("falseTriggers",s.falseTriggers).put("missed",s.missed);
        }catch(JSONException e){return new JSONObject();}
    }
    static synchronized void clear(Context c){Routes.prefs(c).edit().remove("diagnostics").apply();}
}
