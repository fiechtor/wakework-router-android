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
    private boolean stopping,initialized,testMode,autoRearm,vadEnabled; private int graceSeconds;
    private RearmPolicy rearm; private AudioManager audioManager; private boolean audioCallbackRegistered; private String handoffStatus="";
    private final Runnable handoffTick=this::reconcile;
    private final AudioManager.AudioRecordingCallback recordingCallback=new AudioManager.AudioRecordingCallback(){@Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs){if(rearm!=null){if(!configs.isEmpty())rearm.ready(SystemClock.elapsedRealtime(),true,true,true);reconcile();}}}; private ContextMonitor monitor; private List<Routes.Route> routes;
    private boolean afterHandoff; private Capture capture; private PowerManager.WakeLock lock,handoffLock;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final class Capture {
        volatile boolean cancelled; boolean retryHandoff,afterHandoff; volatile AudioRecord recorder;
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
        if(intent!=null&&"STOP".equals(intent.getAction())){stopping=true;state("Stopped");stopSelf();return START_NOT_STICKY;}if(running)return START_NOT_STICKY;
        ContextConfig cfg=ContextConfig.load(this);routes=Routes.load(this);testMode=Routes.prefs(this).getBoolean("testMode",false);autoRearm=Routes.prefs(this).getBoolean("autoRearm",true);graceSeconds=RearmPolicy.clamp(Routes.prefs(this).getInt("rearmGrace",10));vadEnabled=Routes.prefs(this).getBoolean("vadEnabled",false);
        try{Notification n=ongoing("Checking listening conditions…");if(Build.VERSION.SDK_INT>=30)startForeground(NOTICE,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE|(cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0));else if(Build.VERSION.SDK_INT>=29)startForeground(NOTICE,n,cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0);else startForeground(NOTICE,n);
            getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);running=true;stopping=false;Diagnostics.add(this,"session",testMode?"Test session armed":"Session armed",null,null,null);
            monitor=new ContextMonitor(this,cfg,this::reconcile);monitor.start();initialized=true;reconcile();
        }catch(Exception e){state("Error · unable to start service");Diagnostics.add(this,"error","Unable to start foreground service",null,null,null);stopSelf();}
        return START_NOT_STICKY;
    }
    private void reconcile(){if(stopping||!initialized||monitor==null)return;String next=monitor.state();if(!next.equals(contextState)){contextState=next;Diagnostics.add(this,"context",next,null,null,null);}
        if(rearm!=null){checkHandoff();if(rearm!=null)return;}
        if(!monitor.matches()){if(capture!=null)capture.cancel();status("Paused · waiting for context");return;}
        if(capture!=null)return;
        Capture c=new Capture();c.afterHandoff=afterHandoff;afterHandoff=false;capture=c;lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:Listening");lock.acquire();status("Starting local keyword engine…");new Thread(()->listen(c),"wake-word-engine").start();
    }
    private void beginHandoff(){
        rearm=new RearmPolicy(graceSeconds);handoffStatus="";
        audioManager=getSystemService(AudioManager.class);
        if(audioManager!=null)try{audioManager.registerAudioRecordingCallback(recordingCallback,main);audioCallbackRegistered=true;}catch(RuntimeException ignored){}
        Diagnostics.add(this,"session","Microphone released; waiting to re-arm",null,null,null);
        reconcile();
    }
    private void checkHandoff(){
        main.removeCallbacks(handoffTick);
        boolean known=false,busy=false;
        if(audioManager!=null)try{List<AudioRecordingConfiguration> recordings=audioManager.getActiveRecordingConfigurations();known=recordings!=null;busy=known&&!recordings.isEmpty();}catch(RuntimeException ignored){}
        boolean contextOk=monitor.matches();
        if(contextOk&&known&&!busy){if(handoffLock==null||!handoffLock.isHeld()){handoffLock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:RearmGrace");handoffLock.acquire((graceSeconds+5L)*1000);}}
        else releaseHandoffLock();
        if(rearm.ready(SystemClock.elapsedRealtime(),known,busy,contextOk)){
            endHandoff();afterHandoff=true;getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);Diagnostics.add(this,"session","Microphone idle; re-arming",null,null,null);return;
        }
        String message=!contextOk?"Paused · waiting for context":!known?"Paused · microphone state unavailable":busy?"Paused · another app is recording":"Paused · waiting "+graceSeconds+" s of microphone inactivity";
        if(!message.equals(handoffStatus)){handoffStatus=message;status(message);Diagnostics.add(this,"session",message,null,null,null);}
        main.postDelayed(handoffTick,1000);
    }
    private void releaseHandoffLock(){if(handoffLock!=null&&handoffLock.isHeld())handoffLock.release();handoffLock=null;}
    private void endHandoff(){
        releaseHandoffLock();
        main.removeCallbacks(handoffTick);rearm=null;
        if(audioCallbackRegistered&&audioManager!=null)try{audioManager.unregisterAudioRecordingCallback(recordingCallback);}catch(RuntimeException ignored){}
        audioCallbackRegistered=false;audioManager=null;
    }
    private File copy(String name)throws IOException{File dir=new File(getFilesDir(),"models");if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create model directory");File out=new File(dir,name);if(out.exists()&&out.length()>0)return out;File tmp=new File(dir,name+".tmp");try(InputStream in=getAssets().open("model/"+name);OutputStream os=new FileOutputStream(tmp)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)os.write(b,0,n);}if(!tmp.renameTo(out))throw new IOException("Cannot install model");return out;}

    private boolean microphoneIdle(){try{AudioManager manager=getSystemService(AudioManager.class);return manager!=null&&manager.getActiveRecordingConfigurations().isEmpty();}catch(RuntimeException e){return false;}}
    private int batteryPercent(){BatteryManager b=getSystemService(BatteryManager.class);return b==null?-1:b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);}
    private void listen(Capture c){KeywordSpotter kws=null;OnlineStream stream=null;Vad vad=null;AudioRecord audio=null;String match=null,error=null;Double ms=null;long readFrames=0,decodedFrames=0,wallStart=-1,cpuStart=0,processStart=0;int startBattery=-1;String captureId=UUID.randomUUID().toString();
        try{String keywords=Routes.keywords(this,routes);File tokens=copy("tokens.txt");File keyFile=new File(tokens.getParentFile(),"keywords.txt");try(FileOutputStream out=new FileOutputStream(keyFile)){out.write(keywords.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
            OnlineModelConfig model=new OnlineModelConfig();OnlineTransducerModelConfig transducer=new OnlineTransducerModelConfig();transducer.setEncoder(copy("encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());transducer.setDecoder(copy("decoder-epoch-13-avg-2-chunk-16-left-64.onnx").getAbsolutePath());transducer.setJoiner(copy("joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());model.setTransducer(transducer);model.setTokens(tokens.getAbsolutePath());model.setNumThreads(1);model.setProvider("cpu");
            KeywordSpotterConfig conf=new KeywordSpotterConfig();conf.setModelConfig(model);conf.setKeywordsFile(keyFile.getAbsolutePath());int sensitivity=Routes.prefs(this).getInt("sensitivity",0);conf.setKeywordsThreshold(sensitivity==1?0.15f:sensitivity==2?0.4f:0.25f);conf.setKeywordsScore(sensitivity==1?2.0f:sensitivity==2?1.0f:1.5f);conf.setNumTrailingBlanks(2);kws=new KeywordSpotter(null,conf);stream=kws.createStream("");
            SpeechGate gate=new SpeechGate();
            if(vadEnabled){try{SileroVadModelConfig silero=new SileroVadModelConfig();silero.setModel(copy("silero_vad.onnx").getAbsolutePath());silero.setWindowSize(SpeechGate.FRAME);silero.setThreshold(0.5f);VadModelConfig vc=new VadModelConfig();vc.setSileroVadModelConfig(silero);vc.setNumThreads(1);vc.setSampleRate(16000);vc.setProvider("cpu");vad=new Vad(null,vc);}catch(Exception|LinkageError e){Diagnostics.add(this,"error","VAD initialization failed; using continuous recognition",null,null,null);}}


            if(c.afterHandoff&&!microphoneIdle())c.retryHandoff=true;
            if(!c.cancelled&&!c.retryHandoff){int buffer=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);if(buffer<=0)throw new IOException("16 kHz microphone unavailable");audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(buffer,6400));c.recorder=audio;if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Cannot initialize microphone");
                if(!c.cancelled){audio.startRecording();if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Cannot start microphone");main.post(()->{if(!stopping&&!c.cancelled&&capture==c)status(testMode?"Listening · test mode":"Listening · "+routes.size()+" route(s)");});
                    short[] pcm=new short[SpeechGate.FRAME];float[] frame=new float[SpeechGate.FRAME];int filled=0;wallStart=SystemClock.elapsedRealtime();cpuStart=Debug.threadCpuTimeNanos();processStart=android.os.Process.getElapsedCpuTime();startBattery=batteryPercent();
                    while(!c.cancelled){
                        int n=audio.read(pcm,0,pcm.length);if(n<0){if(c.cancelled)break;throw new IOException("Microphone read error: "+n);}if(n==0||c.cancelled)continue;
                        for(int i=0;i<n&&!c.cancelled;i++){
                            frame[filled++]=pcm[i]/32768f;if(filled<frame.length)continue;filled=0;readFrames++;
                            SpeechGate.Result batch;
                            if(vad==null)batch=new SpeechGate.Result(Collections.singletonList(frame),false);
                            else{
                                try{batch=gate.accept(frame,vad.compute(frame)>=0.5f);}
                                catch(Exception|LinkageError e){vad.release();vad=null;kws.reset(stream);Diagnostics.add(this,"error","VAD failed; using continuous recognition",null,null,null);batch=new SpeechGate.Result(Collections.singletonList(frame),false);}
                            }
                            for(float[] samples:batch.frames){if(c.cancelled||match!=null)break;decodedFrames++;stream.acceptWaveform(samples,16000);
                                while(!c.cancelled&&kws.isReady(stream)){
                                    long t=SystemClock.elapsedRealtimeNanos();kws.decode(stream);String key=kws.getResult(stream).getKeyword();double elapsed=(SystemClock.elapsedRealtimeNanos()-t)/1000000.0;
                                    if(key!=null&&!key.isEmpty()){
                                        if(testMode){final String k=key;main.post(()->{if(!stopping&&!c.cancelled&&capture==c)recordMatch(k,elapsed,false);});kws.reset(stream);break;}
                                        else{match=key;ms=elapsed;break;}
                                    }
                                }
                            }
                            if(batch.reset&&match==null)kws.reset(stream);
                            if(readFrames%9375==0)Diagnostics.performance(this,captureId,SystemClock.elapsedRealtime()-wallStart,readFrames,decodedFrames,(Debug.threadCpuTimeNanos()-cpuStart)/1000000,android.os.Process.getElapsedCpuTime()-processStart,startBattery,batteryPercent(),vadEnabled,vad!=null,testMode,false);
                            if(match!=null)break;
                        }
                        if(match!=null)break;
                    }

                }
            }
        }catch(Throwable e){android.util.Log.e("WakeRouter","Listening failed",e);error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}finally{c.recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}if(wallStart>=0)Diagnostics.performance(this,captureId,SystemClock.elapsedRealtime()-wallStart,readFrames,decodedFrames,(Debug.threadCpuTimeNanos()-cpuStart)/1000000,android.os.Process.getElapsedCpuTime()-processStart,startBattery,batteryPercent(),vadEnabled,vad!=null,testMode,true);if(stream!=null)stream.release();if(kws!=null)kws.release();if(vad!=null)vad.release();}
        final String result=match,problem=error;final Double timing=ms;main.post(()->finish(c,result,problem,timing));
    }
    private void releaseLock(){if(lock!=null&&lock.isHeld())lock.release();lock=null;}
    private void finish(Capture c,String result,String problem,Double timing){if(capture!=c)return;capture=null;releaseLock();if(stopping)return;if(c.retryHandoff){beginHandoff();return;}if(c.cancelled||!monitor.matches()){reconcile();return;}if(result!=null){recordMatch(result,timing,true);if(autoRearm)beginHandoff();else stopSelf();}else if(problem!=null){state("Error · "+problem);Diagnostics.add(this,"error","Recognition failed; check configured phrases and permissions",null,null,null);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Wake Router stopped","Recognition failed. Open settings to review.").setAutoCancel(true).build());stopSelf();}else{state("Stopped");stopSelf();}}
    private void recordMatch(String key,Double timing,boolean launch){try{String[] parts=key.split("_");if(parts.length!=3||!"ROUTE".equals(parts[0])||!parts[2].startsWith("A"))throw new IllegalArgumentException();Routes.Route r=routes.get(Integer.parseInt(parts[1]));String alias=KeywordPhrases.expand(r.phrase,r.variants,r.aliases).get(Integer.parseInt(parts[2].substring(1)));Diagnostics.add(this,"match",launch?"Wake phrase detected":"Test match · no app launched",r.phrase,alias,timing);if(launch)dispatch(r);}catch(Exception e){state("Error · invalid detection result");Diagnostics.add(this,"error","Invalid keyword result",null,null,null);}}
    private void dispatch(Routes.Route route){Intent target=Routes.intent(this,route.target,route.mode,route.prompt);if(target==null){state("Detected: "+route.phrase+" · target unavailable");Diagnostics.add(this,"launch","Target unavailable",route.phrase,null,null);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Target unavailable. Tap to configure.").setAutoCancel(true).build());return;}
        state("Detected: "+route.phrase+(autoRearm?" · microphone released":" · listening stopped"));PendingIntent open=PendingIntent.getActivity(this,3,target,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,autoRearm?"Microphone released. Re-arming after inactivity.":"Listening stopped. Open target or re-arm in Wake Router.").addAction(0,"Open target",open).addAction(0,"Configure / re-arm",router()).setAutoCancel(true).build());
        try{startActivity(target);Diagnostics.add(this,"launch","Launch requested (Android may block background launch)",route.phrase,null,null);}catch(Exception e){state("Detected: "+route.phrase+" · tap notification to launch");Diagnostics.add(this,"launch","Launch blocked or failed",route.phrase,null,null);}
    }
    @Override public void onDestroy(){stopping=true;initialized=false;endHandoff();if(!Routes.prefs(this).getString("status","").startsWith("Error")&&(autoRearm||Routes.prefs(this).getString("status","").equals("Stopped")))getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);if(monitor!=null)monitor.close();if(capture!=null)capture.cancel();releaseLock();running=false;contextState="";String s=Routes.prefs(this).getString("status","");if(s.startsWith("Listening")||s.startsWith("Starting")||s.startsWith("Paused"))state("Stopped");Diagnostics.add(this,"session","Session stopped",null,null,null);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
