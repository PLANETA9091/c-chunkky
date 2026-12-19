#!/usr/bin/env python3
# ap_phase_top.py <collapsed.txt> [prefix] — aggregate async-profiler collapsed
# wall samples: per-thread totals, runnable-only top methods and stacks.
# Park/sleep/wait leaves are treated as "not runnable" and reported separately.
import sys
from collections import defaultdict

PARK_MARKS = (
    "LockSupport.park", "Thread.sleep", "parkAndCheckInterrupt", "parkAndFireRunnable",
    "pollTasks;ca/spottedleaf/concurrentutil/executor/queue/PrioritisedTaskQueue.pollTask",
    "Object.wait", "onSpinWait", "safeSleep", "BlockingQueue.take", "queue.take",
)

def leaf_park(frames):
    NATIVE_PARK = (
        "pthread_cond_wait", "pthread_cond_timedwait", "epoll_wait", "clock_nanosleep",
        "futex_wait", "futex_abstimed_wait", "__read", "poll", "accept", "select",
        "Parker::park", "Unsafe_Park", "Unsafe_ParkNanos", "PlatformEvent::park",
        "Monitor::wait", "wait_for_operation", "PosixSemaphore::wait", "os::signal_wait",
        "sleep_nanos", "JVM_SleepNanos", "LockSupport.park", "Thread.sleepNanos",
        "awaitWork", "signal_wait", "WallClock::threadEntry", "do_futex_wait",
    )
    tail = frames[-6:]
    for m in tail:
        if any(x in m for x in NATIVE_PARK) or any(x in m for x in ("park", "sleep")):
            return True
        if m.endswith("WorkerThread.pollTasks"):
            return True
        if m.endswith(".mainLoop") or m.endswith(".runWorker") or m.endswith(".take"):
            return True
    return False

def main():
    path = sys.argv[1]
    per_thread = defaultdict(int)
    per_thread_run = defaultdict(int)
    methods = defaultdict(int)      # runnable: leaf 4 frames
    stacks = defaultdict(int)       # runnable: leaf 8 frames
    park_methods = defaultdict(int)
    total = 0
    with open(path) as f:
        for line in f:
            line = line.rstrip("\n")
            if not line:
                continue
            # format: Thread Name tid=N;frame;frame;... count
            head, _, cnt = line.rpartition(" ")
            try:
                cnt = int(cnt)
            except ValueError:
                continue
            total += cnt
            parts = head.split(";")
            tname = parts[0]
            frames = parts[1:]
            if not frames:
                continue
            per_thread[tname] += cnt
            is_park = leaf_park(frames)
            if is_park:
                park_methods[frames[-1]] += cnt
                continue
            per_thread_run[tname] += cnt
            for depth in (4, 8):
                key = ";".join(frames[-depth:])
                if depth == 4:
                    methods[key] += cnt
                else:
                    stacks[key] += cnt
    print(f"== {path}: total={total}")
    print("-- per-thread (total/runnable):")
    for t, c in sorted(per_thread.items(), key=lambda kv: -kv[1]):
        print(f"   {c:7d} run={per_thread_run.get(t,0):7d}  {t}")
    print("-- top-30 runnable leaf-4 methods:")
    tot_run = sum(methods.values())
    for k, c in sorted(methods.items(), key=lambda kv: -kv[1])[:30]:
        print(f"   {c:7d} {100*c/max(1,tot_run):5.1f}%  {k}")
    print("-- top-15 runnable leaf-8 stacks:")
    for k, c in sorted(stacks.items(), key=lambda kv: -kv[1])[:15]:
        print(f"   {c:7d}  {k}")
    print("-- top-8 park leaves:")
    for k, c in sorted(park_methods.items(), key=lambda kv: -kv[1])[:8]:
        print(f"   {c:7d}  {k}")

if __name__ == "__main__":
    main()
