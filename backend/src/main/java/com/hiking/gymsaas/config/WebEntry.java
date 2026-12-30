package com.hiking.gymsaas.config;

import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;
import org.apache.catalina.valves.ValveBase;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import jakarta.servlet.ServletException;
import java.io.IOException;

@Component
final class WebEntry implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    @Override public void customize(TomcatServletWebServerFactory factory) {
        // The public domain opens at / while the existing servlet and asset paths use /api/v1/.
        factory.addEngineValves(new ValveBase(true) {
            @Override public void invoke(Request req, Response res) throws IOException, ServletException {
                if ("/".equals(req.getRequestURI()) && ("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()))) {
                    res.setContentType("text/html;charset=UTF-8");
                    res.setHeader("Cache-Control", "no-store");
                    if ("GET".equals(req.getMethod())) {
                        try (var html = getClass().getResourceAsStream("/static/index.html")) {
                            html.transferTo(res.getOutputStream());
                        }
                    }
                    return;
                }
                getNext().invoke(req, res);
            }
        });
    }
}
