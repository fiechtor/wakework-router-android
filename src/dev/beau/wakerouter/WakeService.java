package dev.beau.wakerouter;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.util.*;

public class WakeService extends Service {
    private static final String CHANNEL="wake_router"; private static final int NOTICE=101, MATCH_NOTICE=102;
    static volatile boolean running=false;
    private volatile boolean stopping; private volatile AudioRecord recorder; private PowerManager.WakeLock lock; private Thread worker;
    private final Handler main=new Handler(Looper.getMainLooper());
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){super.onCreate();NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Wake Router",NotificationManager.IMPORTANCE_LOW));}
    private PendingIntent router(){return PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private Notification.Builder note(String title,String message){return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_wave).setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message)).setContentIntent(router());}
    private void state(String value){Routes.prefs(this).edit().putString("status",value).apply();}
    @Override public int onStartCommand(Intent intent,int flags,int startId){if(intent!=null&&"STOP".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}if(worker!=null)return START_NOT_STICKY;
        Intent stop=new Intent(this,WakeService.class).setAction("STOP");PendingIntent stopPi=PendingIntent.getService(this,2,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(NOTICE,note("Wake Router is listening","Starting local keyword engine…").setOngoing(true).addAction(0,"Stop",stopPi).build());getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);running=true;stopping=false;state("Starting local keyword engine…");lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:Listening");lock.acquire();
        final List<Routes.Route> routes=Routes.load(this);worker=new Thread(()->listen(routes),"wake-word-engine");worker.start();return START_NOT_STICKY;
    }
    private File copy(String name)throws IOException{File dir=new File(getFilesDir(),"models");if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create model directory");File out=new File(dir,name);if(out.exists()&&out.length()>0)return out;File tmp=new File(dir,name+".tmp");try(InputStream in=getAssets().open("model/"+name);OutputStream os=new FileOutputStream(tmp)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)os.write(b,0,n);}if(!tmp.renameTo(out))throw new IOException("Cannot install model");return out;}
    private void listen(List<Routes.Route> routes){KeywordSpotter kws=null;OnlineStream stream=null;AudioRecord audio=null;String match=null,error=null;
        try{String keywords=Routes.keywords(this,routes);File tokens=copy("tokens.txt");File keyFile=new File(tokens.getParentFile(),"keywords.txt");try(FileOutputStream out=new FileOutputStream(keyFile)){out.write(keywords.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
            OnlineModelConfig model=new OnlineModelConfig();OnlineTransducerModelConfig transducer=new OnlineTransducerModelConfig();transducer.setEncoder(copy("encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());transducer.setDecoder(copy("decoder-epoch-13-avg-2-chunk-16-left-64.onnx").getAbsolutePath());transducer.setJoiner(copy("joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());model.setTransducer(transducer);model.setTokens(tokens.getAbsolutePath());model.setNumThreads(1);model.setProvider("cpu");
            KeywordSpotterConfig conf=new KeywordSpotterConfig();conf.setModelConfig(model);conf.setKeywordsFile(keyFile.getAbsolutePath());int sensitivity=Routes.prefs(this).getInt("sensitivity",0);conf.setKeywordsThreshold(sensitivity==1?0.15f:sensitivity==2?0.4f:0.25f);conf.setKeywordsScore(sensitivity==1?2.0f:sensitivity==2?1.0f:1.5f);conf.setNumTrailingBlanks(2);kws=new KeywordSpotter(null,conf);stream=kws.createStream("");
            if(stopping)return;int buffer=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);if(buffer<=0)throw new IOException("16 kHz microphone unavailable");audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(buffer,6400));recorder=audio;if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Cannot initialize microphone");if(stopping)return;audio.startRecording();if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Cannot start microphone");
            state("Listening · "+routes.size()+" route"+(routes.size()==1?"":"s"));main.post(()->{if(!stopping){PendingIntent stopPi=PendingIntent.getService(this,2,new Intent(this,WakeService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);getSystemService(NotificationManager.class).notify(NOTICE,note("Wake Router is listening","Say one of your configured wake phrases.").setOngoing(true).addAction(0,"Stop",stopPi).build());}});short[] pcm=new short[1600];while(!stopping){int n=audio.read(pcm,0,pcm.length);if(n<0){if(stopping)break;throw new IOException("Microphone read error: "+n);}if(n==0)continue;float[] samples=new float[n];for(int i=0;i<n;i++)samples[i]=pcm[i]/32768f;stream.acceptWaveform(samples,16000);while(kws.isReady(stream)){kws.decode(stream);String key=kws.getResult(stream).getKeyword();if(key!=null&&!key.isEmpty()){match=key;break;}}if(match!=null)break;}
        }catch(Throwable e){android.util.Log.e("WakeRouter","Listening failed",e);error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}finally{recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}if(stream!=null)stream.release();if(kws!=null)kws.release();}
        if(stopping)return;final String result=match,problem=error;main.post(()->{if(stopping)return;if(result!=null&&result.startsWith("ROUTE_")){try{int i=Integer.parseInt(result.substring(6));Routes.Route route=routes.get(i);dispatch(route);}catch(Exception e){state("Detection error: "+e.getMessage());}}else if(problem!=null){state("Error · "+problem);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Wake Router stopped",problem).setAutoCancel(true).build());}else state("Stopped");stopSelf();});
    }
    private void dispatch(Routes.Route route){Intent target=Routes.intent(this,route.target);if(target==null){state("Detected: "+route.phrase+" · target unavailable");getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Target app unavailable. Tap to configure.").setAutoCancel(true).build());return;}
        state("Detected: "+route.phrase+" · listening paused");PendingIntent open=PendingIntent.getActivity(this,3,target,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Listening paused. Open the target or return to Wake Router to re-arm.").addAction(0,"Open target",open).addAction(0,"Configure / re-arm",router()).setAutoCancel(true).build());
        try{startActivity(target);}catch(Exception e){state("Detected: "+route.phrase+" · tap notification to launch");}
    }
    @Override public void onDestroy(){stopping=true;AudioRecord a=recorder;if(a!=null){try{a.stop();}catch(Exception ignored){}}if(lock!=null&&lock.isHeld())lock.release();running=false;String s=Routes.prefs(this).getString("status","");if(s.startsWith("Listening")||s.startsWith("Starting"))state("Stopped");stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
