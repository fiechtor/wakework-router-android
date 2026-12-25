package dev.beau.wakerouter;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final String ORIGIN="https://appassets.androidplatform.net/ui/";
    private WebView web;
    private boolean starting;
    private PersonalizationController personalization;
    private SpeakerController speakerController;
    private String pendingPersonalizationName,pendingPersonalizationArg,pendingSpeakerName,pendingSpeakerArg;
    @Override public void onCreate(Bundle bundle){super.onCreate(bundle);
        personalization=new PersonalizationController(this);speakerController=new SpeakerController(this);
        if(!WakeService.running){String s=Routes.prefs(this).getString("status","");if(s.startsWith("Listening")||s.startsWith("Paused")||s.startsWith("Starting"))Routes.prefs(this).edit().putString("status","Stopped").apply();}
        getWindow().setStatusBarColor(0xff171717);getWindow().setNavigationBarColor(0xff171717);getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        web=new WebView(this);web.setBackgroundColor(0xff171717);android.widget.FrameLayout frame=new android.widget.FrameLayout(this);frame.setBackgroundColor(0xff171717);frame.addView(web,new android.widget.FrameLayout.LayoutParams(-1,-1));setContentView(frame);
        if(Build.VERSION.SDK_INT>=35)frame.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return insets;});
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setAllowFileAccessFromFileURLs(false);settings.setAllowUniversalAccessFromFileURLs(false);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){String url=r.getUrl().toString();if(url.startsWith(ORIGIN)){String path=url.substring(ORIGIN.length());if(path.matches("[a-zA-Z0-9_./-]+")&&!path.contains(".."))try{String mime=path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":path.endsWith(".html")?"text/html":"application/octet-stream";return new WebResourceResponse(mime,"UTF-8",getAssets().open("ui/"+path));}catch(IOException ignored){}}return new WebResourceResponse("text/plain","UTF-8",403,"Forbidden",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
        });
        web.setWebChromeClient(new WebChromeClient());web.addJavascriptInterface(new Bridge(),"Router");web.loadUrl(ORIGIN+"index.html");
    }
    private String failure(Exception e){return e.getMessage()==null?"Invalid configuration":e.getMessage();}
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private boolean allowed(String permission){return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;}
    private boolean locationOn(){android.location.LocationManager l=getSystemService(android.location.LocationManager.class);return Build.VERSION.SDK_INT>=28?l!=null&&l.isLocationEnabled():Settings.Secure.getInt(getContentResolver(),Settings.Secure.LOCATION_MODE,0)!=0;}
    private JSONArray targets(List<Routes.Target> list,boolean check){JSONArray a=new JSONArray();JSONObject agentLab=check?Routes.agentLab(this):new JSONObject();for(Routes.Target t:list)try{a.put(new JSONObject().put("id",t.id).put("label",t.label).put("available",!check||(Routes.AGENTLAB.equals(t.id)?agentLab.optBoolean("available")&&agentLab.optBoolean("launchable"):Routes.intent(this,t.id)!=null)));}catch(JSONException ignored){}return a;}
    private final class Bridge {
        @JavascriptInterface public String snapshot(){try{JSONArray a=Routes.json(Routes.load(MainActivity.this));JSONObject lab=null;Set<String> names=null;for(int i=0;i<a.length();i++){JSONObject r=a.getJSONObject(i);String t=r.getString("target");boolean available=Routes.intent(MainActivity.this,t)!=null;if(available&&AgentLab.isTarget(t)){if(lab==null){lab=Routes.agentLab(MainActivity.this);names=new HashSet<>();JSONArray list=lab.optJSONArray("profiles");if(list!=null)for(int j=0;j<list.length();j++)names.add(list.optString(j));}available=lab.optBoolean("available")&&AgentLab.knownProfile(t,names);}r.put("targetLabel",Routes.targetLabel(MainActivity.this,t)).put("available",available);}return new JSONObject().put("routes",a).put("contexts",ContextConfig.load(MainActivity.this).json()).put("testMode",Routes.prefs(MainActivity.this).getBoolean("testMode",false)).put("autoRearm",Routes.prefs(MainActivity.this).getBoolean("autoRearm",true)).put("rearmGrace",Routes.prefs(MainActivity.this).getInt("rearmGrace",10)).put("vadEnabled",Routes.prefs(MainActivity.this).getBoolean("vadEnabled",false)).put("sensitivity",Routes.prefs(MainActivity.this).getInt("sensitivity",0)).toString();}catch(Exception e){return "{}";}}
        @JavascriptInterface public String state(){try{return new JSONObject().put("running",WakeService.running).put("status",Routes.prefs(MainActivity.this).getString("status","Ready · stopped")).put("contextState",WakeService.contextState).put("overlay",Settings.canDrawOverlays(MainActivity.this)).put("mic",allowed(Manifest.permission.RECORD_AUDIO)).put("bluetooth",ContextMonitor.bluetoothAllowed(MainActivity.this)).put("wifi",ContextMonitor.wifiAllowed(MainActivity.this)).put("location",locationOn()).put("events",Diagnostics.events(MainActivity.this)).put("observations",Diagnostics.observations(MainActivity.this)).toString();}catch(Exception e){return "{}";}}
        @JavascriptInterface public String personalization(String phrase){return personalization.status(phrase);}
        @JavascriptInterface public String speaker(){return speakerController.status();}
        @JavascriptInterface public String save(String data){if(WakeService.running)return "Stop listening before changing configuration.";try{JSONObject j=new JSONObject(data);JSONArray a=j.getJSONArray("routes");if(a.length()>40)return "Too many routes (max 40).";List<Routes.Route> rs=new ArrayList<>();for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);Routes.Route r=new Routes.Route(x.getString("phrase"),x.getString("target"));r.aliases=x.optString("aliases","");r.variants=x.optBoolean("variants",true);r.personal=x.optBoolean("personal",false);r.ownerOnly=x.optBoolean("ownerOnly",false);r.mode=x.optString("mode","");r.prompt=x.optString("prompt","");if(Routes.AGENTLAB.equals(r.target))return "Choose an Agent Lab profile.";if(r.phrase.length()>160||r.aliases.length()>2000||r.target.length()>512)return "Route text is too long.";if(AgentLab.isTarget(r.target)){String agentError=AgentLab.validate(AgentLab.profile(r.target),r.mode,r.prompt);if(agentError!=null)return agentError;r.mode=AgentLab.normalizeMode(r.mode);}else{r.mode="";r.prompt="";}rs.add(r);}ContextConfig cfg=ContextConfig.parse(j.getJSONObject("contexts"));String error=cfg.validate();if(error!=null)return error;int sensitivity=j.optInt("sensitivity",0);Routes.save(MainActivity.this,rs);PersonalizationStore.prune(MainActivity.this,rs);cfg.save(MainActivity.this);Routes.prefs(MainActivity.this).edit().putBoolean("testMode",j.optBoolean("testMode")).putBoolean("autoRearm",j.optBoolean("autoRearm",true)).putInt("rearmGrace",RearmPolicy.clamp(j.optInt("rearmGrace",10))).putBoolean("vadEnabled",j.optBoolean("vadEnabled",false)).putInt("sensitivity",Math.max(0,Math.min(2,sensitivity))).apply();return "";}catch(Exception e){return failure(e);}}
        @JavascriptInterface public String apps(){try{return new JSONObject().put("presets",targets(Routes.presets(),true)).put("apps",targets(Routes.apps(MainActivity.this),false)).toString();}catch(Exception e){return "{}";}}
        @JavascriptInterface public String agentLab(){return Routes.agentLab(MainActivity.this).toString();}
        @JavascriptInterface public String activities(String pkg){for(Routes.Target t:Routes.apps(MainActivity.this))if(t.id.equals(pkg))return targets(Routes.activities(MainActivity.this,pkg),true).toString();return "[]";}
        @JavascriptInterface public String devices(){JSONArray a=new JSONArray();if(ContextMonitor.bluetoothAllowed(MainActivity.this))try{BluetoothManager m=getSystemService(BluetoothManager.class);BluetoothAdapter b=m==null?null:m.getAdapter();if(b!=null)for(BluetoothDevice d:b.getBondedDevices())a.put(new JSONObject().put("address",d.getAddress()).put("name",d.getName()==null?d.getAddress():d.getName()));}catch(Exception ignored){}return a.toString();}
        @JavascriptInterface public String ssid(){return ContextMonitor.currentSsid(MainActivity.this);}
        @JavascriptInterface public void action(String name,String arg){runOnUiThread(()->{
            try{switch(name){case "start":start();break;case "stop":starting=false;stopService(new Intent(MainActivity.this,WakeService.class));Routes.prefs(MainActivity.this).edit().putString("status","Stopped").apply();break;
            case "overlay":startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));break;
            case "bluetooth":if(Build.VERSION.SDK_INT>=31&&!ContextMonitor.bluetoothAllowed(MainActivity.this))requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},20);break;
            case "wifi":if(!ContextMonitor.wifiAllowed(MainActivity.this))requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},20);else if(!locationOn())startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));break;
            case "test":{if(WakeService.running){toast("Stop listening first.");break;}String target=arg,mode="",prompt="";if(arg!=null&&arg.startsWith("{")){try{JSONObject o=new JSONObject(arg);target=o.getString("target");mode=o.optString("mode","");prompt=o.optString("prompt","");}catch(JSONException e){throw new IllegalArgumentException("Invalid test target");}}Intent t=Routes.intent(MainActivity.this,target,mode,prompt);if(t==null){Diagnostics.add(MainActivity.this,"launch","Test target unavailable",null,null,null);toast("Target unavailable");}else{startActivity(t);Diagnostics.add(MainActivity.this,"launch","Manual launch requested",null,null,null);}break;}
            case "clear":Diagnostics.clear(MainActivity.this);break;
            case "observeMatch":{JSONObject o=new JSONObject(arg==null?"{}":arg);String observeError=Diagnostics.observe(MainActivity.this,o.optString("id",""),o.optString("result",""));if(!observeError.isEmpty())toast(observeError);break;}
            case "missedTrigger":{if(!WakeService.running||!Routes.prefs(MainActivity.this).getBoolean("testMode",false)||!Routes.prefs(MainActivity.this).getString("status","").startsWith("Listening")){toast("Start test mode and wait until it is listening.");break;}JSONObject o=new JSONObject(arg==null?"{}":arg);String route=o.optString("route","");boolean found=false;for(Routes.Route r:Routes.load(MainActivity.this))if(r.phrase.equals(route)){found=true;break;}if(!found){toast("Choose a configured route.");break;}Diagnostics.missed(MainActivity.this,route);break;}
            case "personalizeRecord":case "personalizeEval":startPersonalization(name,arg);break;
            case "speakerEnroll":case "speakerTest":startSpeakerAction(name,arg);break;
            case "speakerReset":if(WakeService.running){toast("Stop listening first.");break;}speakerController.resetProfile();break;
            case "personalizeClear":if(WakeService.running){toast("Stop listening first.");break;}personalization.clear(arg);break;
            case "personalizeEvalReset":personalization.resetEval();break;
            case "export":Intent out=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE,"wake-router-diagnostics.json");startActivityForResult(out,30);break;
            }}catch(Exception e){toast(failure(e));}
        });}
    }
    private void start(){if(WakeService.running){starting=false;return;}starting=true;ContextConfig cfg=ContextConfig.load(this);String err=cfg.validate();if(err!=null){starting=false;toast(err);return;}try{Routes.keywords(this,Routes.load(this));}catch(Exception e){starting=false;toast(failure(e));return;}
        if(!allowed(Manifest.permission.RECORD_AUDIO)){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},10);return;}if(cfg.bluetooth&&!ContextMonitor.bluetoothAllowed(this)){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},10);return;}if(cfg.wifi&&!ContextMonitor.wifiAllowed(this)){requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},10);return;}if(cfg.wifi&&!locationOn()){starting=false;toast("Enable Android location services to recognize Wi-Fi SSIDs.");return;}if(Build.VERSION.SDK_INT>=33&&!allowed(Manifest.permission.POST_NOTIFICATIONS)&&!Routes.prefs(this).getBoolean("asked_notifications",false)){Routes.prefs(this).edit().putBoolean("asked_notifications",true).apply();requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);return;}
        starting=false;try{startForegroundService(new Intent(this,WakeService.class));}catch(Exception e){toast("Cannot start: "+failure(e));}
    }
    private void startPersonalization(String name,String arg){
        if(WakeService.running){toast("Stop listening first.");return;}
        if(personalization.isBusy()){toast("Recording already in progress.");return;}
        if(!allowed(Manifest.permission.RECORD_AUDIO)){pendingPersonalizationName=name;pendingPersonalizationArg=arg;requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},12);return;}
        runPersonalizationAction(name,arg);
    }
    private void runPersonalizationAction(String name,String arg){
        try{JSONObject j=new JSONObject(arg);String phrase=j.optString("phrase","");if(phrase.trim().isEmpty()){toast("Enter a wake phrase first.");return;}
            if("personalizeEval".equals(name))personalization.recordEval(phrase,j.optBoolean("positive",true),j.optString("speaker","self"));
            else personalization.recordSample(phrase,j.optBoolean("positive",true));
        }catch(Exception e){toast(failure(e));}
    }
    private void startSpeakerAction(String name,String arg){
        if(WakeService.running){toast("Stop listening first.");return;}
        if(speakerController.isBusy()){toast("Recording already in progress.");return;}
        if(!allowed(Manifest.permission.RECORD_AUDIO)){pendingSpeakerName=name;pendingSpeakerArg=arg;requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},13);return;}
        runSpeakerAction(name,arg);
    }
    private void runSpeakerAction(String name,String arg){
        if("speakerEnroll".equals(name)){speakerController.recordEnrollSample();return;}
        try{JSONObject j=new JSONObject(arg==null?"{}":arg);speakerController.recordTestSample(j.optBoolean("owner",true));}
        catch(Exception e){toast(failure(e));}
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==12){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&pendingPersonalizationName!=null){String name=pendingPersonalizationName,arg=pendingPersonalizationArg;pendingPersonalizationName=pendingPersonalizationArg=null;runPersonalizationAction(name,arg);}else{pendingPersonalizationName=pendingPersonalizationArg=null;toast("Microphone permission is required for personalization.");}return;}if(r==13){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&pendingSpeakerName!=null){String name=pendingSpeakerName,arg=pendingSpeakerArg;pendingSpeakerName=pendingSpeakerArg=null;runSpeakerAction(name,arg);}else{pendingSpeakerName=pendingSpeakerArg=null;toast("Microphone permission is required for voice enrollment.");}return;}if(!starting)return;if(r==11){start();return;}if(r==10){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)start();else{starting=false;toast("Permission is required for the selected listening conditions.");}}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==30&&result==RESULT_OK&&data!=null&&data.getData()!=null)try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("No output stream");out.write(Diagnostics.events(this).toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));toast("Diagnostics exported");}catch(Exception e){toast("Export failed");}}
    @Override protected void onDestroy(){if(speakerController!=null)speakerController.close();if(web!=null){web.removeJavascriptInterface("Router");web.destroy();}super.onDestroy();}
}
