/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.engine;

import io.mohs.core.definition.JobDefinition;

import java.util.List;

/**
 * Complete startup reconciliation, serialized with catalog changes and node joins.
 */
public interface CatalogStore {
    /**
     * Policy for reconciling an existing job definition with a local declaration.
     */
    enum Conflict {
        /**
         * Apply the local declaration when the stored definition differs.
         */
        OVERRIDE,
        /**
         * Keep the stored definition when it differs from the local declaration.
         */
        PRESERVE,
        /**
         * Abort reconciliation when the definitions conflict.
         */
        FAIL
    }

    /**
     * Registers all local executable definitions atomically; startup never reactivates retired identities.
     *
     * @param catalog     locally registered executable keys and input contracts
     * @param definitions self-bound job definitions being published
     * @param conflict    policy for conflicts with existing definitions
     */
    void reconcile(ExecutableCatalog catalog, List<JobDefinition> definitions, Conflict conflict);
}
