package com.yangyun.app.security.jwt;

import io.jsonwebtoken.Jwts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
@Slf4j
public class JwtTokenGenerator {

    private final SecretKey secretKey;
    private final long expirationSeconds;

    public JwtTokenGenerator(SecretKey secretKey, @Value("${llm.jwt.expiration:3600}") long expirationSeconds) {
        this.secretKey = secretKey;
        this.expirationSeconds = expirationSeconds;
    }

    public String generateToken(String userId, String email, List<String> roles) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("email", email);
        claims.put("realm_access", Map.of("roles", roles));

        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationSeconds * 1000);
        log.info("SecretKey===== {}",secretKey.getAlgorithm());

        return Jwts.builder()
                .claims(claims)
                .subject(userId)
                .issuedAt(now)
                .expiration(expiry)
                .issuer("llmai-dev")
                .signWith(secretKey)
                .compact();
    }
}
