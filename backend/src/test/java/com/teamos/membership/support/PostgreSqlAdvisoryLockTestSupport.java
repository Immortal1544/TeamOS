package com.teamos.membership.support;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** PostgreSQL-backed assertions for transaction-scoped advisory-lock contention. */
public final class PostgreSqlAdvisoryLockTestSupport {

    private static final String SAME_ADVISORY_LOCK_WAIT_SQL = """
            select exists (
                select 1
                from pg_locks waiting_lock
                join pg_stat_activity waiting_activity
                  on waiting_activity.pid = waiting_lock.pid
                join pg_locks holding_lock
                  on holding_lock.locktype = waiting_lock.locktype
                 and holding_lock.database is not distinct from waiting_lock.database
                 and holding_lock.classid is not distinct from waiting_lock.classid
                 and holding_lock.objid is not distinct from waiting_lock.objid
                 and holding_lock.objsubid = waiting_lock.objsubid
                join pg_stat_activity holding_activity
                  on holding_activity.pid = holding_lock.pid
                where waiting_lock.pid = ?
                  and holding_lock.pid = ?
                  and waiting_lock.locktype = 'advisory'
                  and waiting_lock.granted = false
                  and holding_lock.granted = true
                  and waiting_activity.wait_event_type = 'Lock'
                  and waiting_activity.wait_event = 'advisory'
                  and holding_activity.pid <> waiting_activity.pid
            )
            """;
    private static final String BACKEND_ACTIVITY_SQL = """
            select pid, state, wait_event_type, wait_event, left(query, 500) as query
            from pg_stat_activity
            where pid in (?, ?)
            order by pid
            """;
    private static final String BACKEND_LOCKS_SQL = """
            select pid, locktype, database, relation, page, tuple, virtualxid,
                   transactionid, classid, objid, objsubid, mode, granted
            from pg_locks
            where pid in (?, ?)
            order by pid, locktype, granted
            """;

    private PostgreSqlAdvisoryLockTestSupport() { }

    /** Owns a two-worker race test and centralizes bounded release, outcome collection and cleanup. */
    public static final class Race implements AutoCloseable {

        private static final long WORKER_COLLECTION_SECONDS = 30;
        private static final long TERMINATION_SECONDS = 30;

        private final List<CountDownLatch> coordinationLatches;
        private final ExecutorService executor;
        private final List<Future<?>> workers = new ArrayList<>(2);

        public Race(CountDownLatch... coordinationLatches) {
            this.coordinationLatches = List.copyOf(Arrays.asList(coordinationLatches));
            AtomicInteger workerNumber = new AtomicInteger();
            ThreadFactory daemonFactory = runnable -> {
                Thread thread = new Thread(runnable,
                        "teamos-concurrency-test-" + workerNumber.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            };
            this.executor = Executors.newFixedThreadPool(2, daemonFactory);
        }

        public <T> Future<T> submit(Callable<T> operation) {
            Future<T> worker = executor.submit(operation);
            workers.add(worker);
            return worker;
        }

        public void await(CountDownLatch latch, long timeout, TimeUnit unit, String description)
                throws InterruptedException {
            if (!latch.await(timeout, unit)) {
                throw new AssertionError("Timed out waiting for " + description);
            }
        }

        public boolean workersTerminated() {
            return executor.isTerminated();
        }

        @Override
        public void close() {
            coordinationLatches.forEach(CountDownLatch::countDown);

            List<Throwable> workerFailures = new ArrayList<>();
            StringBuilder outcomes = new StringBuilder();
            long collectionDeadline = System.nanoTime()
                    + TimeUnit.SECONDS.toNanos(WORKER_COLLECTION_SECONDS);
            for (int index = 0; index < workers.size(); index++) {
                Future<?> worker = workers.get(index);
                if (index > 0) {
                    outcomes.append("; ");
                }
                outcomes.append("worker[").append(index).append("]");
                try {
                    long remaining = collectionDeadline - System.nanoTime();
                    if (remaining <= 0 && !worker.isDone()) {
                        outcomes.append(" outcome=shared collection deadline elapsed");
                    } else if (remaining <= 0) {
                        outcomes.append(" result=").append(worker.get());
                    } else {
                        outcomes.append(" result=")
                                .append(worker.get(remaining, TimeUnit.NANOSECONDS));
                    }
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    workerFailures.add(cause);
                    outcomes.append(" exception=").append(cause.getClass().getName())
                            .append(": ").append(cause.getMessage());
                } catch (CancellationException exception) {
                    workerFailures.add(exception);
                    outcomes.append(" cancelled");
                } catch (TimeoutException exception) {
                    outcomes.append(" outcome=shared collection deadline elapsed");
                } catch (InterruptedException exception) {
                    workerFailures.add(exception);
                    outcomes.append(" outcome=collection interrupted");
                    Thread.interrupted();
                } finally {
                    outcomes.append(" done-after-collection=").append(worker.isDone());
                }
            }

            executor.shutdownNow();
            boolean terminated = false;
            try {
                terminated = executor.awaitTermination(TERMINATION_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                workerFailures.add(exception);
                Thread.interrupted();
            }

            if (!terminated) {
                workerFailures.add(new IllegalStateException(
                        "Concurrency test workers did not terminate within "
                                + TERMINATION_SECONDS + " seconds"));
            }
            boolean interrupted = workerFailures.stream()
                    .anyMatch(InterruptedException.class::isInstance);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }

            if (!workerFailures.isEmpty() || !terminated
                    || outcomes.toString().contains("shared collection deadline elapsed")) {
                AssertionError cleanupFailure = new AssertionError(
                        "Concurrency test cleanup/outcome collection failed. Workers: " + outcomes);
                workerFailures.forEach(cleanupFailure::addSuppressed);
                throw cleanupFailure;
            }
        }
    }

