package dev.beau.wakerouter;
public class SpeechGateTest {
 public static void main(String[] args){
  SpeechGate g=new SpeechGate();float[] f=new float[SpeechGate.FRAME];
  for(int i=0;i<100;i++){f[0]=i;check(g.accept(f,false).frames.isEmpty());}
  f[0]=100;SpeechGate.Result a=g.accept(f,true);check(a.frames.size()==31&&a.frames.get(0)[0]==70&&a.frames.get(29)[0]==99&&!a.reset);
  for(int i=0;i<SpeechGate.HANGOVER-1;i++){SpeechGate.Result r=g.accept(f,false);check(r.frames.size()==1&&!r.reset);}
  check(g.accept(f,true).frames.size()==1);
  for(int i=0;i<SpeechGate.HANGOVER-1;i++)check(!g.accept(f,false).reset);
  check(g.accept(f,false).reset);check(g.accept(f,false).frames.isEmpty());check(g.accept(f,true).frames.size()==2);
  System.out.println("VAD pre-roll, bounded history, hangover and stream reset checks passed.");
 }
 private static void check(boolean v){if(!v)throw new AssertionError();}
}
