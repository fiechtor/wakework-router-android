package dev.beau.wakerouter;
import android.content.*;
import org.json.*;

final class Diagnostics {
    static final int LIMIT=100;
    static synchronized JSONArray events(Context c){try{return new JSONArray(Routes.prefs(c).getString("diagnostics","[]"));}catch(JSONException e){return new JSONArray();}}
    static synchronized void add(Context c,String kind,String detail,String route,String alias,Double inferenceMs){try{JSONArray old=events(c),out=new JSONArray();JSONObject e=new JSONObject().put("timestamp",System.currentTimeMillis()).put("kind",kind).put("detail",detail);if(route!=null)e.put("route",route);if(alias!=null)e.put("alias",alias);if(inferenceMs!=null)e.put("inferenceMs",inferenceMs);out.put(e);for(int i=0;i<Math.min(old.length(),LIMIT-1);i++)out.put(old.get(i));Routes.prefs(c).edit().putString("diagnostics",out.toString()).apply();}catch(JSONException ignored){}}
    static synchronized void clear(Context c){Routes.prefs(c).edit().remove("diagnostics").apply();}
}
