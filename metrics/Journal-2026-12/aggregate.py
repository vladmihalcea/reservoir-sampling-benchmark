"""Aggregates the final Hostner results of the journal extension (Part II) into chart-ready CSVs.

Usage (from the repository root):  python metrics/Journal-2026-12/aggregate.py

Every figure folder under metrics/Journal-2026-12/ gets its data from one result block of
metrics/Hostner-2026-11/, named below. Superseded blocks are not read:
  - E6 (QuantileAccuracy): s68 accuracy-e6 of 20 Nov, the only run with the captured HikariCP trace
    (1,397,392 acquisitions, of which the longest stream uses 1,000,000). The s66 run of the same morning used the
    50,000-value model stand-in for that trace; its synthetic workloads replicate s68's (bit-identical for the seeded
    strategies), so it is the replication, not the source.
  - E7 (AlphaSensitivity): s68 accuracy-e7 of 20 Nov, 300 repetitions (the 17 Nov run had 30).
  - E6b, E7b, E8, E9, E10: s66 accuracy of 17 Nov 22:26 UTC, the bundle of the second review (its E6 failed and was
    rerun on 20 Nov).
  - OpenTelemetry cost (E1, E2, E5 with OpenTelemetry and same-run references): otel-jmh of 14 Nov, s68, with s66 as
    the replication.
"""
import csv
import os
from collections import defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
H = os.path.join(ROOT, 'metrics', 'Hostner-2026-11')
OUT = os.path.join(ROOT, 'metrics', 'Journal-2026-12')

E6 = os.path.join(H, 's68', 'results', 'accuracy-e6-s68-20261120T153205Z', 'metrics', 'QuantileAccuracy')
E6_REPLICA = os.path.join(H, 's66', 'results', 'accuracy-e6-s66-20261120T055955Z', 'metrics', 'QuantileAccuracy')
E7 = os.path.join(H, 's68', 'results', 'accuracy-e7-s68-20261120T153820Z', 'metrics', 'AlphaSensitivity')
ACC = os.path.join(H, 's66', 'results', 'accuracy-s66-20261117T222631Z', 'metrics')
OTEL = os.path.join(H, 's68', 'results', 'otel-jmh-s68-20261114T083954Z', 'metrics', 'jmh-results')
OTEL_REPLICA = os.path.join(H, 's66', 'results', 'otel-jmh-s66-20261114T083952Z', 'metrics', 'jmh-results')

WORKLOADS = ['uniform', 'exponential', 'lognormal', 'pareto', 'bimodal', 'regime-shift', 'conn-pool',
             'http-latency', 'conn-pool-trace', 'http-latency-trace']
WORKLOAD_LABELS = {'uniform': 'Uniform', 'exponential': 'Exponential', 'lognormal': 'Lognormal', 'pareto': 'Pareto',
                   'bimodal': 'Bimodal', 'regime-shift': 'Regime shift', 'conn-pool': 'Pool (model)',
                   'http-latency': 'HTTP (model)', 'conn-pool-trace': 'Pool (captured)',
                   'http-latency-trace': 'HTTP (stand-in)'}


def read(path):
    with open(path, newline='') as f:
        return list(csv.DictReader(f))


def write(folder, name, header, rows):
    os.makedirs(os.path.join(OUT, folder), exist_ok=True)
    with open(os.path.join(OUT, folder, name), 'w', newline='') as f:
        w = csv.writer(f)
        w.writerow(header)
        w.writerows(rows)


