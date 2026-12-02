package si.mybiz.identity;

import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.JdbcUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean UserDetailsService users(DataSource source) {
        var manager = new JdbcUserDetailsManager(source);
        manager.setUsersByUsernameQuery("select username,password_hash,enabled from users where username = ?");
        manager.setAuthoritiesByUsernameQuery("select username,'ROLE_USER' from users where username = ?");
        return manager;
    }
    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health","/api/v1/status","/api/v1/auth/csrf").permitAll().anyRequest().authenticated())
            .csrf(c -> c.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
            .formLogin(f -> f.loginProcessingUrl("/api/v1/auth/login")
                .successHandler((req,res,auth)->res.setStatus(204))
                .failureHandler((req,res,ex)->res.setStatus(401)))
            .logout(l -> l.logoutUrl("/api/v1/auth/logout").logoutSuccessHandler((req,res,auth)->res.setStatus(204)))
            .exceptionHandling(e -> e.authenticationEntryPoint((req,res,ex)->res.setStatus(401)))
            .build();
    }
}
