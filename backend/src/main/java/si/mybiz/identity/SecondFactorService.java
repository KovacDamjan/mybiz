package si.mybiz.identity;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class SecondFactorService {
    enum Outcome { SUCCESS,SECOND_FACTOR_REQUIRED,FACTOR_DENIED,DENIED }
    record SignIn(Outcome outcome,long revision) {}
    record Status(boolean configured,boolean enabled,int recoveryRemaining,boolean canManage) {}
    record Enrollment(UUID id,String secret,String qrPngBase64) {}
    record EnrollmentResult(Outcome outcome,List<String> recoveryCodes) {}
    private record User(UUID id,String password,boolean enabled,long revision) {}
    private record Factor(String encrypted,long lastStep,int failures,OffsetDateTime lockedUntil) {}
    private record Pending(UUID id,String encrypted,OffsetDateTime expires,int attempts) {}
    private static final int MAX_FAILURES=5;
    private static final int RECOVERY_COUNT=10;
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final SecondFactorSecrets secrets;
    private final String missingHash;

    SecondFactorService(JdbcTemplate db,PasswordEncoder passwords,SecondFactorSecrets secrets){
        this.db=db;this.passwords=passwords;this.secrets=secrets;
        this.missingHash=passwords.encode(TotpEngine.base32(secrets.random(20)));
    }

    @Transactional
    public SignIn verifyLogin(String username,String password,String second){
        if(!username.matches("[a-zA-Z0-9._@-]{3,100}")||!validPasswordLength(password))return denied();
        User sampled=user(username,false);
        if(!passwords.matches(password,sampled==null?missingHash:sampled.password())||sampled==null||!sampled.enabled())return denied();
        User locked=user(username,true);
        if(locked==null||!locked.enabled()||!locked.password().equals(sampled.password()))return denied();
        Factor factor=factor(locked.id());
        if(factor==null)return new SignIn(Outcome.SUCCESS,locked.revision());
        if(second==null||second.isBlank())return new SignIn(Outcome.SECOND_FACTOR_REQUIRED,locked.revision());
        if(!verifyAndConsume(locked.id(),factor,second))return new SignIn(Outcome.FACTOR_DENIED,locked.revision());
        return new SignIn(Outcome.SUCCESS,locked.revision());
    }

    Status status(String username){
        User u=user(username,false);
        if(u==null||!u.enabled())throw forbidden();
        boolean enabled=factor(u.id())!=null;
        Integer remaining=db.queryForObject("select count(*)::int from user_mfa_recovery_codes where user_id=? and used_at is null",Integer.class,u.id());
        return new Status(secrets.available(),enabled,remaining==null?0:remaining,owner(u.id()));
    }

    @Transactional
    public Enrollment start(String username,String password){
        User u=confirmOwner(username,password);
        if(!secrets.available())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if(factor(u.id())!=null)throw conflict();
        var secret=secrets.random(20);
        UUID id=UUID.randomUUID();
        db.update("""
            insert into user_mfa_enrollments(user_id,enrollment_id,encrypted_secret,expires_at,attempts)
            values(?,?,?,now()+interval '10 minutes',0)
            on conflict(user_id) do update set enrollment_id=excluded.enrollment_id,
              encrypted_secret=excluded.encrypted_secret,expires_at=excluded.expires_at,attempts=0
            """,u.id(),id,secrets.seal(u.id(),secret));
        String setupKey=TotpEngine.base32(secret);
        return new Enrollment(id,setupKey,TotpSetupQr.pngBase64(username,setupKey));
    }

    @Transactional
    public EnrollmentResult confirm(String username,UUID id,String code){
        User u=requireOwner(username);
        if(!secrets.available())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if(factor(u.id())!=null)throw conflict();
        var rows=db.query("""
            select enrollment_id,encrypted_secret,expires_at,attempts from user_mfa_enrollments where user_id=?
            """,(rs,n)->new Pending(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class),rs.getInt(4)),u.id());
        if(rows.isEmpty()||id==null)throw conflict();
        Pending pending=rows.getFirst();
        if(!pending.id().equals(id)||!pending.expires().isAfter(now())||pending.attempts()>=MAX_FAILURES)throw conflict();
        byte[] secret;
        try{secret=secrets.open(u.id(),pending.encrypted());}
        catch(IllegalStateException unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);}
        Long step=TotpEngine.acceptedStep(secret,code,step(),-1);
        if(step==null){
            db.update("update user_mfa_enrollments set attempts=attempts+1 where user_id=?",u.id());
            return new EnrollmentResult(Outcome.DENIED,List.of());
        }
        db.update("insert into user_second_factors(user_id,encrypted_secret,last_step) values(?,?,?)",
            u.id(),pending.encrypted(),step);
        var codes=new ArrayList<String>(RECOVERY_COUNT);
        var batch=new ArrayList<Object[]>(RECOVERY_COUNT);
        for(int i=0;i<RECOVERY_COUNT;i++){
            // 100 bits from 13 random bytes after grouping the first 20 Base32 characters.
            String raw=TotpEngine.base32(secrets.random(13)).substring(0,20);
            codes.add(String.join("-",raw.substring(0,5),raw.substring(5,10),raw.substring(10,15),raw.substring(15)));
            batch.add(new Object[]{u.id(),SecondFactorSecrets.digest(raw)});
        }
        db.batchUpdate("insert into user_mfa_recovery_codes(user_id,digest) values(?,?)",batch);
        db.update("delete from user_mfa_enrollments where user_id=?",u.id());
        revoke(u.id(),"ENABLED");
        return new EnrollmentResult(Outcome.SUCCESS,List.copyOf(codes));
    }

    @Transactional
    public boolean disable(String username,String password,String code){
        User u=confirmOwner(username,password);
        Factor factor=factor(u.id());
        if(factor==null)throw conflict();
        if(!verifyAndConsume(u.id(),factor,code))return false;
        db.update("delete from user_second_factors where user_id=?",u.id());
        db.update("delete from user_mfa_enrollments where user_id=?",u.id());
        revoke(u.id(),"DISABLED");
        return true;
    }

    private boolean verifyAndConsume(UUID id,Factor factor,String input){
        if(!secrets.available())return false;
        OffsetDateTime now=now();
        if(factor.lockedUntil()!=null&&factor.lockedUntil().isAfter(now))return false;
        Long used=null;
        String raw=input==null?"":input.strip();
        if(raw.matches("[0-9]{6}")){
            byte[] secret;
            try{secret=secrets.open(id,factor.encrypted());}
            catch(IllegalStateException unavailable){return false;}
            used=TotpEngine.acceptedStep(secret,raw,step(),factor.lastStep());
        }
        boolean recovery=false;
        if(raw.length()<=24){
            String compact=raw.toUpperCase(Locale.ROOT).replace("-","");
            if(compact.matches("[A-Z2-7]{20}")){
                recovery=db.update("""
                    update user_mfa_recovery_codes set used_at=now()
                    where user_id=? and digest=? and used_at is null
                    """,id,SecondFactorSecrets.digest(compact))==1;
            }
        }
        if(used!=null||recovery){
            db.update("""
                update user_second_factors set last_step=coalesce(?,last_step),failures=0,locked_until=null where user_id=?
                """,used,id);
            return true;
        }
        int failures=(factor.lockedUntil()==null?factor.failures():0)+1;
        db.update("update user_second_factors set failures=?,locked_until=? where user_id=?",
            failures,failures>=MAX_FAILURES?now.plusMinutes(5):null,id);
        return false;
    }

    private User confirmOwner(String username,String password){
        User u=requireOwner(username);
        if(!validPasswordLength(password)||!passwords.matches(password,u.password()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return u;
    }

    private User requireOwner(String username){
        User u=user(username,true);
        if(u==null||!u.enabled()||!owner(u.id()))throw forbidden();
        return u;
    }

    private boolean owner(UUID id){
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from memberships where user_id=? and role='OWNER')",
            Boolean.class,id));
    }

    private User user(String username,boolean locked){
        var rows=db.query("select id,password_hash,enabled,auth_revision from users where username=?"+(locked?" for update":""),
            (rs,n)->new User(rs.getObject(1,UUID.class),rs.getString(2),rs.getBoolean(3),rs.getLong(4)),username);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private Factor factor(UUID id){
        var rows=db.query("select encrypted_secret,last_step,failures,locked_until from user_second_factors where user_id=?",
            (rs,n)->new Factor(rs.getString(1),rs.getLong(2),rs.getInt(3),rs.getObject(4,OffsetDateTime.class)),id);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private void revoke(UUID id,String action){
        db.update("update users set auth_revision=auth_revision+1 where id=?",id);
        db.update("insert into user_mfa_audit(user_id,action) values(?,?)",id,action);
    }
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC);}
    private static long step(){return Math.floorDiv(Instant.now().getEpochSecond(),30);}
    private static boolean validPasswordLength(String password){
        return password!=null&&!password.isEmpty()&&password.length()<=72&&password.getBytes(StandardCharsets.UTF_8).length<=72;
    }
    private static SignIn denied(){return new SignIn(Outcome.DENIED,0);}
    private static ResponseStatusException forbidden(){return new ResponseStatusException(HttpStatus.FORBIDDEN);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
