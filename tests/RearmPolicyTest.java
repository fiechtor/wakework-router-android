package dev.beau.wakerouter;
public class RearmPolicyTest {
 public static void main(String[] args){
  RearmPolicy p=new RearmPolicy(10);
  check(!p.ready(0,true,false,true));check(!p.ready(9999,true,false,true));
  check(!p.ready(10000,true,true,true));check(!p.ready(50000,true,true,true));
  check(!p.ready(50001,true,false,true));check(!p.ready(60000,true,false,true));check(p.ready(60001,true,false,true));
  check(!p.ready(60002,false,false,true));check(!p.ready(70000,true,false,true));
  check(!p.ready(80000,true,false,false));check(!p.ready(90000,true,false,true));check(p.ready(100000,true,false,true));
  check(RearmPolicy.clamp(1)==3&&RearmPolicy.clamp(90)==60);
  System.out.println("Rearm timing, busy microphone, unknown state and context checks passed.");
 }
 private static void check(boolean value){if(!value)throw new AssertionError();}
}
