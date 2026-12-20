#!/usr/bin/env bash
# cont-217 wchan sampler: background-samples the Paper Common Worker threads'
# /proc/<pid>/task/<tid>/{stat,wchan,schedstat} at ~4ms while the honest
# window runs. Reveals WHERE the stretch goes: kernel wait channel per sample.
# Usage: wchan_sampler.sh <server_pid> <duration_s> <out_file>
PID="$1"; DUR="${2:-5}"; OUT="$3"
END=$(( $(date +%s%N) + DUR * 1000000000 ))
: > "$OUT"
while [ "$(date +%s%N)" -lt "$END" ]; do
  TS=$(date +%s%N)
  for t in /proc/$PID/task/*; do
    name=$(cat "$t/comm" 2>/dev/null)
    case "$name" in
      "Paper Common Wo"*)
        tid=$(basename "$t")
        wc=$(cat "$t/wchan" 2>/dev/null)
        st=$(awk '{print $3}' "$t/stat" 2>/dev/null)
        ss=$(cat "$t/schedstat" 2>/dev/null)
        echo "$TS $tid $st $wc $ss" >> "$OUT"
      ;;
    esac
  done
done
