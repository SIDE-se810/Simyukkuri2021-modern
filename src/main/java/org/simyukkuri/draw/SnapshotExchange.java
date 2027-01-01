package org.simyukkuri.draw;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * スナップショット DTO のダブルバッファ交換器 (Phase 2 ロック分離).
 *
 * <p>所有権移転モデル (設計ドキュメント §5): 書き手はゲームスレッドのみで、
 * 非公開側のバッファへだけ書く。書き終えたら {@link AtomicReference} の
 * 参照交換で公開する (この交換は {@code SimYukkuri.lock} の外で行う)。
 * 読み手 (EDT) は公開済みバッファをロックなしで読む。
 *
 * <p>描画中にバッファが書き換わらない保証: 読み手が使用中 (acquire から
 * release まで) のバッファは書き手の対象から外す。使用中ならそのフレームの
 * 構築自体を見送り (前フレームの DTO が公開されたまま残る = 1 フレームの
 * 描画落ち)、見送り回数は {@link #getPublishSkipCount()} で観測できる。
 * この状況は「描画が sim の 2 tick 分以上遅れている」場合にのみ発生する。
 * 取得側は使用中フラグを立てた後に公開参照を再確認し、その間に publish が
 * 割り込んでいたらフラグを外して取り直すため、書き手が取得済みバッファへの
 * 書き込みを始めることもない ({@link #acquireLatest()} 参照)。
 *
 * <p>世界世代 (worldGeneration) はロード / マップ切替で増加し、DTO には
 * 構築時点の世代が刻まれる。世代の更新を実際のロード経路へ配線するのは U5。
 */
public final class SnapshotExchange {

	private static final SnapshotExchange INSTANCE = new SnapshotExchange();

	private final FrameSnapshot[] buffers = { new FrameSnapshot(), new FrameSnapshot() };
	private final AtomicBoolean[] bufferInUse = { new AtomicBoolean(false), new AtomicBoolean(false) };
	private final AtomicReference<FrameSnapshot> published = new AtomicReference<FrameSnapshot>();
	private final AtomicLong publishSkipCount = new AtomicLong(0L);
	/** テスト用フック: 取得直後・使用中フラグ設定前に呼ばれる (通常は null)。 */
	private volatile Runnable afterPublishedReadHook;
	private volatile int worldGeneration;
	private int writeIndex;
	private long nextSeq;

	/**
	 * 共有インスタンスを返す。
	 *
	 * @return 唯一の交換器
	 */
	public static SnapshotExchange getInstance() {
		return INSTANCE;
	}

	/**
	 * 交換器を作成する (通常は {@link #getInstance()} を使う。単体テスト用に公開)。
	 */
	public SnapshotExchange() {
	}

	/**
	 * 書き込み用バッファを取得する (ゲームスレッド専用)。
	 * 対象バッファが読み手の使用中なら、そのフレームの構築は見送りとして
	 * null を返す。取得したバッファは連番と現在世代で初期化済み。
	 *
	 * @return 書き込み用バッファ。使用中で見送る場合は null
	 */
	public FrameSnapshot acquireWriteBuffer() {
		int index = writeIndex;
		if (bufferInUse[index].get()) {
			publishSkipCount.incrementAndGet();
			return null;
		}
		FrameSnapshot buffer = buffers[index];
		buffer.reset(nextSeq, worldGeneration);
		return buffer;
	}

	/**
	 * 書き終えたバッファを公開する (ゲームスレッド専用)。
	 * {@link #acquireWriteBuffer()} で取得したバッファをそのまま渡すこと。
	 *
	 * @param buffer 公開するバッファ
	 */
	public void publish(FrameSnapshot buffer) {
		published.set(buffer);
		nextSeq++;
		writeIndex = 1 - writeIndex;
	}

	/**
	 * 最新の公開済みバッファを読み手として取得する (EDT 専用)。
	 * 取得したバッファは使用中として記録され、書き手の対象から外れる。
	 * 描画が終わったら必ず {@link #release(FrameSnapshot)} を呼ぶこと。
	 *
	 * <p>使用中フラグを立てた直後に、公開参照がまだ同じバッファを指して
	 * いるかを再確認する。参照の取得とフラグ設定の間に書き手の publish が
	 * 割り込むと、書き込み対象が取得したバッファへ移ってしまうため、その
	 * 場合はフラグを外して最新のバッファを取り直す。再確認が通れば、書き手
	 * がこのバッファを書き込み対象にする時点でフラグが見えていることが
	 * 保証される (書き手は publish の後にフラグを確認する)。
	 *
	 * @return 公開済みバッファ。まだ何も公開されていなければ null
	 */
	public FrameSnapshot acquireLatest() {
		while (true) {
			FrameSnapshot snapshot = published.get();
			if (snapshot == null) {
				return null;
			}
			runAfterPublishedReadHook();
			bufferInUse[indexOf(snapshot)].set(true);
			if (published.get() == snapshot) {
				return snapshot;
			}
			bufferInUse[indexOf(snapshot)].set(false);
		}
	}

	/**
	 * テスト用フックを設定する (単体テスト専用)。
	 * {@link #acquireLatest()} が公開参照を読んだ直後、使用中フラグを
	 * 立てる前に呼ばれる。取得とフラグ設定の間に publish が割り込む
	 * 競合を、テストで決定的に再現するために存在する。
	 *
	 * @param hook フック。null で解除
	 */
	void setAfterPublishedReadHook(Runnable hook) {
		afterPublishedReadHook = hook;
	}

	private void runAfterPublishedReadHook() {
		Runnable hook = afterPublishedReadHook;
		if (hook != null) {
			hook.run();
		}
	}

	/**
	 * 読み手の使用中を解除する。
	 *
	 * @param snapshot {@link #acquireLatest()} で取得したバッファ (null 可)
	 */
	public void release(FrameSnapshot snapshot) {
		if (snapshot == null) {
			return;
		}
		bufferInUse[indexOf(snapshot)].set(false);
	}

	/**
	 * 公開済みバッファを使用中として記録せずに覗く (テスト・診断用)。
	 *
	 * @return 公開済みバッファ。未公開なら null
	 */
	public FrameSnapshot peekPublished() {
		return published.get();
	}

	/**
	 * 現在の世界世代を返す。
	 *
	 * @return 世界世代
	 */
	public int getWorldGeneration() {
		return worldGeneration;
	}

	/**
	 * 世界世代を 1 つ進める (ロード / マップ切替用。配線は U5)。
	 */
	public void incrementWorldGeneration() {
		worldGeneration++;
	}

	/**
	 * 使用中バッファのために構築を見送った回数を返す。
	 *
	 * @return 見送り回数
	 */
	public long getPublishSkipCount() {
		return publishSkipCount.get();
	}

	private int indexOf(FrameSnapshot snapshot) {
		return snapshot == buffers[0] ? 0 : 1;
	}
}
