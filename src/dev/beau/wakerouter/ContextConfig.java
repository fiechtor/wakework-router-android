package dev.beau.wakerouter;
import android.content.*;
import org.json.*;

final class ContextConfig {
    boolean bluetooth,wifi,charging,any; String address="",device="",ssid="";
    static ContextConfig load(Context c){try{return parse(new JSONObject(Routes.prefs(c).getString("contexts","{}")));}catch(JSONException e){return new ContextConfig();}}
    static ContextConfig parse(JSONObject j){ContextConfig cfg=new ContextConfig();cfg.bluetooth=j.optBoolean("bluetooth");cfg.wifi=j.optBoolean("wifi");cfg.charging=j.optBoolean("charging");cfg.any=j.optBoolean("any");cfg.address=j.optString("address","");cfg.device=j.optString("device","");cfg.ssid=j.optString("ssid","").trim();return cfg;}
    JSONObject json(){JSONObject j=new JSONObject();try{j.put("bluetooth",bluetooth).put("wifi",wifi).put("charging",charging).put("any",any).put("address",address).put("device",device).put("ssid",ssid);}catch(JSONException e){throw new IllegalStateException(e);}return j;}
    void save(Context c){Routes.prefs(c).edit().putString("contexts",json().toString()).apply();}
    String validate(){if(bluetooth&&!address.matches("(?i)([0-9A-F]{2}:){5}[0-9A-F]{2}"))return "Choose a paired Bluetooth device.";if(wifi&&(ssid.isEmpty()||ssid.length()>128))return "Enter your Wi-Fi network name.";return null;}
}