def accuracy():
    """E6: the tail errors per strategy and workload at the longest stream, and the heatmap matrices."""
    cells = {}
    for w in WORKLOADS:
        rows = read(os.path.join(E6, 'accuracy-%s.csv' % w))
        longest = max(int(r['stream_length']) for r in rows)
        for r in rows:
            if int(r['stream_length']) == longest:
                cells[(r['strategy'], w, round(float(r['quantile']), 4))] = (r, longest)
    strategies = list(dict.fromkeys(k[0] for k in cells))
    long_rows = []
    for s in strategies:
        for w in WORKLOADS:
            r99, n = cells[(s, w, 0.99)]
            r999, _ = cells[(s, w, 0.999)]
            r50, _ = cells[(s, w, 0.5)]
            long_rows.append([s, w, n, r99['target'], r50['own_rel_error'], r99['own_rel_error'], r99['own_ci95'],
                              r999['own_rel_error'], r999['own_ci95'], r99['own_rank_error'],
                              r99['mean_rel_error'], r999['mean_rel_error']])
    write('Accuracy', 'accuracy-tail.csv',
          ['strategy', 'workload', 'stream_length', 'target', 'p50_own_error', 'p99_own_error', 'p99_own_ci95',
           'p999_own_error', 'p999_own_ci95', 'p99_own_rank_error', 'p99_alltime_error', 'p999_alltime_error'],
          long_rows)
    # Heatmap matrices: one row per strategy (top to bottom), one column per workload, value in percent.
    for q, name in ((0.99, 'heatmap-p99.csv'), (0.999, 'heatmap-p999.csv')):
        write('Accuracy', name, ['strategy'] + [WORKLOAD_LABELS[w] for w in WORKLOADS],
              [[s] + ['%.2f' % (100 * float(cells[(s, w, q)][0]['own_rel_error'])) for w in WORKLOADS]
               for s in strategies])
    # Replication: largest difference between the servers per strategy (synthetic workloads and the model trace).
    rep_rows = []
    for s in strategies:
        worst, beyond, total = 0.0, 0, 0
        for w in WORKLOADS:
            if w == 'conn-pool-trace':
                continue
            a = {(r['strategy'], r['quantile'], r['stream_length']): r for r in read(os.path.join(E6, 'accuracy-%s.csv' % w))}
            b = {(r['strategy'], r['quantile'], r['stream_length']): r
                 for r in read(os.path.join(E6_REPLICA, 'accuracy-%s.csv' % w))}
            for k in a:
                if k[0] != s or k not in b:
                    continue
                x, y = float(a[k]['own_rel_error']), float(b[k]['own_rel_error'])
                worst = max(worst, abs(x - y))
                total += 1
                if abs(x - y) > float(a[k]['own_ci95']) + float(b[k]['own_ci95']):
                    beyond += 1
        rep_rows.append([s, total, '%.6f' % worst, beyond])
    write('Accuracy', 'replication-s66-s68.csv', ['strategy', 'cells', 'max_abs_difference', 'cells_beyond_both_ci'],
          rep_rows)


def samples():
    """E6b: median p99 error against k with the uniform-reservoir theory, and the k each strategy needs."""
    src = os.path.join(ACC, 'SamplesForAccuracy')
    for w in ('lognormal', 'pareto', 'bimodal'):
        rows = read(os.path.join(src, 'error-median-wide-%s.csv' % w))
        header = list(rows[0].keys())
        write('SamplesForAccuracy', 'median-%s.csv' % w, header, [[r[h] for h in header] for r in rows])
    needed = []
    for w in ('lognormal', 'pareto', 'bimodal'):
        for r in read(os.path.join(src, 'kneeded-%s.csv' % w)):
            needed.append([w, r['strategy'], r['k_needed'], r['k_needed_median'], r['k_needed_p90']])
    write('SamplesForAccuracy', 'k-needed.csv', ['workload', 'strategy', 'k_needed_mean_upper', 'k_needed_median',
                                                 'k_needed_p90'], needed)
    at1028 = []
    for w in ('lognormal', 'pareto', 'bimodal'):
        for r in read(os.path.join(src, 'error-%s.csv' % w)):
            if r['k'] == '1028':
                at1028.append([w, r['strategy'], r['median_p99_error'], r['mean_p99_error'], r['p90_p99_error'],
                               r['theory_uniform']])
    write('SamplesForAccuracy', 'at-k1028.csv', ['workload', 'strategy', 'median', 'mean', 'p90', 'theory'], at1028)