    /**
     * Must be called by the worker inside its transaction. Runs the PID query directly on
     * the datasource connection bound to that transaction, which JdbcTemplate uses for
     * pg_advisory_xact_lock.
     */
    public static int currentTransactionBackendPid(
            JdbcTemplate jdbcTemplate,
            DataSource dataSource
    ) {
        Objects.requireNonNull(jdbcTemplate, "JdbcTemplate must not be null");
        Objects.requireNonNull(dataSource, "DataSource must not be null");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Backend PID capture requires the worker transaction");
        }
        if (jdbcTemplate.getDataSource() != dataSource) {
            throw new IllegalStateException("PID capture and advisory lock must use the same DataSource");
        }
        Object transactionResource = TransactionSynchronizationManager.getResource(dataSource);
        if (!(transactionResource instanceof ConnectionHolder connectionHolder)) {
            throw new IllegalStateException("No JDBC connection is bound to the worker transaction");
        }

        Connection transactionConnection = connectionHolder.getConnection();
        if (transactionConnection == null) {
            throw new IllegalStateException("The worker transaction has no JDBC connection");
        }
        try (Statement statement = transactionConnection.createStatement();
             ResultSet resultSet = statement.executeQuery("select pg_backend_pid()")) {
            if (!resultSet.next()) {
                throw new IllegalStateException("PostgreSQL did not return a backend PID");
            }
            return resultSet.getInt(1);
        } catch (SQLException exception) {
            throw new DataAccessResourceFailureException(
                    "Could not read the PostgreSQL backend PID from the transaction connection",
                    exception
            );
        }
    }

    /**
     * Polls PostgreSQL's lock tables until the waiter is demonstrably blocked by the holder
     * on the same advisory-lock tuple, or fails within the supplied bound. The database state,
     * not a timing delay or pre-call signal, is the synchronization condition.
     */
    public static void awaitSameAdvisoryLockWait(
            JdbcTemplate jdbcTemplate,
            int holderPid,
            int waiterPid,
            Duration timeout
    ) throws InterruptedException {
        Objects.requireNonNull(jdbcTemplate, "JdbcTemplate must not be null");
        Objects.requireNonNull(timeout, "Timeout must not be null");
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Advisory-lock observation must use a separate observer connection");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        do {
            Boolean waiting = jdbcTemplate.queryForObject(
                    SAME_ADVISORY_LOCK_WAIT_SQL,
                    Boolean.class,
                    waiterPid,
                    holderPid
            );
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Interrupted while observing PostgreSQL advisory lock");
            }
            // Briefly yield between database observations; this is not the test's synchronization.
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);

        String diagnostics;
        try {
            diagnostics = collectDiagnostics(jdbcTemplate, holderPid, waiterPid);
        } catch (RuntimeException exception) {
            diagnostics = "PostgreSQL diagnostics unavailable: "
                    + exception.getClass().getSimpleName();
        }
        throw new AssertionError("PostgreSQL did not show the expected advisory-lock wait within "
                + timeout + ". Expected holder PID=" + holderPid + ", waiter PID=" + waiterPid
                + ". Diagnostics: " + diagnostics);
    }

    private static String collectDiagnostics(
            JdbcTemplate jdbcTemplate,
            int holderPid,
            int waiterPid
    ) {
        RowMapper<String> activityMapper = (resultSet, rowNumber) -> "pid="
                + resultSet.getInt("pid")
                + ", state=" + resultSet.getString("state")
                + ", wait_event_type=" + resultSet.getString("wait_event_type")
                + ", wait_event=" + resultSet.getString("wait_event")
                + ", query=" + resultSet.getString("query");
        List<String> activities = jdbcTemplate.query(
                BACKEND_ACTIVITY_SQL,
                activityMapper,
                holderPid,
                waiterPid
        );

        RowMapper<String> lockMapper = (resultSet, rowNumber) -> "pid="
                + resultSet.getInt("pid")
                + ", locktype=" + resultSet.getString("locktype")
                + ", database=" + resultSet.getString("database")
                + ", relation=" + resultSet.getString("relation")
                + ", page=" + resultSet.getString("page")
                + ", tuple=" + resultSet.getString("tuple")
                + ", virtualxid=" + resultSet.getString("virtualxid")
                + ", transactionid=" + resultSet.getString("transactionid")
                + ", classid=" + resultSet.getString("classid")
                + ", objid=" + resultSet.getString("objid")
                + ", objsubid=" + resultSet.getString("objsubid")
                + ", mode=" + resultSet.getString("mode")
                + ", granted=" + resultSet.getBoolean("granted");
        List<String> locks = jdbcTemplate.query(
                BACKEND_LOCKS_SQL,
                lockMapper,
                holderPid,
                waiterPid
        );
        return "pg_stat_activity=" + activities + "; pg_locks=" + locks;
    }
}
