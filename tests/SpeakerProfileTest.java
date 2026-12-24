package dev.beau.wakerouter;
import java.util.*;
public class SpeakerProfileTest {
 public static void main(String[] args){
  float[] a=SpeakerProfile.normalize(new float[]{3f,4f});
  if(Math.abs(a[0]-0.6f)>1e-5f||Math.abs(a[1]-0.8f)>1e-5f)throw new AssertionError("normalize");
  if(Math.abs(SpeakerProfile.similarity(new float[]{1,0},new float[]{1,0})-1f)>1e-5f)throw new AssertionError("same");
  if(Math.abs(SpeakerProfile.similarity(new float[]{1,0},new float[]{0,1}))>1e-5f)throw new AssertionError("orthogonal");
  if(Math.abs(SpeakerProfile.similarity(new float[]{1,0},new float[]{-1,0})+1f)>1e-5f)throw new AssertionError("opposite");
  if(!Float.isNaN(SpeakerProfile.similarity(new float[]{0,0},new float[]{1,0})))throw new AssertionError("zero should be NaN");
  List<float[]> samples=new ArrayList<>();samples.add(new float[]{1,0.1f});samples.add(new float[]{0.9f,0.2f});samples.add(new float[]{1.1f,0.05f});
  SpeakerProfile profile=new SpeakerProfile(2,0.5f,samples,1234);
  if(!profile.ready()||profile.count()!=3)throw new AssertionError("ready/count");
  if(profile.similarityTo(new float[]{1,0.1f})<0.99f)throw new AssertionError("centroid similarity");
  if(!profile.verify(new float[]{1,0.15f}))throw new AssertionError("owner accepted");
  if(profile.verify(new float[]{-1,-0.1f}))throw new AssertionError("other accepted");
  if(profile.verify(new float[]{0,1}))throw new AssertionError("orthogonal accepted");
  float[] decoded=SpeakerProfile.decode(SpeakerProfile.encode(new float[]{0.25f,-0.5f,1.5f}));
  if(decoded.length!=3||decoded[1]!=-0.5f)throw new AssertionError("encode/decode");
  try{SpeakerProfile.decode("not-base64");throw new AssertionError("bad decode accepted");}catch(IllegalArgumentException expected){}
  SpeakerProfile partial=new SpeakerProfile(2,0.5f,samples.subList(0,2),1);
  if(partial.ready())throw new AssertionError("2 samples should not be ready");
  try{new SpeakerProfile(2,0.5f,Collections.singletonList(new float[]{1}),1);throw new AssertionError("dimension mismatch accepted");}catch(IllegalArgumentException expected){}
  System.out.println("Speaker cosine similarity, centroid, verification threshold, quantization round-trip and profile readiness passed.");
 }
}
