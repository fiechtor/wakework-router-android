package dev.beau.wakerouter;
public class MicrophoneRetryPolicyTest {
 public static void main(String[] args){
  MicrophoneRetryPolicy p=new MicrophoneRetryPolicy();
  check(p.failures()==0&&p.delayMs()==2000);
  check(p.recordFailure()&&p.failures()==1&&p.delayMs()==2000);
  check(p.recordFailure()&&p.failures()==2&&p.delayMs()==4000);
  check(p.recordFailure()&&p.failures()==3&&p.delayMs()==8000);
  check(p.recordFailure()&&p.failures()==4&&p.delayMs()==16000);
  check(!p.recordFailure()&&p.failures()==5&&p.delayMs()==30000);
  p.reset();check(p.failures()==0&&p.recordFailure());
  MicrophoneRetryPolicy capped=new MicrophoneRetryPolicy(7,1000,5000);
  check(capped.recordFailure()&&capped.delayMs()==1000);
  check(capped.recordFailure()&&capped.delayMs()==2000);
  check(capped.recordFailure()&&capped.delayMs()==4000);
  check(capped.recordFailure()&&capped.delayMs()==5000);
  check(capped.recordFailure()&&capped.failures()==5);
  check(capped.recordFailure()&&capped.failures()==6);
  check(!capped.recordFailure()&&capped.failures()==7);
  MicrophoneRetryPolicy single=new MicrophoneRetryPolicy(1,2000,30000);
  check(!single.recordFailure()&&single.failures()==1);
  check(!MicrophoneRetryPolicy.healthy(5000,0));
  check(!MicrophoneRetryPolicy.healthy(2999,10));
  check(MicrophoneRetryPolicy.healthy(3000,1));
  System.out.println("Microphone retry backoff, cap, give-up, healthy reset and reset checks passed.");
 }
 private static void check(boolean value){if(!value)throw new AssertionError();}
}
