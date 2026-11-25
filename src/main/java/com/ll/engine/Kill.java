package com.ll.engine;

import static java.lang.Math.*;
import java.util.Arrays;
import java.util.List;

// How long a set takes to kill (ISS-01M6415DTE84ZZ45C4YD3MZRBJ, Andrew
// 2026-10-29: "make the time to kill as low as possible and not
// necessarily output the most dps"): the expected time is hp over NET dps
// (the boss's heal off the set taken off, the sustained spec value added);
// the band is a table over the set's attacks, each dealing its per-attack
// distribution (Dist; ISS-01M655THWG41VPTM1ZTRA5B3YE), the heal and
// the spec riding between attacks as expectations. The boss's own hit
// variance is not in the table (v1). Times in seconds.
@lombok.AllArgsConstructor
public final class Kill {
// The percentiles ("90% of runs fall between") and the all-max-hits
// floor; infinite when the set cannot outpace the heal.
public double p05;
public double p50;
public double p95;
public double perfect;
// The band is not the set's own distribution (none built, or a model
// with no per-attack form).
public boolean approximate;
// The kill's mass per 0.6 s tick, the tail folded into the last tick;
// null when the set never kills. A trip convolves its members'.
double[] dist;
// The share of the fight the boss can be hit (special phases off);
// 1 where nothing is known (stretched sets it).
public double uptime;

static final double TICK = 0.6;
// The table stops here: a kill slower than this reads never.
static final int MAX_TICKS = 2000;

// The expected kill time: hp over net dps, infinite at or below 0.
static double of(int hp, double dps, double healDps, double sda) {
    double net = dps + sda - healDps;
    return net <= 1e-9 ? Double.POSITIVE_INFINITY : hp / net;
}

// The table without a distribution: one uniform 0..max roll per attack,
// paced to the set's mean and read approximate when its dps is not
// accuracy x max / 2.
public static Kill table(int hp, double accuracy, int maxHit, int speedTicks, double dps, double healDps, double sda) {
    double interval = max(1, speedTicks) * TICK;
    double[] dist = Dist.rolled(accuracy, 0, maxHit, k -> k);
    double uniform = Dist.mean(dist);
    return table(hp, dist, interval, dps, healDps, sda, abs(dps * interval - uniform) > 1e-6 * max(1, uniform));
}

// The table over the set's own distribution: each attack paced at its
// mean over the set's dps, Perfect at the weapon's interval.
public static Kill table(int hp, double[] dist, double interval, double dps, double healDps, double sda, boolean approximate) {
    int top = Dist.top(dist);
    double perfect = top <= 0 ? Double.POSITIVE_INFINITY : ceil((double) hp / top) * interval;
    double mean = of(hp, dps, healDps, sda);
    double pace = dps <= 0 ? Double.POSITIVE_INFINITY : Dist.mean(dist) / dps;
    if (Double.isInfinite(mean) || Double.isInfinite(pace) || top <= 0) return new Kill(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, perfect, approximate, null, 1);
    double drift = (healDps - sda) * pace;
    // Damage in buckets keeps the table small on big-hp bosses.
    int b = 1;
    while ((double) hp / b * (top / b + 1) > 60_000) b *= 2;
    double[] hit = new double[top / b + 1];
    for (int d = 0; d <= top; d++) hit[d / b] += dist[d];
    int attacks = (int) min(ceil(MAX_TICKS * TICK / pace), ceil(3 * mean / pace) + 20);
    int size = (int) ceil((hp + attacks * max(0, drift)) / b) + hit.length + 2;
    double[] alive = new double[size];
    double[] next = new double[size];
    alive[0] = 1;
    double[] out = new double[MAX_TICKS + 1];
    double dead = 0;
    int high = 0;
    for (int k = 1; k <= attacks && dead < 0.9995; k++) {
        Arrays.fill(next, 0, min(size, high + hit.length + 1), 0);
        for (int s = 0; s <= high; s++) {
            double p = alive[s];
            if (p == 0) continue;
            for (int j = 0; j < hit.length; j++) next[s + j] += p * hit[j];
        }
        high = min(size - 1, high + hit.length - 1);
        // Dead once the damage so far clears the hp plus what she healed.
        int threshold = (int) ceil((hp + k * drift) / b);
        double killed = 0;
        for (int s = max(0, threshold); s <= high; s++) {
            killed += next[s];
            next[s] = 0;
        }
        if (threshold <= high) high = max(0, threshold - 1);
        dead += killed;
        out[min(MAX_TICKS, (int) round(k * pace / TICK))] += killed;
        double[] swap = alive;
        alive = next;
        next = swap;
    }
    if (dead < 0.5) return new Kill(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, perfect, approximate, null, 1);
    out[MAX_TICKS] += 1 - dead;
    return from(out, perfect, approximate);
}

// The same kill with the boss hittable only this share of the fight
// (ISS-01M66044MEMWYTDCNPW42KQ42Z, Andrew: "does TTK account for
// unhittable time"): every time divides by the share, the tick mass is
// re-binned to match, so a trip's convolution stretches too.
public Kill stretched(double share) {
    if (share >= 1 || share <= 0 || dist == null) return this;
    double[] out = new double[MAX_TICKS + 1];
    for (int t = 0; t < dist.length; t++) out[(int) min(MAX_TICKS, round(t / share))] += dist[t];
    return new Kill(p05 / share, p50 / share, p95 / share, perfect / share, approximate, out, share);
}

// The same kill plus a fixed delay the boss adds (Hespori's flower
// rounds, ISS-01M672QT7BP4H2C04C0872H57N): every time plus the delay,
// the tick mass shifted, so a trip's convolution carries it too.
public Kill delayed(double seconds) {
    if (seconds <= 0 || dist == null) return this;
    int shift = (int) round(seconds / TICK);
    double[] out = new double[MAX_TICKS + 1];
    for (int t = 0; t < dist.length; t++) out[min(MAX_TICKS, t + shift)] += dist[t];
    return new Kill(p05 + seconds, p50 + seconds, p95 + seconds, perfect + seconds, approximate, out, uptime);
}

// Percentiles off a tick dist; a percentile the table never reaches
// (the mass folded into the last tick) reads infinite.
public static Kill from(double[] dist, double perfect, boolean approximate) {
    double[] q = {0.05, 0.5, 0.95};
    double[] out = new double[3];
    double cum = 0;
    int qi = 0;
    for (int t = 0; t < dist.length && qi < 3; t++) {
        cum += dist[t];
        while (qi < 3 && cum >= q[qi] - 1e-12) out[qi++] = t >= MAX_TICKS ? Double.POSITIVE_INFINITY : t * TICK;
    }
    while (qi < 3) out[qi++] = Double.POSITIVE_INFINITY;
    return new Kill(out[0], out[1], out[2], perfect, approximate, dist, 1);
}

// A trip: the members' tables convolved, Perfect the sum of theirs;
// never when any member never dies.
public static Kill sum(List<Kill> members) {
    double perfect = 0;
    boolean approximate = false;
    double[] acc = {1};
    for (Kill member : members) {
        perfect += member.perfect;
        approximate |= member.approximate;
        if (member.dist == null) acc = null;
        if (acc == null) continue;
        double[] m = trimmed(member.dist);
        double[] out = new double[min(MAX_TICKS + 1, acc.length + m.length - 1)];
        for (int i = 0; i < acc.length; i++) {
            if (acc[i] == 0) continue;
            for (int j = 0; j < m.length; j++) out[min(MAX_TICKS, i + j)] += acc[i] * m[j];
        }
        acc = out;
    }
    if (acc == null) return new Kill(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, perfect, approximate, null, 1);
    double[] dist = new double[MAX_TICKS + 1];
    System.arraycopy(acc, 0, dist, 0, acc.length);
    return from(dist, perfect, approximate);
}

// The dist up to its last tick with mass: the convolution stays short.
static double[] trimmed(double[] dist) {
    int last = dist.length - 1;
    while (last > 0 && dist[last] == 0) last--;
    return Arrays.copyOf(dist, last + 1);
}
}
