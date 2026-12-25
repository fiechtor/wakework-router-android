package dev.beau.wakerouter;
public class RearmFlowTest {
 public static void main(String[] args){
  RearmFlow flow=new RearmFlow();
  check(!flow.beginCapture()); // first start is not a resume
  check(!flow.resumed());
  flow.contextUnmatched();check(flow.beginCapture()); // initial context pause still resumes
  check(flow.resumed());
  flow.reset();check(!flow.beginCapture());
  flow.handoffReady();check(flow.beginCapture());check(flow.resumed());
  check(!flow.waitForIdle(true,true));check(flow.waitForIdle(true,false));check(!flow.waitForIdle(false,false));
  flow.reset();
  check(!flow.beginCapture());
  check(flow.failure());check(flow.failure()); // failure count carries across busy-mic handoff wait
  flow.handoffReady();check(flow.beginCapture()); // busy capture routes to handoff wait
  check(flow.failures()==2);
  check(flow.failure()&&flow.failures()==3); // preserved count continues
  flow.healthy();check(flow.failures()==0);
  check(flow.failure()&&flow.failures()==1); // new failure after healthy starts fresh
  flow.reset();check(flow.failures()==0&&!flow.beginCapture());
  System.out.println("Rearm flow context, handoff, busy wait, healthy reset and retry carry checks passed.");
 }
 private static void check(boolean value){if(!value)throw new AssertionError();}
}
