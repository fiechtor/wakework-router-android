package dev.beau.wakerouter;
import java.util.*;
public class PersonalizationTest {
 static short[] phrase(int[] freqs,int ms,int silenceMs,double amp){
  int rate=16000,total=(silenceMs*2+ms*freqs.length)*rate/1000;short[] pcm=new short[total];int pos=silenceMs*rate/1000;
  for(int freq:freqs){
   int n=ms*rate/1000;
   for(int i=0;i<n;i++){
    double env=Math.min(1.0,Math.min(i/(0.01*rate),(n-1-i)/(0.01*rate)));
    pcm[pos+i]=(short)Math.round(amp*env*Math.sin(2*Math.PI*freq*i/rate)*22000);
   }
   pos+=n;
  }
  return pcm;
 }
 public static void main(String[] args){
  if(AudioFeatures.activeBounds(phrase(new int[]{0},10,400,0.0))!=null)throw new AssertionError("silence trimmed");
  short[] a=phrase(new int[]{350,900,500,1300},120,500,1.0);
  short[] b=phrase(new int[]{350,900,500,1300},130,450,0.75);
  short[] c=phrase(new int[]{1400,700,300,1600},120,500,1.0);
  int[] bounds=AudioFeatures.activeBounds(a);if(bounds==null||bounds[0]<6000||bounds[0]>8000||bounds[1]<15500||bounds[1]>18000)throw new AssertionError(Arrays.toString(bounds==null?new int[0]:bounds));
  float[][] fa=AudioFeatures.mfcc(a);if(fa.length<30||fa.length>110)throw new AssertionError("frames="+fa.length);
  for(float[] frame:fa)for(float v:frame)if(!Float.isFinite(v))throw new AssertionError("non-finite feature");
  WakeTemplate ta=WakeTemplate.fromPcm(a),tb=WakeTemplate.fromPcm(b),tc=WakeTemplate.fromPcm(c);
  WakeTemplate decoded=WakeTemplate.decode(ta.encode());
  if(WakeVerifier.distance(ta,decoded)>0.1f)throw new AssertionError("roundtrip distance="+WakeVerifier.distance(ta,decoded));
  float same=WakeVerifier.distance(ta,tb),different=WakeVerifier.distance(ta,tc);
  if(!(same<different)||same>=different)throw new AssertionError("same="+same+" different="+different);
  float threshold=WakeVerifier.calibrateThreshold(Arrays.asList(ta,tb));
  if(threshold<0.8f||threshold>4f)throw new AssertionError("threshold="+threshold);
  if(!WakeVerifier.verify(tb,Arrays.asList(ta,ta),null,threshold).accepted)throw new AssertionError("positive rejected");
  if(WakeVerifier.verify(tc,Arrays.asList(ta,ta),null,0.8f).accepted)throw new AssertionError("far template accepted");
  if(WakeVerifier.verify(tb,Arrays.asList(ta),Arrays.asList(tb),threshold).accepted)throw new AssertionError("negative closer than positive should reject");
  Map<String,String> dict=new HashMap<>();dict.put("HEY","HH EY1");dict.put("COMPUTER","K AH0 M P Y UW1 T ER0");
  String encoded=KeywordPhrases.encode(Arrays.asList(Arrays.asList("hey computer"),Arrays.asList("computer")),dict,new float[]{0.12f,0f});
  if(!encoded.contains("HH EY1 K AH0 M P Y UW1 T ER0 #0.12 @ROUTE_0_A0")||encoded.contains("K AH0 M P Y UW1 T ER0 #0.00 @ROUTE_1_A0"))throw new AssertionError(encoded);
  try{KeywordPhrases.encode(Arrays.asList(Arrays.asList("hey computer"),Arrays.asList("hey computer")),dict,new float[]{0.12f,0f});throw new AssertionError("duplicate should fail");}catch(IllegalArgumentException expected){}
  System.out.println("MFCC endpointing, template quantization, DTW calibration, verifier decisions and per-route keyword thresholds passed.");
 }
}
