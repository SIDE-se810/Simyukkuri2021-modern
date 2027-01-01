package org.simyukkuri.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.simyukkuri.system.PerformanceMetrics.Series;
import org.simyukkuri.system.PerformanceMetrics.SeriesStats;
import org.simyukkuri.system.PerformanceMetrics.Snapshot;

public class PerformanceMetricsTest {

	@Test
	@DisplayName("SeriesStats: 件数・合計・最大・平均を集計し、取り出しでリセットされる")
	public void testSeriesStatsAggregation() {
		SeriesStats stats = new SeriesStats();
		stats.record(100L);
		stats.record(300L);
		stats.record(200L);
		Snapshot snapshot = stats.snapshotAndReset();
		assertEquals(3L, snapshot.getCount());
		assertEquals(600L, snapshot.getTotalNanos());
		assertEquals(300L, snapshot.getMaxNanos());
		assertEquals(200.0, snapshot.getAverageNanos(), 0.001);

		Snapshot empty = stats.snapshotAndReset();
		assertEquals(0L, empty.getCount());
		assertEquals(0L, empty.getTotalNanos());
		assertEquals(0L, empty.getMaxNanos());
		assertEquals(0.0, empty.getAverageNanos(), 0.001);
	}

	@Test
	@DisplayName("SeriesStats: 負値は 0 に丸めて記録する")
	public void testSeriesStatsClampsNegative() {
		SeriesStats stats = new SeriesStats();
		stats.record(-500L);
		Snapshot snapshot = stats.snapshotAndReset();
		assertEquals(1L, snapshot.getCount());
		assertEquals(0L, snapshot.getTotalNanos());
		assertEquals(0L, snapshot.getMaxNanos());
	}

	@Test
	@DisplayName("無効時はサンプル開始値が 0 で、記録はすべて no-op")
	public void testDisabledIsNoOp() {
		PerformanceMetrics.setEnabled(false);
		try {
			drainAll();
			assertEquals(0L, PerformanceMetrics.startSample());
			assertEquals(0L, PerformanceMetrics.gameLockAcquired(0L));
			PerformanceMetrics.gameLockReleased(0L);
			PerformanceMetrics.recordStepRun(0L);
			assertEquals(0L, PerformanceMetrics.renderLockAcquired(0L));
			PerformanceMetrics.renderLockReleased(0L);
			PerformanceMetrics.recordEdtLatency(12345L);
			for (Series series : Series.values()) {
				assertEquals(0L, PerformanceMetrics.snapshotAndReset(series).getCount());
			}
		} finally {
			PerformanceMetrics.setEnabled(false);
		}
	}

	@Test
	@DisplayName("有効時はロック待ち・保持・stepRun・EDT 遅延が記録される")
	public void testEnabledRecords() {
		PerformanceMetrics.setEnabled(true);
		try {
			drainAll();
			long waitStart = PerformanceMetrics.startSample();
			assertTrue(waitStart != 0L);
			long holdStart = PerformanceMetrics.gameLockAcquired(waitStart);
			assertTrue(holdStart != 0L);
			PerformanceMetrics.gameLockReleased(holdStart);
			assertEquals(1L,
					PerformanceMetrics.snapshotAndReset(Series.GAME_LOCK_WAIT).getCount());
			assertEquals(1L,
					PerformanceMetrics.snapshotAndReset(Series.GAME_LOCK_HOLD).getCount());

			PerformanceMetrics.recordStepRun(System.nanoTime() - 1000L);
			assertEquals(1L, PerformanceMetrics.snapshotAndReset(Series.STEP_RUN).getCount());

			long renderHoldStart =
					PerformanceMetrics.renderLockAcquired(PerformanceMetrics.startSample());
			PerformanceMetrics.renderLockReleased(renderHoldStart);
			assertEquals(1L,
					PerformanceMetrics.snapshotAndReset(Series.RENDER_LOCK_WAIT).getCount());
			assertEquals(1L,
					PerformanceMetrics.snapshotAndReset(Series.RENDER_LOCK_HOLD).getCount());

			PerformanceMetrics.recordEdtLatency(12345L);
			Snapshot edt = PerformanceMetrics.snapshotAndReset(Series.EDT_LATENCY);
			assertEquals(1L, edt.getCount());
			assertEquals(12345L, edt.getTotalNanos());
			assertEquals(12345L, edt.getMaxNanos());
		} finally {
			PerformanceMetrics.setEnabled(false);
		}
	}

	@Test
	@DisplayName("有効時は snapshotBuild 系列に記録され、開始値 0 は no-op")
	public void testSnapshotBuildRecorded() {
		PerformanceMetrics.setEnabled(true);
		try {
			drainAll();
			long start = PerformanceMetrics.startSample();
			PerformanceMetrics.recordSnapshotBuild(start);
			assertEquals(1L,
					PerformanceMetrics.snapshotAndReset(Series.SNAPSHOT_BUILD).getCount());
			PerformanceMetrics.recordSnapshotBuild(0L);
			assertEquals(0L,
					PerformanceMetrics.snapshotAndReset(Series.SNAPSHOT_BUILD).getCount());
		} finally {
			PerformanceMetrics.setEnabled(false);
		}
	}

	private void drainAll() {
		for (Series series : Series.values()) {
			PerformanceMetrics.snapshotAndReset(series);
		}
	}
}
