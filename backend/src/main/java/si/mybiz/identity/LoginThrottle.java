package si.mybiz.identity;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/**
 * Bounded, process-local admission control for the expensive password check.
 * Both known and unknown names are treated the same; proxy headers are not used.
 */
@Component
class LoginThrottle {
    private static final long SECOND=1_000_000_000L;
    private static final long WINDOW=Duration.ofMinutes(1).toNanos();
    private static final int COOLDOWN_SECONDS=30;
    private static final long COOLDOWN=COOLDOWN_SECONDS*SECOND;
    private static final int FAILED_LIMIT=5,MAX_ACTIVE=4,MAX_ACCOUNTS=1024;
    private static final double BURST=20,REFILL_PER_SECOND=6;

    private static final class State {
        long windowStart,blockedUntil;
        int failed,pending;
        boolean blocked;
        State(long now){windowStart=now;}
    }

    private final Map<String,State> accounts=new HashMap<>();
    private final LongSupplier time;
    private int active;
    private double tokens=BURST;
    private long refilled,lastPruned;

    LoginThrottle(){this(System::nanoTime);}
    LoginThrottle(LongSupplier time){
        this.time=time;
        refilled=lastPruned=time.getAsLong();
    }

    static int retryAfterSeconds(){return COOLDOWN_SECONDS;}

    synchronized Attempt acquire(String username){
        long now=time.getAsLong();
        if(now-lastPruned>=SECOND){
            accounts.entrySet().removeIf(entry->{
                var s=entry.getValue();
                return s.pending==0&&(!s.blocked||now-s.blockedUntil>=0)&&now-s.windowStart>=WINDOW;
            });
            lastPruned=now;
        }
        long elapsed=now-refilled;
        if(elapsed>0){tokens=Math.min(BURST,tokens+elapsed/(double)SECOND*REFILL_PER_SECOND);refilled=now;}
        if(active>=MAX_ACTIVE||tokens<1)return null;
        String key=SecondFactorSecrets.digest(username.toLowerCase(Locale.ROOT));
        State state=accounts.get(key);
        if(state==null){
            if(accounts.size()>=MAX_ACCOUNTS)return null;
            state=new State(now);accounts.put(key,state);
        }
        if(state.blocked){
            if(now-state.blockedUntil<0)return null;
            state.blocked=false;state.failed=0;state.windowStart=now;
        }else if(now-state.windowStart>=WINDOW){
            state.failed=0;state.windowStart=now;
        }
        // Reserve a possible failure while the check is running, so parallel
        // requests cannot skip the limit before previous results are counted.
        if(state.failed+state.pending>=FAILED_LIMIT)return null;
        tokens--;active++;state.pending++;
        return new Attempt(key,state);
    }

    final class Attempt implements AutoCloseable {
        private final String key;
        private final State state;
        private boolean closed;
        private Boolean verified;
        private Attempt(String key,State state){this.key=key;this.state=state;}
        void recordPasswordResult(boolean verified){this.verified=verified;}

        @Override public void close(){
            synchronized(LoginThrottle.this){
                if(closed)return;
                closed=true;
                active--;state.pending--;
                long now=time.getAsLong();
                if(Boolean.TRUE.equals(verified)){
                    if(!state.blocked){state.failed=0;state.windowStart=now;}
                }else if(Boolean.FALSE.equals(verified)&&!state.blocked){
                    if(now-state.windowStart>=WINDOW){state.failed=0;state.windowStart=now;}
                    if(++state.failed>=FAILED_LIMIT){state.blocked=true;state.blockedUntil=now+COOLDOWN;}
                }
                if(state.pending==0&&state.failed==0&&!state.blocked)accounts.remove(key,state);
            }
        }
    }
}
