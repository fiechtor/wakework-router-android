package dev.beau.wakerouter;
import android.content.*;
import org.json.*;

final class Diagnostics {
    static final int LIMIT=100;
    static synchronized JSONArray events(Context c){try{return new JSONArray(Routes.prefs(c).getString("diagnostics","[]"));}catch(JSONException e){return new JSONArray();}}
    private static synchronized void append(Context c,JSONObject e)throws JSONException{JSONArray old=events(c),out=new JSONArray();out.put(e);for(int i=0;i<Math.min(old.length(),LIMIT-1);i++)out.put(old.get(i));Routes.prefs(c).edit().putString("diagnostics",out.toString()).apply();}
    static void add(Context c,String kind,String detail,String route,String alias,Double inferenceMs){try{JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind",kind).put("detail",detail);if(route!=null)e.put("route",route);if(alias!=null)e.put("alias",alias);if(inferenceMs!=null)e.put("inferenceMs",inferenceMs);append(c,e);}catch(JSONException ignored){}}
    static void performance(Context c,String id,long duration,long frames,long keywordFrames,long threadCpu,long processCpu,int startBattery,int battery,boolean vadRequested,boolean vadActive,boolean testMode,boolean finished){
        try{int pct=frames==0?0:(int)(100*keywordFrames/frames);String detail=(finished?"Capture ended":"Capture checkpoint")+" · "+pct+"% frames to KWS · "+(duration/1000)+" s · "+(vadRequested?(vadActive?"VAD on":"VAD fallback"):"VAD off");
            JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind","performance").put("detail",detail).put("captureId",id).put("durationMs",duration).put("audioFrames",frames).put("keywordFrames",keywordFrames).put("frameMs",32).put("threadCpuMs",threadCpu).put("processCpuMs",processCpu).put("vadRequested",vadRequested).put("vadActive",vadActive).put("testMode",testMode).put("final",finished);
            if(startBattery>=0&&startBattery<=100)e.put("batteryStartPercent",startBattery);if(battery>=0&&battery<=100)e.put("batteryPercent",battery);append(c,e);
        }catch(JSONException ignored){}
    }
    static synchronized void clear(Context c){Routes.prefs(c).edit().remove("diagnostics").apply();}
}
