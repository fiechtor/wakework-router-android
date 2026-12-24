package dev.beau.wakerouter;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.util.*;

final class Routes {
    static final String HA="@home-assistant", CHATGPT="@chatgpt-voice", CLAUDE="@claude-assist", AGENTLAB=AgentLab.PRESET, ACTIVITY="activity:";
    static final float PERSONAL_CANDIDATE_THRESHOLD=0.12f;
    static final String CHATGPT_PACKAGE="com.openai.chatgpt", CLAUDE_PACKAGE="com.anthropic.claude";
    static class Route { String phrase, target, aliases="", mode="", prompt=""; boolean variants=true, personal=false, ownerOnly=false; Route(String p,String t){phrase=p;target=t;} }
    static class Target { String id,label; Target(String i,String l){id=i;label=l;} @Override public String toString(){return label;} }
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("router", Context.MODE_PRIVATE);}
    static List<Route> load(Context c){List<Route> out=new ArrayList<>();String data=prefs(c).getString("routes",null);if(data==null){out.add(new Route("Computer",HA));return out;}try{JSONArray a=new JSONArray(data);for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);Route r=new Route(x.getString("phrase"),x.getString("target"));r.variants=x.optBoolean("variants",true);r.personal=x.optBoolean("personal",false);r.ownerOnly=x.optBoolean("ownerOnly",false);r.aliases=x.optString("aliases","");r.mode=x.optString("mode","");r.prompt=x.optString("prompt","");out.add(r);}}catch(JSONException ignored){}return out;}
    static JSONArray json(List<Route> routes){JSONArray a=new JSONArray();for(Route r:routes){try{a.put(new JSONObject().put("phrase",r.phrase).put("target",r.target).put("variants",r.variants).put("personal",r.personal).put("ownerOnly",r.ownerOnly).put("aliases",r.aliases).put("mode",r.mode).put("prompt",r.prompt));}catch(JSONException e){throw new IllegalStateException(e);}}return a;}
    static void save(Context c,List<Route> routes){prefs(c).edit().putString("routes",json(routes).toString()).apply();}
    static List<Target> presets(){return Arrays.asList(new Target(HA,"Home Assistant · Assist (voice)"),new Target(CHATGPT,"ChatGPT · voice activity (experimental)"),new Target(CLAUDE,"Claude · assistant overlay (text)"),new Target(AGENTLAB,"Agent Lab · choose profile"));}
    static JSONObject agentLab(Context c){JSONObject out=new JSONObject();JSONArray names=new JSONArray();boolean available=false;try(Cursor cur=c.getContentResolver().query(Uri.parse("content://"+AgentLab.AUTHORITY),new String[]{"name"},null,null,null)){if(cur!=null){available=true;int col=cur.getColumnIndex("name");if(col>=0)while(cur.moveToNext()){String name=cur.getString(col);if(name!=null&&!name.trim().isEmpty())names.put(name);}}}catch(Exception ignored){}try{out.put("available",available).put("profiles",names).put("launchable",explicit(c,new ComponentName(AgentLab.PACKAGE,AgentLab.ACTIVITY),AgentLab.ACTION_WAKE)!=null);}catch(JSONException ignored){}return out;}
    static Intent agentLabIntent(Context c,String target,String mode,String prompt){String profile=AgentLab.profile(target);if(profile==null||profile.trim().isEmpty())return null;Intent in=explicit(c,new ComponentName(AgentLab.PACKAGE,AgentLab.ACTIVITY),AgentLab.ACTION_WAKE);if(in==null)return null;for(Map.Entry<String,String> e:AgentLab.extras(target,mode,prompt).entrySet())in.putExtra(e.getKey(),e.getValue());return in;}
    static List<Target> apps(Context c){PackageManager pm=c.getPackageManager();Intent q=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);Set<String> seen=new HashSet<>();List<Target> apps=new ArrayList<>();for(ResolveInfo ri:pm.queryIntentActivities(q,0)){String p=ri.activityInfo.packageName;if(p.equals(c.getPackageName())||!seen.add(p))continue;apps.add(new Target(p,ri.loadLabel(pm).toString()));}apps.sort(Comparator.comparing(t->t.label.toLowerCase(Locale.ROOT)));return apps;}
    static boolean callable(Context c,ActivityInfo info){return info.exported&&info.enabled&&info.applicationInfo.enabled&&(info.permission==null||c.checkSelfPermission(info.permission)==PackageManager.PERMISSION_GRANTED);}
    static List<Target> activities(Context c,String pkg){List<Target> list=new ArrayList<>();if(c.getPackageManager().getLaunchIntentForPackage(pkg)!=null)list.add(new Target(pkg,"Open app normally"));try{PackageInfo info=c.getPackageManager().getPackageInfo(pkg,PackageManager.GET_ACTIVITIES);List<Target> actual=new ArrayList<>();if(info.activities!=null)for(ActivityInfo a:info.activities)if(callable(c,a)){ComponentName comp=new ComponentName(pkg,a.name);actual.add(new Target(ACTIVITY+comp.flattenToString(),a.name));}actual.sort(Comparator.comparing(t->t.label));list.addAll(actual);}catch(PackageManager.NameNotFoundException ignored){}return list;}
    static Intent explicit(Context c,ComponentName comp,String action){if(comp==null)return null;try{ActivityInfo a=c.getPackageManager().getActivityInfo(comp,0);if(!callable(c,a))return null;return new Intent(action).setComponent(comp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);}catch(PackageManager.NameNotFoundException e){return null;}}
    static Intent intent(Context c,String target){return intent(c,target,"","");}
    static Intent intent(Context c,String target,String mode,String prompt){PackageManager pm=c.getPackageManager();if(AgentLab.isTarget(target))return agentLabIntent(c,target,mode,prompt);if(HA.equals(target)){for(String pkg:new String[]{"io.homeassistant.companion.android","io.homeassistant.companion.android.minimal"}){Intent in=explicit(c,new ComponentName(pkg,"io.homeassistant.companion.android.assist.VoiceCommandIntentActivity"),Intent.ACTION_VOICE_COMMAND);if(in!=null)return in.putExtra("start_listening",true).putExtra("from_frontend",false);}return null;}
        if(CHATGPT.equals(target))return explicit(c,new ComponentName(CHATGPT_PACKAGE,"com.openai.voice.assistant.AssistantActivity"),Intent.ACTION_MAIN);
        if(CLAUDE.equals(target)){Intent q=new Intent(Intent.ACTION_ASSIST).setPackage(CLAUDE_PACKAGE);ResolveInfo ri=pm.resolveActivity(q,PackageManager.MATCH_DEFAULT_ONLY);if(ri!=null&&callable(c,ri.activityInfo))return q.setClassName(ri.activityInfo.packageName,ri.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);return null;}
        if(target.startsWith(ACTIVITY))return explicit(c,ComponentName.unflattenFromString(target.substring(ACTIVITY.length())),Intent.ACTION_MAIN);
        Intent in=pm.getLaunchIntentForPackage(target);return in==null?null:in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);}
    static String targetLabel(Context c,String target){for(Target t:presets())if(t.id.equals(target))return t.label; if(AgentLab.isTarget(target))return "Agent Lab · "+AgentLab.profile(target); if(target.startsWith(ACTIVITY)){ComponentName comp=ComponentName.unflattenFromString(target.substring(ACTIVITY.length()));if(comp!=null){String className=comp.getClassName();return appLabel(c,comp.getPackageName())+" · "+className.substring(className.lastIndexOf('.')+1);}}return appLabel(c,target)+" · open app";}
    static String appLabel(Context c,String pkg){try{return c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(PackageManager.NameNotFoundException e){return pkg;}}
    static Map<String,String> dictionary(Context c)throws IOException{Map<String,String> map=new HashMap<>();try(BufferedReader br=new BufferedReader(new InputStreamReader(c.getAssets().open("model/en.phone")))){String line;while((line=br.readLine())!=null){int space=line.indexOf(' ');if(space>0)map.putIfAbsent(line.substring(0,space),line.substring(space+1).trim());}}map.put("NABU","N AA1 B UW0");map.put("ANDRO","AE1 N D R OW0");map.put("CHATGPT","CH AE1 T JH IY1 P IY1 T IY1");map.put("OK","OW2 K EY1");map.put("UH","AH1");map.put("UM","AH1 M");return map;}
    static String keywords(Context c,List<Route> routes)throws IOException{return keywords(c,routes,false);}
    static String keywords(Context c,List<Route> routes,boolean personalThresholds)throws IOException{
        if(routes.isEmpty())throw new IllegalArgumentException("Add at least one route.");
        List<List<String>> groups=new ArrayList<>();for(Route r:routes)groups.add(KeywordPhrases.expand(r.phrase,r.variants,r.aliases));
        float[] thresholds=null;
        if(personalThresholds){thresholds=new float[routes.size()];for(int i=0;i<routes.size();i++){Route r=routes.get(i);if(r.personal&&PersonalizationStore.eligible(c,r.phrase))thresholds[i]=PERSONAL_CANDIDATE_THRESHOLD;}}
        return KeywordPhrases.encode(groups,dictionary(c),thresholds);
    }
    static int routeIndex(String key){try{String[] parts=key.split("_");if(parts.length==3&&"ROUTE".equals(parts[0]))return Integer.parseInt(parts[1]);}catch(RuntimeException ignored){}return -1;}
}
