package com.anvaya.participants.internal;

import com.anvaya.participants.api.ParticipantAccess;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ParticipantService implements ParticipantAccess {
    private final ParticipantRepository repository;

    ParticipantService(ParticipantRepository repository) { this.repository = repository; }

    @Override
    @Transactional
    public Profile create(long collector, Input input) {
        return repository.save(new Participant(collector, input, now())).profile();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(long collector, int page, int size) {
        var result = repository.findByCollectorIdOrderByIdAsc(collector, PageRequest.of(page, size));
        return new Page(result.map(Participant::profile).getContent(), page, size, Long.toString(result.getTotalElements()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Profile> get(long collector, long id) {
        return repository.findByCollectorIdAndId(collector, id).map(Participant::profile);
    }

    @Override
    @Transactional
    public Optional<Profile> update(long collector, long id, Input input) {
        return repository.lockOwned(collector, id).map(participant -> {
            participant.replace(input, now());
            return participant.profile();
        });
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
