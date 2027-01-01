package org.simyukkuri.system;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import javax.swing.SwingUtilities;

/**
 * Phase 1 の計測ロギング (ロック競合と EDT 応答性の観測専用).
 *
 * <p>ゲームスレッドと EDT が取り合う {@code SimYukkuri.lock} の待ち時間・
 * 保持時間、その内訳としての stepRun 時間、および EDT のディスパッチ遅延を
 * 集計し、一定間隔で {@code [Metrics]} プレフィックス付きで標準出力へ出す。
 * Phase 2 (ロック分離) の設計決定に使う実測値を取ることが目的で、
 * 計測自体はゲームの処理順序・セマンティクスを一切変えない。
 *
 * <p>ホットパスへの影響を抑えるため、集計は {@link LongAdder} と
 * {@link AtomicLong} のみで構成し、ロック取得は行わない。無効時
 * (デフォルト) はサンプル開始値が 0 になり、全ての記録が no-op になる。
 * 有効化は simyukkuri.ini の {@code metrics = on} で行い、起動時に
 * {@link #setEnabled(boolean)} と {@link #startReporter()} を呼ぶ。
 */
public final class PerformanceMetrics {

	/** レポート出力間隔 (秒) */
	public static final int REPORT_INTERVAL_SECONDS = 10;

	private static final long PROBE_INTERVAL_MILLIS = 1000L;
	private static final int REPORT_EVERY_PROBES = REPORT_INTERVAL_SECONDS;

	private static volatile boolean enabled;

	private static final AtomicBoolean reporterStarted = new AtomicBoolean(false);

	private static final SeriesStats[] STATS = new SeriesStats[Series.values().length];

	static {
		for (int i = 0; i < STATS.length; i++) {
			STATS[i] = new SeriesStats();
		}
	}

	private PerformanceMetrics() {
	}

	/** 集計対象の系列 */
	public enum Series {
		/** ゲーム側: SimYukkuri.lock の待ち時間 */
		GAME_LOCK_WAIT,
		/** ゲーム側: SimYukkuri.lock の保持時間 */
		GAME_LOCK_HOLD,
		/** ゲーム側: stepRun の実行時間 (保持時間の内訳) */
		STEP_RUN,
		/** EDT 側: SimYukkuri.lock の待ち時間 */
		RENDER_LOCK_WAIT,
		/** EDT 側: SimYukkuri.lock の保持時間 (= 描画時間) */
		RENDER_LOCK_HOLD,
		/** EDT のディスパッチ遅延 */
		EDT_LATENCY,
		/** ゲーム側: スナップショット DTO の構築時間 (Phase 2) */
		SNAPSHOT_BUILD
	}

	/**
	 * 1 系列分の集計 (件数・合計・最大)。スレッドセーフ。
	 */
	static final class SeriesStats {
		private final LongAdder count = new LongAdder();
		private final LongAdder totalNanos = new LongAdder();
		private final AtomicLong maxNanos = new AtomicLong(0L);

		/**
		 * 1 サンプルを記録する。負値は 0 に丸める。
		 *
		 * @param nanos 計測した時間 (ナノ秒)
		 */
		void record(long nanos) {
			long value = Math.max(0L, nanos);
			count.increment();
			totalNanos.add(value);
			long current = maxNanos.get();
			while (value > current && !maxNanos.compareAndSet(current, value)) {
				current = maxNanos.get();
			}
		}

		/**
		 * 現在の集計をスナップショットとして取り出し、集計をリセットする。
		 *
		 * @return 取り出した集計
		 */
		Snapshot snapshotAndReset() {
			return new Snapshot(count.sumThenReset(), totalNanos.sumThenReset(),
					maxNanos.getAndSet(0L));
		}
	}

	/**
	 * 集計のスナップショット (不変)。
	 */
	public static final class Snapshot {
		private final long count;
		private final long totalNanos;
		private final long maxNanos;

		Snapshot(long count, long totalNanos, long maxNanos) {
			this.count = count;
			this.totalNanos = totalNanos;
			this.maxNanos = maxNanos;
		}

