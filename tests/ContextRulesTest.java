package dev.beau.wakerouter;
public class ContextRulesTest {
 public static void main(String[] args) {
  for(int enabled=0;enabled<8;enabled++)for(int actual=0;actual<8;actual++)for(boolean any:new boolean[]{false,true}){
   boolean expected=enabled==0||(any?(enabled&actual)!=0:(enabled&actual)==enabled);
   boolean got=ContextRules.matches(any,(enabled&1)!=0,(actual&1)!=0,(enabled&2)!=0,(actual&2)!=0,(enabled&4)!=0,(actual&4)!=0);
   if(expected!=got)throw new AssertionError("enabled="+enabled+" actual="+actual+" any="+any);
  }
  System.out.println("128 context rule combinations passed.");
 }
}
