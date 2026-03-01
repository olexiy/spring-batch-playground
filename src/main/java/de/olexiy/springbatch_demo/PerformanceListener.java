package de.olexiy.springbatch_demo;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class PerformanceListener implements JobExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(PerformanceListener.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Value("${batch.performance-log.path:performance-log.md}")
    private String performanceLogPath;

    private final AtomicLong lastThroughput     = new AtomicLong(0);
    private final AtomicLong lastDurationSeconds = new AtomicLong(0);
    private final AtomicLong totalSkipped        = new AtomicLong(0);

    public PerformanceListener(MeterRegistry meterRegistry) {
        Gauge.builder("batch.throughput", lastThroughput, AtomicLong::get)
             .description("Records per second (last job run)")
             .register(meterRegistry);
        Gauge.builder("batch.last.job.duration.seconds", lastDurationSeconds, AtomicLong::get)
             .description("Duration of last job run in seconds")
             .register(meterRegistry);
        Gauge.builder("batch.skip.total", totalSkipped, AtomicLong::get)
             .description("Cumulative skipped records")
             .register(meterRegistry);
    }

    @Override
    public void beforeJob(JobExecution jobExecution) {
        log.info("=== Job '{}' starting ===", jobExecution.getJobInstance().getJobName());
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        Collection<StepExecution> steps = jobExecution.getStepExecutions();

        // exclude managerStep — it aggregates worker counts causing double-counting
        var workerSteps = steps.stream()
                .filter(s -> s.getStepName().startsWith("workerStep"))
                .toList();

        long totalRead    = workerSteps.stream().mapToLong(StepExecution::getReadCount).sum();
        long totalWrite   = workerSteps.stream().mapToLong(StepExecution::getWriteCount).sum();
        long totalSkip    = workerSteps.stream().mapToLong(StepExecution::getSkipCount).sum();
        long totalCommits = workerSteps.stream().mapToLong(StepExecution::getCommitCount).sum();

        LocalDateTime start = jobExecution.getStartTime();
        LocalDateTime end   = jobExecution.getEndTime();
        Duration duration   = Duration.between(start, end);
        long seconds        = duration.toSeconds();
        double throughput   = seconds > 0 ? (double) totalWrite / seconds : 0;

        log.info("=== Job '{}' {} in {}s | read={} write={} skip={} | {}/s ===",
                jobExecution.getJobInstance().getJobName(),
                jobExecution.getExitStatus().getExitCode(),
                seconds, totalRead, totalWrite, totalSkip,
                String.format("%.0f", throughput));

        // Update custom gauges
        lastThroughput.set((long) throughput);
        lastDurationSeconds.set(seconds);
        totalSkipped.addAndGet(totalSkip);

        writeReport(jobExecution, steps, totalRead, totalWrite, totalSkip,
                totalCommits, start, end, duration, throughput);
    }

    private void writeReport(JobExecution job, Collection<StepExecution> steps,
                             long totalRead, long totalWrite, long totalSkip, long totalCommits,
                             LocalDateTime start, LocalDateTime end,
                             Duration duration, double throughput) {
        try {
            StringBuilder sb = new StringBuilder();
            String runHeader = "\n---\n\n## Run " + start.format(FMT) + "\n\n";
            sb.append(runHeader);

            // Job summary
            sb.append("### Job summary\n\n");
            sb.append("| Field | Value |\n|---|---|\n");
            sb.append("| Status       | `").append(job.getExitStatus().getExitCode()).append("` |\n");
            sb.append("| Start        | ").append(start.format(FMT)).append(" |\n");
            sb.append("| End          | ").append(end.format(FMT)).append(" |\n");
            sb.append("| Duration     | **").append(formatDuration(duration)).append("** |\n");
            sb.append("| Total read   | ").append(String.format("%,d", totalRead)).append(" |\n");
            sb.append("| Total write  | ").append(String.format("%,d", totalWrite)).append(" |\n");
            sb.append("| Total skip   | ").append(totalSkip).append(" |\n");
            sb.append("| Commits      | ").append(totalCommits).append(" |\n");
            sb.append("| Throughput   | **").append(String.format("%.0f rec/s", throughput)).append("** |\n\n");

            // Per-partition details (worker steps only)
            sb.append("### Per-partition breakdown\n\n");
            sb.append("| Partition | Read | Write | Skip | Commits | Duration (s) | Rec/s |\n");
            sb.append("|---|---:|---:|---:|---:|---:|---:|\n");

            steps.stream()
                    .filter(s -> s.getStepName().startsWith("workerStep"))
                    .sorted(Comparator.comparing(StepExecution::getStepName))
                    .forEach(s -> {
                        Duration d = Duration.between(s.getStartTime(), s.getEndTime());
                        long sec = Math.max(d.toSeconds(), 1);
                        double rps = (double) s.getWriteCount() / sec;
                        sb.append("| ").append(s.getStepName().replace("workerStep:", ""))
                          .append(" | ").append(String.format("%,d", s.getReadCount()))
                          .append(" | ").append(String.format("%,d", s.getWriteCount()))
                          .append(" | ").append(s.getSkipCount())
                          .append(" | ").append(s.getCommitCount())
                          .append(" | ").append(sec)
                          .append(" | ").append(String.format("%.0f", rps))
                          .append(" |\n");
                    });

            Path reportFile = Path.of(performanceLogPath);
            if (!Files.exists(reportFile)) {
                Files.writeString(reportFile, "# Performance Log\n", StandardCharsets.UTF_8);
            }
            Files.writeString(reportFile, sb.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.APPEND);

            log.info("Performance report appended to {}", reportFile.toAbsolutePath());
        } catch (IOException e) {
            log.error("Failed to write performance report", e);
        }
    }

    private static String formatDuration(Duration d) {
        long h = d.toHours();
        long m = d.toMinutesPart();
        long s = d.toSecondsPart();
        if (h > 0) return String.format("%dh %02dm %02ds", h, m, s);
        if (m > 0) return String.format("%dm %02ds", m, s);
        return String.format("%ds", s);
    }
}
