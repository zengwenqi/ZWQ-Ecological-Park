package com.agenthub.blog.ws;

import com.agenthub.blog.service.BarrageService;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 弹幕只读通道：连接即推一份最近快照，之后由 {@link BarrageBroadcaster} 推送新弹幕。
 * 发送仍走 REST，限流、敏感词、落库逻辑完全复用。
 */
@Component
public class BarrageWebSocketHandler extends TextWebSocketHandler {

    private static final int SNAPSHOT_SIZE = 50;

    private final BarrageService barrageService;
    private final BarrageBroadcaster broadcaster;

    public BarrageWebSocketHandler(BarrageService barrageService, BarrageBroadcaster broadcaster) {
        this.barrageService = barrageService;
        this.broadcaster = broadcaster;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        broadcaster.add(session);
        broadcaster.sendSnapshot(session, barrageService.recent(SNAPSHOT_SIZE));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        broadcaster.remove(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        broadcaster.remove(session);
    }
}
