package resstudio.core;

/** Cooperative cancellation. A negative percentage denotes work of unknown duration. */
public interface Progress {
    void step(int percent, String message);
    Progress NONE=(percent,message)->check();
    static void check(){
        if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
    }
}
