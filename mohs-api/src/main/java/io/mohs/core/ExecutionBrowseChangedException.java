/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

/**
 * The retained cohort changed or its continuation expired; refresh rather than mixing pages.
 */
public final class ExecutionBrowseChangedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Signals that the saved continuation can no longer resume the same search.
     */
    public ExecutionBrowseChangedException() {
        super("The execution list changed or expired. Refresh the list before loading more.");
    }
}
