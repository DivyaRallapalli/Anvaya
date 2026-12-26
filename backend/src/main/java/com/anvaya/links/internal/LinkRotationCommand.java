package com.anvaya.links.internal;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Explicit startup maintenance switch, restricted to operators with deployment access. */
@Component
@ConditionalOnProperty(name = "anvaya.links.rotate-on-startup", havingValue = "true")
class LinkRotationCommand implements ApplicationRunner {
    private final LinkService links;
    private final int limit;

    LinkRotationCommand(LinkService links, @Value("${anvaya.links.rotation-batch-size:100}") int limit) {
        this.links = links;
        this.limit = limit;
    }

    @Override
    public void run(ApplicationArguments args) {
        long rotated = links.rotateBatch(limit);
        LoggerFactory.getLogger(LinkRotationCommand.class).info(
                "Payment link rotation completed: rotated={}, remaining={}, active envelope counts by key ID={}",
                rotated, links.remaining(), links.activeEnvelopeCounts());
    }
}
