package io.github.jackyyhhjj.followup;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class ApiSecurity {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService actors(JdbcClient jdbc) {
        return username -> jdbc.sql("""
                SELECT id, username, display_name, password_hash, role
                FROM workbench_user WHERE username = :username
                """)
                .param("username", username)
                .query((row, index) -> new Actor(
                        row.getLong("id"),
                        row.getString("username"),
                        row.getString("display_name"),
                        row.getString("password_hash"),
                        Actor.Role.valueOf(row.getString("role"))))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, UserDetailsService actors, PasswordEncoder encoder) throws Exception {
        var provider = new DaoAuthenticationProvider(actors);
        provider.setPasswordEncoder(encoder);

        return http
                .authenticationProvider(provider)
                // Mutations require application/json and caller-supplied Authorization. The API has no session cookies.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(basic -> basic.authenticationEntryPoint((request, response, exception) ->
                        jsonError(response, 401, "用户名或密码不正确，请重新登录。")))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                jsonError(response, 401, "请先登录。"))
                        .accessDeniedHandler((request, response, exception) ->
                                jsonError(response, 403, "当前角色无权执行此操作。")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(GET, "/actuator/health").permitAll()
                        .requestMatchers(GET, "/api/me", "/api/follow-ups", "/api/follow-ups/*").authenticated()
                        .requestMatchers(GET, "/api/patients").hasRole("DOCTOR")
                        .requestMatchers(POST, "/api/follow-ups", "/api/follow-ups/*/complete").hasRole("DOCTOR")
                        .requestMatchers(POST, "/api/follow-ups/*/submit").hasRole("PATIENT")
                        .anyRequest().denyAll())
                .build();
    }

    private static void jsonError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