		/**
		 * サンプル件数。
		 *
		 * @return 件数
		 */
		public long getCount() {
			return count;
		}

		/**
		 * 合計時間 (ナノ秒)。
		 *
		 * @return 合計
		 */
		public long getTotalNanos() {
			return totalNanos;
		}

		/**
		 * 最大時間 (ナノ秒)。
		 *
		 * @return 最大
		 */
		public long getMaxNanos() {
			return maxNanos;
		}

		/**
		 * 平均時間 (ナノ秒)。件数が 0 の場合は 0。
		 *
		 * @return 平均
		 */
		public double getAverageNanos() {
			return count == 0L ? 0.0 : (double) totalNanos / (double) count;
		}
	}

	/**
	 * 計測の有効・無効を切り替える。
	 *
	 * @param value true で有効
	 */
	public static void setEnabled(boolean value) {
		enabled = value;
	}

	/**
	 * 計測が有効かどうか。
	 *
	 * @return 有効なら true
	 */
	public static boolean isEnabled() {
		return enabled;
	}

	/**
	 * サンプル計測の開始時刻を返す。無効時は 0 (記録側が no-op になる)。
	 *
	 * @return {@link System#nanoTime()} の値、または無効時 0
	 */
	public static long startSample() {
		return enabled ? System.nanoTime() : 0L;
	}

	/**
	 * ゲーム側でロックを取得したことを記録し、保持時間の計測開始時刻を返す。
	 *
	 * @param waitStart {@link #startSample()} で取得した待ち開始時刻
	 * @return 保持時間の計測開始時刻。無効時は 0
	 */
	public static long gameLockAcquired(long waitStart) {
		if (!enabled || waitStart == 0L) {
			return 0L;
		}
		long now = System.nanoTime();
		STATS[Series.GAME_LOCK_WAIT.ordinal()].record(now - waitStart);
		return now;
	}

	/**
	 * ゲーム側でロックを解放したことを記録する。
	 *
	 * @param holdStart {@link #gameLockAcquired(long)} が返した時刻
	 */
	public static void gameLockReleased(long holdStart) {
		if (!enabled || holdStart == 0L) {
			return;
		}
		STATS[Series.GAME_LOCK_HOLD.ordinal()].record(System.nanoTime() - holdStart);
	}

	/**
	 * stepRun の実行時間を記録する。
	 *
	 * @param start {@link #startSample()} で取得した開始時刻
	 */
	public static void recordStepRun(long start) {
		if (!enabled || start == 0L) {
			return;
		}
		STATS[Series.STEP_RUN.ordinal()].record(System.nanoTime() - start);
	}

	/**
	 * EDT 側でロックを取得したことを記録し、保持時間の計測開始時刻を返す。
	 *
	 * @param waitStart {@link #startSample()} で取得した待ち開始時刻
	 * @return 保持時間の計測開始時刻。無効時は 0
	 */
	public static long renderLockAcquired(long waitStart) {
		if (!enabled || waitStart == 0L) {
			return 0L;
		}
		long now = System.nanoTime();
		STATS[Series.RENDER_LOCK_WAIT.ordinal()].record(now - waitStart);
		return now;
	}

	/**
	 * EDT 側でロックを解放したことを記録する。
	 *
	 * @param holdStart {@link #renderLockAcquired(long)} が返した時刻
	 */
	public static void renderLockReleased(long holdStart) {
		if (!enabled || holdStart == 0L) {
			return;
		}
		STATS[Series.RENDER_LOCK_HOLD.ordinal()].record(System.nanoTime() - holdStart);
	}

	/**
	 * スナップショット DTO の構築時間を記録する (Phase 2)。
	 *
	 * @param start {@link #startSample()} で取得した開始時刻
	 */
	public static void recordSnapshotBuild(long start) {
		if (!enabled || start == 0L) {
			return;
		}
		STATS[Series.SNAPSHOT_BUILD.ordinal()].record(System.nanoTime() - start);
	}

