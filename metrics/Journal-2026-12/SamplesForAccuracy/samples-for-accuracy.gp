# E6b: median p99 relative error over 50 seeds against the reservoir size k, for the eight k-tunable reservoirs, with
# the error that theory predicts for a uniform reservoir (dashed), the 5% target, and Dropwizard's default k = 1028.
# Input:  median-lognormal.csv, median-pareto.csv, median-bimodal.csv (aggregate.py; s66 accuracy of 17 Nov 2026)
# Output: samples-for-accuracy.svg / .pdf (three panels, IEEE double-column width)

set datafile separator ","
set logscale xy
set xrange [50:80000]
set xtics ("64" 64, "256" 256, "1028" 1028, "4096" 4096, "16k" 16384, "65k" 65536)
set mxtics 1
set format y "%g"
set grid xtics ytics lt 0 lw 0.5 lc rgb "#cccccc"
set xlabel "Reservoir size k"
set style line 1 lw 1.2 lc rgb "#1565C0" pt 7 ps 0.4
set style line 2 lw 1.2 lc rgb "#64B5F6" pt 7 ps 0.4
set style line 3 lw 1.2 lc rgb "#2E7D32" pt 7 ps 0.4
set style line 4 lw 1.2 lc rgb "#81C784" pt 7 ps 0.4
set style line 5 lw 1.2 lc rgb "#6A1B9A" pt 7 ps 0.4
set style line 6 lw 1.2 lc rgb "#00838F" pt 7 ps 0.4
set style line 7 lw 1.2 lc rgb "#C62828" pt 7 ps 0.4
set style line 8 lw 1.2 lc rgb "#F9A825" pt 7 ps 0.4
set style line 9 lw 2.2 lc rgb "#000000" dt 2
set arrow 1 from 1028, graph 0 to 1028, graph 1 nohead lw 1 lc rgb "#888888" dt 3
target = 0.05

do for [t in "svg pdf"] {
    if (t eq "svg") {
        set terminal svg enhanced font "Arial,10" size 1400,420
        set output 'samples-for-accuracy.svg'
    } else {
        set terminal pdfcairo enhanced font "Arial,7" size 7.16in,2.35in
        set output 'samples-for-accuracy.pdf'
    }
    set multiplot layout 1,3
    set ylabel "Median p99 relative error"
    set key at graph 0.02, graph 0.02 left bottom vertical font ",5.5" samplen 1.5 spacing 0.85 box opaque width -2
    set yrange [0.005:1]
    set title "Lognormal"
    plot for [i=2:9] 'median-lognormal.csv' using 1:i with linespoints ls (i-1) title columnheader, \
         'median-lognormal.csv' using 1:10 with lines ls 9 title "Theory (uniform)", \
         target with lines lw 1 lc rgb "#888888" title "5% target"
    unset ylabel
    set key off
    set title "Pareto"
    plot for [i=2:9] 'median-pareto.csv' using 1:i with linespoints ls (i-1) title columnheader, \
         'median-pareto.csv' using 1:10 with lines ls 9 title "Theory (uniform)", \
         target with lines lw 1 lc rgb "#888888" title "5% target"
    set title "Bimodal"
    set yrange [0.0005:0.1]
    plot for [i=2:9] 'median-bimodal.csv' using 1:i with linespoints ls (i-1) title columnheader, \
         'median-bimodal.csv' using 1:10 with lines ls 9 title "Theory (uniform)", \
         target with lines lw 1 lc rgb "#888888" title "5% target"
    unset multiplot
    set output
}
