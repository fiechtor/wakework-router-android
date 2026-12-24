package dev.beau.wakerouter;
public class TemplateGateTest {
 public static void main(String[] args){
  TemplateGate gate=new TemplateGate();
  for(int i=0;i<40;i++)if(gate.acceptRms(0.002f))throw new AssertionError("silence triggered");
  if(gate.active())throw new AssertionError("active after silence");
  for(int i=0;i<2;i++)gate.acceptRms(0.04f);
  for(int i=0;i<30;i++)if(gate.acceptRms(0.002f))throw new AssertionError("short blip triggered");
  for(int i=0;i<25;i++)gate.acceptRms(0.05f);
  if(!gate.active())throw new AssertionError("speech did not activate gate");
  boolean ended=false;int silentFrames=0;
  for(int i=0;i<30;i++){
   boolean e=gate.acceptRms(0.002f);if(e){ended=true;silentFrames=i+1;break;}
  }
  if(!ended||silentFrames<TemplateGate.HANGOVER_FRAMES||silentFrames>TemplateGate.HANGOVER_FRAMES+2)throw new AssertionError("silence end="+ended+" frames="+silentFrames);
  for(int i=0;i<40;i++)if(gate.acceptRms(0.002f))throw new AssertionError("repeated trigger");
  for(int i=0;i<150;i++)gate.acceptRms(0.012f);
  TemplateGate noisy=new TemplateGate();
  for(int i=0;i<100;i++)noisy.acceptRms(0.012f);
  for(int i=0;i<20;i++)noisy.acceptRms(0.08f);
  boolean noisyEnd=false;for(int i=0;i<30;i++)if(noisy.acceptRms(0.012f)){noisyEnd=true;break;}
  if(!noisyEnd)throw new AssertionError("noisy gate did not adapt");
  System.out.println("Template fallback energy gate onset, blip rejection, hangover, single trigger and noise adaptation passed.");
 }
}
