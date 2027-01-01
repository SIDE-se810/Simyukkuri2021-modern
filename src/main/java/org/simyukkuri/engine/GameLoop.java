package org.simyukkuri.engine;

import org.simyukkuri.SimYukkuri;
import org.simyukkuri.draw.MyPane;
import org.simyukkuri.draw.SnapshotBuilder;
import org.simyukkuri.draw.SnapshotExchange;
import org.simyukkuri.system.LoggerYukkuri;
import org.simyukkuri.system.PerformanceMetrics;
import org.simyukkuri.ui.MainCommandUi;
import org.simyukkuri.util.GameEnvironment;
import org.simyukkuri.util.GameWorld;

/**
 * MyPane の更新ループをまとめる helper.
 */
public final class GameLoop {
	private final MyPane pane;
	private final SnapshotBuilder snapshotBuilder = new SnapshotBuilder();

	/**
	 * ゲームループを指定パネルと関連付けて初期化する。
	 *
	 * @param pane ゲーム描画パネル
	 */
	public GameLoop(MyPane pane) {
		this.pane = pane;
	}

	/**
	 * ゲームループを実行する。ゆっくり追加ダイアログを表示後、isRunning が false になるまでゲームを更新し続ける。
	 */
	public void run() {
		pane.initBodies();
		synchronized (SimYukkuri.lock) {
			SimYukkuri.initialized = true;
		}

		while (pane.isRunning()) {
			int speed;

			long waitStart = PerformanceMetrics.startSample();
			synchronized (SimYukkuri.lock) {
				long holdStart = PerformanceMetrics.gameLockAcquired(waitStart);
				try {
					if (GameWorld.get().getNextWorldStateIndex() != -1) {
						continue;
					}
					speed = MyPane.gameSpeed[MainCommandUi.getSelectedGameSpeed()];
				} finally {
					PerformanceMetrics.gameLockReleased(holdStart);
				}
			}

			if (speed != MyPane.PAUSE) {
				long stepWaitStart = PerformanceMetrics.startSample();
				synchronized (SimYukkuri.lock) {
					long stepHoldStart = PerformanceMetrics.gameLockAcquired(stepWaitStart);
					try {
						long stepStart = PerformanceMetrics.startSample();
						try {
							pane.getTerrarium().stepRun();
						} finally {
							PerformanceMetrics.recordStepRun(stepStart);
						}
						// Phase 2: tick 完了時点の整合した状態を DTO 化する。
						// stepRun と同じロック保持区間に置く (設計ドキュメント §5.2)
						if (SnapshotBuilder.isEnabled()) {
							long buildStart = PerformanceMetrics.startSample();
							try {
								snapshotBuilder.build(SnapshotExchange.getInstance());
							} finally {
								PerformanceMetrics.recordSnapshotBuild(buildStart);
							}
						}
					} finally {
						PerformanceMetrics.gameLockReleased(stepHoldStart);
					}
				}

				if (pane.getLogOutput() != 0) {
					if (GameEnvironment.getOperationTime() % 10 == 0) {
						LoggerYukkuri.run();
					}
				}
				SimYukkuri.checkMouseVel();
			}
			pane.repaint();
			try {
				if (speed >= 0) {
					Thread.sleep(speed);
				} else {
					Thread.sleep(MyPane.NORMAL);
				}
			} catch (InterruptedException e2) {
				e2.printStackTrace();
			}
		}
	}
}
