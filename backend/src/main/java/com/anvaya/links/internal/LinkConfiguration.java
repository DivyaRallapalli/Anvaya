package com.anvaya.links.internal;

import java.net.URI;
import java.security.SecureRandom;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class LinkConfiguration {
    @Bean
    LinkCrypto linkCrypto(Environment environment) {
        return new LinkCrypto(LinkKeyring.load(environment.getProperty("anvaya.links.active-key-id"),
                environment.getProperty("anvaya.links.key-file")), new SecureRandom(),
                environment.getProperty("anvaya.links.encryption-budget", Integer.class, 10_000));
    }

    @Bean
    LinkOrigin linkOrigin(Environment environment) {
        return new LinkOrigin(environment.getProperty("anvaya.links.public-origin", ""),
                environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local", "test")));
    }

    static final class LinkOrigin {
        private final String origin;

        LinkOrigin(String value, boolean allowLoopbackHttp) {
            try {
                URI uri = URI.create(value);
                boolean local = allowLoopbackHttp && "http".equals(uri.getScheme())
                        && ("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost())
                        || "[::1]".equals(uri.getHost()));
                if (!(local || "https".equals(uri.getScheme())) || uri.getHost() == null
                        || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                        || uri.getRawQuery() != null || uri.getRawFragment() != null
                        || uri.getPort() > 65535 || uri.getPort() == 0
                        || !uri.getRawAuthority().equals(uri.getHost()
                            + (uri.getPort() == -1 ? "" : ":" + uri.getPort()))) throw new IllegalArgumentException();
                origin = value;
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException("Invalid payment link public origin");
            }
        }

        String shareUrl(byte[] token) { return origin + "/pay#" + LinkCrypto.encode(token); }
    }
}
