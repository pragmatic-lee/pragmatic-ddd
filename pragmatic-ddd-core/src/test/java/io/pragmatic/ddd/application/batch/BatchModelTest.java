package io.pragmatic.ddd.application.batch;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 覆盖 BatchItemOutcome 与 BatchResult 的工厂、访问器与不可变性。
 *
 * @author wizard-lee
 */
class BatchModelTest {

    @Test
    void outcomeFactories_returnCorrectVariantsAndKey() {
        BatchItemOutcome<Long, String> success = BatchItemOutcome.success(1L, "v");
        BatchItemOutcome<Long, String> skipped = BatchItemOutcome.skipped(2L, "NO_CHANGE");
        BatchItemOutcome<Long, String> failed = BatchItemOutcome.failed(3L, new IllegalStateException());

        assertThat(success).isInstanceOf(BatchItemOutcome.Success.class);
        assertThat(skipped).isInstanceOf(BatchItemOutcome.Skipped.class);
        assertThat(failed).isInstanceOf(BatchItemOutcome.Failed.class);
        assertThat(success.key()).isEqualTo(1L);
        assertThat(skipped.key()).isEqualTo(2L);
        assertThat(failed.key()).isEqualTo(3L);
    }

    @Test
    void batchResult_computesTotalAndAllSucceeded() {
        BatchResult<Long, String> result = new BatchResult<>(
                List.of(new BatchItemOutcome.Success<>(1L, "a")),
                List.of(new BatchItemOutcome.Skipped<>(2L, "NO_CHANGE")),
                List.of());

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.allSucceeded()).isFalse();
    }

    @Test
    void batchResult_listsAreImmutable() {
        BatchResult<Long, String> result = new BatchResult<>(List.of(), List.of(), List.of());

        assertThatThrownBy(() -> result.succeeded().add(new BatchItemOutcome.Success<>(1L, "a")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void batchOptions_rejectsInvalidConcurrency() {
        assertThatThrownBy(() -> BatchOptions.parallel(Runnable::run, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
