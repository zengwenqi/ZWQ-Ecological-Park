package com.agenthub.blog.config;

import com.agenthub.blog.ws.BarrageWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 弹幕 WebSocket 入口：/blog/v1/barrage/ws（只读推送）。
 *
 * <p>路径刻意与 REST 的 /blog/v1/barrage 分开，避免握手请求被 @RestController 截走。</p>
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final BarrageWebSocketHandler barrageHandler;
    private final String[] allowedOrigins;

    public WebSocketConfig(BarrageWebSocketHandler barrageHandler,
                           @Value("${agenthub.ws.allowed-origins:*}") String allowedOrigins) {
        this.barrageHandler = barrageHandler;
        this.allowedOrigins = allowedOrigins.split("\\s*,\\s*");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(barrageHandler, "/blog/v1/barrage/ws")
                .setAllowedOriginPatterns(allowedOrigins);
    }
}
