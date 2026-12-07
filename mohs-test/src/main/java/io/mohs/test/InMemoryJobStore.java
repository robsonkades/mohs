/*
 * Copyright 2026 The Mohs Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.mohs.test;

import io.mohs.core.TimePrecision;
import io.mohs.core.definition.JobDefinition;
import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.Schedule;
import io.mohs.engine.CatalogStore;
import io.mohs.engine.ExecutableCatalog;
import io.mohs.engine.JobBinding;
import io.mohs.engine.JobStore;
import io.mohs.engine.NextFireCalculator;
import io.mohs.engine.StoredJob;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Deterministic definition and catalog fixture. Retains retired identities, pause decisions and schedule revisions.
 * It has no distributed sessions, queue, history or transaction manager; JDBC protocol tests cover those guarantees.
 */
public final class InMemoryJobStore implements JobStore, CatalogStore {

    private final Map<JobKey, StoredJob> jobs = new ConcurrentHashMap<>();
    private final Map<JobKey, JobBinding> bindings = new ConcurrentHashMap<>();
    private final Map<JobKey, StoredJob> retired = new ConcurrentHashMap<>();
    private final Clock clock;
    private final NextFireCalculator nextFireCalculator = new NextFireCalculator();

    @Override
    public synchronized void reconcile(
            ExecutableCatalog catalog,
            List<JobDefinition> definitions,
            Conflict conflict
    ) {
        definitions = List.copyOf(definitions);
        Objects.requireNonNull(conflict, "conflict");
        catalog.requireDefinitions(definitions);
        var stagedJobs = new LinkedHashMap<JobKey, StoredJob>();
        var newBindings = new LinkedHashMap<JobKey, JobBinding>();
        for (var incoming : definitions) {
            catalog.require(incoming.key(), incoming.inputContract());
            var previous = bindings.get(incoming.key());
            if (previous != null && !previous.executableKey().equals(incoming.key())) {
                throw new IllegalStateException("executable collides with a retained named recurrence");
            }
            var existing = jobs.get(incoming.key());
            if (existing == null && previous != null) {
                var retained = retired.get(incoming.key());
                if (retained != null) {
                    catalog.require(incoming.key(), retained.definition().inputContract());
                }
                continue;
            }
            if (existing != null) {
                catalog.require(incoming.key(), existing.definition().inputContract());
                if (!existing.definition().equals(incoming)) {
                    if (conflict == Conflict.FAIL) {
                        throw new IllegalStateException("definition diverged from the stored one");
                    }
                    if (conflict == Conflict.PRESERVE) {
                        continue;
                    }
                }
            }
            stagedJobs.put(incoming.key(), prepareUpsert(incoming));
            if (previous == null) {
                newBindings.put(incoming.key(), new JobBinding(incoming.key(), incoming.executableKey(), null));
            }
        }
        for (var existing : jobs.values()) {
            catalog.require(existing.definition().executableKey(), existing.definition().inputContract());
        }
        jobs.putAll(stagedJobs);
        bindings.putAll(newBindings);
    }

    @Override
    public synchronized StoredJob upsertBound(JobDefinition definition, JobBinding binding) {
        if (!definition.key().equals(binding.key())) {
            throw new IllegalArgumentException("binding key differs from definition");
        }
        if (!binding.key().equals(binding.executableKey())) {
            if (find(binding.executableKey()).isEmpty()) {
                throw new IllegalArgumentException("no active executable '" + binding.executableKey().value() + "'");
            }
            JobBinding target = bindings.get(binding.executableKey());
            if (target != null && target.input() != null) {
                throw new IllegalArgumentException("a recurrence cannot reference another recurrence");
            }
        }
        JobBinding previous = bindings.get(binding.key());
        StoredJob existing = jobs.get(binding.key());
        if (previous != null && !previous.executableKey().equals(binding.executableKey())
                || existing != null && (previous == null && !binding.key().equals(binding.executableKey()))) {
            throw new IllegalArgumentException(
                    "job '" + binding.key().value() + "' belongs to another definition or executable"
            );
        }
        definition = definition.withExecutableKey(binding.executableKey());
        if (binding.input() != null) {
            definition = definition.withInputContract(binding.input().inputContract());
        }
        StoredJob stored = prepareUpsert(definition);
        jobs.put(definition.key(), stored);
        bindings.put(binding.key(), binding);
        return stored;
    }

    @Override
    public synchronized Optional<JobBinding> findBinding(JobKey key) {
        return Optional.ofNullable(bindings.get(key));
    }

    @Override
    public synchronized List<JobBinding> bindings() {
        return bindings.values().stream().filter(binding -> jobs.containsKey(binding.key())).toList();
    }

    /**
     * Creates a {@code InMemoryJobStore} with the supplied values.
     */
    public InMemoryJobStore() {
        this(Clock.systemUTC());
    }

    /**
     * Creates a {@code InMemoryJobStore} with the supplied values.
     *
     * @param clock the time source used by the component
     */
    public InMemoryJobStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Updates an active definition, preserving operator pause and unchanged trigger state.
     */
    @Override
    public synchronized JobDefinition upsert(JobDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        StoredJob stored = prepareUpsert(definition);
        var binding = new JobBinding(definition.key(), definition.executableKey(), null);
        jobs.put(definition.key(), stored);
        bindings.putIfAbsent(definition.key(), binding);
        return definition;
    }

