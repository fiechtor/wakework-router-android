package dev.beau.wakerouter;

/** Energy gate for the template fallback. A speaker rejection blocks fallback for the rest of that utterance only. */
final class FallbackGate {
    private final TemplateGate energy=new TemplateGate();
    private boolean blocked;
    void speakerRejected(){if(energy.active())blocked=true;}
    boolean accept(float[] frame){
        if(!energy.accept(frame))return false;
        boolean allowed=!blocked;
        blocked=false;
        return allowed;
    }
    void reset(){energy.reset();blocked=false;}
}
