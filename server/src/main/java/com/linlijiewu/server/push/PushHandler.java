package com.linlijiewu.server.push;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class PushHandler extends TextWebSocketHandler {
    private final PushHub hub;
    public PushHandler(PushHub hub) { this.hub = hub; }
    @Override public void afterConnectionEstablished(WebSocketSession session) { hub.register(session); }
    @Override protected void handleTextMessage(WebSocketSession session, TextMessage message) { hub.ping(session, message.getPayload()); }
    @Override public void afterConnectionClosed(WebSocketSession session, CloseStatus status) { hub.remove(session.getId(), status); }
    @Override public void handleTransportError(WebSocketSession session, Throwable exception) { hub.remove(session.getId(), CloseStatus.SERVER_ERROR); }
}
