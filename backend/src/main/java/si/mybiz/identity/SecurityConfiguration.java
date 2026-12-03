package si.mybiz.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Serializable;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }

    record SessionUser(String username,long revision) implements AuthenticatedPrincipal,Serializable {
        @Override public String getName(){return username;}
    }
    private record SecondFactorDetail(String code) {}
    private static final class SecondFactorRequired extends AuthenticationException {
        SecondFactorRequired(){super("A second factor is required");}
    }

    private static final class LoginTemporarilyLimited extends AuthenticationException {
        LoginTemporarilyLimited(){super("Sign-in temporarily limited");}
    }

    @Bean SecurityFilterChain security(HttpSecurity http,SecondFactorService second,JdbcTemplate db,LoginThrottle throttle) throws Exception {
        var csrf=new HttpSessionCsrfTokenRepository();
        var context=new HttpSessionSecurityContextRepository();
        var provider=new AuthenticationProvider(){
            @Override public boolean supports(Class<?> cls){return UsernamePasswordAuthenticationToken.class.equals(cls);}
            @Override public Authentication authenticate(Authentication auth){
                String code=auth.getDetails() instanceof SecondFactorDetail detail?detail.code():null;
                String name=auth.getName(),password=(String)auth.getCredentials();
                if(!name.matches("[a-zA-Z0-9._@-]{3,100}"))throw new BadCredentialsException("Bad credentials");
                try(var attempt=throttle.acquire(name)){
                    if(attempt==null)throw new LoginTemporarilyLimited();
                    var result=second.verifyLogin(name,password,code);
                    attempt.recordPasswordResult(result.outcome()!=SecondFactorService.Outcome.DENIED);
                    if(result.outcome()==SecondFactorService.Outcome.SECOND_FACTOR_REQUIRED)throw new SecondFactorRequired();
                    if(result.outcome()!=SecondFactorService.Outcome.SUCCESS)throw new BadCredentialsException("Bad credentials");
                    return UsernamePasswordAuthenticationToken.authenticated(new SessionUser(name,result.revision()),
                        null,AuthorityUtils.createAuthorityList("ROLE_USER"));
                }
            }
        };
        var manager=new ProviderManager(provider);
        var login=new UsernamePasswordAuthenticationFilter(manager);
        login.setFilterProcessesUrl("/api/v1/auth/login");
        login.setAuthenticationDetailsSource(req->new SecondFactorDetail(req.getParameter("secondFactor")));
        login.setSecurityContextRepository(context);
        login.setSessionAuthenticationStrategy(new CompositeSessionAuthenticationStrategy(List.of(
            new ChangeSessionIdAuthenticationStrategy(),new CsrfAuthenticationStrategy(csrf))));
        login.setAuthenticationSuccessHandler((req,res,auth)->res.setStatus(204));
        login.setAuthenticationFailureHandler((req,res,ex)->{
            if(ex instanceof LoginTemporarilyLimited){
                res.setIntHeader("Retry-After",LoginThrottle.retryAfterSeconds());
                res.setStatus(429);
            }else res.setStatus(ex instanceof SecondFactorRequired?428:401);
        });
        return http.authenticationManager(manager)
            .securityContext(c->c.securityContextRepository(context))
            .authorizeHttpRequests(a->a.requestMatchers("/actuator/health","/api/v1/status","/api/v1/auth/csrf").permitAll().anyRequest().authenticated())
            .csrf(c->c.csrfTokenRepository(csrf))
            .addFilterAt(login,UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new SessionRevisionFilter(db),UsernamePasswordAuthenticationFilter.class)
            .logout(l->l.logoutUrl("/api/v1/auth/logout").logoutSuccessHandler((req,res,auth)->res.setStatus(204)))
            .exceptionHandling(e->e.authenticationEntryPoint((req,res,ex)->res.setStatus(401)))
            .build();
    }

    private static final class SessionRevisionFilter extends OncePerRequestFilter {
        private final JdbcTemplate db;
        SessionRevisionFilter(JdbcTemplate db){this.db=db;}
        @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
                throws ServletException,IOException{
            var authentication=SecurityContextHolder.getContext().getAuthentication();
            if(authentication!=null&&authentication.isAuthenticated()){
                Object principal=authentication.getPrincipal();
                boolean current=principal instanceof SessionUser user&&Boolean.TRUE.equals(db.queryForObject("""
                    select exists(select 1 from users where username=? and enabled and auth_revision=?)
                    """,Boolean.class,user.username(),user.revision()));
                if(!current){
                    var session=request.getSession(false);
                    if(session!=null)session.invalidate();
                    SecurityContextHolder.clearContext();
                }
            }
            chain.doFilter(request,response);
        }
    }
}
