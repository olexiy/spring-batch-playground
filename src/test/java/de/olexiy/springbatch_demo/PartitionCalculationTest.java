package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.Test;
import org.springframework.batch.infrastructure.item.ExecutionContext;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PartitionCalculationTest {

    @Test
    void standardRange16Partitions() {
        Map<String, ExecutionContext> partitions =
                CustomerRatingJobConfig.buildPartitions(1L, 10_000_000L, 16);
        assertEquals(16, partitions.size());
    }

    @Test
    void singleRecordTable() {
        Map<String, ExecutionContext> partitions =
                CustomerRatingJobConfig.buildPartitions(42L, 42L, 16);
        boolean covered = partitions.values().stream()
                .anyMatch(ctx -> ctx.getLong("startId") <= 42 && ctx.getLong("endId") >= 42);
        assertTrue(covered, "id=42 must be covered by at least one partition");
    }

    @Test
    void rangeExactlyGridSize() {
        Map<String, ExecutionContext> partitions =
                CustomerRatingJobConfig.buildPartitions(1L, 16L, 16);
        assertEquals(16, partitions.size());
        for (long id = 1; id <= 16; id++) {
            final long testId = id;
            boolean covered = partitions.values().stream()
                    .anyMatch(ctx -> ctx.getLong("startId") <= testId
                                 && ctx.getLong("endId")   >= testId);
            assertTrue(covered, "id=" + id + " must be covered");
        }
    }

    @Test
    void partitionsDoNotOverlap() {
        List<ExecutionContext> sorted = sortedByStartId(
                CustomerRatingJobConfig.buildPartitions(1L, 10_000_000L, 16));
        for (int i = 0; i < sorted.size() - 1; i++) {
            long endId      = sorted.get(i).getLong("endId");
            long nextStartId = sorted.get(i + 1).getLong("startId");
            assertTrue(endId < nextStartId,
                    "partition[" + i + "].endId=" + endId
                    + " must be < partition[" + (i + 1) + "].startId=" + nextStartId);
        }
    }

    @Test
    void partitionsCoverFullRange() {
        long min = 1L, max = 10_000_000L;
        List<ExecutionContext> sorted = sortedByStartId(
                CustomerRatingJobConfig.buildPartitions(min, max, 16));
        assertEquals(min, sorted.get(0).getLong("startId"),
                "First partition must start at min");
        assertEquals(max, sorted.get(sorted.size() - 1).getLong("endId"),
                "Last partition must end at max");
    }

    @Test
    void largeRange_noLongOverflow() {
        assertDoesNotThrow(() ->
                CustomerRatingJobConfig.buildPartitions(1L, Long.MAX_VALUE / 2, 16));
    }

    // ── helper ────────────────────────────────────────────────────────────────

    private List<ExecutionContext> sortedByStartId(Map<String, ExecutionContext> partitions) {
        return partitions.values().stream()
                .sorted(Comparator.comparingLong(ctx -> ctx.getLong("startId")))
                .toList();
    }
}
