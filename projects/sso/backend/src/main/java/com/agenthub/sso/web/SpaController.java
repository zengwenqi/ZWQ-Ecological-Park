package com.agenthub.sso.web;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 身份中心前端的路由回退。
 *
 * <p>打包后的 SPA 放在 {@code static/}；直接刷新 /login、/account 这类前端路由时
 * 由这里返回 index.html，否则会 404。接口路径不受影响。</p>
 */
@Controller
public class SpaController {

    @GetMapping({"/", "/login", "/register", "/authorize", "/account", "/admin", "/admin/**", "/oops"})
    public String index() {
        return "forward:/index.html";
    }

    /** 浏览器默认会来要 .ico；站点用的是 svg 图标，这里直接给空响应避免 404 噪音 */
    @GetMapping("/favicon.ico")
    public ResponseEntity<Void> favicon() {
        return ResponseEntity.noContent().build();
    }
}
