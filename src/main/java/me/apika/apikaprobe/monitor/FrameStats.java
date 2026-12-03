package me.apika.apikaprobe.monitor;

import java.util.Arrays;

/** Frame-time recorder for the auto test: the render thread calls frame(), the server thread opens and closes a run. */
public final class FrameStats {
	private FrameStats() {}

	private static final int CAPACITY = 1 << 20;

	private static volatile int[] buffer;
	private static int count;
	private static long lastNanos;

	public static void begin() {
		count = 0;
		lastNanos = 0L;
		buffer = new int[CAPACITY];
	}

	public static void frame() {
		int[] b = buffer;
		if (b == null) return;
		long now = System.nanoTime();
		if (lastNanos != 0L && count < b.length) b[count++] = (int) Math.min(Integer.MAX_VALUE, (now - lastNanos) / 1000L);
		lastNanos = now;
	}

	public static Summary end() {
		int[] b = buffer;
		buffer = null;
		if (b == null) return Summary.EMPTY;
		return summarize(Arrays.copyOf(b, Math.min(count, b.length)));
	}

	/** Frame times in microseconds, any order. */
	public static Summary summarize(int[] micros) {
		int n = micros.length;
		if (n == 0) return Summary.EMPTY;
		Arrays.sort(micros);
		long total = 0L;
		for (int v : micros) total += v;
		double median = micros[n / 2] / 1000.0;
		int slowCount = Math.max(1, n / 100);
		long slowSum = 0L;
		for (int i = n - slowCount; i < n; i++) slowSum += micros[i];
		double stutterLimit = Math.max(2.0 * median, median + 8.0);
		int stutters = 0;
		int hitches = 0;
		for (int i = n - 1; i >= 0 && micros[i] / 1000.0 > stutterLimit; i--) {
			stutters++;
			if (micros[i] > 50_000) hitches++;
		}
		return new Summary(n, total / 1e6, n / (total / 1e6), median, pct(micros, 0.95), pct(micros, 0.99),
				micros[n - 1] / 1000.0, slowCount / (slowSum / 1e6), stutters, hitches);
	}

	private static double pct(int[] sorted, double q) {
		return sorted[Math.min(sorted.length - 1, (int) (sorted.length * q))] / 1000.0;
	}

	/** stutters: frames over max(2x median, median + 8 ms); hitches: those also over 50 ms. */
	public record Summary(int frames, double seconds, double avgFps, double medianMs, double p95Ms, double p99Ms,
			double maxMs, double low1Fps, int stutters, int hitches) {
		static final Summary EMPTY = new Summary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

		public double stuttersPerMin() {
			return seconds > 0 ? stutters * 60.0 / seconds : 0;
		}

		@Override
		public String toString() {
			return String.format("frames=%d fps avg=%.1f 1%%low=%.1f | ms median=%.2f p95=%.2f p99=%.2f max=%.1f | stutters=%d (%.1f/min) hitches>50ms=%d",
					frames, avgFps, low1Fps, medianMs, p95Ms, p99Ms, maxMs, stutters, stuttersPerMin(), hitches);
		}
	}
}
