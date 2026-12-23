package com.anvaya.identity.internal;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class IdentitySmokeConfiguration {
    @Bean CollectorRepository collectorRepository() { return (CollectorRepository) java.lang.reflect.Proxy.newProxyInstance(CollectorRepository.class.getClassLoader(),
            new Class<?>[]{CollectorRepository.class}, (proxy, method, args) -> {
                if (method.getName().equals("toString")) return "Smoke repository";
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("equals")) return proxy == args[0];
                throw new UnsupportedOperationException("Smoke test has no database");
            }); }
}
