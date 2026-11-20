# E9: the p99 that each production recorder reports, every 5 s of logical time, against the truth (black), at 1,000
# requests per second, mean of 10 repetitions: an incident that starts (step-up), one that ends (step-down), and a
# 30 s spike followed by 10 minutes of night traffic at 1 request per second (spike-then-quiet).
# Input:  series-<scenario>-r1000.csv (aggregate.py; s66 accuracy of 17 Nov 2026), columns in ms
# Output: time-recency.svg / .pdf (three panels, IEEE double-column width)

set encoding utf8
set datafile separator ","
set grid xtics ytics lt 0 lw 0.5 lc rgb "#cccccc"
set logscale y
set yrange [5:250]
set ytics ("5" 5, "10" 10, "20" 20, "50" 50, "100" 100, "200" 200)
set xlabel "Minutes"
set style line 1 lw 3.0 lc rgb "#000000"
set style line 2 lw 1.3 lc rgb "#1565C0"
set style line 3 lw 1.3 lc rgb "#64B5F6" dt 2
set style line 4 lw 1.3 lc rgb "#2E7D32"
set style line 5 lw 1.3 lc rgb "#F9A825"
set style line 6 lw 1.3 lc rgb "#C62828"
set style line 7 lw 1.3 lc rgb "#6A1B9A" dt 3
set style line 8 lw 1.3 lc rgb "#00838F" dt 4
names = "Truth Dropwizard-ExpDecay Dropwizard-Uniform Dropwizard-SlidingWindow Micrometer VictoriaMetrics HdrHistogram OpenTelemetry-Exponential"

do for [t in "svg pdf"] {
    if (t eq "svg") {
        set terminal svg enhanced font "Arial,10" size 1400,440
        set output 'time-recency.svg'
    } else {
        set terminal pdfcairo enhanced font "Arial,7" size 7.16in,2.45in
        set output 'time-recency.pdf'
    }
    set multiplot layout 1,3
    set ylabel "Reported p99 (ms)"
    set title "(a) Incident starts at minute 10 (step-up)"
    set xrange [0:20]
    set xtics 5
    set key at graph 0.02, graph 0.98 left top vertical font ",5.5" samplen 1.5 spacing 0.85 box opaque
    plot for [i=2:9] 'series-step-up-r1000.csv' using 1:i with lines ls (i-1) title word(names, i-1)
    unset ylabel
    set key off
    set title "(b) Incident ends at minute 10 (step-down)"
    plot for [i=2:9] 'series-step-down-r1000.csv' using 1:i with lines ls (i-1) title word(names, i-1)
    set title "(c) 30 s spike, then 1 request/s (spike-then-quiet)"
    set xrange [8:21]
    set xtics 2
    plot for [i=2:9] 'series-spike-then-quiet-r1000.csv' using 1:i with lines ls (i-1) title word(names, i-1)
    unset multiplot
    set output
}
