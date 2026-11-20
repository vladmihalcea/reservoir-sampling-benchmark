package com.vladmihalcea.phd.reservoir.accuracy;

import com.vladmihalcea.phd.reservoir.api.Clock;
import com.vladmihalcea.phd.reservoir.api.SamplingStrategy;
import com.vladmihalcea.phd.reservoir.api.Taxonomy;
import com.vladmihalcea.phd.reservoir.baseline.ExactQuantileBaseline;
import com.vladmihalcea.phd.reservoir.catalog.StrategyCatalog;
import com.vladmihalcea.phd.reservoir.util.CsvWriter;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.BASELINE;
import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.DEGRADED;
import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.Regime;
import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.STEP_SECONDS;
import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.Scenario;
import static com.vladmihalcea.phd.reservoir.accuracy.TimeRecencyExperimentTest.Segment;

/**
 * Experiment E11 of the journal extension (RQ6, recency on a live server): the scenarios of E9
 * ({@link TimeRecencyExperimentTest}) with real request threads, the wall clock, and a scraper, instead of a replay on a
 * logical clock. E9 measures the recorders' algorithms exactly; this experiment checks that its times hold when the
 * recorders read their own clocks (Dropwizard's tick, Micrometer's rotation, the sliding window, the VictoriaMetrics
 * swap, and the Prometheus summary's age buckets, which only the wall clock can drive), when many threads record
 * concurrently, and when a reader takes its snapshot while they do.
 * <p>
 * A pacer thread issues requests at a fixed rate (open arrivals, as in E9: the rate does not drop when the latency
 * rises), each drawing its latency from the regime in force (lognormal, median 3 ms or 30 ms, &sigma; = 0.6). A request
 * runs on a platform thread of a pool of {@code rs.live.platformThreads} (1,000) or on its own virtual thread, sleeps
 * for its latency (a database or HTTP call; a virtual thread unmounts), measures how long it slept, and records that
 * measured time into every recorder of {@link StrategyCatalog#LIVE_RECORDERS}, all shared by every request thread.
 * The VictoriaMetrics port is single-writer, so it sits behind one lock. A platform scraper thread reads p99 and p99.9
 * from every recorder every {@code STEP_SECONDS} (5 s) of wall time, as a Prometheus scrape would, and times each read.
 * Every request is also logged losslessly (start, requested, and measured time), so the truth is measured, not
 * assumed: the exact p99 of each regime over the requests that ran in it, and of each 5 s window.
 * <p>
 * The regime changes are scored with E9's own rules ({@link TimeRecencyExperimentTest#events}): converge (first within
 * 10%), settle (within 20% from then on), alarm (twice the baseline p99), and the peak of a spike, against the measured
 * p99 of the new regime. Before every scenario, {@code rs.live.warmupSeconds} (30) of baseline load run into a
 * throwaway set of recorders, so the scenario's recorders start empty, as in E9, on a warm JIT.
 * <p>
 * Factors: {@code rs.live.kinds} (platform,virtual), {@code rs.live.rates} (1000,10000), {@code rs.live.scenarios}
 * (step-up,step-down,spike,spike-then-quiet), {@code rs.reps} (1). Scenario lengths: {@code rs.live.phaseSeconds} (600),
 * {@code rs.live.spikeSeconds} (30), and {@code rs.live.quietRate} (1 request per second after the spike). At the
 * defaults one kind and rate take about 83 minutes, the whole grid about 5.5 hours.
 * <p>
 * Outputs under {@code metrics/LiveRecency/}: {@code live-events.csv} (one row per recorder and regime change, E9's
 * columns plus the thread kind), {@code live-series-<scenario>-<kind>-r<rate>-rep<n>.csv} (p99 per scrape, with the
 * measured regime p99, the exact p99 of the last 5 s window, and the analytic p99) and its {@code -p999} twin,
 * {@code live-truth.csv} (per segment: requests, analytic and measured p99 and p99.9, and how much longer the requests
 * slept than they asked), {@code live-load.csv} (per 5 s window: requests issued and started, the pacer's lateness,
 * and the requests in flight at the scrape), and {@code live-scrapes.csv} (per recorder: the time a read took).
 *
 * @author Vlad Mihalcea
 */
