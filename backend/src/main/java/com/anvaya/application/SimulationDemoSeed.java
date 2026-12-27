package com.anvaya.application;

import com.anvaya.collections.api.CollectionAccess;
import com.anvaya.identity.api.IdentityAccess;
import com.anvaya.participants.api.GroupAccess;
import com.anvaya.participants.api.ParticipantAccess;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Seed through ordinary module commands in a fictional isolated database. */
@Component
@Profile("demo & !prod")
@ConditionalOnProperty(name = "anvaya.demo.seed", havingValue = "true")
class SimulationDemoSeed implements ApplicationRunner {
    private final IdentityAccess identity;
    private final ParticipantAccess participants;
    private final GroupAccess groups;
    private final CollectionAccess collections;
    private final String password;

    SimulationDemoSeed(IdentityAccess identity, ParticipantAccess participants, GroupAccess groups,
                       CollectionAccess collections, @Value("${anvaya.demo.password}") String password) {
        this.identity = identity;
        this.participants = participants;
        this.groups = groups;
        this.collections = collections;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        long owner = Long.parseLong(identity.register("Fictional demo collector", "simulation-demo@example.test", password).id());
        long group = Long.parseLong(groups.create(owner, "Simulation roster").id());
        for (String name : List.of("Successful Payment", "Failure Retry")) {
            long participant = Long.parseLong(participants.create(owner, new ParticipantAccess.Input(name, null, null)).id());
            groups.add(owner, group, participant).orElseThrow();
        }
        var cycle = collections.create(owner, group, new CollectionAccess.Terms("Simulation demonstration", 10000,
                LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(7)), null);
        collections.activate(owner, Long.parseLong(cycle.id()), Long.parseLong(cycle.draftVersion()));
    }
}