def alpha():
    """E7 (rate grid, own-target p99 error against m), E7b (convergence), E10 (trade-off, window, claim, rescale)."""
    for w in ('steady', 'bimodal', 'regime-shift', 'conn-pool'):
        rows = [r for r in read(os.path.join(E7, 'alpha-rate-%s.csv' % w)) if r['quantile'].startswith('0.99000')]
        for rate in ('100', '1000', '10000'):
            rr = sorted([r for r in rows if r['rate'] == rate], key=lambda r: float(r['m']))
            write('AlphaRate', 'rate-%s-r%s.csv' % (w, rate),
                  ['m', 'alpha', 'own_error', 'own_ci95', 'rank_error', 'recent_error', 'recent_ci95'],
                  [[r['m'], r['alpha'], r['decayed_rel_error'], r['decayed_ci95'], r['decayed_rank_error'],
                    r['recent_rel_error'], r['recent_ci95']] for r in rr])
        sweep = read(os.path.join(E7, 'alpha-%s.csv' % w))
        write('AlphaRate', 'sweep-%s.csv' % w, ['alpha', 'quantile', 'recent_error', 'ci95'],
              [[r['alpha'], r['quantile'], r['mean_rel_error'], r['ci95']] for r in sweep])
    conv = read(os.path.join(ACC, 'AlphaConvergence', 'alpha-convergence-wide.csv'))
    header = list(conv[0].keys())
    write('AlphaTradeoff', 'e7b-convergence.csv', header, [[r[h] for h in header] for r in conv])
    write('AlphaTradeoff', 'e7b-converge-updates.csv', ['alpha', 'updates_to_converge'],
          [[r['alpha'], r['updates_to_converge']]
           for r in read(os.path.join(ACC, 'AlphaConvergence', 'alpha-converge-time.csv'))])
    trade = read(os.path.join(ACC, 'DropwizardAlpha', 'alpha-tradeoff.csv'))
    for impl in ('Dropwizard-ExpDecay', 'Dropwizard-LockFreeExpDecay'):
        write('AlphaTradeoff', 'e10-%s.csv' % impl,
              ['alpha', 'converge_s', 'converge_ci95', 'settle_s', 'steady_p99', 'steady_p99_ci95', 'steady_p999',
               'steady_p999_ci95', 'm', 'converged_reps', 'reps'],
              [[r['alpha'], r['converge_s'], r['converge_ci95'], r['settle_s'], r['steady_p99_error'],
                r['steady_p99_ci95'], r['steady_p999_error'], r['steady_p999_ci95'], r['m'], r['converged_reps'],
                r['reps']] for r in trade if r['impl'] == impl])
    window = read(os.path.join(ACC, 'DropwizardAlpha', 'alpha-window.csv'))
    g = defaultdict(list)
    for r in window:
        g[(r['impl'], r['alpha'], r['rate'])].append(r)
    rows = []
    for (impl, a, rate), rr in g.items():
        def mean(c):
            return sum(float(r[c]) for r in rr) / len(rr)
        rows.append([impl, a, rate, len(rr), '%.1f' % mean('weighted_median_age_s'),
                     '%.1f' % mean('weighted_p90_age_s'), '%.3f' % mean('weighted_share_5min'),
                     '%.1f' % mean('retained_median_age_s'), '%.3f' % mean('retained_share_5min'),
                     '%.1f' % mean('theory_median_age_s'), '%.3f' % mean('theory_share_5min')])
    write('AlphaWindow', 'window.csv', ['impl', 'alpha', 'rate', 'reps', 'weighted_median_age_s', 'weighted_p90_age_s',
                                        'weighted_share_5min', 'retained_median_age_s', 'retained_share_5min',
                                        'theory_median_age_s', 'theory_share_5min'], rows)
    claim = read(os.path.join(ACC, 'DropwizardAlpha', 'alpha-claim.csv'))
    header = list(claim[0].keys())
    write('AlphaWindow', 'claim.csv', header, [[r[h] for h in header] for r in claim])
    for impl in ('Dropwizard-ExpDecay', 'Dropwizard-LockFreeExpDecay'):
        series = read(os.path.join(ACC, 'DropwizardAlpha', 'alpha-rescale-series-%s.csv' % impl))
        header = list(series[0].keys())
        write('AlphaRescale', 'rescale-%s.csv' % impl, ['t_min'] + [h for h in header[1:]],
              [['%.3f' % (float(r['t_s']) / 60)] + [('%.4f' % (float(r[h]) / 1e6)) if r[h] not in ('', 'NaN') else 'NaN'
                                                     for h in header[1:]] for r in series])
    resc = read(os.path.join(ACC, 'DropwizardAlpha', 'alpha-rescale.csv'))
    header = list(resc[0].keys())
    write('AlphaRescale', 'rescale-summary.csv', header, [[r[h] for h in header] for r in resc])


