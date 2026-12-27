package com.anvaya.simulation.api;

import java.time.Instant;

/** Trusted in-process scheduling interface. The caller must own the initiation transaction. */
public interface SimulationWork {
    void schedule(long collector, long obligation, long attempt, Instant initiatedAt, int attemptNumber, String collectionTitle);
}