    private StoredJob prepareUpsert(JobDefinition definition) {
        if (retired.containsKey(definition.key())) {
            throw new IllegalStateException("job is retired; use reactivate before updating it");
        }
        StoredJob existing = jobs.get(definition.key());
        if (existing != null) {
            JobDefinition previous = existing.definition();
            if (!previous.inputContract().equals(definition.inputContract())) {
                throw new IllegalArgumentException("input contract is immutable for a retained job identity");
            }
            if (previous.schedule().equals(definition.schedule())) {
                return new StoredJob(
                        definition,
                        existing.paused(),
                        existing.nextFireAt(),
                        existing.scheduleRevision()
                );
            }
        }
        Instant nextFireAt = nextFireCalculator.nextFireAfter(definition.schedule(), clock.instant()).orElse(null);
        boolean paused = existing == null ? definition.startPaused() : existing.paused();
        long revision = existing == null ? 1 : existing.scheduleRevision() + 1;
        return new StoredJob(definition, paused, nextFireAt, revision);
    }

    @Override
    public synchronized Optional<StoredJob> find(JobKey key) {
        Objects.requireNonNull(key, "key");
        return Optional.ofNullable(jobs.get(key));
    }

    @Override
    public synchronized List<StoredJob> findByKeys(Collection<JobKey> keys) {
        return keys.stream().distinct().map(jobs::get).filter(Objects::nonNull).toList();
    }

    @Override
    public synchronized Optional<Instant> nextFireAfter(Instant now) {
        return jobs.values().stream().filter(job -> !job.paused()).map(StoredJob::nextFireAt)
                .filter(Objects::nonNull).filter(instant -> instant.isAfter(now)).min(Instant::compareTo);
    }

    @Override
    public synchronized Stream<StoredJob> findAll() {
        return List.copyOf(jobs.values()).stream();
    }


    @Override
    public synchronized DueJobs findDueRecurring(Instant horizon, int limit) {
        Objects.requireNonNull(horizon, "horizon");
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("due page limit must be in [1, 1000]");
        }
        Instant sample = clock.instant();
        Instant now = TimePrecision.observed(horizon.isBefore(sample) ? horizon : sample);
        return new DueJobs(
                now, jobs.values().stream()
                .filter(stored -> !stored.paused())
                .filter(stored -> stored.nextFireAt() != null && !stored.nextFireAt().isAfter(now))
                .sorted(Comparator.comparing(StoredJob::nextFireAt))
                .limit(limit).toList()
        );
    }


    @Override
    public synchronized boolean reschedule(JobKey key, Schedule schedule) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(schedule, "schedule");
        // The remapping never returns null, so a non-null computeIfPresent result means the job existed
        return jobs.computeIfPresent(
                key, (_, stored) -> {
                    JobDefinition redefined = stored.definition().withSchedule(schedule);
                    Instant nextFireAt = nextFireCalculator.nextFireAfter(schedule, clock.instant()).orElse(null);
                    return new StoredJob(redefined, stored.paused(), nextFireAt, stored.scheduleRevision() + 1);
                }
        ) != null;
    }


    @Override
    public synchronized void pause(JobKey key) {
        jobs.computeIfPresent(
                key, (_, stored) ->
                        new StoredJob(stored.definition(), true, stored.nextFireAt(), stored.scheduleRevision())
        );
    }

    @Override
    public synchronized void resume(JobKey key) {
        jobs.computeIfPresent(
                key, (_, stored) ->
                        new StoredJob(stored.definition(), false, stored.nextFireAt(), stored.scheduleRevision())
        );
    }

    @Override
    public synchronized void remove(JobKey key) {
        boolean hasRecurrences = bindings().stream()
                .anyMatch(binding -> binding.executableKey().equals(key) && !binding.key().equals(key));
        if (hasRecurrences) {
            throw new IllegalArgumentException("remove the executable's recurring schedules first");
        }
        var previous = jobs.remove(key);
        if (previous != null) {
            var inactive = new StoredJob(
                    previous.definition(),
                    previous.paused(),
                    null,
                    previous.scheduleRevision() + 1
            );
            retired.put(key, inactive);
        }
    }

    @Override
    public synchronized boolean reactivate(JobKey key, ExecutableCatalog catalog) {
        var stored = retired.get(key);
        if (stored == null) {
            return false;
        }
        var definition = stored.definition();
        catalog.require(definition.executableKey(), definition.inputContract());
        if (!key.equals(definition.executableKey()) && find(definition.executableKey()).isEmpty()) {
            throw new IllegalStateException("reactivate the executable before its named recurrences");
        }
        var next = nextFireCalculator.nextFireAfter(definition.schedule(), clock.instant()).orElse(null);
        jobs.put(key, new StoredJob(definition, stored.paused(), next, stored.scheduleRevision() + 1));
        retired.remove(key);
        return true;
    }
}
