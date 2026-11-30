#!/usr/bin/env bash
# CPU attribution probe: prewarm honest window, sample /proc thread CPU at
# arm and at window end, print the delta table. Every rcon call is bounded.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="${SRV_DIR:-/home/z/my-project/server263}"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RC() { timeout 15 python3 "$REPO/harness/rcon.py" localhost 25576 crussty "$1" 2>/dev/null | tail -1; }
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"; WN="${WN:-11}"
SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"

threadcpu() {
  python3 - "$1" <<'PYEOF'
import os,sys,glob,json
pid=sys.argv[1]
out={}
for d in glob.glob(f"/proc/{pid}/task/*/"):
    try:
        name=open(d+"comm").read().strip()
        f=open(d+"stat").read()
        rest=f[f.rindex(")")+2:].split()
        utime=int(rest[11]); stime=int(rest[12])
        out[name]=out.get(name,0.0)+(utime+stime)/os.sysconf("SC_CLK_TCK")
    except Exception:
        pass
print(json.dumps(out))
PYEOF
}

cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT:-4}/" config/paper-global.yml

rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 & echo $! > fifo.pid

CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=1 CRUS_LIGHT_DIVERT=1 \
CRUS_DIRECT=1 CRUS_PREWARM_ONLY=1 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 \
  setsid "$JAVA" -Xms2G -Xmx2G -Djava.library.path="$SO_DIR" \
    -jar "$SRV/paper.jar" nogui < run.in > run.out 2>&1 &
echo $! > server.pid
for i in $(seq 1 120); do grep -q "Done (" run.out 2>/dev/null && break; sleep 1; done
JPID=$(pgrep -f "paper.jar nogui" | head -1)
echo "jpid=$JPID boot=${i}s"

RC "forceload add $(((W0X-500)*16)) $((W0Z*16)) $((((W0X-500)+11)*16+15)) $(((W0Z+11)*16+15))" >/dev/null
for i in $(seq 1 100); do
  c=$(RC crusgenstats | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2)
  [ -n "$c" ] && [ "$c" -ge 150 ] 2>/dev/null && break; sleep 0.3
done
STABLE=0; LAST=$(RC crusgenstats | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2)
for i in $(seq 1 100); do
  sleep 0.5
  c=$(RC crusgenstats | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2)
  if [ -n "$c" ] && [ "$c" = "$LAST" ]; then STABLE=$((STABLE+1)); [ "$STABLE" -ge 6 ] && break; else STABLE=0; LAST=$c; fi
done
RC "forceload remove all" >/dev/null
sleep 3
RC "crusprewarm $W0X $W0Z $WN 30000" >/dev/null
for i in $(seq 1 100); do
  s=$(RC crusprewarmstat)
  q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2)
  b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
  [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ] && break
  sleep 0.5
done
echo "prewarmstat: $s"
sleep 2

RC "crusgenstats reset" >/dev/null
RC "crusgenstats window $W0X $W0Z $WN" >/dev/null
A_MAP=$(threadcpu "$JPID")
T_ARM=$(date +%s.%N)
RC "forceload add $((W0X*16)) $((W0Z*16)) $(((W0X+WN)*16+15)) $(((W0Z+WN)*16+15))" >/dev/null
for i in $(seq 1 150); do
  w=$(RC "crusgenstats wincount" | grep -o "window_inside=[0-9]*" | cut -d= -f2)
  [ -n "$w" ] && [ "$w" -ge 144 ] 2>/dev/null && break
  sleep 0.25
done
T_END=$(date +%s.%N)
B_MAP=$(threadcpu "$JPID")
python3 - "$T_ARM" "$T_END" "$A_MAP" "$B_MAP" <<'EOF'
import sys,json
t_arm,t_end=float(sys.argv[1]),float(sys.argv[2])
a=json.loads(sys.argv[3]); b=json.loads(sys.argv[4])
wall=t_end-t_arm
def d(k): return b.get(k,0.0)-a.get(k,0.0)
rows=[("Server(main)","Server thread"),
      ("Worker0","Paper Common Worker #0"),("Worker1","Paper Common Worker #1"),
      ("Worker2","Paper Common Worker #2"),("Worker3","Paper Common Worker #3"),
      ("WorkerMain","Worker-Main-1")]
tot=0
print(f"window wall={wall:.2f}s")
for lbl,k in rows:
    v=d(k); tot+=v
    print(f"{lbl:>13}: CPU {v:6.3f}s ({100*v/wall:5.1f}% of wall)")
known={r[1] for r in rows}
others={k:b.get(k,0)-a.get(k,0) for k in b if (b.get(k,0)-a.get(k,0))>0.05 and k not in known}
for k,v in sorted(others.items(),key=lambda x:-x[1])[:8]:
    print(f"{'other:'+k[:20]:>34}: CPU {v:6.3f}s ({100*v/wall:5.1f}%)")
print(f"{'sum':>13}: CPU {tot:6.3f}s ({100*tot/wall:5.1f}% of wall)")
EOF
RC crusgenstats | grep -o "span=[0-9.]*ms ramp=[0-9]*ms e2e=[0-9.]*ms/chunk" | head -1
echo stop > run.in 2>/dev/null; sleep 4
kill -9 -"$(cat server.pid)" 2>/dev/null; kill -9 "$(cat server.pid)" 2>/dev/null
pkill -9 -f "paper.jar nogui" 2>/dev/null
echo PROBE_DONE
