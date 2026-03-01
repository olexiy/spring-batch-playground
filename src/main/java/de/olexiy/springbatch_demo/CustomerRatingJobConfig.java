package de.olexiy.springbatch_demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.partition.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.listener.SkipListener;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.batch.infrastructure.item.database.JdbcBatchItemWriter;
import org.springframework.batch.infrastructure.item.database.JdbcPagingItemReader;
import org.springframework.batch.infrastructure.item.database.Order;
import org.springframework.batch.infrastructure.item.database.builder.JdbcBatchItemWriterBuilder;
import org.springframework.batch.infrastructure.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class CustomerRatingJobConfig {

    private static final Logger log = LoggerFactory.getLogger(CustomerRatingJobConfig.class);

    @Value("${batch.core-threads:8}")  private int coreThreads;
    @Value("${batch.grid-size:16}")    private int gridSize;
    @Value("${batch.chunk-size:500}")  private int chunkSize;

    private final DataSource sourceDataSource;
    private final DataSource targetDataSource;

    public CustomerRatingJobConfig(
            @Qualifier("sourceDataSource") DataSource sourceDataSource,
            @Qualifier("targetDataSource") DataSource targetDataSource) {
        this.sourceDataSource = sourceDataSource;
        this.targetDataSource = targetDataSource;
    }

    // ── Job ──────────────────────────────────────────────────────────────────

    @Bean
    public Job customerRatingJob(JobRepository jobRepository,
                                 Step truncateStep,
                                 Step managerStep,
                                 PerformanceListener performanceListener) {
        return new JobBuilder("customerRatingJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .listener(performanceListener)
                .start(truncateStep)
                .next(managerStep)
                .build();
    }

    // ── Step 1: truncate target table ─────────────────────────────────────────

    @Bean
    public Step truncateStep(JobRepository jobRepository,
                             PlatformTransactionManager transactionManager) {
        JdbcTemplate jdbc = new JdbcTemplate(targetDataSource);
        return new StepBuilder("truncateStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    jdbc.execute("TRUNCATE behavior_assessment.customer_rating");
                    log.info("Target table truncated");
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }

    // ── Step 2: partitioned processing ───────────────────────────────────────

    @Bean
    public Partitioner rangePartitioner() {
        return gridSize -> {
            JdbcTemplate jdbc = new JdbcTemplate(sourceDataSource);
            Long min = jdbc.queryForObject("SELECT MIN(id) FROM customer", Long.class);
            Long max = jdbc.queryForObject("SELECT MAX(id) FROM customer", Long.class);
            if (min == null || max == null) {
                throw new IllegalStateException(
                        "Source table 'customer' is empty or contains only NULL ids — job cannot run");
            }
            Map<String, ExecutionContext> partitions = buildPartitions(min, max, gridSize);
            log.info("Created {} partitions for id range {} – {}", gridSize, min, max);
            return partitions;
        };
    }

    static Map<String, ExecutionContext> buildPartitions(long min, long max, int gridSize) {
        long range = (max - min) / gridSize + 1;
        Map<String, ExecutionContext> partitions = new HashMap<>(gridSize);
        for (int i = 0; i < gridSize; i++) {
            ExecutionContext ctx = new ExecutionContext();
            ctx.putLong("startId", min + (long) i * range);
            ctx.putLong("endId",   Math.min(min + (long) (i + 1) * range - 1, max));
            partitions.put("partition-" + i, ctx);
        }
        return partitions;
    }

    @Bean
    public TaskExecutor batchTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(coreThreads);
        executor.setMaxPoolSize(gridSize);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("batch-worker-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }

    @Bean
    public Step managerStep(JobRepository jobRepository,
                            Step workerStep,
                            Partitioner rangePartitioner) {
        return new StepBuilder("managerStep", jobRepository)
                .partitioner("workerStep", rangePartitioner)
                .step(workerStep)
                .gridSize(gridSize)
                .taskExecutor(batchTaskExecutor())
                .build();
    }

    @Bean
    public Step workerStep(JobRepository jobRepository,
                           PlatformTransactionManager transactionManager,
                           ErrorProtocolListener errorProtocolListener) throws Exception {
        return new StepBuilder("workerStep", jobRepository)
                .<CustomerSource, CustomerRating>chunk(chunkSize)
                .reader(customerReader(null, null))
                .processor(customerProcessor())
                .writer(customerWriter())
                .transactionManager(transactionManager)
                .faultTolerant()
                .retryLimit(3)
                .retry(TransientDataAccessException.class)
                .skipLimit(1000)
                .skip(DataIntegrityViolationException.class)
                .listener((SkipListener<CustomerSource, CustomerRating>) errorProtocolListener)
                .build();
    }

    // ── Reader ────────────────────────────────────────────────────────────────

    @Bean
    @StepScope
    public JdbcPagingItemReader<CustomerSource> customerReader(
            @Value("#{stepExecutionContext['startId']}") Long startId,
            @Value("#{stepExecutionContext['endId']}")   Long endId) throws Exception {

        return new JdbcPagingItemReaderBuilder<CustomerSource>()
                .name("customerReader")
                .dataSource(sourceDataSource)
                .selectClause("""
                        SELECT id, customer_number, first_name, last_name,
                               date_of_birth, age, email, phone, country_code
                        """)
                .fromClause("FROM customer")
                .whereClause("WHERE id >= :startId AND id <= :endId")
                .sortKeys(Map.of("id", Order.ASCENDING))
                .parameterValues(Map.of("startId", startId, "endId", endId))
                .pageSize(chunkSize)
                .rowMapper((rs, rowNum) -> {
                    java.sql.Date dob = rs.getDate("date_of_birth");
                    LocalDate dateOfBirth = dob != null ? dob.toLocalDate() : null;
                    return new CustomerSource(
                            rs.getLong("id"),
                            rs.getString("customer_number"),
                            rs.getString("first_name"),
                            rs.getString("last_name"),
                            dateOfBirth,
                            rs.getShort("age"),
                            rs.getString("email"),
                            rs.getString("phone"),
                            rs.getString("country_code"));
                })
                .build();
    }

    // ── Processor ─────────────────────────────────────────────────────────────

    @Bean
    public ItemProcessor<CustomerSource, CustomerRating> customerProcessor() {
        return source -> new CustomerRating(
                source.id(),
                source.customerNumber(),
                source.firstName(),
                source.lastName(),
                source.dateOfBirth(),
                source.age(),
                source.email(),
                source.phone(),
                source.countryCode(),
                calculateReliability(source.age()));
    }

    static short calculateReliability(short age) {
        if (age <= 25) return 60;
        if (age <= 40) return 85;
        if (age <= 60) return 90;
        return 70;
    }

    // ── Writer ────────────────────────────────────────────────────────────────

    @Bean
    public JdbcBatchItemWriter<CustomerRating> customerWriter() {
        return new JdbcBatchItemWriterBuilder<CustomerRating>()
                .dataSource(targetDataSource)
                .sql("""
                        INSERT INTO behavior_assessment.customer_rating
                            (migration_id, batch_run_date, customer_number,
                             first_name, last_name, date_of_birth, age,
                             email, phone, country_code, reliability)
                        VALUES
                            (:migrationId, CURRENT_DATE, :customerNumber,
                             :firstName, :lastName, :dateOfBirth, :age,
                             :email, :phone, :countryCode, :reliability)
                        ON CONFLICT (migration_id, batch_run_date) DO NOTHING
                        """)
                .itemSqlParameterSourceProvider(item -> new MapSqlParameterSource()
                        .addValue("migrationId",    item.migrationId())
                        .addValue("customerNumber", item.customerNumber())
                        .addValue("firstName",      item.firstName())
                        .addValue("lastName",       item.lastName())
                        .addValue("dateOfBirth",    item.dateOfBirth())
                        .addValue("age",            item.age())
                        .addValue("email",          item.email())
                        .addValue("phone",          item.phone())
                        .addValue("countryCode",    item.countryCode())
                        .addValue("reliability",    item.reliability()))
                .build();
    }
}