public class LiveRecencyExperimentTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(LiveRecencyExperimentTest.class);

    static final int[] RATES = Arrays.stream(System.getProperty("rs.live.rates", "1000,10000").split(","))
            .map(String::trim).mapToInt(Integer::parseInt).toArray();
    static final List<String> KINDS = List.of(System.getProperty("rs.live.kinds", "platform,virtual").split(","));
    static final List<String> SCENARIOS = List.of(
            System.getProperty("rs.live.scenarios", "step-up,step-down,spike,spike-then-quiet").split(","));
    static final long PHASE_SECONDS = Long.getLong("rs.live.phaseSeconds", 600);
    static final long SPIKE_SECONDS = Long.getLong("rs.live.spikeSeconds", 30);
    static final int QUIET_RATE = Integer.getInteger("rs.live.quietRate", 1);
    static final long WARMUP_SECONDS = Long.getLong("rs.live.warmupSeconds", 30);
    static final int PLATFORM_THREADS = Integer.getInteger("rs.live.platformThreads", 1_000);
    static final int REPS = Integer.getInteger("rs.reps", 1);
    static final long BASE_SEED = 21_000L;
    static final double[] QUANTILES = {0.99, 0.999};
    private static final long STEP_NANOS = TimeUnit.SECONDS.toNanos(STEP_SECONDS);

    static Scenario scenario(String name, int rate) {
        return switch (name.trim()) {
            case "step-up" -> new Scenario("step-up", List.of(new Segment(BASELINE, PHASE_SECONDS, rate),
                    new Segment(DEGRADED, PHASE_SECONDS, rate)));
            case "step-down" -> new Scenario("step-down", List.of(new Segment(DEGRADED, PHASE_SECONDS, rate),
                    new Segment(BASELINE, PHASE_SECONDS, rate)));
            case "spike" -> new Scenario("spike", List.of(new Segment(BASELINE, PHASE_SECONDS, rate),
                    new Segment(DEGRADED, SPIKE_SECONDS, rate), new Segment(BASELINE, PHASE_SECONDS, rate)));
            case "spike-then-quiet" -> new Scenario("spike-then-quiet", List.of(
                    new Segment(BASELINE, PHASE_SECONDS, rate), new Segment(DEGRADED, SPIKE_SECONDS, rate),
                    new Segment(BASELINE, PHASE_SECONDS, QUIET_RATE)));
            default -> throw new IllegalArgumentException("Unknown scenario: " + name);
        };
    }

    @Test
    public void measureLiveRecency() throws Exception {
        try (CsvWriter events = new CsvWriter(CsvWriter.metricsPath("LiveRecency", "live-events.csv"),
                "kind", "rate", "scenario", "rep", "recorder", "event", "event_s", "to_regime", "converge_s",
                "settle_s", "alarm_s", "peak_ratio");
             CsvWriter truth = new CsvWriter(CsvWriter.metricsPath("LiveRecency", "live-truth.csv"),
                     "kind", "rate", "scenario", "rep", "segment", "regime", "segment_rate", "requests",
                     "analytic_p99_ns", "measured_p99_ns", "analytic_p999_ns", "measured_p999_ns",
                     "mean_oversleep_us", "p99_oversleep_us");
             CsvWriter load = new CsvWriter(CsvWriter.metricsPath("LiveRecency", "live-load.csv"),
                     "kind", "rate", "scenario", "rep", "window_end_s", "issued", "started", "mean_lateness_us",
                     "max_lateness_us", "in_flight_at_scrape");
             CsvWriter scrapes = new CsvWriter(CsvWriter.metricsPath("LiveRecency", "live-scrapes.csv"),
                     "kind", "rate", "scenario", "rep", "recorder", "reads", "mean_read_us", "max_read_us")) {
            for (String kind : KINDS) {
                for (int rate : RATES) {
                    for (String name : SCENARIOS) {
                        Scenario scenario = scenario(name, rate);
                        for (int rep = 0; rep < REPS; rep++) {
                            runScenario(kind.trim(), rate, scenario, rep, events, truth, load, scrapes);
                        }
                    }
                }
            }
        }
    }

    private void runScenario(String kind, int rate, Scenario scenario, int rep, CsvWriter events, CsvWriter truthCsv,
                             CsvWriter loadCsv, CsvWriter scrapesCsv) throws Exception {
        long seed = BASE_SEED + 7_919L * rep + 31L * rate + scenario.name().hashCode();
        List<String> names = StrategyCatalog.LIVE_RECORDERS;
        Run run;
        try (ExecutorService executor = executor(kind)) {
            Scenario warmUp = new Scenario("warm-up", List.of(new Segment(BASELINE, WARMUP_SECONDS, rate)));
            drive(warmUp, recorders(names, seed ^ 0x5DEECE66DL), executor, seed ^ 0xA5A5A5A5L);
            LOGGER.info("Live recency {} at {}/s on {} threads, repetition {}: warm-up done, starting", scenario.name(),
                    rate, kind, rep);
            run = drive(scenario, recorders(names, seed), executor, seed);
        }

        // The truth: the exact quantiles of each regime over the requests that ran in it, and of each 5 s window.
        Map<Regime, long[]> byRegime = new IdentityHashMap<>();
        List<Segment> segments = scenario.segments();
        long segmentStart = 0;
        for (int s = 0; s < segments.size(); s++) {
            Segment segment = segments.get(s);
            long segmentEnd = segmentStart + TimeUnit.SECONDS.toNanos(segment.seconds());
            long[] measured = run.measuredBetween(segmentStart, segmentEnd);
            long[] oversleep = run.oversleepBetween(segmentStart, segmentEnd);
            Arrays.sort(measured);
            Arrays.sort(oversleep);
            byRegime.merge(segment.regime(), measured, LiveRecencyExperimentTest::concat);
            truthCsv.writeRow(kind, rate, scenario.name(), rep, s, segment.regime().name(), segment.rate(),
                    measured.length, segment.regime().quantile(0.99), quantile(measured, 0.99),
                    segment.regime().quantile(0.999), quantile(measured, 0.999),
                    oversleep.length == 0 ? "" : Arrays.stream(oversleep).average().orElse(0) / 1e3,
                    quantile(oversleep, 0.99) / 1e3);
            segmentStart = segmentEnd;
        }
        Map<Regime, double[]> regimeTruth = new IdentityHashMap<>();
        for (Map.Entry<Regime, long[]> entry : byRegime.entrySet()) {
            long[] sorted = entry.getValue();
            Arrays.sort(sorted);
            regimeTruth.put(entry.getKey(), new double[]{quantile(sorted, 0.99), quantile(sorted, 0.999)});
        }

        // E9's events against the measured p99 of each regime.
        for (int r = 0; r < names.size(); r++) {
            List<double[]> recorderEvents = TimeRecencyExperimentTest.events(scenario, run.series[0][r],
                    regime -> regimeTruth.get(regime)[0]);
            for (int e = 0; e < recorderEvents.size(); e++) {
                double[] event = recorderEvents.get(e);
                events.writeRow(kind, rate, scenario.name(), rep, names.get(r), e, event[0],
                        TimeRecencyExperimentTest.regimeAfter(scenario, e).name(), blankIfNaN(event[1]),
                        blankIfNaN(event[4]), blankIfNaN(event[2]), blankIfNaN(event[3]));
            }
            scrapesCsv.writeRow(kind, rate, scenario.name(), rep, names.get(r), run.checkpoints,
                    Arrays.stream(run.readNanos[r]).average().orElse(0) / 1e3,
                    Arrays.stream(run.readNanos[r]).max().orElse(0) / 1e3);
        }

        // The series, one file per quantile.
        long[][] windows = run.byWindow();
        for (int q = 0; q < QUANTILES.length; q++) {
            String[] header = new String[names.size() + 4];
            header[0] = "t_s";
            header[1] = "truth_ns";
            header[2] = "window_ns";
            header[3] = "analytic_ns";
            for (int r = 0; r < names.size(); r++) {
                header[r + 4] = names.get(r);
            }
            String suffix = q == 0 ? "" : "-p999";
            try (CsvWriter series = new CsvWriter(CsvWriter.metricsPath("LiveRecency", "live-series" + suffix + "-"
                    + scenario.name() + "-" + kind + "-r" + rate + "-rep" + rep + ".csv"), header)) {
                for (int i = 0; i < run.checkpoints; i++) {
                    long t = (i + 1) * STEP_NANOS;
                    Segment segment = segmentAt(scenario, t);
                    long[] window = windows[i];
                    Object[] row = new Object[names.size() + 4];
                    row[0] = (i + 1) * STEP_SECONDS;
                    row[1] = regimeTruth.get(segment.regime())[q];
                    row[2] = window.length == 0 ? "" : quantile(window, QUANTILES[q]);
                    row[3] = segment.regime().quantile(QUANTILES[q]);
                    for (int r = 0; r < names.size(); r++) {
                        row[r + 4] = run.series[q][r][i];
                    }
                    series.writeRow(row);
                }
            }
        }

        // The load the pacer kept.
        for (int w = 0; w < run.checkpoints; w++) {
            long issued = run.issued[w];
            loadCsv.writeRow(kind, rate, scenario.name(), rep, (w + 1) * STEP_SECONDS, issued, windows[w].length,
                    issued == 0 ? "" : run.latenessSum[w] / (double) issued / 1e3, run.latenessMax[w] / 1e3,
                    run.inFlight[w]);
        }
        LOGGER.info("Live recency {} at {}/s on {} threads, repetition {}: {} requests, pacer max lateness {} us",
                scenario.name(), rate, kind, rep, run.count.get(),
                Arrays.stream(run.latenessMax).max().orElse(0) / 1_000);
    }

    /** One scenario run: the scraped series, the read times, the request log, and the pacer's bookkeeping. */
    private static final class Run {
        final int checkpoints;
        final double[][][] series;
        final long[][] readNanos;
        final long[] inFlight;
        final long[] issued;
        final long[] latenessSum;
        final long[] latenessMax;
        final long[] begin;
        final long[] measured;
        final long[] requested;
        final AtomicInteger count = new AtomicInteger();

        Run(int checkpoints, int recorders, int capacity) {
            this.checkpoints = checkpoints;
            series = new double[QUANTILES.length][recorders][checkpoints];
            readNanos = new long[recorders][checkpoints];
            inFlight = new long[checkpoints];
            issued = new long[checkpoints];
            latenessSum = new long[checkpoints];
            latenessMax = new long[checkpoints];
            begin = new long[capacity];
            measured = new long[capacity];
            requested = new long[capacity];
        }

        /** The measured latencies of the requests that began in [from, to), in nanoseconds since the start. */
        long[] measuredBetween(long from, long to) {
            int n = count.get();
            long[] out = new long[n];
            int k = 0;
            for (int i = 0; i < n; i++) {
                if (begin[i] >= from && begin[i] < to) {
                    out[k++] = measured[i];
                }
            }
            return Arrays.copyOf(out, k);
        }

        /** The measured latencies per 5 s window of start time (window i ends at the scrape i), each sorted. */
        long[][] byWindow() {
            int n = count.get();
            int[] sizes = new int[checkpoints];
            for (int i = 0; i < n; i++) {
                sizes[window(begin[i])]++;
            }
            long[][] out = new long[checkpoints][];
            for (int w = 0; w < checkpoints; w++) {
                out[w] = new long[sizes[w]];
            }
            int[] filled = new int[checkpoints];
            for (int i = 0; i < n; i++) {
                int w = window(begin[i]);
                out[w][filled[w]++] = measured[i];
            }
            for (long[] window : out) {
                Arrays.sort(window);
            }
            return out;
        }

        private int window(long nanosSinceStart) {
            return (int) Math.min(checkpoints - 1, Math.max(0, nanosSinceStart / STEP_NANOS));
        }

        /** How much longer than requested the requests that began in [from, to) slept, in nanoseconds. */
        long[] oversleepBetween(long from, long to) {
            int n = count.get();
            long[] out = new long[n];
            int k = 0;
            for (int i = 0; i < n; i++) {
                if (begin[i] >= from && begin[i] < to) {
                    out[k++] = measured[i] - requested[i];
                }
            }
            return Arrays.copyOf(out, k);
        }
    }

    /**
     * Runs the scenario: a scraper reads every recorder every 5 s, while this thread issues the requests at the rate
     * of each segment; returns once every request has completed and the last scrape is taken.
     */
    private static Run drive(Scenario scenario, List<SamplingStrategy> recorders, ExecutorService executor, long seed)
            throws InterruptedException {
        long totalSeconds = 0;
        long capacity = 0;
        for (Segment segment : scenario.segments()) {
            totalSeconds += segment.seconds();
            capacity += (long) Math.ceil(segment.rate() * segment.seconds()) + 1;
        }
        if (capacity > Integer.MAX_VALUE - 1_000) {
            throw new IllegalArgumentException("Too many requests for one run: " + capacity);
        }
        // At least one scrape, so a warm-up shorter than one scrape interval still reads its recorders once.
        int checkpoints = (int) Math.max(1, totalSeconds / STEP_SECONDS);
        Run run = new Run(checkpoints, recorders.size(), (int) capacity + 1_000);
        AtomicInteger inFlight = new AtomicInteger();
        long start = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);

        Thread scraper = Thread.ofPlatform().daemon(true).name("live-scraper").start(() -> {
            for (int i = 0; i < checkpoints; i++) {
                parkUntil(start + (i + 1) * STEP_NANOS);
                run.inFlight[i] = inFlight.get();
                for (int r = 0; r < recorders.size(); r++) {
                    long readStart = System.nanoTime();
                    for (int q = 0; q < QUANTILES.length; q++) {
                        run.series[q][r][i] = recorders.get(r).valueAtQuantile(QUANTILES[q]);
                    }
                    run.readNanos[r][i] = System.nanoTime() - readStart;
                }
            }
        });

        SplittableRandom random = new SplittableRandom(seed);
        long segmentStart = start;
        for (Segment segment : scenario.segments()) {
            long segmentEnd = segmentStart + TimeUnit.SECONDS.toNanos(segment.seconds());
            double interval = 1e9 / segment.rate();
            double t = segmentStart + interval;
            while ((long) t < segmentEnd) {
                long due = (long) t;
                parkUntil(due);
                long lateness = System.nanoTime() - due;
                int window = (int) Math.min(checkpoints - 1, (due - start) / STEP_NANOS);
                run.issued[window]++;
                run.latenessSum[window] += lateness;
                run.latenessMax[window] = Math.max(run.latenessMax[window], lateness);
                long latency = segment.regime().sample(random);
                inFlight.incrementAndGet();
                executor.execute(() -> {
                    long begin = System.nanoTime();
                    try {
                        Thread.sleep(Duration.ofNanos(latency));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    long measured = System.nanoTime() - begin;
                    for (SamplingStrategy recorder : recorders) {
                        recorder.update(measured);
                    }
                    int index = run.count.getAndIncrement();
                    run.begin[index] = begin - start;
                    run.measured[index] = measured;
                    run.requested[index] = latency;
                    inFlight.decrementAndGet();
                });
                t += interval;
            }
            segmentStart = segmentEnd;
        }
        while (inFlight.get() > 0) {
            parkUntil(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(10));
        }
        scraper.join();
        return run;
    }

    private static List<SamplingStrategy> recorders(List<String> names, long seed) {
        List<SamplingStrategy> out = new ArrayList<>();
        for (String name : names) {
            SamplingStrategy recorder = StrategyCatalog.create(name, StrategyCatalog.DEFAULT_K, Clock.SYSTEM,
                    StrategyCatalog.strategySeed(seed));
            out.add(StrategyCatalog.isThreadSafe(name) ? recorder : new Locked(recorder));
        }
        return out;
    }

    private static ExecutorService executor(String kind) {
        return switch (kind) {
            case "virtual" -> Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("live-vt-", 0).factory());
            case "platform" -> {
                ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(PLATFORM_THREADS,
                        Thread.ofPlatform().daemon(true).name("live-pt-", 0).factory());
                pool.prestartAllCoreThreads();
                yield pool;
            }
            default -> throw new IllegalArgumentException("Unknown thread kind: " + kind);
        };
    }

    /** A single-writer recorder behind one lock, the regime it needs when request threads share it. */
    private static final class Locked implements SamplingStrategy {
        private final SamplingStrategy delegate;

        Locked(SamplingStrategy delegate) {
            this.delegate = delegate;
        }

        @Override
        public synchronized void update(long value) {
            delegate.update(value);
        }

        @Override
        public synchronized double valueAtQuantile(double q) {
            return delegate.valueAtQuantile(q);
        }

        @Override
        public synchronized void reset() {
            delegate.reset();
        }

        @Override
        public String id() {
            return delegate.id();
        }

        @Override
        public Taxonomy taxonomy() {
            return delegate.taxonomy();
        }
    }

    private static Segment segmentAt(Scenario scenario, long nanosSinceStart) {
        long end = 0;
        for (Segment segment : scenario.segments()) {
            end += TimeUnit.SECONDS.toNanos(segment.seconds());
            if (nanosSinceStart <= end) {
                return segment;
            }
        }
        List<Segment> segments = scenario.segments();
        return segments.get(segments.size() - 1);
    }

    private static void parkUntil(long deadline) {
        long remaining;
        while ((remaining = deadline - System.nanoTime()) > 0) {
            LockSupport.parkNanos(remaining);
        }
    }

    private static double quantile(long[] sorted, double q) {
        return sorted.length == 0 ? Double.NaN : ExactQuantileBaseline.ofSorted(sorted, sorted.length, q);
    }

    private static long[] concat(long[] a, long[] b) {
        long[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static Object blankIfNaN(double value) {
        return Double.isNaN(value) ? "" : value;
    }
}
