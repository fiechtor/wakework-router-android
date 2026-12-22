package dev.beau.wakerouter;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import android.text.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int BG=0xff101917, PANEL=0xff1a2925, FG=0xffecf7f0, DIM=0xffa0b7ad, ACC=0xff8ef0c0;
    private TextView status, overlayText; private LinearLayout body, routeList; private List<Routes.Route> routes; private final Handler h=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){update();h.postDelayed(this,600);}};
    private int dp(float v){return (int)(getResources().getDisplayMetrics().density*v+0.5f);}
    private TextView text(String s,int size,int color){TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t;}
    private GradientDrawable bg(int color, int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private void add(View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);body.addView(v,p);}
    private Button btn(String label, boolean primary, View.OnClickListener action){Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setTextSize(15);b.setTextColor(primary?BG:FG);b.setBackground(bg(primary?ACC:PANEL,12));b.setMinHeight(dp(48));b.setPadding(dp(16),dp(10),dp(16),dp(10));b.setOnClickListener(action);return b;}
    @Override public void onCreate(Bundle bundle){super.onCreate(bundle);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);routes=Routes.load(this);String previous=Routes.prefs(this).getString("status","");if(!WakeService.running&&(previous.startsWith("Listening")||previous.startsWith("Starting")))Routes.prefs(this).edit().putString("status","Stopped").apply();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true); scroll.setBackgroundColor(BG);body=new LinearLayout(this);body.setOrientation(1);body.setPadding(dp(22),dp(24),dp(22),dp(32));scroll.addView(body);setContentView(scroll);if(Build.VERSION.SDK_INT>=30){scroll.setOnApplyWindowInsetsListener((view,insets)->{android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());body.setPadding(dp(22)+bars.left,dp(24)+bars.top,dp(22)+bars.right,dp(32)+bars.bottom);return insets;});}
        TextView title=text("Wake Router",32,FG); title.setTypeface(null,Typeface.BOLD);add(title,0);
        add(text("One microphone. Your choice of assistant.",15,DIM),5);
        status=text("Ready",16,ACC);status.setPadding(dp(16),dp(16),dp(16),dp(16));status.setBackground(bg(PANEL,14));add(status,22);
        add(btn("Start listening",true,v->start()),12);add(btn("Stop listening",false,v->{stopService(new Intent(this,WakeService.class));Routes.prefs(this).edit().putString("status","Stopped").apply();update();}),8);
        TextView section=text("Wake words",21,FG);section.setTypeface(null,Typeface.BOLD);add(section,25);
        add(text("Name a wake route, choose an app or activity, and optionally add more phrases. Restart listening to apply changes.",14,DIM),5);
        routeList=new LinearLayout(this);routeList.setOrientation(1);add(routeList,8);renderRoutes();
        add(btn("+ Add route",false,v->{routes.add(new Routes.Route("",Routes.HA));Routes.save(this,routes);renderRoutes();}),9);
        add(text("Detection sensitivity",21,FG),25);Spinner sensitivity=new Spinner(this);ArrayAdapter<String> sensAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"Standard", "More sensitive", "Less sensitive"});sensAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);sensitivity.setAdapter(sensAdapter);sensitivity.setSelection(Routes.prefs(this).getInt("sensitivity",0));sensitivity.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int pos,long id){Routes.prefs(MainActivity.this).edit().putInt("sensitivity",pos).apply();}public void onNothingSelected(AdapterView<?> p){}});add(sensitivity,6);add(text("More sensitive may increase false triggers. Restart listening to apply.",14,DIM),5);add(text("Background launching",21,FG),25);overlayText=text("",14,DIM);add(overlayText,5);
        add(btn("Allow display over other apps",false,v->{try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}catch(Exception e){startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));}}),8);
        add(text("Android may block background launches without this permission. If the setting is restricted, open Android Settings → Apps → Wake Router → ⋮ → Allow restricted settings, if available. Then enable display over other apps.",14,DIM),8);
        add(text("After detection, listening stops to release the microphone. Tap the notification to return and start listening again. No audio is saved or sent anywhere.",14,DIM),20);
    }
    private void renderRoutes(){routeList.removeAllViews();for(Routes.Route route:routes){
        LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(dp(14),dp(12),dp(14),dp(12));card.setBackground(bg(PANEL,14));
        card.addView(text("Wake name or phrase",13,DIM));EditText phrase=new EditText(this);phrase.setTextColor(FG);phrase.setHintTextColor(DIM);phrase.setSingleLine(true);phrase.setTextSize(18);phrase.setHint("Computer");phrase.setText(route.phrase);card.addView(phrase);
        Switch variants=new Switch(this);variants.setText("Natural prefixes");variants.setTextColor(FG);variants.setChecked(route.variants);card.addView(variants);
        TextView preview=text("",14,DIM);card.addView(preview);Runnable updatePreview=()->{try{List<String> p=KeywordPhrases.expand(route.phrase,route.variants,route.aliases);preview.setText("Listens for: "+String.join(" · ",p));}catch(IllegalArgumentException e){preview.setText("Enter a name to preview phrases");}};
        phrase.addTextChangedListener(watch(s->{route.phrase=s;Routes.save(this,routes);updatePreview.run();}));variants.setOnCheckedChangeListener((b,on)->{route.variants=on;Routes.save(this,routes);updatePreview.run();});
        card.addView(text("Extra phrases (optional, one per line)",13,DIM));EditText aliases=new EditText(this);aliases.setTextColor(FG);aliases.setHintTextColor(DIM);aliases.setTextSize(15);aliases.setHint("Computer, are you there?");aliases.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);aliases.setMinLines(2);aliases.setText(route.aliases);aliases.addTextChangedListener(watch(s->{route.aliases=s;Routes.save(this,routes);updatePreview.run();}));card.addView(aliases);updatePreview.run();
        card.addView(text("Launch target",13,DIM));TextView destination=text(Routes.targetLabel(this,route.target)+(Routes.intent(this,route.target)==null?" (unavailable)":""),16,FG);card.addView(destination);card.addView(btn("Choose app / activity",false,v->chooseTarget(route)));
        LinearLayout row=new LinearLayout(this);row.setOrientation(0);Button test=btn("Test launch",false,v->{Intent target=Routes.intent(this,route.target);if(target==null){Toast.makeText(this,"Target app or exported activity unavailable",Toast.LENGTH_LONG).show();return;}if(WakeService.running){Toast.makeText(this,"Stop listening before testing a launch",Toast.LENGTH_SHORT).show();return;}try{startActivity(target);}catch(Exception e){Toast.makeText(this,e.toString(),Toast.LENGTH_LONG).show();}});row.addView(test,new LinearLayout.LayoutParams(0,-2,1));Button remove=btn("Remove",false,v->{routes.remove(route);Routes.save(this,routes);renderRoutes();});row.addView(remove,new LinearLayout.LayoutParams(0,-2,1));card.addView(row);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(10);routeList.addView(card,p);
    }}
    private TextWatcher watch(java.util.function.Consumer<String> consumer){return new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){consumer.accept(s.toString());}public void afterTextChanged(Editable e){}};}
    private void chooseTarget(Routes.Route route){List<Routes.Target> presets=Routes.presets();List<Routes.Target> apps=Routes.apps(this);List<Routes.Target> all=new ArrayList<>(presets);all.addAll(apps);String[] labels=new String[all.size()];for(int i=0;i<all.size();i++){Routes.Target t=all.get(i);labels[i]=i<presets.size()?t.label+(Routes.intent(this,t.id)==null?" (unavailable)":""):t.label+" ›";}new AlertDialog.Builder(this).setTitle("Choose app or assistant preset").setItems(labels,(d,which)->{Routes.Target target=all.get(which);if(which<presets.size()){selectTarget(route,target.id);}else chooseActivity(route,target);}).setNegativeButton("Cancel",null).show();}
    private void chooseActivity(Routes.Route route,Routes.Target app){List<Routes.Target> activities=Routes.activities(this,app.id);if(activities.isEmpty()){Toast.makeText(this,"No accessible activities",Toast.LENGTH_SHORT).show();return;}String[] labels=new String[activities.size()];for(int i=0;i<labels.length;i++)labels[i]=activities.get(i).label;new AlertDialog.Builder(this).setTitle(app.label+" · choose activity").setItems(labels,(d,which)->selectTarget(route,activities.get(which).id)).setNegativeButton("Back",(d,w)->chooseTarget(route)).show();}
    private void selectTarget(Routes.Route route,String target){route.target=target;Routes.save(this,routes);renderRoutes();}
    private void update(){if(status==null)return;status.setText(Routes.prefs(this).getString("status","Ready · stopped"));overlayText.setText(Settings.canDrawOverlays(this)?"Background launch permission granted":"Background launch permission not granted");}
    @Override protected void onResume(){super.onResume();h.removeCallbacks(refresh);refresh.run();}
    @Override protected void onPause(){super.onPause();h.removeCallbacks(refresh);}
    private void start(){if(WakeService.running){Toast.makeText(this,"Already listening. Stop first to apply changes.",Toast.LENGTH_SHORT).show();return;}if(routes.isEmpty()){Toast.makeText(this,"Add a route first",Toast.LENGTH_SHORT).show();return;}if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},10);return;}if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED&&!Routes.prefs(this).getBoolean("asked_notifications",false)){Routes.prefs(this).edit().putBoolean("asked_notifications",true).apply();requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);return;}
        Routes.save(this,routes);try{startForegroundService(new Intent(this,WakeService.class));}catch(Exception e){Toast.makeText(this,"Could not start: "+e.getMessage(),Toast.LENGTH_LONG).show();}}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if((r==10&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)||r==11)start();}
}
