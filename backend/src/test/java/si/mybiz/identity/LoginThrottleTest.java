package si.mybiz.identity;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoginThrottleTest {
    private final AtomicLong time=new AtomicLong();
    private final LoginThrottle throttle=new LoginThrottle(time::get);

    @Test void perAccountCooldownEndsWithoutBeingExtendedByDenials(){
        for(int i=0;i<5;i++)attempt("synthetic-owner",false);
        assertNull(throttle.acquire("Synthetic-Owner"));
        attempt("another-disposable-account",true);
        time.addAndGet(Duration.ofSeconds(29).toNanos());
        assertNull(throttle.acquire("synthetic-owner"));
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        attempt("synthetic-owner",true);
        attempt("synthetic-owner",true);
    }

    @Test void verifiedPasswordClearsFailureWindowEvenIfSecondFactorIsStillNeeded(){
        for(int i=0;i<4;i++)attempt("synthetic-owner",false);
        attempt("synthetic-owner",true);
        for(int i=0;i<4;i++)attempt("synthetic-owner",false);
        attempt("synthetic-owner",true);
    }

    @Test void parallelChecksReserveGlobalAndAccountSlots(){
        var active=new ArrayList<LoginThrottle.Attempt>();
        for(int i=0;i<4;i++){
            var lease=throttle.acquire("synthetic-owner");assertNotNull(lease);active.add(lease);
        }
        assertNull(throttle.acquire("different-disposable-user"));
        active.getFirst().recordPasswordResult(false);
        active.getFirst().close();
        var last=throttle.acquire("synthetic-owner");assertNotNull(last);
        active.get(1).recordPasswordResult(false);
        active.get(1).close();
        assertNull(throttle.acquire("synthetic-owner"));
        for(var lease:active)lease.close();
        last.close();
        attempt("different-disposable-user",true);
    }

    @Test void globalBudgetRecoversWithoutKeepingSuccessfulNames(){
        for(int i=0;i<20;i++)attempt("disposable-"+i,true);
        assertNull(throttle.acquire("another"));
        time.addAndGet(Duration.ofMillis(200).toNanos());
        attempt("another",true);
    }

    private void attempt(String user,boolean verified){
        try(var action=throttle.acquire(user)){assertNotNull(action);action.recordPasswordResult(verified);}
    }
}
