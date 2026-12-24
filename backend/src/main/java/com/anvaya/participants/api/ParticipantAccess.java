package com.anvaya.participants.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ParticipantAccess {
    record Input(String name, String contactEmail, String contactPhone) {
        @Override public String toString() { return "ParticipantInput[redacted]"; }
    }
    record Profile(String id, String name, String contactEmail, String contactPhone,
                   Instant createdAt, Instant updatedAt) {
        @Override public String toString() { return "ParticipantProfile[redacted]"; }
    }
    record Page(List<Profile> items, int page, int size, String totalItems) {}

    Profile create(long collector, Input input);
    Page list(long collector, int page, int size);
    Optional<Profile> get(long collector, long id);
    Optional<Profile> update(long collector, long id, Input input);
}
