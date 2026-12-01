package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/blog/v1")
public class HealthController {

    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        return Result.ok(Map.of(
                "status", "up",
                "service", "blog-service",
                "time", OffsetDateTime.now().toString()
        ));
    }
}
