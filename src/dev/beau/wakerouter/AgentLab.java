package dev.beau.wakerouter;

import java.util.*;

/** Pure Agent Lab launch-contract rules, independent of Android. */
final class AgentLab {
    static final String PACKAGE="nl.fiechtor.agent";
    static final String ACTIVITY="nl.fiechtor.agent.WakeRouterActivity";
    static final String ACTION_WAKE="nl.fiechtor.agent.action.WAKE_LAUNCH";
    static final String PERMISSION="nl.fiechtor.agent.permission.WAKE_ROUTER";
    static final String AUTHORITY="nl.fiechtor.agent.profiles";
    static final String EXTRA_PROFILE_NAME="nl.fiechtor.agent.PROFILE_NAME";
    static final String EXTRA_PROMPT="nl.fiechtor.agent.PROMPT";
    static final String EXTRA_MODE="nl.fiechtor.agent.MODE";
    static final String PREFIX="agentlab:", PRESET="@agent-lab";
    static final String MODE_VOICE="voice", MODE_TEXT="text";
    static final int MAX_PROMPT=4000;

    private AgentLab(){}

    static boolean isTarget(String target){return target!=null&&target.startsWith(PREFIX);}
    static String targetFor(String profile){return PREFIX+profile;}
    static String profile(String target){return isTarget(target)?target.substring(PREFIX.length()):null;}
    // A launch target is only known when the profile list provider is reachable and lists it.
    static boolean knownProfile(String target,Set<String> names){String p=profile(target);return p!=null&&!p.trim().isEmpty()&&names!=null&&names.contains(p);}

    // Null for anything other than voice/text so the launch contract can reject it or omit it.
    static String normalizeMode(String mode){
        if(mode==null)return null;
        String m=mode.trim().toLowerCase(Locale.ROOT);
        return MODE_VOICE.equals(m)?MODE_VOICE:MODE_TEXT.equals(m)?MODE_TEXT:null;
    }

    // Blank prompts are absent; the message itself is preserved otherwise.
    static String prompt(String prompt){return prompt==null||prompt.trim().isEmpty()?null:prompt;}

    static String validate(String profile,String mode,String prompt){
        if(profile==null||profile.trim().isEmpty())return "Choose an Agent Lab profile.";
        if(targetFor(profile).length()>512)return "Agent Lab profile name is too long.";
        if(normalizeMode(mode)==null)return "Choose voice or text for Agent Lab.";
        if(prompt!=null&&prompt.length()>MAX_PROMPT)return "Agent Lab prompt is too long.";
        return null;
    }

    static Map<String,String> extras(String target,String mode,String prompt){
        Map<String,String> out=new LinkedHashMap<>();
        String profile=profile(target);
        if(profile!=null&&!profile.trim().isEmpty())out.put(EXTRA_PROFILE_NAME,profile);
        String m=normalizeMode(mode);
        if(m!=null)out.put(EXTRA_MODE,m);
        String p=prompt(prompt);
        if(p!=null)out.put(EXTRA_PROMPT,p);
        return out;
    }
}
