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
    private static final int TEMPLATE_NONE=-1, TEMPLATE_SPEAKER_REJECTED=-2;
    static volatile boolean running=false;
    static volatile String contextState="";
    private boolean stopping,initialized,testMode,autoRearm,vadEnabled; private int graceSeconds; private PersonalizationStore.Profile[] personalProfiles; private SpeakerVerifier speakerVerifier; private boolean hasOwnerRoutes;
    private RearmPolicy rearm; private AudioManager audioManager; private boolean audioCallbackRegistered; private String handoffStatus="";
    private boolean awaitingMicRetry; private final RearmFlow rearmFlow=new RearmFlow(); private PowerManager.WakeLock retryLock;
    private final Runnable handoffTick=this::reconcile;
    private final Runnable micRetryTick=()->{if(stopping)return;awaitingMicRetry=false;releaseRetryLock();reconcile();};
    private final AudioManager.AudioRecordingCallback recordingCallback=new AudioManager.AudioRecordingCallback(){@Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs){if(rearm!=null){if(!configs.isEmpty())rearm.ready(SystemClock.elapsedRealtime(),true,true,true);reconcile();}}}; private ContextMonitor monitor; private List<Routes.Route> routes;
    private Capture capture; private PowerManager.WakeLock lock,handoffLock;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final class Capture {
        volatile boolean cancelled; boolean retryHandoff,resumed; volatile boolean listening; boolean silenced; volatile AudioRecord recorder;
        void cancel(){cancelled=true;AudioRecord a=recorder;if(a!=null)try{a.stop();}catch(Exception ignored){}}
    }
    private static final class MicBlockedException extends IOException { MicBlockedException(String message){super(message);} }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){super.onCreate();getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Wake Router",NotificationManager.IMPORTANCE_LOW));}
    private PendingIntent router(){return PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private Notification.Builder note(String title,String message){return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_wave).setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message)).setContentIntent(router());}
    private Notification ongoing(String message){PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,WakeService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);return note("Wake Router",message).setOngoing(true).addAction(0,"Stop",stop).build();}
    private void state(String value){Routes.prefs(this).edit().putString("status",value).apply();}
    private void status(String value){state(value);getSystemService(NotificationManager.class).notify(NOTICE,ongoing(value));}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&"STOP".equals(intent.getAction())){stopping=true;cancelMicRetry();state("Stopped");stopSelf();return START_NOT_STICKY;}if(running)return START_NOT_STICKY;
        ContextConfig cfg=ContextConfig.load(this);routes=Routes.load(this);personalProfiles=PersonalizationStore.profiles(this,routes);setupSpeaker();testMode=Routes.prefs(this).getBoolean("testMode",false);autoRearm=Routes.prefs(this).getBoolean("autoRearm",true);graceSeconds=RearmPolicy.clamp(Routes.prefs(this).getInt("rearmGrace",10));vadEnabled=Routes.prefs(this).getBoolean("vadEnabled",false);
        try{Notification n=ongoing("Checking listening conditions…");if(Build.VERSION.SDK_INT>=30)startForeground(NOTICE,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE|(cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0));else if(Build.VERSION.SDK_INT>=29)startForeground(NOTICE,n,cfg.wifi?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0);else startForeground(NOTICE,n);
            getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);running=true;stopping=false;Diagnostics.add(this,"session",testMode?"Test session armed":"Session armed",null,null,null);
            monitor=new ContextMonitor(this,cfg,this::reconcile);monitor.start();initialized=true;reconcile();
        }catch(Exception e){state("Error · unable to start service");Diagnostics.add(this,"error","Unable to start foreground service",null,null,null);stopSelf();}
        return START_NOT_STICKY;
    }
    private static String contextPaused(String state){return "Paused · waiting for context · "+state;}
    private void reconcile(){if(stopping||!initialized||monitor==null)return;String next=monitor.state();if(!next.equals(contextState)){contextState=next;Diagnostics.add(this,"context",next,null,null,null);}
        if(rearm!=null){checkHandoff();if(rearm!=null)return;}
        if(!monitor.matches()){rearmFlow.contextUnmatched();if(capture!=null)capture.cancel();cancelMicRetry();rearmFlow.clearRetry();status(contextPaused(next));return;}
        if(awaitingMicRetry)return;
        if(capture!=null)return;
        Capture c=new Capture();c.resumed=rearmFlow.beginCapture();capture=c;lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:Listening");lock.acquire();status("Starting local keyword engine…");new Thread(()->listen(c),"wake-word-engine").start();
    }
    private void beginHandoff(){
        cancelMicRetry();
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
            endHandoff();rearmFlow.handoffReady();getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);Diagnostics.add(this,"session","Microphone idle; re-arming",null,null,null);return;
        }
        String message=!contextOk?contextPaused(monitor.state()):!known?"Paused · microphone state unavailable":busy?"Paused · another app is recording":"Paused · waiting "+graceSeconds+" s of microphone inactivity";
        if(!message.equals(handoffStatus)){handoffStatus=message;status(message);Diagnostics.add(this,"session",message,null,null,null);}
        main.postDelayed(handoffTick,1000);
    }
    private void releaseHandoffLock(){if(handoffLock!=null&&handoffLock.isHeld())handoffLock.release();handoffLock=null;}
    private void acquireRetryLock(long delayMs){releaseRetryLock();PowerManager pm=getSystemService(PowerManager.class);if(pm==null)return;try{retryLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"WakeRouter:MicRetry");retryLock.acquire(delayMs+5000);}catch(RuntimeException ignored){retryLock=null;}}
    private void releaseRetryLock(){if(retryLock!=null&&retryLock.isHeld())retryLock.release();retryLock=null;}
    private void cancelMicRetry(){awaitingMicRetry=false;main.removeCallbacks(micRetryTick);releaseRetryLock();}
    private String listeningStatus(){return testMode?"Listening · test mode":"Listening · "+routes.size()+" route(s)";}
    private void refreshListeningStatus(Capture c,AudioRecord audio,boolean force){
        if(stopping||c.cancelled||capture!=c||(!c.listening&&!force))return;
        boolean silenced=c.silenced;
        if(Build.VERSION.SDK_INT>=29)try{AudioRecordingConfiguration config=audio.getActiveRecordingConfiguration();silenced=config!=null&&config.isClientSilenced();}catch(RuntimeException ignored){}
        if(!force&&silenced==c.silenced)return;
        boolean changed=silenced!=c.silenced;
        c.silenced=silenced;
        status(silenced?"Paused · Android is silencing the microphone":listeningStatus());
        if(changed)Diagnostics.add(this,"session",silenced?"Microphone input silenced by Android":"Microphone input unsilenced",null,null,null);
    }
    private static String microphoneMessage(String fallback,RuntimeException e){return e.getMessage()==null?fallback:fallback+": "+e.getMessage();}
    private void endHandoff(){
        releaseHandoffLock();
        main.removeCallbacks(handoffTick);rearm=null;
        if(audioCallbackRegistered&&audioManager!=null)try{audioManager.unregisterAudioRecordingCallback(recordingCallback);}catch(RuntimeException ignored){}
        audioCallbackRegistered=false;audioManager=null;
    }
    private boolean verifyCandidate(int routeIndex,short[] recent){
        PersonalizationStore.Profile profile=personalProfiles!=null&&routeIndex>=0&&routeIndex<personalProfiles.length?personalProfiles[routeIndex]:null;
        if(profile==null)return true;
        String phrase=routes!=null&&routeIndex<routes.size()?routes.get(routeIndex).phrase:null;
        long start=SystemClock.elapsedRealtimeNanos();
        try{
            WakeTemplate template=WakeTemplate.fromPcm(recent);
            WakeVerifier.Decision decision=WakeVerifier.verify(template,profile.positives,profile.negatives,profile.threshold);
            double ms=(SystemClock.elapsedRealtimeNanos()-start)/1000000.0;
            String detail=ScoreText.decision(decision)+" · "+String.format(Locale.US,"%.1f",ms)+" ms";
            Diagnostics.add(this,"personalization",detail,phrase,null,null);
            return decision.accepted;
        }catch(IllegalArgumentException e){
            double ms=(SystemClock.elapsedRealtimeNanos()-start)/1000000.0;
            Diagnostics.add(this,"personalization","Rejected · "+e.getMessage()+" · "+String.format(Locale.US,"%.1f",ms)+" ms",phrase,null,null);
            return false;
        }
    }
    private void setupSpeaker(){
        hasOwnerRoutes=false;for(Routes.Route route:routes)if(route.ownerOnly){hasOwnerRoutes=true;break;}
        speakerVerifier=null;
        if(!hasOwnerRoutes)return;
        try{
            SpeakerProfile profile=SpeakerProfileStore.load(this);
            if(profile==null||!profile.ready())Diagnostics.add(this,"speaker","Owner-only route active · complete voice enrollment; restricted matches fail closed",null,null,null);
            else speakerVerifier=SpeakerVerifier.create(this,profile);
        }catch(Throwable e){speakerVerifier=null;Diagnostics.add(this,"speaker","Speaker model unavailable; restricted matches fail closed",null,null,null);}
    }
    private boolean verifySpeaker(int routeIndex,short[] recent){
        if(routes==null||routeIndex<0||routeIndex>=routes.size())return true;
        Routes.Route route=routes.get(routeIndex);
        if(!route.ownerOnly)return true;
        if(speakerVerifier==null){Diagnostics.add(this,"speaker","Rejected · owner profile or speaker model unavailable",route.phrase,null,null);return false;}
        SpeakerVerifier.Result result=speakerVerifier.verify(recent);
        String detail=ScoreText.speaker(result.accepted,result.reason,result.similarity,result.threshold,result.speechMs);
        Diagnostics.add(this,"speaker",detail,route.phrase,null,null);
        return result.accepted;
    }
    private int templateCandidate(short[] recent){
        if(personalProfiles==null||routes==null)return TEMPLATE_NONE;
        WakeTemplate candidate;
        try{candidate=WakeTemplate.fromPcm(recent);}catch(IllegalArgumentException e){return TEMPLATE_NONE;}
        int best=-1;float bestRatio=Float.MAX_VALUE;WakeVerifier.Decision bestDecision=null;
        for(int i=0;i<personalProfiles.length&&i<routes.size();i++){
            PersonalizationStore.Profile profile=personalProfiles[i];if(profile==null)continue;
            WakeVerifier.Decision decision=WakeVerifier.verify(candidate,profile.positives,profile.negatives,profile.threshold);
            if(!decision.accepted)continue;
            float ratio=decision.positiveDistance/Math.max(0.05f,profile.threshold);
            if(ratio<bestRatio){bestRatio=ratio;best=i;bestDecision=decision;}
        }
        if(best<0||bestDecision==null)return TEMPLATE_NONE;
        if(!verifySpeaker(best,recent))return TEMPLATE_SPEAKER_REJECTED;
        Diagnostics.add(this,"personalization",ScoreText.templateFallback(bestDecision.positiveDistance,bestDecision.threshold),routes.get(best).phrase,null,null);
        return best;
    }
    private static short[] historySnapshot(short[] ring,int pos,long total){
        int size=(int)Math.min(total,ring.length);
        short[] out=new short[size];
        int start=(pos-size+ring.length)%ring.length;
        for(int i=0;i<size;i++)out[i]=ring[(start+i)%ring.length];
        return out;
    }

    private boolean microphoneIdle(){try{AudioManager manager=getSystemService(AudioManager.class);return manager!=null&&manager.getActiveRecordingConfigurations().isEmpty();}catch(RuntimeException e){return false;}}
    private int batteryPercent(){BatteryManager b=getSystemService(BatteryManager.class);return b==null?-1:b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);}
    private void listen(Capture c){KeywordSpotter kws=null;OnlineStream stream=null;Vad vad=null;AudioRecord audio=null;AudioManager.AudioRecordingCallback silenceCallback=null;boolean micFailure=false,templateMatch=false;String match=null,error=null;Double ms=null;long readFrames=0,decodedFrames=0,lastKwsAccept=-1,wallStart=-1,cpuStart=0,processStart=0;int startBattery=-1;String captureId=UUID.randomUUID().toString();
        try{String keywords=Routes.keywords(this,routes,true);kws=KwsFactory.create(this,keywords,Routes.prefs(this).getInt("sensitivity",0));stream=kws.createStream("");
            SpeechGate gate=new SpeechGate();FallbackGate segmentGate=new FallbackGate();boolean hasFallback=false;if(personalProfiles!=null)for(PersonalizationStore.Profile profile:personalProfiles)if(profile!=null){hasFallback=true;break;}
            if(vadEnabled){try{SileroVadModelConfig silero=new SileroVadModelConfig();silero.setModel(KwsFactory.copy(this,"silero_vad.onnx").getAbsolutePath());silero.setWindowSize(SpeechGate.FRAME);silero.setThreshold(0.5f);VadModelConfig vc=new VadModelConfig();vc.setSileroVadModelConfig(silero);vc.setNumThreads(1);vc.setSampleRate(16000);vc.setProvider("cpu");vad=new Vad(null,vc);}catch(Exception|LinkageError e){Diagnostics.add(this,"error","VAD initialization failed; using continuous recognition",null,null,null);}}


            if(RearmFlow.waitForIdle(c.resumed,microphoneIdle()))c.retryHandoff=true;
            if(!c.cancelled&&!c.retryHandoff){int buffer;try{buffer=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);}catch(RuntimeException e){throw new MicBlockedException(microphoneMessage("Cannot initialize microphone",e));}if(buffer<=0)throw new MicBlockedException("16 kHz microphone unavailable");try{audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(buffer,6400));}catch(RuntimeException e){throw new MicBlockedException(microphoneMessage("Cannot initialize microphone",e));}c.recorder=audio;if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new MicBlockedException("Cannot initialize microphone");
                if(!c.cancelled){
                    final AudioRecord recording=audio;
                    if(Build.VERSION.SDK_INT>=29){silenceCallback=new AudioManager.AudioRecordingCallback(){@Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs){refreshListeningStatus(c,recording,false);}};try{recording.registerAudioRecordingCallback(command->main.post(command),silenceCallback);}catch(RuntimeException ignored){silenceCallback=null;}}
                    try{recording.startRecording();}catch(RuntimeException e){throw new MicBlockedException(microphoneMessage("Cannot start microphone",e));}if(recording.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new MicBlockedException("Cannot start microphone");
                    main.post(()->{if(!stopping&&!c.cancelled&&capture==c){c.listening=true;refreshListeningStatus(c,recording,true);}});
                    short[] pcm=new short[SpeechGate.FRAME];float[] frame=new float[SpeechGate.FRAME];int filled=0;short[] history=new short[AudioFeatures.SAMPLE_RATE*5/2];int historyPos=0;long historyTotal=0;wallStart=SystemClock.elapsedRealtime();cpuStart=Debug.threadCpuTimeNanos();processStart=android.os.Process.getElapsedCpuTime();startBattery=batteryPercent();boolean healthy=false;
                    while(!c.cancelled){
                        int n;try{n=audio.read(pcm,0,pcm.length);}catch(RuntimeException e){if(c.cancelled)break;throw new MicBlockedException(microphoneMessage("Microphone read error",e));}if(n<0){if(c.cancelled)break;throw new MicBlockedException("Microphone read error: "+n);}if(n==0||c.cancelled)continue;
                        if(!healthy&&MicrophoneRetryPolicy.healthy(SystemClock.elapsedRealtime()-wallStart,readFrames)){healthy=true;main.post(()->{if(!stopping&&!c.cancelled&&capture==c)rearmFlow.healthy();});}
                        for(int i=0;i<n&&!c.cancelled;i++){
                            short raw=pcm[i];history[historyPos]=raw;historyPos=(historyPos+1)%history.length;historyTotal++;frame[filled++]=raw/32768f;if(filled<frame.length)continue;filled=0;readFrames++;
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
                                        int keyRoute=Routes.routeIndex(key);
                                        Routes.Route keyRouteConfig=keyRoute>=0&&keyRoute<routes.size()?routes.get(keyRoute):null;
                                        boolean needAudio=(personalProfiles!=null&&keyRoute>=0&&keyRoute<personalProfiles.length&&personalProfiles[keyRoute]!=null)||(keyRouteConfig!=null&&keyRouteConfig.ownerOnly);
                                        short[] recent=needAudio?historySnapshot(history,historyPos,historyTotal):null;
                                        if(personalProfiles!=null&&keyRoute>=0&&keyRoute<personalProfiles.length&&personalProfiles[keyRoute]!=null){
                                            if(!verifyCandidate(keyRoute,recent)){if(keyRouteConfig!=null&&keyRouteConfig.ownerOnly){segmentGate.speakerRejected();historyPos=0;historyTotal=0;}kws.reset(stream);break;}
                                        }
                                        if(!verifySpeaker(keyRoute,recent)){segmentGate.speakerRejected();historyPos=0;historyTotal=0;kws.reset(stream);break;}
                                        if(testMode){final String k=key;lastKwsAccept=SystemClock.elapsedRealtime();main.post(()->{if(!stopping&&!c.cancelled&&capture==c)recordMatch(k,elapsed,false,false);});kws.reset(stream);segmentGate.reset();break;}
                                        else{match=key;ms=elapsed;templateMatch=false;break;}
                                    }
                                }
                            }
                            boolean segmentEnded=match==null&&segmentGate.accept(frame);
                            if(match==null&&hasFallback&&(lastKwsAccept<0||SystemClock.elapsedRealtime()-lastKwsAccept>1000)&&segmentEnded){
                                short[] recent=historySnapshot(history,historyPos,historyTotal);
                                int templateRoute=templateCandidate(recent);
                                if(templateRoute==TEMPLATE_SPEAKER_REJECTED){historyPos=0;historyTotal=0;}
                                else if(templateRoute>=0){
                                    String templateKey="ROUTE_"+templateRoute+"_A0";
                                    if(testMode){final String k=templateKey;main.post(()->{if(!stopping&&!c.cancelled&&capture==c)recordMatch(k,null,false,true);});}
                                    else{match=templateKey;ms=null;templateMatch=true;}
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
        }catch(Throwable e){micFailure=e instanceof MicBlockedException;android.util.Log.e("WakeRouter","Listening failed",e);error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}finally{c.listening=false;if(silenceCallback!=null&&audio!=null&&Build.VERSION.SDK_INT>=29)try{audio.unregisterAudioRecordingCallback(silenceCallback);}catch(RuntimeException ignored){}c.recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}if(wallStart>=0)Diagnostics.performance(this,captureId,SystemClock.elapsedRealtime()-wallStart,readFrames,decodedFrames,(Debug.threadCpuTimeNanos()-cpuStart)/1000000,android.os.Process.getElapsedCpuTime()-processStart,startBattery,batteryPercent(),vadEnabled,vad!=null,testMode,true);if(stream!=null)stream.release();if(kws!=null)kws.release();if(vad!=null)vad.release();}
        final String result=match,problem=error;final Double timing=ms;final boolean micBlocked=micFailure,template=templateMatch;main.post(()->finish(c,result,problem,timing,micBlocked,template));
    }
    private void releaseLock(){if(lock!=null&&lock.isHeld())lock.release();lock=null;}
    private void finish(Capture c,String result,String problem,Double timing,boolean micFailure,boolean templateFallback){
        if(capture!=c)return;capture=null;releaseLock();if(stopping)return;
        if(c.retryHandoff){beginHandoff();return;}
        if(c.cancelled||!monitor.matches()){if(!monitor.matches())rearmFlow.contextUnmatched();rearmFlow.clearRetry();reconcile();return;}
        if(result!=null){rearmFlow.clearRetry();recordMatch(result,timing,true,templateFallback);if(autoRearm)beginHandoff();else stopSelf();}
        else if(problem!=null){
            if(micFailure&&c.resumed){
                if(rearmFlow.failure()){
                    long delay=rearmFlow.delayMs();
                    Diagnostics.add(this,"error","Microphone blocked: "+problem+"; retrying in "+(delay/1000)+" s ("+rearmFlow.failures()+"/"+MicrophoneRetryPolicy.MAX_FAILURES+")",null,null,null);
                    status("Paused · Android is blocking the microphone");
                    awaitingMicRetry=true;acquireRetryLock(delay);
                    main.removeCallbacks(micRetryTick);main.postDelayed(micRetryTick,delay);
                    return;
                }
                int failures=rearmFlow.failures();rearmFlow.clearRetry();
                Diagnostics.add(this,"error","Microphone blocked: "+problem+" after "+failures+" failures; open Wake Router and start again",null,null,null);
                state("Error · Android is blocking the microphone · open Wake Router and start again");
                getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Wake Router stopped","Android is blocking the microphone. Open Wake Router and tap Start to listen again.").setAutoCancel(true).build());
                stopSelf();return;
            }
            rearmFlow.clearRetry();state("Error · "+problem);
            Diagnostics.add(this,"error","Recognition failed; check configured phrases and permissions",null,null,null);
            getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Wake Router stopped","Recognition failed. Open settings to review.").setAutoCancel(true).build());
            stopSelf();
        }else{rearmFlow.clearRetry();state("Stopped");stopSelf();}
    }
    private void recordMatch(String key,Double timing,boolean launch,boolean templateFallback){try{String[] parts=key.split("_");if(parts.length!=3||!"ROUTE".equals(parts[0])||!parts[2].startsWith("A"))throw new IllegalArgumentException();int index=Integer.parseInt(parts[1]);Routes.Route r=routes.get(index);String alias=KeywordPhrases.expand(r.phrase,r.variants,r.aliases).get(Integer.parseInt(parts[2].substring(1)));boolean personalized=r.personal&&personalProfiles!=null&&index<personalProfiles.length&&personalProfiles[index]!=null;float threshold=personalized?Routes.PERSONAL_CANDIDATE_THRESHOLD:KwsFactory.threshold(Routes.prefs(this).getInt("sensitivity",0));String detail=ScoreText.match(!launch,templateFallback,threshold,personalized);Diagnostics.add(this,"match",detail,r.phrase,alias,timing,!launch);if(launch)dispatch(r);}catch(Exception e){state("Error · invalid detection result");Diagnostics.add(this,"error","Invalid keyword result",null,null,null);}}
    private void dispatch(Routes.Route route){Intent target=Routes.intent(this,route.target,route.mode,route.prompt);if(target==null){state("Detected: "+route.phrase+" · target unavailable");Diagnostics.add(this,"launch","Target unavailable",route.phrase,null,null);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,"Target unavailable. Tap to configure.").setAutoCancel(true).build());return;}
        state("Detected: "+route.phrase+(autoRearm?" · microphone released":" · listening stopped"));PendingIntent open=PendingIntent.getActivity(this,3,target,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);getSystemService(NotificationManager.class).notify(MATCH_NOTICE,note("Detected: "+route.phrase,autoRearm?"Microphone released. Re-arming after inactivity.":"Listening stopped. Open target or re-arm in Wake Router.").addAction(0,"Open target",open).addAction(0,"Configure / re-arm",router()).setAutoCancel(true).build());
        try{startActivity(target);Diagnostics.add(this,"launch","Launch requested (Android may block background launch)",route.phrase,null,null);}catch(Exception e){state("Detected: "+route.phrase+" · tap notification to launch");Diagnostics.add(this,"launch","Launch blocked or failed",route.phrase,null,null);}
    }
    @Override public void onDestroy(){stopping=true;initialized=false;personalProfiles=null;if(speakerVerifier!=null){speakerVerifier.release();speakerVerifier=null;}cancelMicRetry();rearmFlow.reset();endHandoff();if(!Routes.prefs(this).getString("status","").startsWith("Error")&&(autoRearm||Routes.prefs(this).getString("status","").equals("Stopped")))getSystemService(NotificationManager.class).cancel(MATCH_NOTICE);if(monitor!=null)monitor.close();if(capture!=null)capture.cancel();releaseLock();running=false;contextState="";String s=Routes.prefs(this).getString("status","");if(s.startsWith("Listening")||s.startsWith("Starting")||s.startsWith("Paused"))state("Stopped");Diagnostics.add(this,"session","Session stopped",null,null,null);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
