package dev.beau.wakerouter;
import java.util.*;
public class KeywordPhrasesTest {
 public static void main(String[] args) {
   List<String> computer=KeywordPhrases.expand("Hey Computer",true,"Computer please\nWake up computer");
   if(!computer.containsAll(Arrays.asList("hey computer","hey uh computer","hey um computer","ok computer","okay computer","computer please","wake up computer"))||computer.contains("computer"))throw new AssertionError(computer);
   List<String> exact=KeywordPhrases.expand("Computer",false,"hey computer, okay computer");if(!exact.equals(Arrays.asList("computer","hey computer","okay computer")))throw new AssertionError(exact);
   Map<String,String> dict=new HashMap<>();dict.put("HEY","HH EY1");dict.put("UH","AH1");dict.put("UM","AH1 M");dict.put("OK","OW2 K EY1");dict.put("OKAY","OW2 K EY1");dict.put("COMPUTER","K AH0 M P Y UW1 T ER0");dict.put("CLAUDE","K L AO1 D");
   String encoded=KeywordPhrases.encode(Arrays.asList(KeywordPhrases.expand("computer",true,""),KeywordPhrases.expand("claude",true,"")),dict);
   long lines=encoded.lines().count();if(lines!=12)throw new AssertionError(encoded);
   if(!encoded.contains("HH EY1 AH1 K AH0 M P Y UW1 T ER0 @ROUTE_0_A3")||!encoded.contains("HH EY1 K L AO1 D @ROUTE_1_A0"))throw new AssertionError(encoded);
   try{KeywordPhrases.encode(Arrays.asList(Arrays.asList("ok computer"),Arrays.asList("okay computer")),dict);throw new AssertionError("Duplicate should fail");}catch(IllegalArgumentException expected){}
   System.out.println("Phrase expansion, exact mode, grouped aliases, phonetic deduplication and conflicting routes passed.");
 }
}
