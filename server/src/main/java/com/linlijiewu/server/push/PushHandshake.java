package com.linlijiewu.server.push;

import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;
import com.linlijiewu.server.auth.JwtService;
import com.linlijiewu.server.auth.SessionService;
import com.linlijiewu.server.common.ApiResponse;
import com.linlijiewu.server.common.BusinessException;

@Component
public class PushHandshake implements HandshakeInterceptor {
    static final String USER = PushHandshake.class.getName() + ".user";
    static final String EXPIRY = PushHandshake.class.getName() + ".expiry";
    private final SessionService sessions;
    private final ObjectMapper json;
    public PushHandshake(SessionService sessions, ObjectMapper json) { this.sessions = sessions; this.json = json; }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) throws Exception {
        try {
            List<String> tokens = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().get("token");
            List<String> headers = request.getHeaders().get("Authorization");
            String token;
            if (headers != null) {
                if (tokens != null || headers.size() != 1 || !headers.get(0).startsWith("Bearer ")) { throw BusinessException.unauthorized(); }
                token = headers.get(0).substring(7);
            } else {
                if (tokens == null || tokens.size() != 1) { throw BusinessException.unauthorized(); }
                token = tokens.get(0);
            }
            if (token == null || token.isBlank() || token.length() > 8192) { throw BusinessException.unauthorized(); }
            JwtService.Identity identity = sessions.authenticate(token);
            attributes.put(USER, identity.userId()); attributes.put(EXPIRY, identity.expiresAt());
            return true;
        } catch (BusinessException | IllegalArgumentException exception) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            json.writeValue(response.getBody(), ApiResponse.failure(40101, "请先登录或重新登录"));
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception exception) { }
}
