package si.mybiz.identity;

import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth/mfa")
class SecondFactorController {
    private final SecondFactorService second;
    SecondFactorController(SecondFactorService second){this.second=second;}

    record Password(String password) {}
    record Verification(UUID id,String code) {}
    record Disable(String password,String code) {}
    record Recovery(List<String> codes) {}

    @GetMapping
    ResponseEntity<SecondFactorService.Status> status(Principal user){
        return noStore(second.status(user.getName()));
    }

    @PostMapping("/enroll")
    ResponseEntity<SecondFactorService.Enrollment> enroll(Principal user,@RequestBody Password request){
        return noStore(second.start(user.getName(),request.password()));
    }

    @PostMapping("/enable")
    ResponseEntity<Recovery> enable(Principal user,@RequestBody Verification request,HttpServletRequest http){
        var result=second.confirm(user.getName(),request.id(),request.code());
        if(result.outcome()!=SecondFactorService.Outcome.SUCCESS)throw denied();
        invalidate(http);
        return noStore(new Recovery(result.recoveryCodes()));
    }

    @PostMapping("/disable")
    ResponseEntity<Void> disable(Principal user,@RequestBody Disable request,HttpServletRequest http){
        if(!second.disable(user.getName(),request.password(),request.code()))throw denied();
        invalidate(http);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static void invalidate(HttpServletRequest request){
        var session=request.getSession(false);
        if(session!=null)session.invalidate();
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED);}
}
