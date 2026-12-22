package dev.beau.wakerouter;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.util.*;

public class WakeService extends Service {
    private static final String CHANNEL="wake_router"; private static final int NOTICE=101, MATCH_NOTICE=102;
    static volatile boolean running=false;
    static volatile String contextState="";
    private boolean stopping,initialized,testMode; private ContextMonitor monitor; private List<Routes.Route> routes;
    private Capture capture; private PowerManager.WakeLock lock;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final class Capture {
        volatile boolean cancelled; volatile AudioRecord recorder;
        void cancel(){cancelled=true;AudioRecord a=recorder;if(a!=null)try{a.stop();}catch(Exception ignored){}}
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){super.onCreate();getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Wake Router",NotificationManager.IMPORTANCE_LOW));}
    private PendingIntent router(){return PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private Notification.Builder note(String title,String message){return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_wave).setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message)).setContentIntent(router());}
    private Notification ongoing(String message){PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,WakeService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);return note("Wake Router",message).setOngoing(true).addAction(0,"Stop",stop).build();}
    private void state(String value){Routes.prefs(this).edit().putString("status",value).apply();}
    private void status(String value){state(value);getSystemService(NotificationManager.class).notify(NOTICE,ongoing(value));}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&"STOP".equals(intent.getAction())){state("Stopped");stopSelf();return START_NOT_STICKY;}if(running)return START_NOT_STICKY;
        ContextConfig cfg=ContextConfig.load(this);routes=Routes.load(this);testMode=Routes.prefs(this).getBoolean("testMode",false);
        try{Notification n=ongoing("Checking listening conditions…");if(Build.VERSION.SDK_INT>=30)startForeground(NOTICE,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE|(cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0));else if(Build.VERSION.SDK_INT>=29)startForeground(NOTICE,n,cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0);else startForeground(NOTICE,n);
            getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);running=true;stopping=false;Diagnostics.add(this,"session",testMode?"Test session armed":"Session armed",null,null,null);
            monitor=new ContextMonitor(this,cfg,this::reconcile);monitor.start();initialized=true;reconcile();
        }catch(Exception e){state("Error · unable to start service");Diagnostics.add(this,"error","Unable to start foreground service",null,null,null);stopSelf();}
        return START_NOT_STICKY;
    }
    private void reconcile(){if(stopping||!initialized||monitor==null)return;String next=monitor.state();if(!next.equals(contextState)){contextState=next;Diagnostics.add(this,"context",next,null,null,null);}
        if(!monitor.matches()){if(capture!=null)capture.cancel();status("Paused · waiting for context");return;}
        if(capture!=null)return;
        Capture c=new Capture();capture=c;lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:Listening");lock.acquire();status("Starting local keyword engine…");new Thread(()->listen(c),"wake-word-engine").start();
    }
    private File copy(String name)throws IOException{File dir=new File(getFilesDir(),"models");if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create model directory");File out=new File(dir,name);if(out.exists()&&out.length()>0)return out;File tmp=new File(dir,name+".tmp");try(InputStream in=getAssets().open("model/"+name);OutputStream os=new FileOutputStream(tmp)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)os.write(b,0,n);}if(!tmp.renameTo(out))throw new IOException("Cannot install model");return out;}

    private void listen(Capture c){KeywordSpotter kws=null;OnlineStream stream=null;AudioRecord audio=null;String match=null,error=null;Double ms=null;
        try{String keywords=Routes.keywords(this,routes);File tokens=copy("tokens.txt");File keyFile=new File(tokens.getParentFile(),"keywords.txt");try(FileOutputStream out=new FileOutputStream(keyFile)){out.write(keywords.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
            OnlineModelConfig model=new OnlineModelConfig();OnlineTransducerModelConfig transducer=new OnlineTransducerModelConfig();transducer.setEncoder(copy("encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());transducer.setDecoder(copy("decoder-epoch-13-avg-2-chunk-16-left-64.onnx").getAbsolutePath());transducer.setJoiner(copy("joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());model.setTransducer(transducer);model.setTokens(tokens.getAbsolutePath());model.setNumThreads(1);model.setProvider("cpu");
            KeywordSpotterConfig conf=new KeywordSpotterConfig();conf.setModelConfig(model);conf.setKeywordsFile(keyFile.getAbsolutePath());int sensitivity=Routes.prefs(this).getInt("sensitivity",0);conf.setKeywordsThreshold(sensitivity==1?0.15f:sensitivity==2?0.4f:0.25f);conf.setKeywordsScore(sensitivity==1?2.0f:sensitivity==2?1.0f:1.5f);conf.setNumTrailingBlanks(2);kws=new KeywordSpotter(null,conf);stream=kws.createStream("");

            if(!c.cancelled){int buffer=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);if(buffer<=0)throw new IOException("16 kHz microphone unavailable");audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(buffer,6400));c.recorder=audio;if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Cannot initialize microphone");
                if(!c.cancelled){audio.startRecording();if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Cannot start microphone");main.post(()->{if(!stopping&&!c.cancelled&&capture==c)status(testMode?"Listening · test mode":"Listening · "+routes.size()+" route(s)");});
                    short[] pcm=new short[1600];while(!c.cancelled){int n=audio.read(pcm,0,pcm.length);if(n<0){if(c.cancelled)break;throw new IOException("Microphone read error: "+n);}if(n==0||c.cancelled)continue;float[] samples=new float[n];for(int i=0;i<n;i++)samples[i]=pcm[i]/32768f;stream.acceptWaveform(samples,16000);while(!c.cancelled&&kws.isReady(stream)){long t=SystemClock.elapsedRealtimeNanos();kws.decode(stream);String key=kws.getResult(stream).getKeyword();double elapsed=(SystemClock.elapsedRealtimeNanos()-t)/1000000.0;if(key!=null&&!key.isEmpty()){if(testMode){final String k=key;main.post(()->{if(!stopping&&!c.cancelled&&capture==c)recordMatch(k,elapsed,false);});stream.release();stream=null;stream=kws.createStream("");}else{match=key;ms=elapsed;break;}}}if(match!=null)break;}
                }
            }
        }catch(Throwable e){android.util.Log.e("WakeRouter","Listening failed",e);error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}finally{c.recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}if(stream!=null)stream.release();if(kws!=null)kws.release();}
        final String result=match,problem=error;final Double timing=ms;main.post(()->finish(c,result,problem,timing));
    }
    private void releaseLock(){if(lock!=null&&lock.isHeld())lock.release();lock=null;}
    private void finish(Capture c,String result,String problem,Double timing){if(capture!=c)return;capture=null;releaseLock();if(stopping)return;if(c.cancelled||!monitor.matches()){reconcile();return;}if(result!=null){recordMatch(result,timing,true);stopSelf();}else if(problem!=null){state("Error · "+problem);Diagnostics.add(this,"error","Recognition failed; check configured phrases and permissions",null,null,null);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Wake Router stopped","Recognition failed. Open settings to review.").setAutoCancel(true).build());stopSelf();}else{state("Stopped");stopSelf();}}
    private void recordMatch(String key,Double timing,boolean launch){try{String[] parts=key.split("_");if(parts.length!=3||!"ROUTE".equals(parts[0])||!parts[2].startsWith("A"))throw new IllegalArgumentException();Routes.Route r=routes.get(Integer.parseInt(parts[1]));String alias=KeywordPhrases.expand(r.phrase,r.variants,r.aliases).get(Integer.parseInt(parts[2].substring(1)));Diagnostics.add(this,"match",launch?"Wake phrase detected":"Test match · no app launched",r.phrase,alias,timing);if(launch)dispatch(r);}catch(Exception e){state("Error · invalid detection result");Diagnostics.add(this,"error","Invalid keyword result",null,null,null);}}
    private void dispatch(Routes.Route route){Intent target=Routes.intent(this,route.target);if(target==null){state("Detected: "+route.phrase+" · target unavailable");Diagnostics.add(this,"launch","Target unavailable",route.phrase,null,null);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Target unavailable. Tap to configure.").setAutoCancel(true).build());return;}
        state("Detected: "+route.phrase+" · listening stopped");PendingIntent open=PendingIntent.getActivity(this,3,target,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Listening stopped. Open target or re-arm in Wake Router.").addAction(0,"Open target",open).addAction(0,"Configure / re-arm",router()).setAutoCancel(true).build());
        try{startActivity(target);Diagnostics.add(this,"launch","Launch requested (Android may block background launch)",route.phrase,null,null);}catch(Exception e){state("Detected: "+route.phrase+" · tap notification to launch");Diagnostics.add(this,"launch","Launch blocked or failed",route.phrase,null,null);}
    }
    @Override public void onDestroy(){stopping=true;initialized=false;if(monitor!=null)monitor.close();if(capture!=null)capture.cancel();releaseLock();running=false;contextState="";String s=Routes.prefs(this).getString("status","");if(s.startsWith("Listening")||s.startsWith("Starting")||s.startsWith("Paused"))state("Stopped");Diagnostics.add(this,"session","Session stopped",null,null,null);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
