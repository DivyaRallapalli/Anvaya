package com.anvaya.participants.internal;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class ParticipantSmokeConfiguration {
    @Bean GroupRepository groupRepository() { return smokeRepository(GroupRepository.class); }
    @Bean MembershipRepository membershipRepository() { return smokeRepository(MembershipRepository.class); }
    @Bean ParticipantRepository participantRepository() { return smokeRepository(ParticipantRepository.class); }

    private static <T> T smokeRepository(Class<T> type) {
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getName().equals("toString")) return "Smoke " + type.getSimpleName();
                    if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                    if (method.getName().equals("equals")) return proxy == args[0];
                    throw new UnsupportedOperationException("Smoke test has no database");
                }));
    }
}