	/**
	 * EDT のディスパッチ遅延を記録する。
	 *
	 * @param latencyNanos 遅延 (ナノ秒)
	 */
	public static void recordEdtLatency(long latencyNanos) {
		if (!enabled) {
			return;
		}
		STATS[Series.EDT_LATENCY.ordinal()].record(latencyNanos);
	}

	/**
	 * 指定系列の集計を取り出してリセットする。
	 *
	 * @param series 系列
	 * @return 取り出した集計
	 */
	public static Snapshot snapshotAndReset(Series series) {
		return STATS[series.ordinal()].snapshotAndReset();
	}

	/**
	 * 定期レポート用デーモンスレッドを開始する。無効時・開始済みの場合は何もしない。
	 * 1 秒ごとに EDT プローブを投げ、{@link #REPORT_INTERVAL_SECONDS} 秒ごとに
	 * 集計を {@code [Metrics]} 行として出力してウィンドウをリセットする。
	 */
	public static void startReporter() {
		if (!enabled || !reporterStarted.compareAndSet(false, true)) {
			return;
		}
		Thread thread = new Thread(new Runnable() {
			@Override
			public void run() {
				int probes = 0;
				while (true) {
					try {
						Thread.sleep(PROBE_INTERVAL_MILLIS);
					} catch (InterruptedException e) {
						return;
					}
					probeEdtLatency();
					probes++;
					if (probes >= REPORT_EVERY_PROBES) {
						probes = 0;
						printReport();
					}
				}
			}
		}, "simyukkuri-metrics-reporter");
		thread.setDaemon(true);
		thread.start();
	}

	private static void probeEdtLatency() {
		final long postedAt = System.nanoTime();
		SwingUtilities.invokeLater(new Runnable() {
			@Override
			public void run() {
				recordEdtLatency(System.nanoTime() - postedAt);
			}
		});
	}

	private static void printReport() {
		Snapshot gameWait = snapshotAndReset(Series.GAME_LOCK_WAIT);
		Snapshot gameHold = snapshotAndReset(Series.GAME_LOCK_HOLD);
		Snapshot stepRun = snapshotAndReset(Series.STEP_RUN);
		Snapshot renderWait = snapshotAndReset(Series.RENDER_LOCK_WAIT);
		Snapshot renderHold = snapshotAndReset(Series.RENDER_LOCK_HOLD);
		Snapshot edt = snapshotAndReset(Series.EDT_LATENCY);
		Snapshot snapshotBuild = snapshotAndReset(Series.SNAPSHOT_BUILD);
		long total = gameWait.getCount() + gameHold.getCount() + stepRun.getCount()
				+ renderWait.getCount() + renderHold.getCount() + edt.getCount()
				+ snapshotBuild.getCount();
		if (total == 0L) {
			return;
		}
		StringBuilder sb = new StringBuilder("[Metrics]");
		appendSeries(sb, "gameLockWait", gameWait);
		appendSeries(sb, "gameLockHold", gameHold);
		appendSeries(sb, "stepRun", stepRun);
		appendSeries(sb, "renderLockWait", renderWait);
		appendSeries(sb, "renderLockHold", renderHold);
		appendSeries(sb, "edtLatency", edt);
		appendSeries(sb, "snapshotBuild", snapshotBuild);
		System.out.println(sb.toString());
	}

	private static void appendSeries(StringBuilder sb, String name, Snapshot snapshot) {
		sb.append(' ').append(name)
				.append("[n=").append(snapshot.getCount())
				.append(", avg=").append(formatMillis(snapshot.getAverageNanos())).append("ms")
				.append(", max=").append(formatMillis(snapshot.getMaxNanos())).append("ms]");
	}

	private static String formatMillis(double nanos) {
		return String.format(Locale.ROOT, "%.3f", nanos / 1000000.0);
	}

	private static String formatMillis(long nanos) {
		return String.format(Locale.ROOT, "%.3f", nanos / 1000000.0);
	}
}
