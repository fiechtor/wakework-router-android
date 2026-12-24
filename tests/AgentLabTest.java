package dev.beau.wakerouter;
import java.util.*;
public class AgentLabTest {
 public static void main(String[] args) {
   if(!AgentLab.EXTRA_PROFILE_NAME.equals("nl.fiechtor.agent.PROFILE_NAME")||!AgentLab.EXTRA_PROMPT.equals("nl.fiechtor.agent.PROMPT")||!AgentLab.EXTRA_MODE.equals("nl.fiechtor.agent.MODE")||!AgentLab.ACTION_WAKE.equals("nl.fiechtor.agent.action.WAKE_LAUNCH")||!AgentLab.PERMISSION.equals("nl.fiechtor.agent.permission.WAKE_ROUTER")||!AgentLab.AUTHORITY.equals("nl.fiechtor.agent.profiles"))throw new AssertionError("launch contract constants");
   if(!AgentLab.isTarget(AgentLab.targetFor("Work"))||!AgentLab.targetFor("Work").equals("agentlab:Work"))throw new AssertionError();
   if(!AgentLab.profile("agentlab:Work").equals("Work")||AgentLab.profile("com.openai.chatgpt")!=null)throw new AssertionError();
   if(!AgentLab.knownProfile("agentlab:Work",new HashSet<>(Arrays.asList("Work"))))throw new AssertionError("existing profile should be known");
   if(AgentLab.knownProfile("agentlab:Gone",new HashSet<>(Arrays.asList("Work")))||AgentLab.knownProfile("agentlab:Work",new HashSet<>())||AgentLab.knownProfile("agentlab:Work",null))throw new AssertionError("missing profile should not be known");
   Map<String,String> voice=AgentLab.extras("agentlab:Work","voice","");
   if(voice.size()!=2||!voice.get(AgentLab.EXTRA_PROFILE_NAME).equals("Work")||!voice.get(AgentLab.EXTRA_MODE).equals("voice")||voice.containsKey(AgentLab.EXTRA_PROMPT))throw new AssertionError(voice);
   if(!AgentLab.extras("agentlab:Work"," TEXT ","  do it\nnow  ").get(AgentLab.EXTRA_PROMPT).equals("  do it\nnow  "))throw new AssertionError("prompt must be preserved");
   if(AgentLab.extras("agentlab:Work","loud","   ").containsKey(AgentLab.EXTRA_MODE))throw new AssertionError("invalid mode must be omitted");
   if(AgentLab.validate("Work","voice",null)!=null)throw new AssertionError("valid route rejected");
   if(AgentLab.validate("","voice",null)==null||AgentLab.validate("Work","loud",null)==null)throw new AssertionError("invalid route accepted");
   char[] longPrompt=new char[AgentLab.MAX_PROMPT+1];Arrays.fill(longPrompt,'x');if(AgentLab.validate("Work","text",new String(longPrompt))==null)throw new AssertionError("long prompt accepted");
   System.out.println("Agent Lab target, mode and prompt extras and validation passed.");
 }
}
