# E6: p99 and p99.9 relative value error (%) of every strategy on every workload, each scored against its own target.
# Input:  heatmap-p99.csv, heatmap-p999.csv (aggregate.py; s68 accuracy-e6 of 20 Nov 2026, 30 seeds, longest stream)
# Output: accuracy-heatmap.svg / .pdf (two panels, IEEE double-column width)
#
# The color scale is logarithmic; errors below 0.1% are drawn as 0.1%, and each cell prints the error in percent.

set datafile separator ","
set palette defined (0 "#FFFFFF", 1 "#FFF3C4", 2 "#F9A825", 3 "#E65100", 4 "#B71C1C")
set logscale cb
set cbrange [0.1:100]
set cbtics ("0.1" 0.1, "1" 1, "10" 10, "100" 100)
set format cb "%g"
set cblabel "Relative error (%)" offset -1,0
set xtics rotate by 40 right nomirror
set ytics nomirror
set tics scale 0
unset key
set yrange [16.5:-0.5]
set xrange [-0.5:9.5]
cell(v) = (v < 0.1 ? 0.1 : v)
lab(v) = (v < 0.05 ? "0" : (v < 10 ? sprintf("%.1f", v) : sprintf("%.0f", v)))

do for [t in "svg pdf"] {
    if (t eq "svg") {
        set terminal svg enhanced font "Arial,10" size 1400,620
        set output 'accuracy-heatmap.svg'
    } else {
        set terminal pdfcairo enhanced font "Arial,6.5" size 7.16in,3.1in
        set output 'accuracy-heatmap.pdf'
    }
    set multiplot
    set size 0.585,1
    set origin 0,0
    set lmargin at screen 0.135
    set rmargin at screen 0.555
    set tmargin 2
    set bmargin 5.5
    unset colorbox
    set title "p99"
    plot 'heatmap-p99.csv' matrix rowheaders columnheaders using 1:2:(cell($3)) with image,          '' matrix rowheaders columnheaders using 1:2:(lab($3)) with labels font ",6"
    set lmargin at screen 0.57
    set rmargin at screen 0.92
    set colorbox user origin screen 0.935, screen 0.25 size screen 0.012, screen 0.65
    unset ytics
    set title "p99.9"
    plot 'heatmap-p999.csv' matrix rowheaders columnheaders using 1:2:(cell($3)) with image,          '' matrix rowheaders columnheaders using 1:2:(lab($3)) with labels font ",6"
    set ytics nomirror
    unset multiplot
    set output
}
