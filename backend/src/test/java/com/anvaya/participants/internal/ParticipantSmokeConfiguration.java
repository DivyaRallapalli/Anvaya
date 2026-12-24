package com.anvaya.participants.internal;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class ParticipantSmokeConfiguration {
    @Bean ParticipantRepository participantRepository() {
        return (ParticipantRepository) java.lang.reflect.Proxy.newProxyInstance(
                ParticipantRepository.class.getClassLoader(), new Class<?>[]{ParticipantRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("toString")) return "Smoke participant repository";
                    if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                    if (method.getName().equals("equals")) return proxy == args[0];
                    throw new UnsupportedOperationException("Smoke test has no database");
                });
    }
}
