package com.hiking.gymsaas.config;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 轻量级健康检查端点。
 * 匿名访问、无副作用、不暴露内部信息，仅供平台存活探测使用。
 */
@RestController
public class HealthController {

    @GetMapping("/health")
    public String health() {
        return "OK";
    }
}
