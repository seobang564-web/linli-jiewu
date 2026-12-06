package com.linlijiewu.server.push;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class PushConfiguration implements WebSocketConfigurer {
    private final PushHandler handler;
    private final PushHandshake handshake;
    public PushConfiguration(PushHandler handler, PushHandshake handshake) { this.handler = handler; this.handshake = handshake; }
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws").addInterceptors(handshake);
    }
}
