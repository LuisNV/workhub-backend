package com.thanh.workhub.platform.security;

import java.util.List;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

/** Read grants on each request so revocation does not wait for token expiry. */
@Component
public class CmsAuthorization implements AuthorizationManager<RequestAuthorizationContext> {
    private final JdbcTemplate jdbc;

    public CmsAuthorization(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public AuthorizationDecision check(Supplier<Authentication> authentication, RequestAuthorizationContext context) {
        Authentication auth = authentication.get();
        if (!(auth instanceof JwtAuthenticationToken jwt) || !auth.isAuthenticated()) {
            return new AuthorizationDecision(false);
        }
        long userId;
        try {
            userId = Long.parseLong(jwt.getToken().getSubject());
        } catch (NumberFormatException e) {
            return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(!roles(userId).isEmpty());
    }

    public List<String> roles(long userId) {
        return jdbc.queryForList("""
                SELECT role FROM cms_user_roles
                WHERE user_id = ? AND role IN ('ADMIN', 'EDITOR')
                ORDER BY role
                """, String.class, userId);
    }
}
