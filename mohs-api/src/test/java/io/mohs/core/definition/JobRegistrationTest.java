package io.mohs.core.definition;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import io.mohs.core.execution.JobContext;
import io.mohs.core.job.JobRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class JobRegistrationTest {
    record SendInvoice(int id) implements JobRequest {
    }

    @Test
    void forwardsTheOriginalAsyncFailureToTheWorker() {
        var failure = new IOException("delivery failed");
        var job = JobRegistration.forAsyncRequest(
                "send-invoice",
                SendInvoice.class,
                request -> CompletableFuture.failedFuture(failure)
        );
        var context = mock(JobContext.class);
        assertThatThrownBy(() -> job.action().execute(new SendInvoice(1), context)).isSameAs(failure);
    }

    @Test
    void interruptingTheWorkerEndsTheWaitForAnIncompleteStage() throws Exception {
        var entered = new CountDownLatch(1);
        var pending = new CompletableFuture<Void>();
        var job = JobRegistration.forAsyncRequest("send-invoice", SendInvoice.class, request -> {
            entered.countDown();
            return pending;
        });
        var context = mock(JobContext.class);
        var attempt = new FutureTask<Void>(() -> {
            job.action().execute(new SendInvoice(1), context);
            return null;
        });
        Thread worker = Thread.startVirtualThread(attempt);
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            worker.interrupt();
            assertThatThrownBy(() -> attempt.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
        } finally {
            pending.complete(null);
        }
    }
}