RECENCY_SHOWN = ['Dropwizard-ExpDecay', 'Dropwizard-Uniform', 'Dropwizard-SlidingWindow', 'Micrometer-Summary',
                 'VictoriaMetrics', 'HdrHistogram', 'OpenTelemetry-Exponential']


def recency():
    """E9: p99 series at 1,000 per second (ms), and the event summary; E8 is copied as is."""
    src = os.path.join(ACC, 'TimeRecency')
    for scenario in ('step-up', 'step-down', 'spike', 'spike-then-quiet'):
        for rate in ('100', '1000', '10000'):
            rows = read(os.path.join(src, 'recency-series-%s-r%s.csv' % (scenario, rate)))
            write('TimeRecency', 'series-%s-r%s.csv' % (scenario, rate), ['t_min', 'truth'] + RECENCY_SHOWN,
                  [['%.4f' % (float(r['t_s']) / 60), '%.4f' % (float(r['truth_p99_ns']) / 1e6)] +
                   ['%.4f' % (float(r[c]) / 1e6) for c in RECENCY_SHOWN] for r in rows])
    summary = read(os.path.join(src, 'recency-summary.csv'))
    header = list(summary[0].keys())
    write('TimeRecency', 'summary.csv', header, [[r[h] for h in header] for r in summary])
    e8 = read(os.path.join(ACC, 'Recency', 'recency-wide.csv'))
    header = list(e8[0].keys())
    write('TimeRecency', 'e8-recency-wide.csv', header, [[r[h] for h in header] for r in e8])


def otel():
    """OpenTelemetry against the same-run references: update ns/op, throughput at 1 and 16 threads, query ns/op."""
    def collect(folder):
        out = defaultdict(dict)
        for r in read(os.path.join(folder, 'UpdateThroughputBenchmark.csv')):
            if r['mode'] == 'thrpt':
                out[r['strategy']]['update_ns'] = 1 / float(r['score'])
                out[r['strategy']]['alloc_b'] = float(r['gc.alloc.rate.norm'] or 0)
        for t in ('1', '16'):
            for r in read(os.path.join(folder, 'ConcurrentUpdateBenchmark-t%s.csv' % t)):
                out[r['strategy']]['t%s' % t] = float(r['score'])
        for r in read(os.path.join(folder, 'QuantileQueryBenchmark.csv')):
            out[r['strategy']]['query_ns'] = float(r['score'])
        for r in read(os.path.join(folder, 'ConcurrentQueryBenchmark.csv')):
            out[r['strategy']]['query_rw_reader_ns'] = float(r['reader'])
        return out
    a, b = collect(OTEL), collect(OTEL_REPLICA)
    cols = ['update_ns', 'alloc_b', 't1', 't16', 'query_ns', 'query_rw_reader_ns']
    rows = []
    for s in a:
        rows.append([s] + [('%.3f' % a[s][c]) if c in a[s] else '' for c in cols]
                    + [('%.3f' % b[s][c]) if c in b.get(s, {}) else '' for c in cols])
    write('OtelCost', 'otel-cost.csv', ['strategy'] + ['s68_' + c for c in cols] + ['s66_' + c for c in cols], rows)


if __name__ == '__main__':
    accuracy()
    samples()
    alpha()
    recency()
    otel()
    print('Wrote the chart-ready CSVs under', OUT)
