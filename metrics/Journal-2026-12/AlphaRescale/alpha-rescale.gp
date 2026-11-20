# E10 part D: the p99 that Dropwizard's ExponentiallyDecayingReservoir reports over three hours at 100 requests per
# second, with a 10x latency step at minute 50, for alpha = 0.015 (the default), 0.2, and 0.3. The reservoir rescales
# its weights exp(alpha t) once an hour; above alpha = ln(Double.MAX_VALUE) / 3600 = 0.197 they overflow before the
# rescale, and the reported p99 freezes until it.
# Input:  rescale-Dropwizard-ExpDecay.csv (aggregate.py; s66 accuracy of 17 Nov 2026, mean of the 5 runs, ms)
# Output: alpha-rescale.svg / .pdf (IEEE single-column width)

set encoding utf8
set datafile separator ","
set grid xtics ytics lt 0 lw 0.5 lc rgb "#cccccc"
set logscale y
set yrange [8:300]
set ytics ("10" 10, "20" 20, "50" 50, "100" 100, "200" 200)
set xrange [0:180]
set xtics 30
set xlabel "Minutes"
set ylabel "Reported p99 (ms)"
truth(x) = (x < 50 ? 12.1147 : 121.147)
set samples 1000
set style line 1 lw 2.5 lc rgb "#000000"
set style line 2 lw 1.2 lc rgb "#1565C0"
set style line 3 lw 1.2 lc rgb "#F9A825"
set style line 4 lw 1.6 lc rgb "#C62828"
set arrow 1 from 60, graph 0 to 60, graph 1 nohead lw 1 lc rgb "#888888" dt 3
set arrow 2 from 120, graph 0 to 120, graph 1 nohead lw 1 lc rgb "#888888" dt 3
set label 1 "rescale" at 61, 9.5 font ",6" tc rgb "#666666"
set label 2 "rescale" at 121, 9.5 font ",6" tc rgb "#666666"
set key at graph 0.98, graph 0.42 right top vertical font ",6" samplen 1.5 spacing 0.9 box opaque

do for [t in "svg pdf"] {
    if (t eq "svg") {
        set terminal svg enhanced font "Arial,10" size 700,400
        set output 'alpha-rescale.svg'
    } else {
        set terminal pdfcairo enhanced font "Arial,7" size 3.45in,2.1in
        set output 'alpha-rescale.pdf'
    }
    plot truth(x) with lines ls 1 title "Truth", \
         'rescale-Dropwizard-ExpDecay.csv' using 1:2 with lines ls 2 title "α = 0.015", \
         '' using 1:5 with lines ls 3 title "α = 0.2", \
         '' using 1:6 with lines ls 4 title "α = 0.3"
    set output
}
