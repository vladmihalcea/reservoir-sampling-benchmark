# The forward-decay parameter alpha in three panels:
#  (a) E7 rate grid, steady lognormal: p99 error against m = rate / (alpha k), scored against the reservoir's own target
#      (the decayed distribution, filled) and against the last quarter of the stream (hollow), at 100, 1,000, and
#      10,000 values per second (s68 accuracy-e7 of 20 Nov 2026, 300 repetitions);
#  (b) E7b: p99 error after a 10x step against the updates since the step, per alpha (clean-room forward decay,
#      1,000 values per second, 20 repetitions; s66 accuracy of 17 Nov 2026);
#  (c) E10: Dropwizard's own reservoirs at 1,000 per second: steady-state p99 error against the seconds to come within
#      10% after the step, per alpha, 50 repetitions (s66 accuracy of 17 Nov 2026).
# Input:  ../AlphaRate/rate-steady-r*.csv, e7b-convergence.csv, e10-*.csv (aggregate.py)
# Output: alpha.svg / .pdf (IEEE double-column width)

set encoding utf8
set datafile separator ","
set grid xtics ytics lt 0 lw 0.5 lc rgb "#cccccc"
set style line 1 lw 1.2 lc rgb "#1565C0" pt 7 ps 0.5
set style line 2 lw 1.2 lc rgb "#2E7D32" pt 5 ps 0.5
set style line 3 lw 1.2 lc rgb "#C62828" pt 9 ps 0.6
set style line 11 lw 1.0 lc rgb "#1565C0" pt 6 ps 0.5
set style line 12 lw 1.0 lc rgb "#2E7D32" pt 4 ps 0.5
set style line 13 lw 1.0 lc rgb "#C62828" pt 8 ps 0.6
set style line 21 lw 1.4 lc rgb "#6A1B9A" pt 7 ps 0.5
set style line 22 lw 1.4 lc rgb "#1565C0" pt 7 ps 0.5
set style line 23 lw 1.4 lc rgb "#C62828" pt 7 ps 0.5
set style line 24 lw 1.4 lc rgb "#2E7D32" pt 7 ps 0.5
set style line 25 lw 1.4 lc rgb "#F9A825" pt 7 ps 0.5
alphas = "0.001 0.005 0.015 0.05 0.1"

do for [t in "svg pdf"] {
    if (t eq "svg") {
        set terminal svg enhanced font "Arial,10" size 1400,430
        set output 'alpha.svg'
    } else {
        set terminal pdfcairo enhanced font "Arial,7" size 7.16in,2.4in
        set output 'alpha.pdf'
    }
    set multiplot layout 1,3

    # (a) E7 rate grid
    set title "(a) Steady state against m (E7)"
    set logscale x
    set xrange [0.3:20000]
    set yrange [0:0.13]
    set ytics 0.02
    set xtics ("0.5" 0.5, "5" 5, "50" 50, "500" 500, "5000" 5000)
    set format y "%.2f"
    set xlabel "m = rate / (α k)"
    set ylabel "p99 relative error"
    set key at graph 0.98, graph 0.03 right bottom vertical font ",5.5" samplen 1.2 spacing 0.85 box opaque
    plot '../AlphaRate/rate-steady-r100.csv' using 1:3:4 with yerrorlines ls 1 title "own target, 100/s", \
         '../AlphaRate/rate-steady-r1000.csv' using 1:3:4 with yerrorlines ls 2 title "own target, 1,000/s", \
         '../AlphaRate/rate-steady-r10000.csv' using 1:3:4 with yerrorlines ls 3 title "own target, 10,000/s", \
         '../AlphaRate/rate-steady-r100.csv' using 1:6 with points ls 11 title "last quarter, 100/s", \
         '../AlphaRate/rate-steady-r1000.csv' using 1:6 with points ls 12 title "last quarter, 1,000/s", \
         '../AlphaRate/rate-steady-r10000.csv' using 1:6 with points ls 13 title "last quarter, 10,000/s"

    # (b) E7b convergence
    set title "(b) After a 10x step (E7b)"
    set xrange [800:500000]
    set yrange [0:1]
    set ytics 0.2
    set xtics ("10^3" 1000, "10^4" 10000, "10^5" 100000)
    set format y "%.1f"
    set xlabel "Updates since the step (1,000 per second)"
    unset ylabel
    set key at graph 0.98, graph 0.98 right top vertical font ",6" samplen 1.5 spacing 0.9 box opaque
    set arrow 1 from graph 0, first 0.1 to graph 1, first 0.1 nohead lw 1 lc rgb "#888888" dt 2
    plot for [i=2:6] 'e7b-convergence.csv' every ::1 using 1:i with linespoints ls (19+i) \
         title sprintf("α = %s", word(alphas, i-1))
    unset arrow 1

    # (c) E10 trade-off on Dropwizard
    set title "(c) Dropwizard: steady error against speed (E10)"
    set xrange [5:600]
    set yrange [0.04:0.08]
    set ytics 0.01
    set xtics ("5" 5, "10" 10, "30" 30, "100" 100, "300" 300)
    set format y "%.2f"
    set xlabel "Seconds to within 10% after the step"
    set key at graph 0.98, graph 0.98 right top vertical font ",6" samplen 1.2 spacing 0.9 box opaque
    plot 'e10-Dropwizard-ExpDecay.csv' using 2:5:3:6 with xyerrorbars ls 1 title "ExponentiallyDecaying", \
         'e10-Dropwizard-LockFreeExpDecay.csv' using 2:5:3:6 with xyerrorbars ls 3 title "LockFree", \
         'e10-Dropwizard-ExpDecay.csv' using 2:(0.043):(sprintf("α=%g", $1)) with labels font ",5.5" notitle
    unset multiplot
    set output
}
