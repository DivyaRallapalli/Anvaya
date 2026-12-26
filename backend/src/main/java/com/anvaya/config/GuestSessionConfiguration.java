package com.anvaya.config;

import com.anvaya.security.GuestSessionFilter;
import jakarta.servlet.ServletException;
import java.io.IOException;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GuestSessionConfiguration {
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> guestSessionIsolation() {
        return factory -> factory.addEngineValves(new ValveBase(true) {
            @Override
            public void invoke(Request request, Response response) throws IOException, ServletException {
                // Tomcat parses session cookies before the servlet filter chain. Its container
                // authenticator can otherwise touch session activity before Spring Security runs.
                if (GuestSessionFilter.matches(request)) {
                    request.setRequestedSessionId(null);
                    request.setRequestedSessionCookie(false);
                    request.setRequestedSessionURL(false);
                    request.setRequestedSessionSSL(false);
                }
                getNext().invoke(request, response);
            }
        });
    }
}
