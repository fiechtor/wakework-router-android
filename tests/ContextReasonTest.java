package dev.beau.wakerouter;

public class ContextReasonTest {
 public static void main(String[] args){
  check("matched".equals(ContextReason.bluetooth(true,true,true)));
  check("waiting".equals(ContextReason.bluetooth(true,true,false)));
  check("off".equals(ContextReason.bluetooth(true,false,false)));
  check("off".equals(ContextReason.bluetooth(true,false,true)));
  check("nearby devices permission not granted".equals(ContextReason.bluetooth(false,true,true)));
  check("nearby devices permission not granted".equals(ContextReason.bluetooth(false,false,false)));
  check("matched".equals(ContextReason.wifi(true,true,true)));
  check("waiting".equals(ContextReason.wifi(true,true,false)));
  check("location services off".equals(ContextReason.wifi(true,false,false)));
  check("location services off".equals(ContextReason.wifi(true,false,true)));
  check("precise location permission not granted".equals(ContextReason.wifi(false,true,true)));
  check("precise location permission not granted".equals(ContextReason.wifi(false,false,false)));
  check("matched".equals(ContextReason.charging(true)));
  check("waiting".equals(ContextReason.charging(false)));
  System.out.println("Context match and restriction reason selections passed.");
 }
 private static void check(boolean value){if(!value)throw new AssertionError();}
}
